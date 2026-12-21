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

$migPass = Resolve-IamsSecretValue `
    -EnvVarName "IAMS_MIGRATION_DB_PASSWORD" `
    -Prompt "Enter MySQL password for '$MigratorUser'" `
    -TomcatHome $TomcatHome

$sql = @"
SET FOREIGN_KEY_CHECKS = 0;

-- Preserve active Institutional Administrator(s) and non-login system scheduler
-- Uses session variables + FIND_IN_SET (no CREATE TEMPORARY TABLES privilege required)
SET SESSION group_concat_max_len = 1000000;
SELECT COALESCE(GROUP_CONCAT(k.user_id SEPARATOR ','), '0') INTO @keep_user_ids
FROM (
    SELECT DISTINCT user_id FROM user_account
    WHERE username_canonical = '__iams_system_scheduler__'
    UNION
    SELECT DISTINCT ura.user_id
    FROM user_role_assignment ura
    JOIN operational_role r ON r.role_id = ura.role_id
    WHERE r.role_code = 'INSTITUTIONAL_ADMINISTRATOR'
      AND ura.revoked_at_utc IS NULL
) AS k;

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
SELECT COALESCE(GROUP_CONCAT(scope_id SEPARATOR ','), '0') INTO @del_scope_ids
FROM asset_manager_scope
WHERE FIND_IN_SET(user_id, @keep_user_ids) = 0;

DELETE FROM asset_manager_scope_category WHERE FIND_IN_SET(scope_id, @del_scope_ids) > 0;
DELETE FROM asset_manager_scope_department WHERE FIND_IN_SET(scope_id, @del_scope_ids) > 0;
DELETE FROM asset_manager_scope WHERE FIND_IN_SET(user_id, @keep_user_ids) = 0;
DELETE FROM user_department_membership;
DELETE FROM auth_session WHERE FIND_IN_SET(user_id, @keep_user_ids) = 0;
DELETE FROM user_role_assignment WHERE FIND_IN_SET(user_id, @keep_user_ids) = 0;
DELETE FROM user_affiliation WHERE FIND_IN_SET(user_id, @keep_user_ids) = 0;
DELETE FROM user_credential WHERE FIND_IN_SET(user_id, @keep_user_ids) = 0;
DELETE FROM user_account WHERE FIND_IN_SET(user_id, @keep_user_ids) = 0;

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
