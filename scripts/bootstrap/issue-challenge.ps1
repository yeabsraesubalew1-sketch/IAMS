param(
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbName = "iams",
    [string]$RuntimeUser = "iams_runtime",
    [string]$TomcatHome = "",
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
. (Join-Path $PSScriptRoot "..\_load-setenv.ps1")
Push-Location $RepoRoot

$prevDbPass = $env:IAMS_DB_PASSWORD
try {
    $warClasses = Join-Path $RepoRoot "iams-server\target\iams-server\WEB-INF\classes"
    $warLib = Join-Path $RepoRoot "iams-server\target\iams-server\WEB-INF\lib\*"
    if (-not (Test-Path $warClasses)) {
        throw "Build artifacts missing. Run '.\scripts\run\start-server.ps1 -Build' first."
    }

    $env:IAMS_DB_PASSWORD = Resolve-IamsSecretValue `
        -EnvVarName "IAMS_DB_PASSWORD" `
        -Prompt "Enter MySQL password for '$RuntimeUser'" `
        -TomcatHome $TomcatHome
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
    if ($null -eq $prevDbPass) { Remove-Item Env:\IAMS_DB_PASSWORD -ErrorAction SilentlyContinue }
    else { $env:IAMS_DB_PASSWORD = $prevDbPass }
    Pop-Location
    if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
    if ($exitCode -ne 0) { exit $exitCode }
}
