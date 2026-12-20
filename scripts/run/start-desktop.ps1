param(
    [string]$BackendUrl = "http://127.0.0.1:8080/iams-server"
)

$ErrorActionPreference = "Stop"
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
Push-Location $RepoRoot

try {
    $env:IAMS_BACKEND_URL = $BackendUrl
    Write-Host "Launching IAMS Desktop connected to $BackendUrl ..." -ForegroundColor Cyan
    & ".\mvnw.cmd" -pl iams-desktop javafx:run "-Djavafx.cachedir=target/openjfx-cache"
}
finally {
    Pop-Location
}
