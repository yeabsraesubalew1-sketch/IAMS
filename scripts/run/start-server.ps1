param(
    [string]$TomcatHome = "C:\tomcat\apache-tomcat-10.1.62",
    [string]$EnvFile = "",
    [int]$ServerPort = 8080,
    [switch]$Build,
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
. (Join-Path $PSScriptRoot "..\_load-setenv.ps1")
Push-Location $RepoRoot

try {
    # 1. Load project-root .env and validate mandatory variables BEFORE touching Tomcat
    $dotEnvPath = Resolve-IamsDotEnvPath -EnvFile $EnvFile
    $dotEnv = Get-IamsDotEnvValues -EnvFile $EnvFile
    if ($dotEnvPath) {
        Write-Host "Loaded configuration from '$dotEnvPath'." -ForegroundColor Cyan
        foreach ($entry in $dotEnv.Values.GetEnumerator()) {
            $existing = [Environment]::GetEnvironmentVariable($entry.Key, "Process")
            if ([string]::IsNullOrEmpty($existing) -and -not [string]::IsNullOrEmpty($entry.Value)) {
                [Environment]::SetEnvironmentVariable($entry.Key, $entry.Value, "Process")
            }
        }
    }
    else {
        Write-Host "No '.env' file found in '$RepoRoot' (copy '.env.example' to '.env'). Checking environment variables..." -ForegroundColor Yellow
    }

    $requiredVars = @("IAMS_DB_URL", "IAMS_DB_USER", "IAMS_DB_PASSWORD")
    $missingVars = @()
    foreach ($varName in $requiredVars) {
        $val = $null
        foreach ($scope in @("Process", "User", "Machine")) {
            $candidate = [Environment]::GetEnvironmentVariable($varName, $scope)
            if (-not [string]::IsNullOrEmpty($candidate)) {
                $val = $candidate
                break
            }
        }
        if ([string]::IsNullOrEmpty($val)) {
            $missingVars += $varName
        } else {
            [Environment]::SetEnvironmentVariable($varName, $val, "Process")
        }
    }

    if ($missingVars.Count -gt 0) {
        throw "Missing mandatory environment variable(s): $($missingVars -join ', '). Copy '.env.example' to '.env' in the project root and set them before starting the server."
    }

    # Optional defaults
    if (-not $env:IAMS_TIMEZONE) { $env:IAMS_TIMEZONE = "Africa/Addis_Ababa" }
    if (-not $env:IAMS_PROVISION_EXPIRY_ENABLED) { $env:IAMS_PROVISION_EXPIRY_ENABLED = "true" }
    if (-not $env:IAMS_PROVISION_EXPIRY_INTERVAL_MINUTES) { $env:IAMS_PROVISION_EXPIRY_INTERVAL_MINUTES = "15" }

    if (-not (Test-Path $TomcatHome)) {
        throw "Tomcat not found at '$TomcatHome'. Pass -TomcatHome <path>."
    }

    $warPath = Join-Path $RepoRoot "iams-server\target\iams-server.war"
    if ($Build -or -not (Test-Path $warPath)) {
        Write-Host "Building iams-server.war..." -ForegroundColor Cyan
        & ".\mvnw.cmd" package -DskipTests "-Djavafx.cachedir=target/openjfx-cache"
        if ($LASTEXITCODE -ne 0) { throw "Maven package failed." }
    }

    Write-Host "Deploying iams-server.war to '$TomcatHome\webapps'..." -ForegroundColor Cyan
    Copy-Item $warPath (Join-Path $TomcatHome "webapps\iams-server.war") -Force

    Write-Host "Starting Apache Tomcat..." -ForegroundColor Cyan
    $env:CATALINA_HOME = $TomcatHome
    $startupBat = Join-Path $TomcatHome "bin\startup.bat"
    & $startupBat

    $liveUrl = "http://127.0.0.1:${ServerPort}/iams-server/api/v1/health/live"
    $readyUrl = "http://127.0.0.1:${ServerPort}/iams-server/api/v1/health/ready"

    Write-Host "Waiting for backend to come up at $liveUrl ..." -ForegroundColor Cyan
    $up = $false
    for ($i = 1; $i -le 30; $i++) {
        Start-Sleep -Seconds 1
        try {
            $resp = Invoke-WebRequest -Uri $liveUrl -UseBasicParsing -TimeoutSec 2
            if ($resp.StatusCode -eq 200) {
                $up = $true
                Write-Host "LIVE:  $($resp.Content)" -ForegroundColor Green
                break
            }
        } catch { }
    }

    if (-not $up) {
        throw "Tomcat did not answer within 30s. Check '$TomcatHome\logs\catalina.*.log'."
    }

    try {
        $ready = Invoke-WebRequest -Uri $readyUrl -UseBasicParsing -TimeoutSec 5
        Write-Host "READY: $($ready.Content)" -ForegroundColor Green
    } catch {
        throw "READY check failed (check DB migrations & runtime grants!): $($_.Exception.Message)"
    }
}
catch {
    Write-Host "`nERROR: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 1
}
finally {
    Pop-Location
    if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
    if ($exitCode -ne 0) { exit $exitCode }
}
