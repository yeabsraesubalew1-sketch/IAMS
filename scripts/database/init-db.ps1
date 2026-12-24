param(
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbName = "iams",
    [string]$TestDbName = "iams_test",
    [string]$MigratorUser = "iams_migrator",
    [string]$RuntimeUser = "iams_runtime",
    [string]$RootUser = "root",
    [string]$EnvFile = "",
    [string]$TomcatHome = "",
    [switch]$SkipTestDb,
    [switch]$SkipGrants,
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
. (Join-Path $PSScriptRoot "..\_load-setenv.ps1")
Push-Location $RepoRoot

$prevMigPass = $env:IAMS_MIGRATION_DB_PASSWORD
$prevMigUrl = $env:IAMS_MIGRATION_DB_URL
$prevMigUser = $env:IAMS_MIGRATION_DB_USER
$prevMysqlPwd = $env:MYSQL_PWD
$tmpSql = $null

function ConvertTo-MySqlStringLiteral {
    param([Parameter(Mandatory = $true)][string]$Value)
    return ($Value -replace '\\', '\\\\' -replace "'", "''")
}

function Read-ConfirmedSecret {
    param(
        [Parameter(Mandatory = $true)][string]$EnvVarName,
        [Parameter(Mandatory = $true)][string]$Prompt,
        [string]$EnvFile = "",
        [string]$TomcatHome = ""
    )

    $fromConfig = Resolve-IamsConfigValue -EnvVarName $EnvVarName -EnvFile $EnvFile -TomcatHome $TomcatHome
    if (-not [string]::IsNullOrEmpty($fromConfig)) {
        return $fromConfig
    }

    while ($true) {
        $sec1 = Read-Host $Prompt -AsSecureString
        $sec2 = Read-Host "Confirm $Prompt" -AsSecureString
        $b1 = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec1)
        $b2 = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec2)
        try {
            $p1 = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($b1)
            $p2 = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($b2)
        }
        finally {
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($b1)
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($b2)
        }
        if ([string]::IsNullOrEmpty($p1)) {
            Write-Host "Password cannot be empty. Please try again." -ForegroundColor Yellow
            continue
        }
        if ($p1 -cne $p2) {
            Write-Host "Passwords did not match. Please try again." -ForegroundColor Yellow
            continue
        }
        return $p1
    }
}

function Invoke-MySqlFile {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [Parameter(Mandatory = $true)][string]$User
    )
    cmd /c "mysql --host=$DbHost --port=$DbPort --user=$User < `"$FilePath`""
    if ($LASTEXITCODE -ne 0) {
        throw "mysql execution failed (exit code $LASTEXITCODE) for '$FilePath'."
    }
}

try {
    Write-Host "=== IAMS Initial Database Setup ===" -ForegroundColor Cyan
    Write-Host "Target MySQL: ${DbHost}:${DbPort} | Primary DB: $DbName | Test DB: $(if ($SkipTestDb) { 'skipped' } else { $TestDbName })" -ForegroundColor DarkGray

    if (-not (Get-Command mysql -ErrorAction SilentlyContinue)) {
        throw "MySQL CLI ('mysql') was not found on PATH. Install MySQL 8.0+ client tools or add MySQL's bin directory to PATH."
    }
    if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
        throw "Java ('java') was not found on PATH. Install JDK 21 and ensure JAVA_HOME/bin is on PATH."
    }

    if ($SkipTestDb -and -not $SkipGrants -and $DbName -eq "iams" -and $TestDbName -eq "iams_test") {
        throw "Cannot combine -SkipTestDb with runtime grants because '02-grant-runtime-privileges.sql' grants on both 'iams' and 'iams_test'. Remove -SkipTestDb or pass -SkipGrants."
    }

    if ($DbName -notmatch '^[A-Za-z0-9_]+$' -or $TestDbName -notmatch '^[A-Za-z0-9_]+$' -or
        $MigratorUser -notmatch '^[A-Za-z0-9_]+$' -or $RuntimeUser -notmatch '^[A-Za-z0-9_]+$') {
        throw "Database and user names may contain only letters, digits, and underscores."
    }

    # Resolve credentials (env / .env / setenv.bat / interactive prompt)
    $rootPass = Resolve-IamsSecretValue `
        -EnvVarName "IAMS_MYSQL_ROOT_PASSWORD" `
        -Prompt "Enter MySQL password for '$RootUser'" `
        -EnvFile $EnvFile `
        -TomcatHome $TomcatHome
    $migPass = Read-ConfirmedSecret `
        -EnvVarName "IAMS_MIGRATION_DB_PASSWORD" `
        -Prompt "Password to set for '$MigratorUser'" `
        -EnvFile $EnvFile `
        -TomcatHome $TomcatHome
    $rtPass = Read-ConfirmedSecret `
        -EnvVarName "IAMS_DB_PASSWORD" `
        -Prompt "Password to set for '$RuntimeUser'" `
        -EnvFile $EnvFile `
        -TomcatHome $TomcatHome

    $migPassSql = ConvertTo-MySqlStringLiteral $migPass
    $rtPassSql = ConvertTo-MySqlStringLiteral $rtPass

    # [1/4] Create schemas, accounts, and migrator grants (idempotent)
    Write-Host "`n[1/4] Creating schemas, accounts, and migrator grants as '$RootUser'..." -ForegroundColor Cyan
    $sqlLines = @(
        "CREATE DATABASE IF NOT EXISTS ``$DbName`` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
    )
    if (-not $SkipTestDb) {
        $sqlLines += "CREATE DATABASE IF NOT EXISTS ``$TestDbName`` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
    }
    foreach ($hostSpec in @("localhost", "127.0.0.1", "%")) {
        $sqlLines += "CREATE USER IF NOT EXISTS '$MigratorUser'@'$hostSpec' IDENTIFIED BY '$migPassSql';"
        $sqlLines += "ALTER USER '$MigratorUser'@'$hostSpec' IDENTIFIED BY '$migPassSql';"
        $sqlLines += "GRANT CREATE, ALTER, DROP, INDEX, REFERENCES, TRIGGER, SELECT, INSERT, UPDATE, DELETE ON ``$DbName``.* TO '$MigratorUser'@'$hostSpec';"
        if (-not $SkipTestDb) {
            $sqlLines += "GRANT CREATE, ALTER, DROP, INDEX, REFERENCES, TRIGGER, SELECT, INSERT, UPDATE, DELETE ON ``$TestDbName``.* TO '$MigratorUser'@'$hostSpec';"
        }
        $sqlLines += "CREATE USER IF NOT EXISTS '$RuntimeUser'@'$hostSpec' IDENTIFIED BY '$rtPassSql';"
        $sqlLines += "ALTER USER '$RuntimeUser'@'$hostSpec' IDENTIFIED BY '$rtPassSql';"
    }
    $sqlLines += "FLUSH PRIVILEGES;"

    $tmpSql = [System.IO.Path]::GetTempFileName()
    [System.IO.File]::WriteAllText($tmpSql, ($sqlLines -join "`n") + "`n", [System.Text.UTF8Encoding]::new($false))

    $env:MYSQL_PWD = $rootPass
    Invoke-MySqlFile -FilePath $tmpSql -User $RootUser

    # Check log_bin_trust_function_creators (needed when binary logging is ON so migrator can create audit triggers)
    $binLogOut = (cmd /c "mysql --host=$DbHost --port=$DbPort --user=$RootUser -N -B -e `"SELECT @@log_bin, @@log_bin_trust_function_creators;`" 2>nul") -join ""
    if ($LASTEXITCODE -eq 0 -and $binLogOut.Trim() -match '^1\s+0$') {
        Write-Host "Binary logging is ON with log_bin_trust_function_creators=0; enabling it for trigger creation..." -ForegroundColor Yellow
        cmd /c "mysql --host=$DbHost --port=$DbPort --user=$RootUser -e `"SET GLOBAL log_bin_trust_function_creators = 1;`""
        if ($LASTEXITCODE -ne 0) {
            Write-Host "WARNING: Could not set log_bin_trust_function_creators=1. If Flyway fails on trigger creation (ERROR 1419), enable it in my.ini/my.cnf or as MySQL admin." -ForegroundColor Yellow
        }
    }

    Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $tmpSql -Force -ErrorAction SilentlyContinue
    $tmpSql = $null

    # [2/4] Build project if packaged classes/libs are not present yet
    $warClasses = Join-Path $RepoRoot "iams-server\target\iams-server\WEB-INF\classes"
    $warLib = Join-Path $RepoRoot "iams-server\target\iams-server\WEB-INF\lib\*"
    if (-not (Test-Path $warClasses)) {
        Write-Host "`n[2/4] Building IAMS project to prepare MigrationRunner..." -ForegroundColor Cyan
        & ".\mvnw.cmd" package -DskipTests "-Djavafx.cachedir=target/openjfx-cache"
        if ($LASTEXITCODE -ne 0) { throw "Maven build failed." }
    }
    else {
        Write-Host "`n[2/4] Existing build artifacts found (skipping Maven build)." -ForegroundColor DarkGray
    }

    # [3/4] Run Flyway migrations on primary DB (and test DB unless skipped)
    $env:IAMS_MIGRATION_DB_USER = $MigratorUser
    $env:IAMS_MIGRATION_DB_PASSWORD = $migPass

    $targets = @($DbName)
    if (-not $SkipTestDb) { $targets += $TestDbName }

    Write-Host "`n[3/4] Running Flyway migrations on: $($targets -join ', ')..." -ForegroundColor Cyan
    foreach ($schema in $targets) {
        Write-Host "  -> Migrating '$schema'..." -ForegroundColor Cyan
        $env:IAMS_MIGRATION_DB_URL = "jdbc:mysql://${DbHost}:${DbPort}/${schema}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
        & java -cp "$warClasses;$warLib" et.edu.dbu.iams.server.db.MigrationRunner migrate
        if ($LASTEXITCODE -ne 0) { throw "Flyway migration failed on '$schema'." }
    }

    # [4/4] Apply least-privilege runtime grants
    if (-not $SkipGrants) {
        if ($DbName -ne "iams" -or $TestDbName -ne "iams_test") {
            Write-Host "`n[4/4] Skipping '02-grant-runtime-privileges.sql' because custom database names ('$DbName', '$TestDbName') were specified." -ForegroundColor Yellow
            Write-Host "      Adapt and run 'infrastructure\mysql\02-grant-runtime-privileges.sql' manually for those schemas." -ForegroundColor Yellow
        }
        else {
            $grantFile = Join-Path $RepoRoot "infrastructure\mysql\02-grant-runtime-privileges.sql"
            Write-Host "`n[4/4] Applying least-privilege runtime grants as '$RootUser'..." -ForegroundColor Cyan
            $env:MYSQL_PWD = $rootPass
            Invoke-MySqlFile -FilePath $grantFile -User $RootUser
            Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
        }
    }
    else {
        Write-Host "`n[4/4] Runtime grants skipped (-SkipGrants)." -ForegroundColor DarkGray
    }

    Write-Host "`n=== Initial database setup complete! ===" -ForegroundColor Green
    Write-Host "Databases ready: $($targets -join ', ')"
    Write-Host "Accounts ready:  $MigratorUser (migrations), $RuntimeUser (app runtime)"
    Write-Host "`nNext steps:" -ForegroundColor Cyan
    Write-Host "  1. Copy '.env.example' to '.env' (if not already done) and set:"
    Write-Host "       IAMS_DB_URL=jdbc:mysql://${DbHost}:${DbPort}/${DbName}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
    Write-Host "       IAMS_DB_USER=$RuntimeUser"
    Write-Host "       IAMS_DB_PASSWORD=<the runtime password you set>"
    Write-Host "  2. Start backend:   .\scripts\run\start-server.ps1"
    Write-Host "  3. First-time only: .\scripts\bootstrap\issue-challenge.ps1  then  .\scripts\bootstrap\create-admin.ps1"
    Write-Host "  4. Start desktop:   .\scripts\run\start-desktop.ps1"
    Write-Host "  5. (Optional demo): .\scripts\database\seed-demo-data.ps1"
}
catch {
    Write-Host "`nERROR: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 1
}
finally {
    if ($tmpSql -and (Test-Path -LiteralPath $tmpSql)) {
        Remove-Item -LiteralPath $tmpSql -Force -ErrorAction SilentlyContinue
    }
    if ($null -eq $prevMysqlPwd) { Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue }
    else { $env:MYSQL_PWD = $prevMysqlPwd }
    if ($null -eq $prevMigPass) { Remove-Item Env:\IAMS_MIGRATION_DB_PASSWORD -ErrorAction SilentlyContinue }
    else { $env:IAMS_MIGRATION_DB_PASSWORD = $prevMigPass }
    if ($null -eq $prevMigUrl) { Remove-Item Env:\IAMS_MIGRATION_DB_URL -ErrorAction SilentlyContinue }
    else { $env:IAMS_MIGRATION_DB_URL = $prevMigUrl }
    if ($null -eq $prevMigUser) { Remove-Item Env:\IAMS_MIGRATION_DB_USER -ErrorAction SilentlyContinue }
    else { $env:IAMS_MIGRATION_DB_USER = $prevMigUser }
    Pop-Location
    if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
    if ($exitCode -ne 0) { exit $exitCode }
}
