-- Step 2 (Post-Migration): Grant least-privilege runtime permissions after Flyway has created tables.
-- Runtime account receives INSERT+SELECT ONLY (NO UPDATE, NO DELETE, NO DDL) on audit_log.

-- Production schema (iams)
GRANT SELECT ON iams.flyway_schema_history TO 'iams_runtime'@'localhost';
GRANT SELECT ON iams.flyway_schema_history TO 'iams_runtime'@'127.0.0.1';
GRANT SELECT ON iams.flyway_schema_history TO 'iams_runtime'@'%';

GRANT SELECT, INSERT ON iams.audit_log TO 'iams_runtime'@'localhost';
GRANT SELECT, INSERT ON iams.audit_log TO 'iams_runtime'@'127.0.0.1';
GRANT SELECT, INSERT ON iams.audit_log TO 'iams_runtime'@'%';

GRANT SELECT, INSERT, UPDATE, DELETE ON iams.user_account TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams.user_credential TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams.user_affiliation TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT ON iams.operational_role TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams.user_role_assignment TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams.auth_session TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, UPDATE ON iams.bootstrap_state TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, UPDATE ON iams.governance_lock TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, UPDATE ON iams.system_policy TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams.user_department_membership TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams.asset_manager_scope TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams.asset_manager_scope_department TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
-- M02 organization & physical locations runtime access (no DELETE; archival only)
GRANT SELECT, INSERT, UPDATE ON iams.department TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.location TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, UPDATE ON iams.location_hierarchy_lock TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
-- M03 Asset Catalogue, Acquisitions & V5 category-scope runtime access
GRANT SELECT, INSERT, UPDATE ON iams.asset_category TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.asset_type TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.acquisition_code_sequence TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.acquisition TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.acquisition_line TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams.acquisition_delivery TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.acquisition_correction_note TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, DELETE ON iams.asset_manager_scope_category TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
-- M04 Inventory State & Stock Ledger runtime access (no DELETE on assets/buckets; append-only SELECT, INSERT on ledger)
GRANT SELECT, INSERT, UPDATE ON iams.individual_asset TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.quantity_stock_bucket TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams.quantity_stock_ledger TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
-- M05 Allocations, Transfers & Movements runtime access (zero DELETE; insert-only provenance/approvals/history; whitelisted transition updates on asset_transfer)
GRANT SELECT, INSERT, UPDATE ON iams.m05_code_sequence TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams.bulk_allocation_batch TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams.bulk_allocation_batch_item TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.asset_transfer TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams.asset_transfer_approval TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams.movement_and_custody_history TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
-- M06 Resource Provisioning & Fulfillment runtime access (zero DELETE; append-only history/extensions/fulfillments)
GRANT SELECT, INSERT, UPDATE ON iams.m06_code_sequence TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.provision_policy_override TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.provision_request TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.provision_request_line TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams.provision_approval_history TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.provision_reservation TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.provision_reservation_item TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams.provision_reservation_extension TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams.provision_fulfillment TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
-- M07 Centralized Notifications runtime access (zero DELETE)
GRANT SELECT, INSERT, UPDATE ON iams.notification TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
-- M09 Incidents, Maintenance & M10 Controlled Disposal runtime access (zero DELETE)
GRANT SELECT, INSERT, UPDATE ON iams.m09_code_sequence TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.incident_report TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.maintenance_task TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams.disposal_record TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
-- V12 Auto-generated asset tag sequence counter (zero DELETE)
GRANT SELECT, INSERT, UPDATE ON iams.asset_tag_sequence TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';

-- Integration test schema (iams_test): audit_log remains strictly SELECT + INSERT (no UPDATE, DELETE, or DDL).
-- Idempotently revoke any legacy M00 schema-wide grants (e.g., SELECT, INSERT ON iams_test.*) or stray iams.* grants
-- so table-level INSERT/UPDATE/DELETE restrictions hold on both clean and upgraded databases.
SET @iams_revoke_sql = (
    SELECT IF(COUNT(*) > 0, 'REVOKE ALL PRIVILEGES ON iams.* FROM ''iams_runtime''@''localhost''', 'DO 1')
    FROM information_schema.SCHEMA_PRIVILEGES
    WHERE TABLE_SCHEMA = 'iams' AND GRANTEE = '''iams_runtime''@''localhost'''
);
PREPARE iams_stmt FROM @iams_revoke_sql; EXECUTE iams_stmt; DEALLOCATE PREPARE iams_stmt;

SET @iams_revoke_sql = (
    SELECT IF(COUNT(*) > 0, 'REVOKE ALL PRIVILEGES ON iams.* FROM ''iams_runtime''@''127.0.0.1''', 'DO 1')
    FROM information_schema.SCHEMA_PRIVILEGES
    WHERE TABLE_SCHEMA = 'iams' AND GRANTEE = '''iams_runtime''@''127.0.0.1'''
);
PREPARE iams_stmt FROM @iams_revoke_sql; EXECUTE iams_stmt; DEALLOCATE PREPARE iams_stmt;

SET @iams_revoke_sql = (
    SELECT IF(COUNT(*) > 0, 'REVOKE ALL PRIVILEGES ON iams.* FROM ''iams_runtime''@''%''', 'DO 1')
    FROM information_schema.SCHEMA_PRIVILEGES
    WHERE TABLE_SCHEMA = 'iams' AND GRANTEE = '''iams_runtime''@''%'''
);
PREPARE iams_stmt FROM @iams_revoke_sql; EXECUTE iams_stmt; DEALLOCATE PREPARE iams_stmt;

SET @iams_revoke_sql = (
    SELECT IF(COUNT(*) > 0, 'REVOKE ALL PRIVILEGES ON iams_test.* FROM ''iams_runtime''@''localhost''', 'DO 1')
    FROM information_schema.SCHEMA_PRIVILEGES
    WHERE TABLE_SCHEMA = 'iams_test' AND GRANTEE = '''iams_runtime''@''localhost'''
);
PREPARE iams_stmt FROM @iams_revoke_sql; EXECUTE iams_stmt; DEALLOCATE PREPARE iams_stmt;

SET @iams_revoke_sql = (
    SELECT IF(COUNT(*) > 0, 'REVOKE ALL PRIVILEGES ON iams_test.* FROM ''iams_runtime''@''127.0.0.1''', 'DO 1')
    FROM information_schema.SCHEMA_PRIVILEGES
    WHERE TABLE_SCHEMA = 'iams_test' AND GRANTEE = '''iams_runtime''@''127.0.0.1'''
);
PREPARE iams_stmt FROM @iams_revoke_sql; EXECUTE iams_stmt; DEALLOCATE PREPARE iams_stmt;

SET @iams_revoke_sql = (
    SELECT IF(COUNT(*) > 0, 'REVOKE ALL PRIVILEGES ON iams_test.* FROM ''iams_runtime''@''%''', 'DO 1')
    FROM information_schema.SCHEMA_PRIVILEGES
    WHERE TABLE_SCHEMA = 'iams_test' AND GRANTEE = '''iams_runtime''@''%'''
);
PREPARE iams_stmt FROM @iams_revoke_sql; EXECUTE iams_stmt; DEALLOCATE PREPARE iams_stmt;

GRANT SELECT ON iams_test.flyway_schema_history TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams_test.audit_log TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.department TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.location TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, UPDATE ON iams_test.location_hierarchy_lock TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT ON iams_test.operational_role TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams_test.user_account TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams_test.user_credential TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams_test.user_affiliation TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams_test.user_role_assignment TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams_test.auth_session TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, UPDATE ON iams_test.bootstrap_state TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, UPDATE ON iams_test.governance_lock TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, UPDATE ON iams_test.system_policy TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams_test.user_department_membership TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams_test.asset_manager_scope TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON iams_test.asset_manager_scope_department TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.asset_category TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.asset_type TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.acquisition_code_sequence TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.acquisition TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.acquisition_line TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams_test.acquisition_delivery TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.acquisition_correction_note TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, DELETE ON iams_test.asset_manager_scope_category TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.individual_asset TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.quantity_stock_bucket TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams_test.quantity_stock_ledger TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.m05_code_sequence TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams_test.bulk_allocation_batch TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams_test.bulk_allocation_batch_item TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.asset_transfer TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams_test.asset_transfer_approval TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams_test.movement_and_custody_history TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.m06_code_sequence TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.provision_policy_override TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.provision_request TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.provision_request_line TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams_test.provision_approval_history TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.provision_reservation TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.provision_reservation_item TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams_test.provision_reservation_extension TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT ON iams_test.provision_fulfillment TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.notification TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.m09_code_sequence TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.incident_report TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.maintenance_task TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.disposal_record TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';
GRANT SELECT, INSERT, UPDATE ON iams_test.asset_tag_sequence TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';

-- M00 MySqlFoundationIT temporary transaction probe table (iams_test only; least-privilege SELECT, INSERT)
CREATE TABLE IF NOT EXISTS iams_test.it_tx_probe (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    marker VARCHAR(100) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
GRANT SELECT, INSERT ON iams_test.it_tx_probe TO 'iams_runtime'@'localhost', 'iams_runtime'@'127.0.0.1', 'iams_runtime'@'%';

FLUSH PRIVILEGES;
