-- M03 Asset Catalogue & Acquisition Management Migration
-- Owns asset_category, asset_type, acquisition_code_sequence, acquisition,
-- acquisition_line, acquisition_delivery, and acquisition_correction_note.
-- V1-V3 remain unmodified; V6 remains reserved for M02 location custodian integration.

CREATE TABLE IF NOT EXISTS asset_category (
    category_id             BIGINT       NOT NULL AUTO_INCREMENT,
    category_code           VARCHAR(64)  NULL,
    category_code_canonical VARCHAR(64)  NULL,
    category_name           VARCHAR(150) NOT NULL,
    category_name_canonical VARCHAR(150) NOT NULL,
    description             VARCHAR(500) NULL,
    active_status           VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    created_by_user_id      BIGINT       NOT NULL,
    updated_by_user_id      BIGINT       NOT NULL,
    created_at_utc          DATETIME(6)  NOT NULL,
    updated_at_utc          DATETIME(6)  NOT NULL,
    PRIMARY KEY (category_id),
    UNIQUE KEY uk_asset_category_code_canonical (category_code_canonical),
    UNIQUE KEY uk_asset_category_name_canonical (category_name_canonical),
    INDEX idx_asset_category_status (active_status),
    CONSTRAINT chk_asset_category_status
        CHECK (active_status IN ('ACTIVE', 'ARCHIVED')),
    CONSTRAINT fk_asset_category_created_by
        FOREIGN KEY (created_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT fk_asset_category_updated_by
        FOREIGN KEY (updated_by_user_id) REFERENCES user_account (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS asset_type (
    asset_type_id              BIGINT       NOT NULL AUTO_INCREMENT,
    category_id                BIGINT       NOT NULL,
    type_code                  VARCHAR(64)  NULL,
    type_code_canonical        VARCHAR(64)  NULL,
    type_name                  VARCHAR(150) NOT NULL,
    type_name_canonical        VARCHAR(150) NOT NULL,
    manufacturer               VARCHAR(120) NULL,
    manufacturer_canonical     VARCHAR(120) NOT NULL DEFAULT '',
    model                      VARCHAR(120) NULL,
    model_canonical            VARCHAR(120) NOT NULL DEFAULT '',
    description                VARCHAR(500) NULL,
    inventory_mode             VARCHAR(32)  NOT NULL,
    inventory_mode_locked      TINYINT(1)   NOT NULL DEFAULT 0,
    inventory_mode_locked_at_utc DATETIME(6) NULL,
    borrow_eligible            TINYINT(1)   NOT NULL DEFAULT 0,
    mandatory_custodian        TINYINT(1)   NOT NULL DEFAULT 0,
    active_status              VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    created_by_user_id         BIGINT       NOT NULL,
    updated_by_user_id         BIGINT       NOT NULL,
    created_at_utc             DATETIME(6)  NOT NULL,
    updated_at_utc             DATETIME(6)  NOT NULL,
    PRIMARY KEY (asset_type_id),
    UNIQUE KEY uk_asset_type_code_canonical (type_code_canonical),
    UNIQUE KEY uk_asset_type_identity (category_id, type_name_canonical, manufacturer_canonical, model_canonical),
    INDEX idx_asset_type_cat_status (category_id, active_status),
    INDEX idx_asset_type_mode_status (inventory_mode, active_status),
    CONSTRAINT fk_asset_type_category
        FOREIGN KEY (category_id) REFERENCES asset_category (category_id) ON DELETE RESTRICT,
    CONSTRAINT fk_asset_type_created_by
        FOREIGN KEY (created_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT fk_asset_type_updated_by
        FOREIGN KEY (updated_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT chk_asset_type_inventory_mode
        CHECK (inventory_mode IN ('INDIVIDUALLY_TRACKED', 'QUANTITY_TRACKED')),
    CONSTRAINT chk_asset_type_mode_locked
        CHECK (inventory_mode_locked IN (0, 1)),
    CONSTRAINT chk_asset_type_borrow_eligible
        CHECK (borrow_eligible IN (0, 1)),
    CONSTRAINT chk_asset_type_mandatory_custodian
        CHECK (mandatory_custodian IN (0, 1)),
    CONSTRAINT chk_asset_type_quantity_flags
        CHECK (inventory_mode = 'INDIVIDUALLY_TRACKED' OR (mandatory_custodian = 0 AND borrow_eligible = 0)),
    CONSTRAINT chk_asset_type_status
        CHECK (active_status IN ('ACTIVE', 'ARCHIVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS acquisition_code_sequence (
    sequence_year INT    NOT NULL,
    last_sequence BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (sequence_year),
    CONSTRAINT chk_acquisition_code_sequence_non_neg CHECK (last_sequence >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS acquisition (
    acquisition_id             BIGINT        NOT NULL AUTO_INCREMENT,
    acquisition_code           VARCHAR(64)   NOT NULL,
    acquisition_code_canonical VARCHAR(64)   NOT NULL,
    acquisition_type           VARCHAR(32)   NOT NULL,
    original_acquisition_date  DATE          NOT NULL,
    effective_acquisition_date DATE          NOT NULL,
    source_details             VARCHAR(500)  NOT NULL,
    notes                      VARCHAR(1000) NULL,
    created_by_user_id         BIGINT        NOT NULL,
    created_at_utc             DATETIME(6)   NOT NULL,
    updated_at_utc             DATETIME(6)   NOT NULL,
    PRIMARY KEY (acquisition_id),
    UNIQUE KEY uk_acquisition_code_canonical (acquisition_code_canonical),
    INDEX idx_acquisition_type_date (acquisition_type, effective_acquisition_date),
    INDEX idx_acquisition_effective_date (effective_acquisition_date),
    CONSTRAINT chk_acquisition_type
        CHECK (acquisition_type IN ('PURCHASE', 'DONATION', 'TRANSFER_IN', 'OPENING_INVENTORY', 'OTHER')),
    CONSTRAINT fk_acquisition_created_by
        FOREIGN KEY (created_by_user_id) REFERENCES user_account (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS acquisition_line (
    acquisition_line_id                  BIGINT         NOT NULL AUTO_INCREMENT,
    acquisition_id                       BIGINT         NOT NULL,
    line_number                          INT            NOT NULL,
    asset_type_id                        BIGINT         NOT NULL,
    original_unit_cost                   DECIMAL(15, 2) NOT NULL,
    original_currency                    CHAR(3)        NOT NULL,
    effective_unit_cost                  DECIMAL(15, 2) NOT NULL,
    effective_currency                   CHAR(3)        NOT NULL,
    expected_quantity                    INT            NULL,
    cumulative_received_quantity         INT            NOT NULL DEFAULT 0,
    cumulative_registered_quantity       INT            NOT NULL DEFAULT 0,
    originating_provision_request_line_id BIGINT        NULL,
    line_notes                           VARCHAR(500)   NULL,
    created_at_utc                       DATETIME(6)    NOT NULL,
    updated_at_utc                       DATETIME(6)    NOT NULL,
    PRIMARY KEY (acquisition_line_id),
    UNIQUE KEY uk_acq_line_number (acquisition_id, line_number),
    INDEX idx_acq_line_asset_type (asset_type_id),
    INDEX idx_acq_line_prov_req_line (originating_provision_request_line_id),
    CONSTRAINT fk_acq_line_acquisition
        FOREIGN KEY (acquisition_id) REFERENCES acquisition (acquisition_id) ON DELETE RESTRICT,
    CONSTRAINT fk_acq_line_asset_type
        FOREIGN KEY (asset_type_id) REFERENCES asset_type (asset_type_id) ON DELETE RESTRICT,
    CONSTRAINT chk_acq_line_number
        CHECK (line_number >= 1),
    CONSTRAINT chk_acq_line_orig_cost
        CHECK (original_unit_cost >= 0.00),
    CONSTRAINT chk_acq_line_eff_cost
        CHECK (effective_unit_cost >= 0.00),
    CONSTRAINT chk_acq_line_expected_qty
        CHECK (expected_quantity IS NULL OR expected_quantity >= 1),
    CONSTRAINT chk_acq_line_received_qty
        CHECK (cumulative_received_quantity >= 0),
    CONSTRAINT chk_acq_line_registered_qty
        CHECK (cumulative_registered_quantity >= 0),
    CONSTRAINT chk_acq_line_registered_ceiling
        CHECK (cumulative_registered_quantity <= cumulative_received_quantity)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS acquisition_delivery (
    delivery_id         BIGINT       NOT NULL AUTO_INCREMENT,
    acquisition_line_id BIGINT       NOT NULL,
    delivery_sequence   INT          NOT NULL,
    delivery_date       DATE         NOT NULL,
    quantity_received   INT          NOT NULL,
    delivery_reference  VARCHAR(120) NULL,
    notes               VARCHAR(500) NULL,
    recorded_by_user_id BIGINT       NOT NULL,
    recorded_at_utc     DATETIME(6)  NOT NULL,
    PRIMARY KEY (delivery_id),
    UNIQUE KEY uk_acq_delivery_seq (acquisition_line_id, delivery_sequence),
    CONSTRAINT fk_acq_delivery_line
        FOREIGN KEY (acquisition_line_id) REFERENCES acquisition_line (acquisition_line_id) ON DELETE RESTRICT,
    CONSTRAINT fk_acq_delivery_user
        FOREIGN KEY (recorded_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT chk_acq_delivery_seq
        CHECK (delivery_sequence >= 1),
    CONSTRAINT chk_acq_delivery_qty
        CHECK (quantity_received >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS acquisition_correction_note (
    correction_note_id       BIGINT         NOT NULL AUTO_INCREMENT,
    note_code                VARCHAR(64)    NOT NULL,
    acquisition_id           BIGINT         NOT NULL,
    acquisition_line_id      BIGINT         NULL,
    correction_type          VARCHAR(32)    NOT NULL,
    correction_status        VARCHAR(32)    NOT NULL,
    requires_admin_approval  TINYINT(1)     NOT NULL,
    before_unit_cost         DECIMAL(15, 2) NULL,
    after_unit_cost          DECIMAL(15, 2) NULL,
    before_currency          CHAR(3)        NULL,
    after_currency           CHAR(3)        NULL,
    before_received_quantity INT            NULL,
    after_received_quantity  INT            NULL,
    before_acquisition_date  DATE           NULL,
    after_acquisition_date   DATE           NULL,
    reason                   VARCHAR(500)   NOT NULL,
    submitted_by_user_id     BIGINT         NOT NULL,
    submitted_by_person_id   VARCHAR(64)    NOT NULL,
    submitted_at_utc         DATETIME(6)    NOT NULL,
    reviewed_by_user_id      BIGINT         NULL,
    reviewed_by_person_id    VARCHAR(64)    NULL,
    reviewed_at_utc          DATETIME(6)    NULL,
    review_notes             VARCHAR(500)   NULL,
    applied_at_utc           DATETIME(6)    NULL,
    PRIMARY KEY (correction_note_id),
    UNIQUE KEY uk_acq_corr_code (note_code),
    INDEX idx_acq_corr_status (correction_status, correction_type),
    INDEX idx_acq_corr_acq (acquisition_id, acquisition_line_id, correction_status),
    CONSTRAINT fk_acq_corr_acquisition
        FOREIGN KEY (acquisition_id) REFERENCES acquisition (acquisition_id),
    CONSTRAINT fk_acq_corr_line
        FOREIGN KEY (acquisition_line_id) REFERENCES acquisition_line (acquisition_line_id),
    CONSTRAINT fk_acq_corr_submitter
        FOREIGN KEY (submitted_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT fk_acq_corr_reviewer
        FOREIGN KEY (reviewed_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT chk_acq_corr_type
        CHECK (correction_type IN ('COST_CORRECTION', 'RECEIVED_QUANTITY_CORRECTION', 'DATE_CORRECTION')),
    CONSTRAINT chk_acq_corr_status
        CHECK (correction_status IN ('PENDING_APPROVAL', 'APPLIED', 'REJECTED', 'CANCELLED')),
    CONSTRAINT chk_acq_corr_requires_admin
        CHECK (requires_admin_approval IN (0, 1)),
    CONSTRAINT chk_acq_corr_before_cost
        CHECK (before_unit_cost IS NULL OR before_unit_cost >= 0.00),
    CONSTRAINT chk_acq_corr_after_cost
        CHECK (after_unit_cost IS NULL OR after_unit_cost >= 0.00),
    CONSTRAINT chk_acq_corr_before_qty
        CHECK (before_received_quantity IS NULL OR before_received_quantity >= 0),
    CONSTRAINT chk_acq_corr_after_qty
        CHECK (after_received_quantity IS NULL OR after_received_quantity >= 0),
    CONSTRAINT chk_acq_corr_target
        CHECK (
            (correction_type = 'DATE_CORRECTION' AND acquisition_line_id IS NULL)
            OR (correction_type IN ('COST_CORRECTION', 'RECEIVED_QUANTITY_CORRECTION') AND acquisition_line_id IS NOT NULL)
        ),
    CONSTRAINT chk_acq_corr_admin_rule
        CHECK (
            (correction_type = 'COST_CORRECTION' AND requires_admin_approval = 1)
            OR (correction_type <> 'COST_CORRECTION' AND requires_admin_approval = 0)
        )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
