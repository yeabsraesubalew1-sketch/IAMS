param(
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
. (Join-Path $PSScriptRoot "..\_load-setenv.ps1")

if (-not $Force) {
    Write-Host "WARNING: This removes Institutional Administrator account(s) from '$DbName' and re-enables one-time bootstrap." -ForegroundColor Yellow
    Write-Host "Note: Any existing business records created by the admin remain in place; run scripts\database\clear-db.ps1 first if you want a clean reset." -ForegroundColor DarkGray
    $confirm = Read-Host "Type YES to continue"
    if ($confirm -ne "YES") {
        Write-Host "Cancelled." -ForegroundColor Cyan
        if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
        exit 0
    }
}

try {

$migPass = Resolve-IamsSecretValue `
    -EnvVarName "IAMS_MIGRATION_DB_PASSWORD" `
    -Prompt "Enter MySQL password for '$MigratorUser'" `
    -TomcatHome $TomcatHome

$sql = @"
SET FOREIGN_KEY_CHECKS = 0;

-- Uses session variables + FIND_IN_SET (no CREATE TEMPORARY TABLES privilege required)
SET SESSION group_concat_max_len = 1000000;
SELECT COALESCE(GROUP_CONCAT(k.user_id SEPARATOR ','), '0') INTO @admin_user_ids
FROM (
    SELECT DISTINCT ura.user_id
    FROM user_role_assignment ura
    JOIN operational_role r ON r.role_id = ura.role_id
    WHERE r.role_code = 'INSTITUTIONAL_ADMINISTRATOR'
      AND ura.user_id IN (
          SELECT user_id FROM user_account WHERE username_canonical <> '__iams_system_scheduler__'
      )
) AS k;

SELECT COALESCE(GROUP_CONCAT(scope_id SEPARATOR ','), '0') INTO @admin_scope_ids
FROM asset_manager_scope
WHERE FIND_IN_SET(user_id, @admin_user_ids) > 0;

UPDATE system_policy SET updated_by_user_id = NULL WHERE FIND_IN_SET(updated_by_user_id, @admin_user_ids) > 0;
DELETE FROM auth_session WHERE FIND_IN_SET(user_id, @admin_user_ids) > 0;
DELETE FROM asset_manager_scope_category WHERE FIND_IN_SET(scope_id, @admin_scope_ids) > 0;
DELETE FROM asset_manager_scope_department WHERE FIND_IN_SET(scope_id, @admin_scope_ids) > 0;
DELETE FROM asset_manager_scope WHERE FIND_IN_SET(user_id, @admin_user_ids) > 0;
DELETE FROM user_department_membership WHERE FIND_IN_SET(user_id, @admin_user_ids) > 0;
DELETE FROM user_role_assignment WHERE FIND_IN_SET(user_id, @admin_user_ids) > 0;
DELETE FROM user_affiliation WHERE FIND_IN_SET(user_id, @admin_user_ids) > 0;
DELETE FROM user_credential WHERE FIND_IN_SET(user_id, @admin_user_ids) > 0;
DELETE FROM user_account WHERE FIND_IN_SET(user_id, @admin_user_ids) > 0;

UPDATE bootstrap_state
SET state = 'AVAILABLE',
    challenge_hash = NULL,
    challenge_expires_at_utc = NULL,
    completed_at_utc = NULL
WHERE singleton_id = 1;

SET FOREIGN_KEY_CHECKS = 1;

SELECT singleton_id, state FROM bootstrap_state;
"@

Write-Host "Removing Institutional Administrator account(s) and re-enabling bootstrap on '$DbName'..." -ForegroundColor Cyan
$env:MYSQL_PWD = $migPass
try {
    $sql | & mysql -h $DbHost -P $DbPort -u $MigratorUser $DbName
    if ($LASTEXITCODE -ne 0) { throw "Failed to remove admin account(s)." }
}
finally {
    Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
}

Write-Host "Done! Bootstrap is now AVAILABLE again. Run .\scripts\bootstrap\create-admin.ps1 or .\scripts\bootstrap\issue-challenge.ps1." -ForegroundColor Green
}
catch {
    Write-Host "`nERROR: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 1
}
finally {
    if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
    if ($exitCode -ne 0) { exit $exitCode }
}
