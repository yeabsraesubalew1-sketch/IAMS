param(
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbName = "iams",
    [string]$MigratorUser = "iams_migrator",
    [switch]$Force,
    [switch]$NoPause
)

$ErrorActionPreference = "Stop"
$exitCode = 0

function ConvertFrom-SecurePlain([Security.SecureString]$sec) {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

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

$migPass = $env:IAMS_MIGRATION_DB_PASSWORD
if (-not $migPass) {
    $sec = Read-Host "Enter MySQL password for '$MigratorUser'" -AsSecureString
    $migPass = ConvertFrom-SecurePlain $sec
}

$sql = @"
SET FOREIGN_KEY_CHECKS = 0;

DROP TEMPORARY TABLE IF EXISTS tmp_admin_ids;
CREATE TEMPORARY TABLE tmp_admin_ids (user_id BIGINT PRIMARY KEY);
INSERT INTO tmp_admin_ids (user_id)
SELECT DISTINCT ura.user_id
FROM user_role_assignment ura
JOIN operational_role r ON r.role_id = ura.role_id
WHERE r.role_code = 'INSTITUTIONAL_ADMINISTRATOR'
  AND ura.user_id IN (
      SELECT user_id FROM user_account WHERE username_canonical <> '__iams_system_scheduler__'
  );

UPDATE system_policy SET updated_by_user_id = NULL WHERE updated_by_user_id IN (SELECT user_id FROM tmp_admin_ids);
DELETE FROM auth_session WHERE user_id IN (SELECT user_id FROM tmp_admin_ids);
DELETE FROM asset_manager_scope_category WHERE scope_id IN (SELECT scope_id FROM asset_manager_scope WHERE user_id IN (SELECT user_id FROM tmp_admin_ids));
DELETE FROM asset_manager_scope_department WHERE scope_id IN (SELECT scope_id FROM asset_manager_scope WHERE user_id IN (SELECT user_id FROM tmp_admin_ids));
DELETE FROM asset_manager_scope WHERE user_id IN (SELECT user_id FROM tmp_admin_ids);
DELETE FROM user_department_membership WHERE user_id IN (SELECT user_id FROM tmp_admin_ids);
DELETE FROM user_role_assignment WHERE user_id IN (SELECT user_id FROM tmp_admin_ids);
DELETE FROM user_affiliation WHERE user_id IN (SELECT user_id FROM tmp_admin_ids);
DELETE FROM user_credential WHERE user_id IN (SELECT user_id FROM tmp_admin_ids);
DELETE FROM user_account WHERE user_id IN (SELECT user_id FROM tmp_admin_ids);

UPDATE bootstrap_state
SET state = 'AVAILABLE',
    challenge_hash = NULL,
    challenge_expires_at_utc = NULL,
    completed_at_utc = NULL
WHERE singleton_id = 1;

DROP TEMPORARY TABLE IF EXISTS tmp_admin_ids;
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
