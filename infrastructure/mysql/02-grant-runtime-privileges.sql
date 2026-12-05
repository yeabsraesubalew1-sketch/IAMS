-- Step 2 (Post-Migration): Grant least-privilege runtime permissions after Flyway has created tables.
-- Runtime account receives INSERT+SELECT (NO UPDATE, NO DELETE, NO DDL) on audit_log.

GRANT SELECT ON iams.flyway_schema_history TO 'iams_runtime'@'localhost';
GRANT SELECT ON iams.flyway_schema_history TO 'iams_runtime'@'127.0.0.1';
GRANT SELECT ON iams.flyway_schema_history TO 'iams_runtime'@'%';

GRANT SELECT, INSERT ON iams.audit_log TO 'iams_runtime'@'localhost';
GRANT SELECT, INSERT ON iams.audit_log TO 'iams_runtime'@'127.0.0.1';
GRANT SELECT, INSERT ON iams.audit_log TO 'iams_runtime'@'%';

-- Integration test database grants (iams_test): SELECT + INSERT only (NO UPDATE, NO DELETE, NO DDL)
GRANT SELECT, INSERT ON iams_test.* TO 'iams_runtime'@'localhost';
GRANT SELECT, INSERT ON iams_test.* TO 'iams_runtime'@'127.0.0.1';
GRANT SELECT, INSERT ON iams_test.* TO 'iams_runtime'@'%';

FLUSH PRIVILEGES;
