param(
    [string]$TomcatHome = "C:\tomcat\apache-tomcat-10.1.62",
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbName = "iams",
    [string]$RuntimeUser = "iams_runtime",
    [int]$ServerPort = 8080,
    [switch]$Build,
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
Push-Location $RepoRoot

function ConvertFrom-SecurePlain([Security.SecureString]$sec) {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

try {
    if (-not (Test-Path $TomcatHome)) {
        throw "Tomcat not found at '$TomcatHome'. Pass -TomcatHome <path>."
    }

    $warPath = Join-Path $RepoRoot "iams-server\target\iams-server.war"
    if ($Build -or -not (Test-Path $warPath)) {
        Write-Host "Building iams-server.war..." -ForegroundColor Cyan
        & ".\mvnw.cmd" package -DskipTests "-Djavafx.cachedir=target/openjfx-cache"
        if ($LASTEXITCODE -ne 0) { throw "Maven package failed." }
    }

    $setenvPath = Join-Path $TomcatHome "bin\setenv.bat"
    if (-not (Test-Path $setenvPath)) {
        if (-not $env:IAMS_DB_PASSWORD) {
            $secPass = Read-Host "No setenv.bat found. Enter MySQL password for '$RuntimeUser' (for this session)" -AsSecureString
            $env:IAMS_DB_PASSWORD = ConvertFrom-SecurePlain $secPass
        }
        $env:IAMS_DB_URL = "jdbc:mysql://${DbHost}:${DbPort}/${DbName}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
        $env:IAMS_DB_USER = $RuntimeUser
        $env:IAMS_TIMEZONE = "Africa/Addis_Ababa"
        $env:IAMS_PROVISION_EXPIRY_ENABLED = "true"
        $env:IAMS_PROVISION_EXPIRY_INTERVAL_MINUTES = "15"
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
