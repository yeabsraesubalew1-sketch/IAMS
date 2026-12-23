param(
    [switch]$UnitOnly,
    [switch]$IntegrationOnly,
    [switch]$Clean,
    [string]$ItDbUrl = "jdbc:mysql://127.0.0.1:3306/iams_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8",
    [string]$ItMigrationUser = "iams_migrator",
    [string]$ItRuntimeUser = "iams_runtime",
    [string]$EnvFile = "",
    [string]$TomcatHome = "",
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
. (Join-Path $RepoRoot "scripts\_load-setenv.ps1")
Push-Location $RepoRoot

$prevItUrl = $env:IAMS_IT_DB_URL
$prevItMigUser = $env:IAMS_IT_MIGRATION_USER
$prevItMigPass = $env:IAMS_IT_MIGRATION_PASSWORD
$prevItRtUser = $env:IAMS_IT_RUNTIME_USER
$prevItRtPass = $env:IAMS_IT_RUNTIME_PASSWORD

try {
    if ($UnitOnly -and $IntegrationOnly) {
        throw "Cannot pass both -UnitOnly and -IntegrationOnly."
    }

    $goals = @()
    if ($Clean) { $goals += "clean" }

    if ($UnitOnly) {
        $goals += "test"
        Write-Host "=== Running IAMS Unit Tests (all modules) ===" -ForegroundColor Cyan
        & ".\mvnw.cmd" @goals "-Djavafx.cachedir=target/openjfx-cache"
        if ($LASTEXITCODE -ne 0) { throw "Unit test run failed (exit code $LASTEXITCODE)." }
        Write-Host "`nAll unit tests PASSED." -ForegroundColor Green
    }
    else {
        # Load IT settings from env / .env / setenv.bat (falling back to runtime/migration vars and prompt)
        $resolvedUrl = Resolve-IamsConfigValue -EnvVarName "IAMS_IT_DB_URL" -EnvFile $EnvFile -TomcatHome $TomcatHome
        if (-not $resolvedUrl) { $resolvedUrl = $ItDbUrl }
        $resolvedMigUser = Resolve-IamsConfigValue -EnvVarName "IAMS_IT_MIGRATION_USER" -EnvFile $EnvFile -TomcatHome $TomcatHome
        if (-not $resolvedMigUser) { $resolvedMigUser = $ItMigrationUser }
        $resolvedRtUser = Resolve-IamsConfigValue -EnvVarName "IAMS_IT_RUNTIME_USER" -EnvFile $EnvFile -TomcatHome $TomcatHome
        if (-not $resolvedRtUser) { $resolvedRtUser = $ItRuntimeUser }

        $resolvedMigPass = Resolve-IamsConfigValue -EnvVarName "IAMS_IT_MIGRATION_PASSWORD" -EnvFile $EnvFile -TomcatHome $TomcatHome
        if (-not $resolvedMigPass) {
            $resolvedMigPass = Resolve-IamsSecretValue `
                -EnvVarName "IAMS_MIGRATION_DB_PASSWORD" `
                -Prompt "Enter MySQL password for '$resolvedMigUser' (iams_test)" `
                -EnvFile $EnvFile `
                -TomcatHome $TomcatHome
        }
        $resolvedRtPass = Resolve-IamsConfigValue -EnvVarName "IAMS_IT_RUNTIME_PASSWORD" -EnvFile $EnvFile -TomcatHome $TomcatHome
        if (-not $resolvedRtPass) {
            $resolvedRtPass = Resolve-IamsSecretValue `
                -EnvVarName "IAMS_DB_PASSWORD" `
                -Prompt "Enter MySQL password for '$resolvedRtUser' (iams_test)" `
                -EnvFile $EnvFile `
                -TomcatHome $TomcatHome
        }

        $env:IAMS_IT_DB_URL = $resolvedUrl
        $env:IAMS_IT_MIGRATION_USER = $resolvedMigUser
        $env:IAMS_IT_MIGRATION_PASSWORD = $resolvedMigPass
        $env:IAMS_IT_RUNTIME_USER = $resolvedRtUser
        $env:IAMS_IT_RUNTIME_PASSWORD = $resolvedRtPass

        $goals += @("verify", "-Pintegration-tests", "-Djavafx.cachedir=target/openjfx-cache")
        if ($IntegrationOnly) {
            $goals += @("-Dtest=__SKIP_UNIT_TESTS__", "-Dsurefire.failIfNoSpecifiedTests=false")
            Write-Host "=== Running IAMS MySQL Integration Tests (iams_test) ===" -ForegroundColor Cyan
        }
        else {
            Write-Host "=== Running ALL IAMS Tests (Unit + MySQL Integration on iams_test) ===" -ForegroundColor Cyan
        }

        & ".\mvnw.cmd" @goals
        if ($LASTEXITCODE -ne 0) { throw "Test suite failed (exit code $LASTEXITCODE)." }
        Write-Host "`nAll requested tests PASSED." -ForegroundColor Green
    }
}
catch {
    Write-Host "`nERROR: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 1
}
finally {
    if ($null -eq $prevItUrl) { Remove-Item Env:\IAMS_IT_DB_URL -ErrorAction SilentlyContinue } else { $env:IAMS_IT_DB_URL = $prevItUrl }
    if ($null -eq $prevItMigUser) { Remove-Item Env:\IAMS_IT_MIGRATION_USER -ErrorAction SilentlyContinue } else { $env:IAMS_IT_MIGRATION_USER = $prevItMigUser }
    if ($null -eq $prevItMigPass) { Remove-Item Env:\IAMS_IT_MIGRATION_PASSWORD -ErrorAction SilentlyContinue } else { $env:IAMS_IT_MIGRATION_PASSWORD = $prevItMigPass }
    if ($null -eq $prevItRtUser) { Remove-Item Env:\IAMS_IT_RUNTIME_USER -ErrorAction SilentlyContinue } else { $env:IAMS_IT_RUNTIME_USER = $prevItRtUser }
    if ($null -eq $prevItRtPass) { Remove-Item Env:\IAMS_IT_RUNTIME_PASSWORD -ErrorAction SilentlyContinue } else { $env:IAMS_IT_RUNTIME_PASSWORD = $prevItRtPass }
    Pop-Location
    if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
    if ($exitCode -ne 0) { exit $exitCode }
}
