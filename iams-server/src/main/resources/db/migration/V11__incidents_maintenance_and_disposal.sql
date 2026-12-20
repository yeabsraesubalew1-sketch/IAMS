-- M09 (Core) Incidents, Reviewer Holds, 5-State Maintenance & M10 Controlled Disposal Migration
-- Strictly sequential after V1-V10 (Flyway outOfOrder = false).

CREATE TABLE IF NOT EXISTS m09_code_sequence (
    sequence_kind VARCHAR(16) NOT NULL,
    sequence_year INT         NOT NULL,
    next_number   BIGINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (sequence_kind, sequence_year),
    CONSTRAINT chk_m09_seq_kind CHECK (sequence_kind IN ('INCIDENT', 'MAINTENANCE', 'DISPOSAL')),
    CONSTRAINT chk_m09_seq_year CHECK (sequence_year BETWEEN 2020 AND 2999),
    CONSTRAINT chk_m09_seq_next CHECK (next_number >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Incidents (FR-INC-01, FR-INC-02)
CREATE TABLE IF NOT EXISTS incident_report (
    incident_id          BIGINT        NOT NULL AUTO_INCREMENT,
    incident_code        VARCHAR(64)   NOT NULL,
    asset_id             BIGINT        NOT NULL,
    incident_type        VARCHAR(40)   NOT NULL,
    incident_date        DATE          NOT NULL,
    location_id          BIGINT        NULL,
    description          VARCHAR(1000) NOT NULL,
    external_ref         VARCHAR(200)  NULL,
    status               VARCHAR(32)   NOT NULL DEFAULT 'OPEN',
    reviewer_hold_placed TINYINT(1)    NOT NULL DEFAULT 0,
    resolution_notes     VARCHAR(1000) NULL,
    reported_by_user_id  BIGINT        NOT NULL,
    reviewed_by_user_id  BIGINT        NULL,
    reviewed_at_utc      DATETIME(6)   NULL,
    closed_at_utc        DATETIME(6)   NULL,
    version              BIGINT        NOT NULL DEFAULT 0,
    created_at_utc       DATETIME(6)   NOT NULL,
    updated_at_utc       DATETIME(6)   NOT NULL,
    PRIMARY KEY (incident_id),
    UNIQUE KEY uk_incident_code (incident_code),
    INDEX idx_inc_asset_status (asset_id, status),
    INDEX idx_inc_status_created (status, created_at_utc DESC),
    CONSTRAINT fk_inc_asset FOREIGN KEY (asset_id) REFERENCES individual_asset (asset_id) ON DELETE RESTRICT,
    CONSTRAINT fk_inc_loc FOREIGN KEY (location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_inc_reporter FOREIGN KEY (reported_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_inc_reviewer FOREIGN KEY (reviewed_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_inc_type CHECK (incident_type IN (
        'MISSING_ASSET', 'DAMAGED_ASSET', 'MALFUNCTION', 'INCORRECT_LOCATION',
        'UNRECORDED_MOVEMENT', 'QUANTITY_DISCREPANCY', 'SUSPECTED_LOSS_MISUSE'
    )),
    CONSTRAINT chk_inc_status CHECK (status IN (
        'OPEN', 'UNDER_REVIEW', 'MAINTENANCE_LINKED', 'RESOLVED', 'DISMISSED', 'CLOSED'
    )),
    CONSTRAINT chk_inc_hold CHECK (reviewer_hold_placed IN (0, 1)),
    CONSTRAINT chk_inc_version CHECK (version >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5-State Maintenance Tasks (FR-MNT-01..03, SRS Table 2.4 & Figure 5d)
CREATE TABLE IF NOT EXISTS maintenance_task (
    task_id                BIGINT         NOT NULL AUTO_INCREMENT,
    task_code              VARCHAR(64)    NOT NULL,
    asset_id               BIGINT         NOT NULL,
    incident_id            BIGINT         NULL,
    status                 VARCHAR(32)    NOT NULL DEFAULT 'AWAITING_ASSIGNMENT',
    title                  VARCHAR(200)   NOT NULL,
    problem_description    VARCHAR(1000)  NOT NULL,
    assigned_tech_user_id  BIGINT         NULL,
    scheduled_date         DATE           NULL,
    work_notes             VARCHAR(1000)  NULL,
    parts_cost             DECIMAL(15, 2) NULL,
    outcome                VARCHAR(32)    NULL,
    updated_condition      VARCHAR(32)    NULL,
    created_by_user_id     BIGINT         NOT NULL,
    verified_by_user_id    BIGINT         NULL,
    started_at_utc         DATETIME(6)    NULL,
    completed_at_utc       DATETIME(6)    NULL,
    cancel_reason          VARCHAR(500)   NULL,
    version                BIGINT         NOT NULL DEFAULT 0,
    created_at_utc         DATETIME(6)    NOT NULL,
    updated_at_utc         DATETIME(6)    NOT NULL,
    PRIMARY KEY (task_id),
    UNIQUE KEY uk_mnt_code (task_code),
    INDEX idx_mnt_asset_status (asset_id, status),
    INDEX idx_mnt_tech_status (assigned_tech_user_id, status),
    CONSTRAINT fk_mnt_asset FOREIGN KEY (asset_id) REFERENCES individual_asset (asset_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mnt_incident FOREIGN KEY (incident_id) REFERENCES incident_report (incident_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mnt_tech FOREIGN KEY (assigned_tech_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mnt_creator FOREIGN KEY (created_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mnt_verifier FOREIGN KEY (verified_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_mnt_status CHECK (status IN (
        'AWAITING_ASSIGNMENT', 'SCHEDULED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED'
    )),
    CONSTRAINT chk_mnt_outcome CHECK (outcome IS NULL OR outcome IN ('REPAIRED', 'BEYOND_REPAIR', 'NO_FAULT_FOUND')),
    CONSTRAINT chk_mnt_cond CHECK (updated_condition IS NULL OR updated_condition IN ('NEW', 'GOOD', 'FAIR', 'DAMAGED', 'UNUSABLE')),
    CONSTRAINT chk_mnt_cost CHECK (parts_cost IS NULL OR parts_cost >= 0.00),
    CONSTRAINT chk_mnt_version CHECK (version >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Controlled Asset Disposal (FR-DSP-01..04, SRS Table 2.4)
CREATE TABLE IF NOT EXISTS disposal_record (
    disposal_id          BIGINT         NOT NULL AUTO_INCREMENT,
    disposal_code        VARCHAR(64)    NOT NULL,
    target_kind          VARCHAR(24)    NOT NULL,
    asset_id             BIGINT         NULL,
    stock_bucket_id      BIGINT         NULL,
    disposal_quantity    INT            NOT NULL DEFAULT 1,
    disposal_reason      VARCHAR(40)    NOT NULL,
    disposal_method      VARCHAR(120)   NOT NULL,
    recovery_value       DECIMAL(15, 2) NULL,
    currency             CHAR(3)        NULL,
    notes                VARCHAR(1000)  NULL,
    status               VARCHAR(24)    NOT NULL DEFAULT 'PROPOSED',
    proposed_by_user_id  BIGINT         NOT NULL,
    proposed_by_person_id VARCHAR(64)   NOT NULL,
    approved_by_user_id  BIGINT         NULL,
    approved_by_person_id VARCHAR(64)   NULL,
    approved_at_utc      DATETIME(6)    NULL,
    decision_notes       VARCHAR(500)   NULL,
    completed_by_user_id BIGINT         NULL,
    completed_at_utc     DATETIME(6)    NULL,
    completion_notes     VARCHAR(500)   NULL,
    version              BIGINT         NOT NULL DEFAULT 0,
    created_at_utc       DATETIME(6)    NOT NULL,
    updated_at_utc       DATETIME(6)    NOT NULL,
    PRIMARY KEY (disposal_id),
    UNIQUE KEY uk_disposal_code (disposal_code),
    INDEX idx_dsp_status (status, created_at_utc DESC),
    INDEX idx_dsp_asset (asset_id, status),
    INDEX idx_dsp_bucket (stock_bucket_id, status),
    CONSTRAINT fk_dsp_asset FOREIGN KEY (asset_id) REFERENCES individual_asset (asset_id) ON DELETE RESTRICT,
    CONSTRAINT fk_dsp_bucket FOREIGN KEY (stock_bucket_id) REFERENCES quantity_stock_bucket (bucket_id) ON DELETE RESTRICT,
    CONSTRAINT fk_dsp_proposer FOREIGN KEY (proposed_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_dsp_approver FOREIGN KEY (approved_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_dsp_completer FOREIGN KEY (completed_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_dsp_kind CHECK (target_kind IN ('INDIVIDUAL_ASSET', 'QUANTITY_STOCK')),
    CONSTRAINT chk_dsp_target CHECK (
        (target_kind = 'INDIVIDUAL_ASSET' AND asset_id IS NOT NULL AND stock_bucket_id IS NULL AND disposal_quantity = 1)
        OR (target_kind = 'QUANTITY_STOCK' AND stock_bucket_id IS NOT NULL AND asset_id IS NULL AND disposal_quantity >= 1)
    ),
    CONSTRAINT chk_dsp_reason CHECK (disposal_reason IN (
        'BEYOND_REPAIR', 'OBSOLETE', 'LOST_IRRECOVERABLE', 'DONATED_TRANSFERRED_OUT', 'SOLD', 'OTHER'
    )),
    CONSTRAINT chk_dsp_status CHECK (status IN ('PROPOSED', 'APPROVED', 'COMPLETED', 'REJECTED', 'CANCELLED')),
    CONSTRAINT chk_dsp_recovery CHECK (recovery_value IS NULL OR recovery_value >= 0.00),
    CONSTRAINT chk_dsp_sod CHECK (
        approved_by_user_id IS NULL
        OR (approved_by_person_id IS NOT NULL
            AND approved_by_user_id <> proposed_by_user_id
            AND approved_by_person_id <> proposed_by_person_id)
    ),
    CONSTRAINT chk_dsp_version CHECK (version >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
