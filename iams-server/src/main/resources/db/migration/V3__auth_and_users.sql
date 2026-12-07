-- M01 Authentication, Users, Roles, Sessions, Department Memberships, and Inventory Scope
-- Prerequisite: V1 (M00 audit_log) and V2 (M02 canonical department table) must be applied.

CREATE TABLE IF NOT EXISTS user_account (
    user_id                           BIGINT       NOT NULL AUTO_INCREMENT,
    institutional_person_id           VARCHAR(64)  NOT NULL,
    institutional_person_id_canonical VARCHAR(64)  NOT NULL,
    username                          VARCHAR(64)  NOT NULL,
    username_canonical                VARCHAR(64)  NOT NULL,
    email                             VARCHAR(255) NOT NULL,
    email_canonical                   VARCHAR(255) NOT NULL,
    display_name                      VARCHAR(150) NOT NULL,
    account_status                    VARCHAR(16)  NOT NULL,
    auth_version                      BIGINT       NOT NULL DEFAULT 1,
    created_at_utc                    DATETIME(6)  NOT NULL,
    updated_at_utc                    DATETIME(6)  NOT NULL,
    PRIMARY KEY (user_id),
    UNIQUE KEY uk_user_account_person_id_canonical (institutional_person_id_canonical),
    UNIQUE KEY uk_user_account_username_canonical (username_canonical),
    UNIQUE KEY uk_user_account_email_canonical (email_canonical),
    INDEX idx_user_account_status (account_status),
    CONSTRAINT chk_user_account_status CHECK (account_status IN ('ACTIVE', 'DEACTIVATED')),
    CONSTRAINT chk_user_account_auth_version CHECK (auth_version >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS user_credential (
    user_id                 BIGINT       NOT NULL,
    password_hash           VARCHAR(255) NOT NULL,
    password_changed_at_utc DATETIME(6)  NOT NULL,
    PRIMARY KEY (user_id),
    CONSTRAINT fk_user_credential_user
        FOREIGN KEY (user_id) REFERENCES user_account (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS user_affiliation (
    user_id          BIGINT      NOT NULL,
    affiliation_code VARCHAR(32) NOT NULL,
    assigned_at_utc  DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id, affiliation_code),
    CONSTRAINT chk_user_affiliation_code
        CHECK (affiliation_code IN ('STUDENT', 'INSTRUCTOR', 'EMPLOYEE', 'CONTRACTOR', 'OTHER')),
    CONSTRAINT fk_user_affiliation_user
        FOREIGN KEY (user_id) REFERENCES user_account (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS operational_role (
    role_id      SMALLINT     NOT NULL,
    role_code    VARCHAR(64)  NOT NULL,
    display_name VARCHAR(100) NOT NULL,
    PRIMARY KEY (role_id),
    UNIQUE KEY uk_operational_role_code (role_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO operational_role (role_id, role_code, display_name) VALUES
    (1, 'INSTITUTIONAL_ADMINISTRATOR', 'Institutional Administrator'),
    (2, 'ASSET_MANAGER', 'Asset Manager'),
    (3, 'DEPARTMENT_SUPERVISOR', 'Department Supervisor'),
    (4, 'ASSET_CUSTODIAN', 'Asset Custodian'),
    (5, 'TECHNICIAN', 'Technician'),
    (6, 'INSPECTOR', 'Inspector'),
    (7, 'REQUESTER', 'Requester');

CREATE TABLE IF NOT EXISTS user_role_assignment (
    assignment_id       BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    role_id             SMALLINT     NOT NULL,
    assigned_by_user_id BIGINT       NULL,
    assigned_at_utc     DATETIME(6)  NOT NULL,
    revoked_by_user_id  BIGINT       NULL,
    revoked_at_utc      DATETIME(6)  NULL,
    revoke_reason       VARCHAR(500) NULL,
    active_marker       TINYINT(1) GENERATED ALWAYS AS (CASE WHEN revoked_at_utc IS NULL THEN 1 ELSE NULL END) STORED,
    PRIMARY KEY (assignment_id),
    UNIQUE KEY uk_user_role_active (user_id, role_id, active_marker),
    INDEX idx_user_role_user_active (user_id, revoked_at_utc),
    INDEX idx_user_role_role_active (role_id, revoked_at_utc),
    CONSTRAINT fk_user_role_user
        FOREIGN KEY (user_id) REFERENCES user_account (user_id),
    CONSTRAINT fk_user_role_role
        FOREIGN KEY (role_id) REFERENCES operational_role (role_id),
    CONSTRAINT fk_user_role_assigned_by
        FOREIGN KEY (assigned_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT fk_user_role_revoked_by
        FOREIGN KEY (revoked_by_user_id) REFERENCES user_account (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS auth_session (
    session_id       BIGINT      NOT NULL AUTO_INCREMENT,
    user_id          BIGINT      NOT NULL,
    token_hash       BINARY(32)  NOT NULL,
    auth_version     BIGINT      NOT NULL,
    created_at_utc   DATETIME(6) NOT NULL,
    last_seen_at_utc DATETIME(6) NOT NULL,
    expires_at_utc   DATETIME(6) NOT NULL,
    revoked_at_utc   DATETIME(6) NULL,
    revoke_reason    VARCHAR(64) NULL,
    PRIMARY KEY (session_id),
    UNIQUE KEY uk_auth_session_token_hash (token_hash),
    INDEX idx_auth_session_user_revoked (user_id, revoked_at_utc),
    INDEX idx_auth_session_expires (expires_at_utc),
    CONSTRAINT fk_auth_session_user
        FOREIGN KEY (user_id) REFERENCES user_account (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bootstrap_state (
    singleton_id             TINYINT     NOT NULL,
    state                    VARCHAR(16) NOT NULL,
    challenge_hash           BINARY(32)  NULL,
    challenge_expires_at_utc DATETIME(6) NULL,
    completed_at_utc         DATETIME(6) NULL,
    PRIMARY KEY (singleton_id),
    CONSTRAINT chk_bootstrap_singleton CHECK (singleton_id = 1),
    CONSTRAINT chk_bootstrap_state CHECK (state IN ('AVAILABLE', 'COMPLETED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO bootstrap_state (singleton_id, state, challenge_hash, challenge_expires_at_utc, completed_at_utc)
VALUES (1, 'AVAILABLE', NULL, NULL, NULL);

CREATE TABLE IF NOT EXISTS governance_lock (
    singleton_id TINYINT NOT NULL,
    lock_version BIGINT  NOT NULL DEFAULT 0,
    PRIMARY KEY (singleton_id),
    CONSTRAINT chk_governance_lock_singleton CHECK (singleton_id = 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO governance_lock (singleton_id, lock_version)
VALUES (1, 0);

CREATE TABLE IF NOT EXISTS system_policy (
    policy_key         VARCHAR(64) NOT NULL,
    scope_type         VARCHAR(16) NOT NULL,
    scope_id           BIGINT      NULL,
    numeric_value      INT         NOT NULL,
    updated_by_user_id BIGINT      NULL,
    updated_at_utc     DATETIME(6) NOT NULL,
    PRIMARY KEY (policy_key),
    CONSTRAINT chk_system_policy_scope_type CHECK (scope_type IN ('GLOBAL', 'CATEGORY')),
    CONSTRAINT fk_system_policy_updated_by
        FOREIGN KEY (updated_by_user_id) REFERENCES user_account (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO system_policy (policy_key, scope_type, scope_id, numeric_value, updated_by_user_id, updated_at_utc)
VALUES ('SESSION_INACTIVITY_TIMEOUT_MINUTES', 'GLOBAL', NULL, 30, NULL, UTC_TIMESTAMP(6));

CREATE TABLE IF NOT EXISTS user_department_membership (
    membership_id       BIGINT      NOT NULL AUTO_INCREMENT,
    user_id             BIGINT      NOT NULL,
    department_id       BIGINT      NOT NULL,
    assigned_by_user_id BIGINT      NULL,
    assigned_at_utc     DATETIME(6) NOT NULL,
    revoked_by_user_id  BIGINT      NULL,
    revoked_at_utc      DATETIME(6) NULL,
    active_marker       TINYINT(1) GENERATED ALWAYS AS (CASE WHEN revoked_at_utc IS NULL THEN 1 ELSE NULL END) STORED,
    PRIMARY KEY (membership_id),
    UNIQUE KEY uk_user_dept_active (user_id, department_id, active_marker),
    INDEX idx_user_dept_user_active (user_id, revoked_at_utc),
    INDEX idx_user_dept_dept_active (department_id, revoked_at_utc),
    CONSTRAINT fk_user_dept_user
        FOREIGN KEY (user_id) REFERENCES user_account (user_id),
    CONSTRAINT fk_user_dept_department
        FOREIGN KEY (department_id) REFERENCES department (department_id),
    CONSTRAINT fk_user_dept_assigned_by
        FOREIGN KEY (assigned_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT fk_user_dept_revoked_by
        FOREIGN KEY (revoked_by_user_id) REFERENCES user_account (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS asset_manager_scope (
    scope_id           BIGINT      NOT NULL AUTO_INCREMENT,
    user_id            BIGINT      NOT NULL,
    scope_mode         VARCHAR(32) NOT NULL,
    updated_by_user_id BIGINT      NULL,
    updated_at_utc     DATETIME(6) NOT NULL,
    PRIMARY KEY (scope_id),
    UNIQUE KEY uk_asset_manager_scope_user (user_id),
    CONSTRAINT chk_asset_manager_scope_mode CHECK (scope_mode IN ('INSTITUTION_WIDE', 'RESTRICTED')),
    CONSTRAINT fk_asset_manager_scope_user
        FOREIGN KEY (user_id) REFERENCES user_account (user_id),
    CONSTRAINT fk_asset_manager_scope_updated_by
        FOREIGN KEY (updated_by_user_id) REFERENCES user_account (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS asset_manager_scope_department (
    scope_id      BIGINT NOT NULL,
    department_id BIGINT NOT NULL,
    PRIMARY KEY (scope_id, department_id),
    CONSTRAINT fk_mgr_scope_dept_scope
        FOREIGN KEY (scope_id) REFERENCES asset_manager_scope (scope_id),
    CONSTRAINT fk_mgr_scope_dept_department
        FOREIGN KEY (department_id) REFERENCES department (department_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
