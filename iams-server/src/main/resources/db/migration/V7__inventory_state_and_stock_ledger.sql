-- M04 Inventory State & Stock Ledger Migration
-- Owns individual_asset, quantity_stock_bucket, and append-only quantity_stock_ledger.
-- V1-V6 remain unmodified; flyway.outOfOrder stays false.

CREATE TABLE IF NOT EXISTS individual_asset (
    asset_id                     BIGINT       NOT NULL AUTO_INCREMENT,
    asset_tag                    VARCHAR(64)  NOT NULL,
    asset_tag_canonical          VARCHAR(64)  NOT NULL,
    serial_number                VARCHAR(120) NULL,
    asset_type_id                BIGINT       NOT NULL,
    acquisition_line_id          BIGINT       NOT NULL,
    operational_state            VARCHAR(32)  NOT NULL DEFAULT 'IN_SERVICE',
    asset_condition              VARCHAR(32)  NOT NULL DEFAULT 'NEW',
    allocation_state             VARCHAR(32)  NOT NULL DEFAULT 'UNALLOCATED',
    reviewer_hold_active         TINYINT(1)   NOT NULL DEFAULT 0,
    reviewer_hold_reason         VARCHAR(500) NULL,
    responsible_department_id    BIGINT       NULL,
    individual_custodian_user_id BIGINT       NULL,
    location_id                  BIGINT       NOT NULL,
    verification_state           VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    last_verified_at_utc         DATETIME(6)  NULL,
    retired_at_utc               DATETIME(6)  NULL,
    created_by_user_id           BIGINT       NOT NULL,
    updated_by_user_id           BIGINT       NOT NULL,
    created_at_utc               DATETIME(6)  NOT NULL,
    updated_at_utc               DATETIME(6)  NOT NULL,
    PRIMARY KEY (asset_id),
    UNIQUE KEY uk_individual_asset_tag_canonical (asset_tag_canonical),
    INDEX idx_ind_asset_type (asset_type_id),
    INDEX idx_ind_asset_acq_line (acquisition_line_id),
    INDEX idx_ind_asset_dept_state (responsible_department_id, operational_state, allocation_state),
    INDEX idx_ind_asset_custodian (individual_custodian_user_id, operational_state, asset_id),
    INDEX idx_ind_asset_location (location_id, operational_state),
    INDEX idx_ind_asset_serial (serial_number),
    INDEX idx_ind_asset_verif_state (verification_state),
    CONSTRAINT fk_ind_asset_type
        FOREIGN KEY (asset_type_id) REFERENCES asset_type (asset_type_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ind_asset_acq_line
        FOREIGN KEY (acquisition_line_id) REFERENCES acquisition_line (acquisition_line_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ind_asset_dept
        FOREIGN KEY (responsible_department_id) REFERENCES department (department_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ind_asset_custodian
        FOREIGN KEY (individual_custodian_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ind_asset_location
        FOREIGN KEY (location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ind_asset_created_by
        FOREIGN KEY (created_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT fk_ind_asset_updated_by
        FOREIGN KEY (updated_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT chk_ind_asset_operational_state
        CHECK (operational_state IN ('IN_SERVICE', 'UNDER_MAINTENANCE', 'RETIRED')),
    CONSTRAINT chk_ind_asset_condition
        CHECK (asset_condition IN ('NEW', 'GOOD', 'FAIR', 'DAMAGED', 'UNUSABLE')),
    CONSTRAINT chk_ind_asset_allocation_state
        CHECK (allocation_state IN ('UNALLOCATED', 'ALLOCATED', 'RESERVED')),
    CONSTRAINT chk_ind_asset_hold_active
        CHECK (reviewer_hold_active IN (0, 1)),
    CONSTRAINT chk_ind_asset_verif_state
        CHECK (verification_state IN ('VERIFIED', 'PENDING', 'DISCREPANCY')),
    CONSTRAINT chk_ind_asset_hold_reason
        CHECK (reviewer_hold_active = 0 OR (reviewer_hold_reason IS NOT NULL AND CHAR_LENGTH(TRIM(reviewer_hold_reason)) > 0)),
    CONSTRAINT chk_ind_asset_pool_consistency
        CHECK (
            (allocation_state <> 'ALLOCATED' OR responsible_department_id IS NOT NULL)
            AND
            (allocation_state <> 'UNALLOCATED' OR responsible_department_id IS NULL)
        ),
    CONSTRAINT chk_ind_asset_retired_clean
        CHECK (
            (operational_state <> 'RETIRED' AND retired_at_utc IS NULL)
            OR
            (
                operational_state = 'RETIRED'
                AND retired_at_utc IS NOT NULL
                AND allocation_state = 'UNALLOCATED'
                AND responsible_department_id IS NULL
                AND reviewer_hold_active = 0
                AND individual_custodian_user_id IS NULL
            )
        )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quantity_stock_bucket (
    bucket_id                 BIGINT      NOT NULL AUTO_INCREMENT,
    asset_type_id             BIGINT      NOT NULL,
    location_id               BIGINT      NOT NULL,
    responsible_department_id BIGINT      NULL,
    department_scope_key      BIGINT      GENERATED ALWAYS AS (COALESCE(responsible_department_id, 0)) STORED,
    on_hand_quantity          INT         NOT NULL DEFAULT 0,
    reserved_quantity         INT         NOT NULL DEFAULT 0,
    verification_state        VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    last_verified_at_utc      DATETIME(6) NULL,
    created_at_utc            DATETIME(6) NOT NULL,
    updated_at_utc            DATETIME(6) NOT NULL,
    PRIMARY KEY (bucket_id),
    UNIQUE KEY uk_qsb_identity (asset_type_id, location_id, department_scope_key),
    INDEX idx_qsb_dept_type (responsible_department_id, asset_type_id),
    INDEX idx_qsb_location (location_id, on_hand_quantity),
    INDEX idx_qsb_verif_state (verification_state),
    CONSTRAINT fk_qsb_asset_type
        FOREIGN KEY (asset_type_id) REFERENCES asset_type (asset_type_id) ON DELETE RESTRICT,
    CONSTRAINT fk_qsb_location
        FOREIGN KEY (location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_qsb_dept
        FOREIGN KEY (responsible_department_id) REFERENCES department (department_id) ON DELETE RESTRICT,
    CONSTRAINT chk_qsb_on_hand
        CHECK (on_hand_quantity >= 0),
    CONSTRAINT chk_qsb_reserved
        CHECK (reserved_quantity >= 0 AND reserved_quantity <= on_hand_quantity),
    CONSTRAINT chk_qsb_verif_state
        CHECK (verification_state IN ('VERIFIED', 'PENDING', 'DISCREPANCY'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quantity_stock_ledger (
    ledger_entry_id           BIGINT       NOT NULL AUTO_INCREMENT,
    bucket_id                 BIGINT       NOT NULL,
    movement_type             VARCHAR(32)  NOT NULL,
    quantity_delta            INT          NOT NULL,
    reserved_delta            INT          NOT NULL DEFAULT 0,
    acquisition_line_id       BIGINT       NULL,
    reason_code               VARCHAR(64)  NULL,
    reason_text               VARCHAR(500) NULL,
    discrepancy_reference_id  BIGINT       NULL,
    bulk_allocation_batch_id  BIGINT       NULL,
    reference_entity_type     VARCHAR(64)  NULL,
    reference_entity_id       VARCHAR(64)  NULL,
    acted_by_user_id          BIGINT       NOT NULL,
    acted_by_person_id        VARCHAR(64)  NOT NULL,
    request_id                VARCHAR(64)  NOT NULL,
    occurred_at_utc           DATETIME(6)  NOT NULL,
    PRIMARY KEY (ledger_entry_id),
    INDEX idx_qsl_bucket_occurred (bucket_id, occurred_at_utc, ledger_entry_id),
    INDEX idx_qsl_acq_line (acquisition_line_id),
    INDEX idx_qsl_movement_type (movement_type, occurred_at_utc, ledger_entry_id),
    INDEX idx_qsl_ref_entity (reference_entity_type, reference_entity_id),
    INDEX idx_qsl_request_id (request_id),
    CONSTRAINT fk_qsl_bucket
        FOREIGN KEY (bucket_id) REFERENCES quantity_stock_bucket (bucket_id) ON DELETE RESTRICT,
    CONSTRAINT fk_qsl_acq_line
        FOREIGN KEY (acquisition_line_id) REFERENCES acquisition_line (acquisition_line_id) ON DELETE RESTRICT,
    CONSTRAINT fk_qsl_actor
        FOREIGN KEY (acted_by_user_id) REFERENCES user_account (user_id),
    CONSTRAINT chk_qsl_movement_type
        CHECK (movement_type IN ('RECEIPT', 'ALLOCATION', 'RESERVATION', 'TRANSFER', 'RETURN', 'DISPOSAL', 'ADJUSTMENT')),
    CONSTRAINT chk_qsl_receipt_rules CHECK (
        movement_type <> 'RECEIPT'
        OR (quantity_delta > 0 AND reserved_delta = 0 AND acquisition_line_id IS NOT NULL)
    ),
    CONSTRAINT chk_qsl_reservation_rules CHECK (
        movement_type <> 'RESERVATION'
        OR (quantity_delta = 0 AND reserved_delta <> 0 AND reference_entity_id IS NOT NULL AND CHAR_LENGTH(TRIM(reference_entity_id)) > 0)
    ),
    CONSTRAINT chk_qsl_physical_movement_rules CHECK (
        movement_type IN ('RECEIPT', 'RESERVATION')
        OR (quantity_delta <> 0 AND reserved_delta = 0)
    ),
    CONSTRAINT chk_qsl_transfer_rules CHECK (
        movement_type <> 'TRANSFER'
        OR (quantity_delta <> 0 AND reserved_delta = 0 AND reference_entity_id IS NOT NULL AND CHAR_LENGTH(TRIM(reference_entity_id)) > 0)
    ),
    CONSTRAINT chk_qsl_disposal_rules CHECK (
        movement_type <> 'DISPOSAL'
        OR (quantity_delta < 0 AND reserved_delta = 0 AND reference_entity_id IS NOT NULL AND CHAR_LENGTH(TRIM(reference_entity_id)) > 0 AND reason_text IS NOT NULL AND CHAR_LENGTH(TRIM(reason_text)) > 0)
    ),
    CONSTRAINT chk_qsl_adjustment_rules CHECK (
        movement_type <> 'ADJUSTMENT'
        OR (quantity_delta <> 0 AND reserved_delta = 0 AND reason_code IS NOT NULL AND CHAR_LENGTH(TRIM(reason_code)) > 0 AND reason_text IS NOT NULL AND CHAR_LENGTH(TRIM(reason_text)) > 0)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
