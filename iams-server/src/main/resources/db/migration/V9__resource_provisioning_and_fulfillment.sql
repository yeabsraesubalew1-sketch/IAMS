-- M06 Resource Provisioning & Fulfillment Migration
-- Strictly sequential after V1-V8 (Flyway outOfOrder = false).
-- Preserves V1-V8 untouched and attaches forward FK fk_acq_line_prov_req_line onto V4.acquisition_line.

-- 1. Seed M06 global default policy settings into existing V3.system_policy (preserving V3 PK design).
INSERT INTO system_policy (policy_key, scope_type, scope_id, numeric_value, updated_by_user_id, updated_at_utc)
VALUES
    ('PROVISION_DEFAULT_RESERVATION_DAYS', 'GLOBAL', NULL, 7, NULL, UTC_TIMESTAMP(6)),
    ('PROVISION_MAX_RESERVATION_EXTENSIONS', 'GLOBAL', NULL, 2, NULL, UTC_TIMESTAMP(6)),
    ('PROVISION_MAX_EXTENSION_DAYS', 'GLOBAL', NULL, 7, NULL, UTC_TIMESTAMP(6))
ON DUPLICATE KEY UPDATE policy_key = VALUES(policy_key);

-- 2. Non-login system scheduler actor row for truthful FK attribution during FR-PRV-07 automated expiry.
-- Kept DEACTIVATED with zero credentials and zero roles so login and human RBAC are impossible.
INSERT INTO user_account (
    institutional_person_id,
    institutional_person_id_canonical,
    username,
    username_canonical,
    email,
    email_canonical,
    display_name,
    account_status,
    auth_version,
    created_at_utc,
    updated_at_utc
)
VALUES (
    'SYSTEM-SCHEDULER',
    'SYSTEM-SCHEDULER',
    '__iams_system_scheduler__',
    '__iams_system_scheduler__',
    'system-scheduler@internal.invalid',
    'system-scheduler@internal.invalid',
    'System Scheduler (Non-Login)',
    'DEACTIVATED',
    1,
    UTC_TIMESTAMP(6),
    UTC_TIMESTAMP(6)
)
ON DUPLICATE KEY UPDATE username = VALUES(username);

-- 3. Atomic code sequence generator (PRV-YYYY-NNNN, RSV-YYYY-NNNN, FUL-YYYY-NNNN).
CREATE TABLE IF NOT EXISTS m06_code_sequence (
    sequence_kind VARCHAR(16) NOT NULL,
    sequence_year INT         NOT NULL,
    next_number   BIGINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (sequence_kind, sequence_year),
    CONSTRAINT chk_m06_seq_kind CHECK (sequence_kind IN ('REQUEST', 'RESERVATION', 'FULFILLMENT')),
    CONSTRAINT chk_m06_seq_year CHECK (sequence_year BETWEEN 2020 AND 2999),
    CONSTRAINT chk_m06_seq_next CHECK (next_number >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4. Per-category reservation policy overrides (V3.system_policy PK only allows one row per policy_key).
CREATE TABLE IF NOT EXISTS provision_policy_override (
    category_id                BIGINT      NOT NULL,
    default_reservation_days   INT         NULL,
    max_reservation_extensions INT         NULL,
    max_extension_days         INT         NULL,
    updated_by_user_id         BIGINT      NOT NULL,
    updated_at_utc             DATETIME(6) NOT NULL,
    PRIMARY KEY (category_id),
    CONSTRAINT fk_ppo_category
        FOREIGN KEY (category_id) REFERENCES asset_category (category_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ppo_updated_by
        FOREIGN KEY (updated_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_ppo_default_days
        CHECK (default_reservation_days IS NULL OR default_reservation_days BETWEEN 1 AND 30),
    CONSTRAINT chk_ppo_max_ext
        CHECK (max_reservation_extensions IS NULL OR max_reservation_extensions BETWEEN 0 AND 5),
    CONSTRAINT chk_ppo_max_ext_days
        CHECK (max_extension_days IS NULL OR max_extension_days BETWEEN 1 AND 30)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5. Provision request header (independent Approval State & Fulfillment State).
CREATE TABLE IF NOT EXISTS provision_request (
    request_id                BIGINT        NOT NULL AUTO_INCREMENT,
    request_code              VARCHAR(64)   NOT NULL,
    primary_department_id     BIGINT        NOT NULL,
    linked_parent_request_id  BIGINT        NULL,
    copied_from_request_id    BIGINT        NULL,
    title                     VARCHAR(200)  NOT NULL,
    justification             VARCHAR(1000) NOT NULL,
    approval_state            VARCHAR(32)   NOT NULL DEFAULT 'DRAFT',
    fulfillment_state         VARCHAR(32)   NOT NULL DEFAULT 'NOT_STARTED',
    approval_cycle            INT           NOT NULL DEFAULT 1,
    requester_user_id         BIGINT        NOT NULL,
    requester_person_id       VARCHAR(64)   NOT NULL,
    stage1_approver_user_id   BIGINT        NULL,
    stage1_approver_person_id VARCHAR(64)   NULL,
    stage1_decided_at_utc     DATETIME(6)   NULL,
    stage2_approver_user_id   BIGINT        NULL,
    stage2_approver_person_id VARCHAR(64)   NULL,
    stage2_decided_at_utc     DATETIME(6)   NULL,
    clarification_reason      VARCHAR(500)  NULL,
    rejection_reason          VARCHAR(500)  NULL,
    cancellation_reason       VARCHAR(500)  NULL,
    priority_rank             INT           NULL,
    priority_justification    VARCHAR(500)  NULL,
    prioritized_by_user_id    BIGINT        NULL,
    prioritized_at_utc        DATETIME(6)   NULL,
    submitted_at_utc          DATETIME(6)   NULL,
    cancelled_by_user_id      BIGINT        NULL,
    cancelled_at_utc          DATETIME(6)   NULL,
    version                   BIGINT        NOT NULL DEFAULT 0,
    created_at_utc            DATETIME(6)   NOT NULL,
    updated_at_utc            DATETIME(6)   NOT NULL,
    PRIMARY KEY (request_id),
    UNIQUE KEY uk_prv_req_code (request_code),
    INDEX idx_prv_req_dept_state (primary_department_id, approval_state, request_id),
    INDEX idx_prv_req_state_fulf (approval_state, fulfillment_state, request_id),
    INDEX idx_prv_req_requester (requester_user_id, created_at_utc DESC),
    INDEX idx_prv_req_linked_parent (linked_parent_request_id),
    INDEX idx_prv_req_copied_from (copied_from_request_id),
    INDEX idx_prv_req_priority (approval_state, priority_rank, request_id),
    CONSTRAINT fk_pr_dept
        FOREIGN KEY (primary_department_id) REFERENCES department (department_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pr_linked_parent
        FOREIGN KEY (linked_parent_request_id) REFERENCES provision_request (request_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pr_copied_from
        FOREIGN KEY (copied_from_request_id) REFERENCES provision_request (request_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pr_requester
        FOREIGN KEY (requester_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pr_s1_approver
        FOREIGN KEY (stage1_approver_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pr_s2_approver
        FOREIGN KEY (stage2_approver_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pr_prioritized_by
        FOREIGN KEY (prioritized_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pr_cancelled_by
        FOREIGN KEY (cancelled_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_pr_approval_state CHECK (
        approval_state IN (
            'DRAFT', 'SUBMITTED', 'DEPARTMENT_REVIEW', 'ASSET_REVIEW',
            'NEEDS_CLARIFICATION', 'REJECTED', 'APPROVED', 'PARTIALLY_APPROVED', 'CANCELLED'
        )
    ),
    CONSTRAINT chk_pr_fulfillment_state CHECK (
        fulfillment_state IN (
            'NOT_STARTED', 'PARTIALLY_FULFILLED', 'FULFILLED', 'PARTIALLY_CANCELLED', 'CANCELLED'
        )
    ),
    CONSTRAINT chk_pr_cycle CHECK (approval_cycle >= 1),
    CONSTRAINT chk_pr_version CHECK (version >= 0),
    CONSTRAINT chk_pr_priority CHECK (
        (priority_rank IS NULL AND priority_justification IS NULL AND prioritized_by_user_id IS NULL AND prioritized_at_utc IS NULL)
        OR (priority_rank >= 1 AND priority_justification IS NOT NULL AND CHAR_LENGTH(TRIM(priority_justification)) > 0
            AND prioritized_by_user_id IS NOT NULL AND prioritized_at_utc IS NOT NULL)
    ),
    CONSTRAINT chk_pr_s1_pair CHECK (
        (stage1_approver_user_id IS NULL AND stage1_approver_person_id IS NULL AND stage1_decided_at_utc IS NULL)
        OR (stage1_approver_user_id IS NOT NULL AND stage1_approver_person_id IS NOT NULL
            AND CHAR_LENGTH(TRIM(stage1_approver_person_id)) > 0 AND stage1_decided_at_utc IS NOT NULL)
    ),
    CONSTRAINT chk_pr_s2_pair CHECK (
        (stage2_approver_user_id IS NULL AND stage2_approver_person_id IS NULL AND stage2_decided_at_utc IS NULL)
        OR (stage2_approver_user_id IS NOT NULL AND stage2_approver_person_id IS NOT NULL
            AND CHAR_LENGTH(TRIM(stage2_approver_person_id)) > 0 AND stage2_decided_at_utc IS NOT NULL)
    ),
    CONSTRAINT chk_pr_sod_s1 CHECK (
        stage1_approver_user_id IS NULL
        OR (stage1_approver_person_id IS NOT NULL
            AND stage1_approver_user_id <> requester_user_id
            AND stage1_approver_person_id <> requester_person_id)
    ),
    CONSTRAINT chk_pr_sod_s2 CHECK (
        stage2_approver_user_id IS NULL
        OR (stage2_approver_person_id IS NOT NULL
            AND stage1_approver_user_id IS NOT NULL
            AND stage1_approver_person_id IS NOT NULL
            AND stage2_approver_user_id <> requester_user_id
            AND stage2_approver_person_id <> requester_person_id
            AND stage2_approver_user_id <> stage1_approver_user_id
            AND stage2_approver_person_id <> stage1_approver_person_id)
    ),
    CONSTRAINT chk_pr_reasons CHECK (
        (approval_state <> 'NEEDS_CLARIFICATION' OR (clarification_reason IS NOT NULL AND CHAR_LENGTH(TRIM(clarification_reason)) > 0))
        AND (approval_state <> 'REJECTED' OR (rejection_reason IS NOT NULL AND CHAR_LENGTH(TRIM(rejection_reason)) > 0))
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6. Multi-line detail, proposed Asset Type resolution & canonical quantity accounting.
CREATE TABLE IF NOT EXISTS provision_request_line (
    provision_request_line_id   BIGINT       NOT NULL AUTO_INCREMENT,
    request_id                  BIGINT       NOT NULL,
    line_number                 INT          NOT NULL,
    is_removed                  TINYINT(1)   NOT NULL DEFAULT 0,
    line_kind                   VARCHAR(24)  NOT NULL,
    asset_type_id               BIGINT       NULL,
    proposed_category_id        BIGINT       NULL,
    proposed_type_name          VARCHAR(150) NULL,
    proposed_manufacturer       VARCHAR(120) NULL,
    proposed_model              VARCHAR(120) NULL,
    proposed_inventory_mode     VARCHAR(32)  NULL,
    proposed_specifications     VARCHAR(500) NULL,
    proposed_type_status        VARCHAR(32)  NOT NULL DEFAULT 'NOT_APPLICABLE',
    proposal_resolved_by_user_id BIGINT      NULL,
    proposal_resolved_at_utc    DATETIME(6)  NULL,
    proposal_resolution_notes   VARCHAR(500) NULL,
    requested_quantity          INT          NOT NULL,
    approved_quantity           INT          NOT NULL DEFAULT 0,
    reserved_quantity           INT          NOT NULL DEFAULT 0,
    fulfilled_quantity          INT          NOT NULL DEFAULT 0,
    cancelled_quantity          INT          NOT NULL DEFAULT 0,
    remaining_quantity          INT          GENERATED ALWAYS AS (approved_quantity - fulfilled_quantity - cancelled_quantity) STORED,
    line_fulfillment_state      VARCHAR(32)  NOT NULL DEFAULT 'NOT_STARTED',
    line_notes                  VARCHAR(500) NULL,
    created_at_utc              DATETIME(6)  NOT NULL,
    updated_at_utc              DATETIME(6)  NOT NULL,
    PRIMARY KEY (provision_request_line_id),
    UNIQUE KEY uk_prl_req_line_num (request_id, line_number),
    UNIQUE KEY uk_prl_req_line_pair (request_id, provision_request_line_id),
    INDEX idx_prl_req_active (request_id, is_removed, line_number),
    INDEX idx_prl_asset_type (asset_type_id),
    INDEX idx_prl_proposal_status (proposed_type_status, request_id),
    CONSTRAINT fk_prl_request
        FOREIGN KEY (request_id) REFERENCES provision_request (request_id) ON DELETE RESTRICT,
    CONSTRAINT fk_prl_asset_type
        FOREIGN KEY (asset_type_id) REFERENCES asset_type (asset_type_id) ON DELETE RESTRICT,
    CONSTRAINT fk_prl_prop_cat
        FOREIGN KEY (proposed_category_id) REFERENCES asset_category (category_id) ON DELETE RESTRICT,
    CONSTRAINT fk_prl_prop_res_by
        FOREIGN KEY (proposal_resolved_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_prl_line_num CHECK (line_number >= 1),
    CONSTRAINT chk_prl_removed CHECK (is_removed IN (0, 1)),
    CONSTRAINT chk_prl_kind CHECK (line_kind IN ('CATALOGUE_TYPE', 'PROPOSED_TYPE')),
    CONSTRAINT chk_prl_prop_mode CHECK (
        proposed_inventory_mode IS NULL OR proposed_inventory_mode IN ('INDIVIDUALLY_TRACKED', 'QUANTITY_TRACKED')
    ),
    CONSTRAINT chk_prl_prop_status CHECK (
        proposed_type_status IN (
            'NOT_APPLICABLE', 'PENDING_REVIEW', 'CREATED_NEW_TYPE',
            'MAPPED_EXISTING_TYPE', 'RETURNED_FOR_CLARIFICATION', 'REJECTED'
        )
    ),
    CONSTRAINT chk_prl_qty_non_neg CHECK (
        requested_quantity >= 1
        AND approved_quantity >= 0
        AND approved_quantity <= requested_quantity
        AND reserved_quantity >= 0
        AND fulfilled_quantity >= 0
        AND cancelled_quantity >= 0
    ),
    CONSTRAINT chk_prl_qty_totals CHECK (fulfilled_quantity + cancelled_quantity <= approved_quantity),
    CONSTRAINT chk_prl_reserved_bounds CHECK (
        reserved_quantity <= (approved_quantity - fulfilled_quantity - cancelled_quantity)
    ),
    CONSTRAINT chk_prl_fulf_state CHECK (
        line_fulfillment_state IN (
            'NOT_STARTED', 'PARTIALLY_FULFILLED', 'FULFILLED', 'PARTIALLY_CANCELLED', 'CANCELLED'
        )
    ),
    CONSTRAINT chk_prl_kind_status CHECK (
        (line_kind = 'CATALOGUE_TYPE' AND asset_type_id IS NOT NULL AND proposed_type_status = 'NOT_APPLICABLE')
        OR (line_kind = 'PROPOSED_TYPE'
            AND proposed_type_status IN ('PENDING_REVIEW', 'CREATED_NEW_TYPE', 'MAPPED_EXISTING_TYPE', 'RETURNED_FOR_CLARIFICATION', 'REJECTED')
            AND proposed_type_name IS NOT NULL AND CHAR_LENGTH(TRIM(proposed_type_name)) > 0)
    ),
    CONSTRAINT chk_prl_resolved_fk CHECK (
        proposed_type_status NOT IN ('CREATED_NEW_TYPE', 'MAPPED_EXISTING_TYPE')
        OR (asset_type_id IS NOT NULL AND proposal_resolved_by_user_id IS NOT NULL AND proposal_resolved_at_utc IS NOT NULL)
    ),
    CONSTRAINT chk_prl_unresolved_null_type CHECK (
        line_kind <> 'PROPOSED_TYPE'
        OR proposed_type_status IN ('CREATED_NEW_TYPE', 'MAPPED_EXISTING_TYPE')
        OR asset_type_id IS NULL
    ),
    CONSTRAINT chk_prl_removed_zero_qty CHECK (
        is_removed = 0
        OR (approved_quantity = 0 AND reserved_quantity = 0 AND fulfilled_quantity = 0 AND cancelled_quantity = 0)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 7. Append-only approval & cycle history with DB-level person SoD uniqueness.
CREATE TABLE IF NOT EXISTS provision_approval_history (
    approval_history_id       BIGINT       NOT NULL AUTO_INCREMENT,
    request_id                BIGINT       NOT NULL,
    approval_cycle            INT          NOT NULL,
    action_slot               VARCHAR(32)  NOT NULL,
    line_id                   BIGINT       NULL,
    decision                  VARCHAR(32)  NOT NULL,
    actor_user_id             BIGINT       NOT NULL,
    actor_person_id           VARCHAR(64)  NOT NULL,
    from_state                VARCHAR(32)  NULL,
    to_state                  VARCHAR(32)  NOT NULL,
    reason                    VARCHAR(500) NULL,
    request_id_corr           VARCHAR(64)  NOT NULL,
    occurred_at_utc           DATETIME(6)  NOT NULL,
    decision_stage_slot_key   VARCHAR(32)  GENERATED ALWAYS AS (
        CASE WHEN action_slot IN ('STAGE1_DECISION', 'STAGE2_DECISION') THEN action_slot ELSE NULL END
    ) STORED,
    decision_stage_person_key VARCHAR(64)  GENERATED ALWAYS AS (
        CASE WHEN action_slot IN ('STAGE1_DECISION', 'STAGE2_DECISION') THEN actor_person_id ELSE NULL END
    ) STORED,
    PRIMARY KEY (approval_history_id),
    UNIQUE KEY uk_pah_cycle_stage_slot (request_id, approval_cycle, decision_stage_slot_key),
    UNIQUE KEY uk_pah_cycle_stage_person (request_id, approval_cycle, decision_stage_person_key),
    INDEX idx_pah_request_time (request_id, occurred_at_utc ASC, approval_history_id ASC),
    CONSTRAINT fk_pah_request
        FOREIGN KEY (request_id) REFERENCES provision_request (request_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pah_line
        FOREIGN KEY (line_id) REFERENCES provision_request_line (provision_request_line_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pah_actor
        FOREIGN KEY (actor_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_pah_cycle CHECK (approval_cycle >= 1),
    CONSTRAINT chk_pah_slot CHECK (
        action_slot IN (
            'SUBMIT', 'RESUBMIT', 'STAGE1_DECISION', 'STAGE2_DECISION',
            'PROPOSAL_RESOLUTION', 'PRIORITY_SET', 'PRE_APPROVAL_CANCEL', 'POST_APPROVAL_CANCEL'
        )
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 8. Time-bounded Central Pool inventory reservations.
CREATE TABLE IF NOT EXISTS provision_reservation (
    reservation_id              BIGINT       NOT NULL AUTO_INCREMENT,
    reservation_code            VARCHAR(64)  NOT NULL,
    request_id                  BIGINT       NOT NULL,
    provision_request_line_id   BIGINT       NOT NULL,
    reservation_kind            VARCHAR(24)  NOT NULL,
    source_bucket_id            BIGINT       NULL,
    reserved_quantity           INT          NOT NULL,
    fulfilled_quantity          INT          NOT NULL DEFAULT 0,
    released_quantity           INT          NOT NULL DEFAULT 0,
    state                       VARCHAR(24)  NOT NULL DEFAULT 'ACTIVE',
    policy_duration_days        INT          NOT NULL,
    max_extensions_snapshot     INT          NOT NULL,
    max_extension_days_snapshot INT          NOT NULL,
    extension_count             INT          NOT NULL DEFAULT 0,
    expires_at_utc              DATETIME(6)  NOT NULL,
    reserved_by_user_id         BIGINT       NOT NULL,
    reserved_at_utc             DATETIME(6)  NOT NULL,
    closed_at_utc               DATETIME(6)  NULL,
    close_reason                VARCHAR(500) NULL,
    version                     BIGINT       NOT NULL DEFAULT 0,
    updated_at_utc              DATETIME(6)  NOT NULL,
    PRIMARY KEY (reservation_id),
    UNIQUE KEY uk_prv_res_code (reservation_code),
    UNIQUE KEY uk_prv_res_req_line_triple (reservation_id, request_id, provision_request_line_id),
    INDEX idx_prv_res_expiry (state, expires_at_utc, reservation_id),
    INDEX idx_prv_res_line_state (provision_request_line_id, state, reservation_id),
    INDEX idx_prv_res_request (request_id, state),
    INDEX idx_prv_res_bucket (source_bucket_id, state),
    CONSTRAINT fk_pr_res_req_line
        FOREIGN KEY (request_id, provision_request_line_id)
        REFERENCES provision_request_line (request_id, provision_request_line_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pr_res_bucket
        FOREIGN KEY (source_bucket_id) REFERENCES quantity_stock_bucket (bucket_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pr_res_by
        FOREIGN KEY (reserved_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_pr_res_kind CHECK (reservation_kind IN ('INDIVIDUAL_ASSETS', 'QUANTITY_STOCK')),
    CONSTRAINT chk_pr_res_state CHECK (
        state IN ('ACTIVE', 'EXTENDED', 'PARTIALLY_FULFILLED', 'FULFILLED', 'EXPIRED', 'CANCELLED')
    ),
    CONSTRAINT chk_pr_res_qty CHECK (
        reserved_quantity >= 1
        AND fulfilled_quantity >= 0
        AND released_quantity >= 0
        AND (fulfilled_quantity + released_quantity <= reserved_quantity)
    ),
    CONSTRAINT chk_pr_res_bucket_kind CHECK (
        (reservation_kind = 'QUANTITY_STOCK' AND source_bucket_id IS NOT NULL)
        OR (reservation_kind = 'INDIVIDUAL_ASSETS' AND source_bucket_id IS NULL)
    ),
    CONSTRAINT chk_pr_res_ext CHECK (
        extension_count >= 0 AND extension_count <= max_extensions_snapshot
        AND policy_duration_days BETWEEN 1 AND 30
        AND max_extensions_snapshot BETWEEN 0 AND 5
        AND max_extension_days_snapshot BETWEEN 1 AND 30
    ),
    CONSTRAINT chk_pr_res_version CHECK (version >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 9. Per-asset reservation exclusivity items.
CREATE TABLE IF NOT EXISTS provision_reservation_item (
    reservation_item_id   BIGINT      NOT NULL AUTO_INCREMENT,
    reservation_id        BIGINT      NOT NULL,
    asset_id              BIGINT      NOT NULL,
    item_state            VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    active_asset_lock_key BIGINT      GENERATED ALWAYS AS (
        CASE WHEN item_state = 'ACTIVE' THEN asset_id ELSE NULL END
    ) STORED,
    updated_at_utc        DATETIME(6) NOT NULL,
    PRIMARY KEY (reservation_item_id),
    UNIQUE KEY uk_prv_res_item_active_asset (active_asset_lock_key),
    UNIQUE KEY uk_prv_res_item_pair (reservation_id, asset_id),
    INDEX idx_prv_res_item_res_state (reservation_id, item_state, asset_id),
    CONSTRAINT fk_pri_res
        FOREIGN KEY (reservation_id) REFERENCES provision_reservation (reservation_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pri_asset
        FOREIGN KEY (asset_id) REFERENCES individual_asset (asset_id) ON DELETE RESTRICT,
    CONSTRAINT chk_pri_state CHECK (
        item_state IN ('ACTIVE', 'FULFILLED', 'RELEASED_EXPIRED', 'RELEASED_CANCELLED')
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 10. Append-only reservation extension log.
CREATE TABLE IF NOT EXISTS provision_reservation_extension (
    extension_id            BIGINT       NOT NULL AUTO_INCREMENT,
    reservation_id          BIGINT       NOT NULL,
    extension_sequence      INT          NOT NULL,
    previous_expires_at_utc DATETIME(6)  NOT NULL,
    new_expires_at_utc      DATETIME(6)  NOT NULL,
    days_added              INT          NOT NULL,
    reason                  VARCHAR(500) NOT NULL,
    extended_by_user_id     BIGINT       NOT NULL,
    extended_at_utc         DATETIME(6)  NOT NULL,
    PRIMARY KEY (extension_id),
    UNIQUE KEY uk_pre_res_seq (reservation_id, extension_sequence),
    CONSTRAINT fk_pre_res
        FOREIGN KEY (reservation_id) REFERENCES provision_reservation (reservation_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pre_by
        FOREIGN KEY (extended_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_pre_seq CHECK (extension_sequence >= 1),
    CONSTRAINT chk_pre_days CHECK (days_added >= 1),
    CONSTRAINT chk_pre_times CHECK (new_expires_at_utc > previous_expires_at_utc)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 11. Append-only staged fulfillment accounting.
CREATE TABLE IF NOT EXISTS provision_fulfillment (
    fulfillment_id            BIGINT       NOT NULL AUTO_INCREMENT,
    fulfillment_code          VARCHAR(64)  NOT NULL,
    request_id                BIGINT       NOT NULL,
    provision_request_line_id BIGINT       NOT NULL,
    reservation_id            BIGINT       NULL,
    fulfillment_channel       VARCHAR(32)  NOT NULL,
    bulk_allocation_batch_id  BIGINT       NULL,
    transfer_id               BIGINT       NULL,
    quantity_fulfilled        INT          NOT NULL,
    notes                     VARCHAR(500) NULL,
    fulfilled_by_user_id      BIGINT       NOT NULL,
    fulfilled_by_person_id    VARCHAR(64)  NOT NULL,
    request_id_corr           VARCHAR(64)  NOT NULL,
    fulfilled_at_utc          DATETIME(6)  NOT NULL,
    PRIMARY KEY (fulfillment_id),
    UNIQUE KEY uk_prv_ful_code (fulfillment_code),
    INDEX idx_pf_line (provision_request_line_id, fulfilled_at_utc DESC),
    INDEX idx_pf_res (reservation_id),
    INDEX idx_pf_batch (bulk_allocation_batch_id),
    CONSTRAINT fk_pf_req_line
        FOREIGN KEY (request_id, provision_request_line_id)
        REFERENCES provision_request_line (request_id, provision_request_line_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pf_res_req_line
        FOREIGN KEY (reservation_id, request_id, provision_request_line_id)
        REFERENCES provision_reservation (reservation_id, request_id, provision_request_line_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pf_batch
        FOREIGN KEY (bulk_allocation_batch_id) REFERENCES bulk_allocation_batch (batch_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pf_transfer
        FOREIGN KEY (transfer_id) REFERENCES asset_transfer (transfer_id) ON DELETE RESTRICT,
    CONSTRAINT fk_pf_by
        FOREIGN KEY (fulfilled_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    CONSTRAINT chk_pf_channel CHECK (
        fulfillment_channel IN ('CENTRAL_POOL_ALLOCATION', 'INTERDEPARTMENTAL_TRANSFER')
    ),
    CONSTRAINT chk_pf_qty CHECK (quantity_fulfilled >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 12. Forward FK from M03 V4.acquisition_line onto M06 provision_request_line.
-- Index idx_acq_line_prov_req_line already exists in V4.
ALTER TABLE acquisition_line
    ADD CONSTRAINT fk_acq_line_prov_req_line
        FOREIGN KEY (originating_provision_request_line_id)
        REFERENCES provision_request_line (provision_request_line_id)
        ON DELETE RESTRICT;
