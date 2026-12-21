param(
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbName = "iams",
    [string]$MigratorUser = "iams_migrator",
    [string]$RootUser = "root",
    [string]$TomcatHome = "",
    [switch]$SkipGrants,
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
. (Join-Path $PSScriptRoot "..\_load-setenv.ps1")
Push-Location $RepoRoot

$prevMigPass = $env:IAMS_MIGRATION_DB_PASSWORD
try {
    $warClasses = Join-Path $RepoRoot "iams-server\target\iams-server\WEB-INF\classes"
    $warLib = Join-Path $RepoRoot "iams-server\target\iams-server\WEB-INF\lib\*"
    if (-not (Test-Path $warClasses)) {
        Write-Host "Building IAMS project first..." -ForegroundColor Cyan
        & ".\mvnw.cmd" test-compile package -DskipTests "-Djavafx.cachedir=target/openjfx-cache"
        if ($LASTEXITCODE -ne 0) { throw "Maven build failed." }
    }

    $env:IAMS_MIGRATION_DB_PASSWORD = Resolve-IamsSecretValue `
        -EnvVarName "IAMS_MIGRATION_DB_PASSWORD" `
        -Prompt "Enter MySQL password for '$MigratorUser'" `
        -TomcatHome $TomcatHome
    $env:IAMS_MIGRATION_DB_URL = "jdbc:mysql://${DbHost}:${DbPort}/${DbName}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
    $env:IAMS_MIGRATION_DB_USER = $MigratorUser

    Write-Host "[1/2] Running Flyway migrations (V1 -> V11) on '$DbName'..." -ForegroundColor Cyan
    & java -cp "$warClasses;$warLib" et.edu.dbu.iams.server.db.MigrationRunner migrate
    if ($LASTEXITCODE -ne 0) { throw "Flyway migration failed." }

    if (-not $SkipGrants) {
        $grantFile = Join-Path $RepoRoot "infrastructure\mysql\02-grant-runtime-privileges.sql"
        Write-Host "[2/2] Applying least-privilege runtime grants as MySQL '$RootUser'..." -ForegroundColor Cyan
        $env:MYSQL_PWD = Resolve-IamsSecretValue `
            -EnvVarName "IAMS_MYSQL_ROOT_PASSWORD" `
            -Prompt "Enter MySQL password for '$RootUser'" `
            -TomcatHome $TomcatHome
        try {
            cmd /c "mysql -h $DbHost -P $DbPort -u $RootUser < `"$grantFile`""
            if ($LASTEXITCODE -ne 0) { throw "Applying runtime grants failed. Re-run with MySQL admin credentials." }
        }
        finally {
            Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
        }
    }

    Write-Host "`nDatabase setup complete for '$DbName'!" -ForegroundColor Green
}
catch {
    Write-Host "`nERROR: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 1
}
finally {
    if ($null -eq $prevMigPass) { Remove-Item Env:\IAMS_MIGRATION_DB_PASSWORD -ErrorAction SilentlyContinue }
    else { $env:IAMS_MIGRATION_DB_PASSWORD = $prevMigPass }
    Pop-Location
    if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
    if ($exitCode -ne 0) { exit $exitCode }
}
