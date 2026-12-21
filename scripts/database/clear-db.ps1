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
    Write-Host "WARNING: This clears ALL data in '$DbName' EXCEPT:" -ForegroundColor Yellow
    Write-Host "  - Institutional Administrator account(s), credentials, roles & sessions" -ForegroundColor DarkGray
    Write-Host "  - System scheduler row, Flyway history, operational_role, system_policy, locks & bootstrap_state" -ForegroundColor DarkGray
    $confirm = Read-Host "Type YES to clear '$DbName'"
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

-- Preserve active Institutional Administrator(s) and non-login system scheduler
DROP TEMPORARY TABLE IF EXISTS tmp_keep_users;
CREATE TEMPORARY TABLE tmp_keep_users (user_id BIGINT PRIMARY KEY);
INSERT INTO tmp_keep_users (user_id)
SELECT DISTINCT user_id FROM user_account
WHERE username_canonical = '__iams_system_scheduler__'
UNION
SELECT DISTINCT ura.user_id
FROM user_role_assignment ura
JOIN operational_role r ON r.role_id = ura.role_id
WHERE r.role_code = 'INSTITUTIONAL_ADMINISTRATOR'
  AND ura.revoked_at_utc IS NULL;

-- Clear operations, notifications, provisioning, movement, inventory, acquisition, catalogue & org tables
TRUNCATE TABLE disposal_record;
TRUNCATE TABLE maintenance_task;
TRUNCATE TABLE incident_report;
TRUNCATE TABLE m09_code_sequence;

TRUNCATE TABLE notification;

TRUNCATE TABLE provision_fulfillment;
TRUNCATE TABLE provision_reservation_extension;
TRUNCATE TABLE provision_reservation_item;
TRUNCATE TABLE provision_reservation;
TRUNCATE TABLE provision_approval_history;
TRUNCATE TABLE provision_request_line;
TRUNCATE TABLE provision_request;
TRUNCATE TABLE provision_policy_override;
TRUNCATE TABLE m06_code_sequence;

TRUNCATE TABLE movement_and_custody_history;
TRUNCATE TABLE asset_transfer_approval;
TRUNCATE TABLE asset_transfer;
TRUNCATE TABLE bulk_allocation_batch_item;
TRUNCATE TABLE bulk_allocation_batch;
TRUNCATE TABLE m05_code_sequence;

TRUNCATE TABLE quantity_stock_ledger;
TRUNCATE TABLE quantity_stock_bucket;
TRUNCATE TABLE individual_asset;

TRUNCATE TABLE acquisition_correction_note;
TRUNCATE TABLE acquisition_delivery;
TRUNCATE TABLE acquisition_line;
TRUNCATE TABLE acquisition;
TRUNCATE TABLE acquisition_code_sequence;
TRUNCATE TABLE asset_type;
TRUNCATE TABLE asset_category;

TRUNCATE TABLE location;
TRUNCATE TABLE department;

-- TRUNCATE clears append-only audit_log while keeping immutable UPDATE/DELETE triggers intact
TRUNCATE TABLE audit_log;

-- Remove non-admin users & their dependent records
DELETE FROM asset_manager_scope_category;
DELETE FROM asset_manager_scope_department;
DELETE FROM asset_manager_scope WHERE user_id NOT IN (SELECT user_id FROM tmp_keep_users);
DELETE FROM user_department_membership;
DELETE FROM auth_session WHERE user_id NOT IN (SELECT user_id FROM tmp_keep_users);
DELETE FROM user_role_assignment WHERE user_id NOT IN (SELECT user_id FROM tmp_keep_users);
DELETE FROM user_affiliation WHERE user_id NOT IN (SELECT user_id FROM tmp_keep_users);
DELETE FROM user_credential WHERE user_id NOT IN (SELECT user_id FROM tmp_keep_users);
DELETE FROM user_account WHERE user_id NOT IN (SELECT user_id FROM tmp_keep_users);

DROP TEMPORARY TABLE IF EXISTS tmp_keep_users;
SET FOREIGN_KEY_CHECKS = 1;

SELECT 'PRESERVED_USERS' AS info, user_id, username, account_status FROM user_account ORDER BY user_id;
"@

Write-Host "Clearing database '$DbName' (preserving Institutional Administrator & system metadata)..." -ForegroundColor Cyan
$env:MYSQL_PWD = $migPass
try {
    $sql | & mysql -h $DbHost -P $DbPort -u $MigratorUser $DbName
    if ($LASTEXITCODE -ne 0) { throw "Failed to clear database." }
}
finally {
    Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
}

Write-Host "Database '$DbName' cleared successfully (admin preserved)." -ForegroundColor Green
}
catch {
    Write-Host "`nERROR: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 1
}
finally {
    if (-not $NoPause) { Read-Host "`nPress Enter to close" | Out-Null }
    if ($exitCode -ne 0) { exit $exitCode }
}
