-- M02 Organization & Physical Locations Migration
-- Establishes canonical flat departments, physical location hierarchy,
-- root/non-root sibling uniqueness, and the hierarchy mutation guard lock.

CREATE TABLE IF NOT EXISTS department (
    department_id   BIGINT       NOT NULL AUTO_INCREMENT,
    department_code VARCHAR(64)  NOT NULL,
    department_name VARCHAR(150) NOT NULL,
    active_status   VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    created_at_utc  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at_utc  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (department_id),
    UNIQUE KEY uk_department_code (department_code),
    UNIQUE KEY uk_department_name (department_name),
    INDEX idx_department_status (active_status),
    CONSTRAINT chk_department_active_status CHECK (active_status IN ('ACTIVE', 'ARCHIVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS location (
    location_id        BIGINT       NOT NULL AUTO_INCREMENT,
    parent_location_id BIGINT       NULL,
    parent_scope_key   BIGINT       GENERATED ALWAYS AS (COALESCE(parent_location_id, 0)) STORED,
    location_type      VARCHAR(32)  NOT NULL,
    location_name      VARCHAR(150) NOT NULL,
    location_code      VARCHAR(64)  NULL,
    description        VARCHAR(500) NULL,
    active_status      VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    created_at_utc     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at_utc     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (location_id),
    UNIQUE KEY uk_location_parent_scope_name (parent_scope_key, location_name),
    UNIQUE KEY uk_location_parent_scope_code (parent_scope_key, location_code),
    INDEX idx_location_parent (parent_location_id),
    INDEX idx_location_type_status (location_type, active_status),
    INDEX idx_location_status (active_status),
    CONSTRAINT fk_location_parent
        FOREIGN KEY (parent_location_id) REFERENCES location (location_id),
    CONSTRAINT chk_location_type
        CHECK (location_type IN ('SITE', 'BUILDING', 'FLOOR', 'ROOM', 'STORAGE_AREA', 'OTHER')),
    CONSTRAINT chk_location_active_status
        CHECK (active_status IN ('ACTIVE', 'ARCHIVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS location_hierarchy_lock (
    singleton_id TINYINT NOT NULL,
    lock_version BIGINT  NOT NULL DEFAULT 0,
    PRIMARY KEY (singleton_id),
    CONSTRAINT chk_location_hierarchy_lock_singleton CHECK (singleton_id = 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO location_hierarchy_lock (singleton_id, lock_version)
VALUES (1, 0);
