param(
    [string]$BaseUrl = "http://127.0.0.1:8080/iams-server",
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbName = "iams",
    [string]$MigratorUser = "iams_migrator",
    [string]$TomcatHome = "",
    [switch]$Force,
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0

try {
    if (-not $Force) {
        Write-Host "WARNING: This clears ALL data in '$DbName' (except Institutional Admin & system metadata), then seeds demo data." -ForegroundColor Yellow
        $confirm = Read-Host "Type YES to continue"
        if ($confirm -ne "YES") {
            Write-Host "Cancelled." -ForegroundColor Cyan
            return
        }
    }

    & (Join-Path $PSScriptRoot "clear-db.ps1") `
        -DbHost $DbHost -DbPort $DbPort -DbName $DbName -MigratorUser $MigratorUser -TomcatHome $TomcatHome -Force -NoPause
    if ($LASTEXITCODE -ne 0) { throw "Clear database step failed." }

    Write-Host "`nNow populating fresh demo data via the live API..." -ForegroundColor Cyan
    & (Join-Path $PSScriptRoot "seed-demo-data.ps1") -BaseUrl $BaseUrl -TomcatHome $TomcatHome -NoPause
    if ($LASTEXITCODE -ne 0) { throw "Seed demo data step failed." }
}
catch {
    Write-Host "`nERROR: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 1
}
finally {
    if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
    if ($exitCode -ne 0) { exit $exitCode }
}
