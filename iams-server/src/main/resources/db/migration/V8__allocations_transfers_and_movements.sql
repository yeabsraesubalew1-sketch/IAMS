-- M05 Allocations, Transfers & Inventory Movements Migration
-- Strictly sequential after V1-V7 (Flyway outOfOrder = false).
-- Preserves V1-V7 untouched and attaches forward FK fk_qsl_bulk_batch onto V7.quantity_stock_ledger.

CREATE TABLE IF NOT EXISTS m05_code_sequence (
    sequence_kind VARCHAR(16) NOT NULL,
    sequence_year INT         NOT NULL,
    next_number   BIGINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (sequence_kind, sequence_year),
    CONSTRAINT chk_m05_seq_kind CHECK (sequence_kind IN ('BATCH', 'TRANSFER')),
    CONSTRAINT chk_m05_seq_year CHECK (sequence_year BETWEEN 2020 AND 2999),
    CONSTRAINT chk_m05_seq_next CHECK (next_number >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bulk_allocation_batch (
    batch_id                 BIGINT       NOT NULL AUTO_INCREMENT,
    batch_code               VARCHAR(64)  NOT NULL,
    batch_kind               VARCHAR(32)  NOT NULL,
    target_department_id     BIGINT       NOT NULL,
    target_location_id       BIGINT       NOT NULL,
    target_custodian_user_id BIGINT       NULL,
    item_count               INT          NOT NULL,
    total_quantity           INT          NOT NULL,
    status                   VARCHAR(24)  NOT NULL DEFAULT 'COMPLETED',
    reason                   VARCHAR(500) NULL,
    acted_by_user_id         BIGINT       NOT NULL,
    acted_by_person_id       VARCHAR(64)  NOT NULL,
    request_id               VARCHAR(64)  NOT NULL,
    created_at_utc           DATETIME(6)  NOT NULL,
    PRIMARY KEY (batch_id),
    UNIQUE KEY uk_bulk_alloc_batch_code (batch_code),
    INDEX idx_bab_dept_created (target_department_id, created_at_utc, batch_id),
    INDEX idx_bab_actor (acted_by_user_id, created_at_utc),
    INDEX idx_bab_request_id (request_id),
    CONSTRAINT fk_bab_target_dept
        FOREIGN KEY (target_department_id) REFERENCES department (department_id) ON DELETE RESTRICT,
    CONSTRAINT fk_bab_target_loc
        FOREIGN KEY (target_location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_bab_target_cust
        FOREIGN KEY (target_custodian_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_bab_actor
        FOREIGN KEY (acted_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_bab_kind
        CHECK (batch_kind IN ('INDIVIDUAL_ASSETS', 'QUANTITY_STOCK')),
    CONSTRAINT chk_bab_counts
        CHECK (item_count >= 1 AND total_quantity >= 1),
    CONSTRAINT chk_bab_status
        CHECK (status IN ('COMPLETED')),
    CONSTRAINT chk_bab_stock_custodian
        CHECK (batch_kind <> 'QUANTITY_STOCK' OR target_custodian_user_id IS NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS bulk_allocation_batch_item (
    batch_item_id              BIGINT NOT NULL AUTO_INCREMENT,
    batch_id                   BIGINT NOT NULL,
    item_order                 INT    NOT NULL,
    asset_id                   BIGINT NOT NULL,
    source_location_id         BIGINT NOT NULL,
    target_location_id         BIGINT NOT NULL,
    assigned_custodian_user_id BIGINT NULL,
    PRIMARY KEY (batch_item_id),
    UNIQUE KEY uk_babi_batch_asset (batch_id, asset_id),
    UNIQUE KEY uk_babi_batch_order (batch_id, item_order),
    INDEX idx_babi_asset (asset_id, batch_id),
    CONSTRAINT fk_babi_batch
        FOREIGN KEY (batch_id) REFERENCES bulk_allocation_batch (batch_id) ON DELETE RESTRICT,
    CONSTRAINT fk_babi_asset
        FOREIGN KEY (asset_id) REFERENCES individual_asset (asset_id) ON DELETE RESTRICT,
    CONSTRAINT fk_babi_src_loc
        FOREIGN KEY (source_location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_babi_tgt_loc
        FOREIGN KEY (target_location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_babi_custodian
        FOREIGN KEY (assigned_custodian_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_babi_item_order
        CHECK (item_order >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS asset_transfer (
    transfer_id                      BIGINT       NOT NULL AUTO_INCREMENT,
    transfer_code                    VARCHAR(64)  NOT NULL,
    transfer_mode                    VARCHAR(16)  NOT NULL,
    original_transfer_mode           VARCHAR(16)  NOT NULL,
    asset_id                         BIGINT       NOT NULL,
    status                           VARCHAR(24)  NOT NULL,
    open_asset_lock_key              BIGINT GENERATED ALWAYS AS (
        CASE WHEN status IN ('REQUESTED', 'APPROVED', 'DISPATCHED', 'ACTIVE', 'RETURNED') THEN asset_id ELSE NULL END
    ) STORED,
    source_department_id             BIGINT       NOT NULL,
    destination_department_id        BIGINT       NOT NULL,
    source_location_id               BIGINT       NOT NULL,
    destination_location_id          BIGINT       NOT NULL,
    source_custodian_user_id         BIGINT       NULL,
    destination_custodian_user_id    BIGINT       NULL,
    expected_return_date             DATE         NULL,
    return_location_id               BIGINT       NULL,
    return_condition                 VARCHAR(32)  NULL,
    return_notes                     VARCHAR(500) NULL,
    conversion_status                VARCHAR(24)  NOT NULL DEFAULT 'NONE',
    conversion_requested_by_user_id  BIGINT       NULL,
    conversion_requested_by_person_id VARCHAR(64) NULL,
    conversion_requested_at_utc      DATETIME(6)  NULL,
    conversion_reason                VARCHAR(500) NULL,
    requested_by_user_id             BIGINT       NOT NULL,
    requested_by_person_id           VARCHAR(64)  NOT NULL,
    request_reason                   VARCHAR(500) NOT NULL,
    requested_at_utc                 DATETIME(6)  NOT NULL,
    approved_at_utc                  DATETIME(6)  NULL,
    dispatched_by_user_id            BIGINT       NULL,
    dispatched_at_utc                DATETIME(6)  NULL,
    accepted_by_user_id              BIGINT       NULL,
    accepted_at_utc                  DATETIME(6)  NULL,
    returned_by_user_id              BIGINT       NULL,
    returned_at_utc                  DATETIME(6)  NULL,
    completed_by_user_id             BIGINT       NULL,
    completed_at_utc                 DATETIME(6)  NULL,
    closed_reason                    VARCHAR(500) NULL,
    version                          BIGINT       NOT NULL DEFAULT 0,
    updated_at_utc                   DATETIME(6)  NOT NULL,
    PRIMARY KEY (transfer_id),
    UNIQUE KEY uk_asset_transfer_code (transfer_code),
    UNIQUE KEY uk_asset_transfer_open_asset (open_asset_lock_key),
    INDEX idx_at_asset_history (asset_id, requested_at_utc DESC, transfer_id DESC),
    INDEX idx_at_src_dept_status (source_department_id, status, transfer_id),
    INDEX idx_at_dst_dept_status (destination_department_id, status, transfer_id),
    INDEX idx_at_overdue (status, transfer_mode, expected_return_date),
    INDEX idx_at_src_custodian (source_custodian_user_id, status, transfer_id),
    INDEX idx_at_dst_custodian (destination_custodian_user_id, status, transfer_id),
    CONSTRAINT fk_at_asset
        FOREIGN KEY (asset_id) REFERENCES individual_asset (asset_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_src_dept
        FOREIGN KEY (source_department_id) REFERENCES department (department_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_dst_dept
        FOREIGN KEY (destination_department_id) REFERENCES department (department_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_src_loc
        FOREIGN KEY (source_location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_dst_loc
        FOREIGN KEY (destination_location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_src_cust
        FOREIGN KEY (source_custodian_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_dst_cust
        FOREIGN KEY (destination_custodian_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_ret_loc
        FOREIGN KEY (return_location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_conv_req_by
        FOREIGN KEY (conversion_requested_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_req_by
        FOREIGN KEY (requested_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_disp_by
        FOREIGN KEY (dispatched_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_acc_by
        FOREIGN KEY (accepted_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_ret_by
        FOREIGN KEY (returned_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_at_comp_by
        FOREIGN KEY (completed_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_at_transfer_mode
        CHECK (transfer_mode IN ('PERMANENT', 'TEMPORARY')),
    CONSTRAINT chk_at_orig_transfer_mode
        CHECK (original_transfer_mode IN ('PERMANENT', 'TEMPORARY')),
    CONSTRAINT chk_at_status
        CHECK (status IN ('REQUESTED', 'APPROVED', 'DISPATCHED', 'ACTIVE', 'RETURNED', 'COMPLETED', 'REJECTED', 'CANCELLED')),
    CONSTRAINT chk_at_return_condition
        CHECK (return_condition IS NULL OR return_condition IN ('NEW', 'GOOD', 'FAIR', 'DAMAGED', 'UNUSABLE')),
    CONSTRAINT chk_at_conv_status_enum
        CHECK (conversion_status IN ('NONE', 'PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT chk_at_version_non_neg
        CHECK (version >= 0),
    CONSTRAINT chk_at_distinct_depts
        CHECK (source_department_id <> destination_department_id),
    CONSTRAINT chk_at_expected_return
        CHECK (
            (original_transfer_mode = 'TEMPORARY' AND expected_return_date IS NOT NULL)
            OR
            (original_transfer_mode = 'PERMANENT' AND transfer_mode = 'PERMANENT' AND expected_return_date IS NULL)
        ),
    CONSTRAINT chk_at_mode_state_rules
        CHECK (
            transfer_mode = 'TEMPORARY'
            OR status NOT IN ('ACTIVE', 'RETURNED')
        ),
    CONSTRAINT chk_at_conversion_state
        CHECK (
            conversion_status = 'NONE'
            OR original_transfer_mode = 'TEMPORARY'
        ),
    CONSTRAINT chk_at_conversion_req_fields
        CHECK (
            conversion_status = 'NONE'
            OR (
                conversion_requested_by_user_id IS NOT NULL
                AND conversion_requested_by_person_id IS NOT NULL
                AND CHAR_LENGTH(TRIM(conversion_requested_by_person_id)) > 0
                AND conversion_requested_at_utc IS NOT NULL
            )
        ),
    CONSTRAINT chk_at_return_condition_state
        CHECK (
            status NOT IN ('RETURNED', 'COMPLETED')
            OR transfer_mode = 'PERMANENT'
            OR (
                return_condition IS NOT NULL
                AND return_location_id IS NOT NULL
                AND returned_by_user_id IS NOT NULL
                AND returned_at_utc IS NOT NULL
            )
        ),
    CONSTRAINT chk_at_conversion_approved
        CHECK (
            original_transfer_mode <> 'TEMPORARY'
            OR transfer_mode <> 'PERMANENT'
            OR (conversion_status = 'APPROVED' AND status = 'COMPLETED')
        )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS asset_transfer_approval (
    approval_id          BIGINT       NOT NULL AUTO_INCREMENT,
    transfer_id          BIGINT       NOT NULL,
    approval_phase       VARCHAR(32)  NOT NULL,
    required_party       VARCHAR(32)  NOT NULL,
    decision             VARCHAR(16)  NOT NULL,
    decided_by_user_id   BIGINT       NOT NULL,
    decided_by_person_id VARCHAR(64)  NOT NULL,
    decision_notes       VARCHAR(500) NULL,
    request_id           VARCHAR(64)  NOT NULL,
    decided_at_utc       DATETIME(6)  NOT NULL,
    PRIMARY KEY (approval_id),
    UNIQUE KEY uk_ata_phase_party (transfer_id, approval_phase, required_party),
    UNIQUE KEY uk_ata_phase_person (transfer_id, approval_phase, decided_by_person_id),
    INDEX idx_ata_decider (decided_by_user_id, decided_at_utc),
    CONSTRAINT fk_ata_transfer
        FOREIGN KEY (transfer_id) REFERENCES asset_transfer (transfer_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ata_decider
        FOREIGN KEY (decided_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_ata_phase
        CHECK (approval_phase IN ('INITIAL_TRANSFER', 'PERMANENT_CONVERSION')),
    CONSTRAINT chk_ata_party
        CHECK (required_party IN ('SENDING_DEPARTMENT', 'RECEIVING_DEPARTMENT', 'ASSET_MANAGER')),
    CONSTRAINT chk_ata_decision
        CHECK (decision IN ('APPROVE', 'REJECT')),
    CONSTRAINT chk_ata_reject_notes
        CHECK (decision <> 'REJECT' OR (decision_notes IS NOT NULL AND CHAR_LENGTH(TRIM(decision_notes)) > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS movement_and_custody_history (
    history_id               BIGINT       NOT NULL AUTO_INCREMENT,
    event_type               VARCHAR(40)  NOT NULL,
    asset_id                 BIGINT       NOT NULL,
    bulk_allocation_batch_id BIGINT       NULL,
    transfer_id              BIGINT       NULL,
    from_department_id       BIGINT       NULL,
    to_department_id         BIGINT       NULL,
    from_location_id         BIGINT       NOT NULL,
    to_location_id           BIGINT       NOT NULL,
    from_custodian_user_id   BIGINT       NULL,
    to_custodian_user_id     BIGINT       NULL,
    from_allocation_state    VARCHAR(32)  NOT NULL,
    to_allocation_state      VARCHAR(32)  NOT NULL,
    asset_condition_at_event VARCHAR(32)  NOT NULL,
    reason                   VARCHAR(500) NULL,
    acted_by_user_id         BIGINT       NOT NULL,
    acted_by_person_id       VARCHAR(64)  NOT NULL,
    request_id               VARCHAR(64)  NOT NULL,
    occurred_at_utc          DATETIME(6)  NOT NULL,
    PRIMARY KEY (history_id),
    INDEX idx_mch_asset_timeline (asset_id, occurred_at_utc DESC, history_id DESC),
    INDEX idx_mch_transfer (transfer_id, history_id ASC),
    INDEX idx_mch_batch (bulk_allocation_batch_id, history_id ASC),
    INDEX idx_mch_custodians (to_custodian_user_id, occurred_at_utc DESC),
    INDEX idx_mch_request_id (request_id),
    CONSTRAINT fk_mch_asset
        FOREIGN KEY (asset_id) REFERENCES individual_asset (asset_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mch_batch
        FOREIGN KEY (bulk_allocation_batch_id) REFERENCES bulk_allocation_batch (batch_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mch_transfer
        FOREIGN KEY (transfer_id) REFERENCES asset_transfer (transfer_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mch_from_dept
        FOREIGN KEY (from_department_id) REFERENCES department (department_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mch_to_dept
        FOREIGN KEY (to_department_id) REFERENCES department (department_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mch_from_loc
        FOREIGN KEY (from_location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mch_to_loc
        FOREIGN KEY (to_location_id) REFERENCES location (location_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mch_from_cust
        FOREIGN KEY (from_custodian_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mch_to_cust
        FOREIGN KEY (to_custodian_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_mch_actor
        FOREIGN KEY (acted_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_mch_event_type
        CHECK (event_type IN (
            'CENTRAL_POOL_ALLOCATION', 'BULK_ALLOCATION', 'LOCATION_MOVE',
            'CUSTODIAN_ASSIGNED', 'CUSTODIAN_CHANGED', 'CUSTODIAN_REMOVED',
            'TRANSFER_DISPATCHED', 'TRANSFER_ACCEPTED', 'TRANSFER_RETURN_RECEIVED',
            'TRANSFER_RETURN_CLOSED', 'TRANSFER_CONVERTED_PERMANENT'
        )),
    CONSTRAINT chk_mch_from_alloc_state
        CHECK (from_allocation_state IN ('UNALLOCATED', 'ALLOCATED', 'RESERVED')),
    CONSTRAINT chk_mch_to_alloc_state
        CHECK (to_allocation_state IN ('UNALLOCATED', 'ALLOCATED', 'RESERVED')),
    CONSTRAINT chk_mch_condition
        CHECK (asset_condition_at_event IN ('NEW', 'GOOD', 'FAIR', 'DAMAGED', 'UNUSABLE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Attach forward FK from V7.quantity_stock_ledger.bulk_allocation_batch_id to V8.bulk_allocation_batch
ALTER TABLE quantity_stock_ledger
    ADD INDEX idx_qsl_bulk_batch (bulk_allocation_batch_id),
    ADD CONSTRAINT fk_qsl_bulk_batch
        FOREIGN KEY (bulk_allocation_batch_id) REFERENCES bulk_allocation_batch (batch_id) ON DELETE RESTRICT;
