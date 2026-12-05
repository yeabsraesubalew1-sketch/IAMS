-- Step 1 (Pre-Migration): Create databases, privileged migration user, and runtime user shell.
-- Replace CHANGE_ME_* passwords before executing in any environment.
-- After running Flyway migrations via MigrationRunner, execute 02-grant-runtime-privileges.sql.

CREATE DATABASE IF NOT EXISTS iams
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

CREATE DATABASE IF NOT EXISTS iams_test
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

CREATE USER IF NOT EXISTS 'iams_migrator'@'localhost' IDENTIFIED BY 'CHANGE_ME_MIGRATION_PASSWORD';
CREATE USER IF NOT EXISTS 'iams_migrator'@'127.0.0.1' IDENTIFIED BY 'CHANGE_ME_MIGRATION_PASSWORD';
CREATE USER IF NOT EXISTS 'iams_migrator'@'%' IDENTIFIED BY 'CHANGE_ME_MIGRATION_PASSWORD';

GRANT CREATE, ALTER, DROP, INDEX, REFERENCES, TRIGGER, SELECT, INSERT, UPDATE, DELETE
    ON iams.* TO 'iams_migrator'@'localhost';
GRANT CREATE, ALTER, DROP, INDEX, REFERENCES, TRIGGER, SELECT, INSERT, UPDATE, DELETE
    ON iams.* TO 'iams_migrator'@'127.0.0.1';
GRANT CREATE, ALTER, DROP, INDEX, REFERENCES, TRIGGER, SELECT, INSERT, UPDATE, DELETE
    ON iams.* TO 'iams_migrator'@'%';

GRANT CREATE, ALTER, DROP, INDEX, REFERENCES, TRIGGER, SELECT, INSERT, UPDATE, DELETE
    ON iams_test.* TO 'iams_migrator'@'localhost';
GRANT CREATE, ALTER, DROP, INDEX, REFERENCES, TRIGGER, SELECT, INSERT, UPDATE, DELETE
    ON iams_test.* TO 'iams_migrator'@'127.0.0.1';
GRANT CREATE, ALTER, DROP, INDEX, REFERENCES, TRIGGER, SELECT, INSERT, UPDATE, DELETE
    ON iams_test.* TO 'iams_migrator'@'%';

CREATE USER IF NOT EXISTS 'iams_runtime'@'localhost' IDENTIFIED BY 'CHANGE_ME_RUNTIME_PASSWORD';
CREATE USER IF NOT EXISTS 'iams_runtime'@'127.0.0.1' IDENTIFIED BY 'CHANGE_ME_RUNTIME_PASSWORD';
CREATE USER IF NOT EXISTS 'iams_runtime'@'%' IDENTIFIED BY 'CHANGE_ME_RUNTIME_PASSWORD';

FLUSH PRIVILEGES;
