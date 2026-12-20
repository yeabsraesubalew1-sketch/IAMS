param(
    [string]$BaseUrl = "http://127.0.0.1:8080/iams-server",
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbName = "iams",
    [string]$MigratorUser = "iams_migrator",
    [switch]$Force
)

$ErrorActionPreference = "Stop"

& (Join-Path $PSScriptRoot "clear-db.ps1") `
    -DbHost $DbHost -DbPort $DbPort -DbName $DbName -MigratorUser $MigratorUser -Force:$Force

Write-Host "`nNow populating fresh demo data via the live API..." -ForegroundColor Cyan
& (Join-Path $PSScriptRoot "seed-demo-data.ps1") -BaseUrl $BaseUrl
