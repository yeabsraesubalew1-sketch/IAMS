param(
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbName = "iams",
    [string]$RuntimeUser = "iams_runtime",
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
Push-Location $RepoRoot

function Get-RequiredEnv([string]$name) {
    foreach ($scope in @("Process", "User", "Machine")) {
        $val = [Environment]::GetEnvironmentVariable($name, $scope)
        if (-not [string]::IsNullOrEmpty($val)) { return $val }
    }
    throw "Environment variable '$name' is not set. Set it first, e.g.: `$env:$name = '<value>'"
}

try {
    $warClasses = Join-Path $RepoRoot "iams-server\target\iams-server\WEB-INF\classes"
    $warLib = Join-Path $RepoRoot "iams-server\target\iams-server\WEB-INF\lib\*"
    if (-not (Test-Path $warClasses)) {
        throw "Build artifacts missing. Run '.\scripts\run\start-server.ps1 -Build' first."
    }

    $env:IAMS_DB_PASSWORD = Get-RequiredEnv "IAMS_DB_PASSWORD"
    $env:IAMS_DB_URL = "jdbc:mysql://${DbHost}:${DbPort}/${DbName}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
    $env:IAMS_DB_USER = $RuntimeUser

    & java -cp "$warClasses;$warLib" et.edu.dbu.iams.server.auth.BootstrapAdminCommand issue-challenge
    if ($LASTEXITCODE -ne 0) { throw "Issue challenge failed." }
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
