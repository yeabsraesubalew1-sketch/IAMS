param(
    [string]$BackendUrl = "http://127.0.0.1:8080/iams-server",
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
Push-Location $RepoRoot

try {
    $env:IAMS_BACKEND_URL = $BackendUrl
    Write-Host "Launching IAMS Desktop connected to $BackendUrl ..." -ForegroundColor Cyan
    & ".\mvnw.cmd" -pl iams-desktop javafx:run "-Djavafx.cachedir=target/openjfx-cache"
    if ($LASTEXITCODE -ne 0) { throw "Desktop launch exited with code $LASTEXITCODE." }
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
