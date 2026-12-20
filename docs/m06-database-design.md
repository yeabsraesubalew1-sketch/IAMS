# IAMS — M06 Database Design
## Schema, Constraints, Indexes, Grants, Migration Sequencing & Lock Hierarchy (`V9`)

> **DOCUMENT STATUS: PROPOSED — NOT OWNER-APPROVED**  
> This document proposes schema changes for a **future** migration `V9__resource_provisioning_and_fulfillment.sql`. Do **not** create `V9` or modify `V1`–`V8` or `infrastructure/mysql/02-grant-runtime-privileges.sql` until owner approval is granted.

**Project:** Institutional Asset Management System (IAMS), Release 1.0 — Debre Berhan University  
**Proposed Module:** `M06 — Resource Provisioning & Fulfillment`  
**Proposed Migration File:** `iams-server/src/main/resources/db/migration/V9__resource_provisioning_and_fulfillment.sql`  
**Database Engine:** MySQL 8.0+ (`InnoDB`, `utf8mb4`, `utf8mb4_unicode_ci`, UTC `DATETIME(6)`)  
**Existing Preserved Migrations (`V1`–`V8`, Strictly Unmodified; Flyway `outOfOrder = false`):**
`V1__init_infrastructure.sql`, `V2__organization_and_locations.sql`, `V3__auth_and_users.sql`, `V4__asset_catalogue_and_acquisitions.sql`, `V5__inventory_scope_category_integration.sql`, `V6__location_custodian_integration.sql`, `V7__inventory_state_and_stock_ledger.sql`, `V8__allocations_transfers_and_movements.sql`.

---

## 1. Entity Ownership & Lifecycle Matrix

| Table (`V9` Proposed) | Mutable vs. Append-Only | Runtime Privileges (`iams_runtime`) | Retention |
|---|---|---|---|
| `m06_code_sequence` | Mutable (row-locked counter) | `SELECT, INSERT, UPDATE` | Permanent |
| `provision_policy_override` | Mutable (Admin config) | `SELECT, INSERT, UPDATE` | Permanent (audit history in `audit_log`) |
| `provision_request` | Mutable (whitelisted transitions + `version`) | `SELECT, INSERT, UPDATE` | >= 7 yrs post-closure / permanent |
| `provision_request_line` | Mutable (Draft/Proposal/Accounting only; soft-remove per `OD-M06-15`) | `SELECT, INSERT, UPDATE` *(no `DELETE` under Option A)* | >= 7 yrs / permanent |
| `provision_approval_history` | **Append-only** | `SELECT, INSERT` | >= 7 yrs / permanent |
| `provision_reservation` | Mutable (whitelisted transitions + `version`) | `SELECT, INSERT, UPDATE` | >= 7 yrs / permanent |
| `provision_reservation_item` | Mutable (whitelisted `ACTIVE -> FULFILLED/RELEASED` release key flip) | `SELECT, INSERT, UPDATE` | >= 7 yrs / permanent |
| `provision_reservation_extension` | **Append-only** | `SELECT, INSERT` | >= 7 yrs / permanent |
| `provision_fulfillment` | **Append-only** | `SELECT, INSERT` | >= 7 yrs / permanent |
| `provision_notification` *(conditional on `OD-M06-16` Option A)* | Mutable (`acknowledged_at_utc` only) | `SELECT, INSERT, UPDATE` | 1 yr post-ack / unread retained (SRS §6.1) |

**Zero `DELETE` grants** on any M06 business table (`NFR-INT-03`, matching M02–M05). Zero direct writes by M06 to M01–M05 tables!

---

## 2. Proposed `V9` Table Definitions

### 2.1 `m06_code_sequence` (Atomic Code Generator)
Mirrors M03 `acquisition_code_sequence` and M05 `m05_code_sequence`. Generates `PRV-YYYY-NNNN`, `RSV-YYYY-NNNN`, and `FUL-YYYY-NNNN` (`OD-M06-15`).

| Column | Type & Nullability | Constraints |
|---|---|---|
| `sequence_kind` | `VARCHAR(16) NOT NULL` | `CHECK (sequence_kind IN ('REQUEST', 'RESERVATION', 'FULFILLMENT'))` |
| `sequence_year` | `INT NOT NULL` | `CHECK (sequence_year BETWEEN 2020 AND 2999)` |
| `next_number` | `BIGINT NOT NULL DEFAULT 1` | `CHECK (next_number >= 1)` |

**PK:** `PRIMARY KEY (sequence_kind, sequence_year)`.

### 2.2 Global Policy Seed (`V3.system_policy`) & `provision_policy_override` (`OD-M06-07`)

> [!IMPORTANT]
> **`V3.system_policy` PK Limitation Discovered in Source Inspection:** `V3__auth_and_users.sql` defines `PRIMARY KEY (policy_key)` alone — it **cannot** store multiple `CATEGORY`-scoped rows for the same `policy_key`. Therefore `V9` seeds 3 global rows into `system_policy` (leaving `V3` untouched) and creates `provision_policy_override` for per-category overrides (`OD-M06-07` Option A):

**Seeded `V3.system_policy` Global Rows (idempotent `INSERT ... ON DUPLICATE KEY UPDATE`):**
- `('PROVISION_DEFAULT_RESERVATION_DAYS', 'GLOBAL', NULL, 7, NULL, UTC_TIMESTAMP(6))` (allowed range `1..30`)
- `('PROVISION_MAX_RESERVATION_EXTENSIONS', 'GLOBAL', NULL, 2, NULL, UTC_TIMESTAMP(6))` (allowed range `0..5`)
- `('PROVISION_MAX_EXTENSION_DAYS', 'GLOBAL', NULL, 7, NULL, UTC_TIMESTAMP(6))` (allowed range `1..30`)

**`provision_policy_override`:**

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `category_id` | `BIGINT NOT NULL` | `PRIMARY KEY`; `FK fk_ppo_category -> asset_category(category_id) ON DELETE RESTRICT` |
| `default_reservation_days` | `INT NULL` | `CHECK (default_reservation_days IS NULL OR default_reservation_days BETWEEN 1 AND 30)` |
| `max_reservation_extensions` | `INT NULL` | `CHECK (max_reservation_extensions IS NULL OR max_reservation_extensions BETWEEN 0 AND 5)` |
| `max_extension_days` | `INT NULL` | `CHECK (max_extension_days IS NULL OR max_extension_days BETWEEN 1 AND 30)` |
| `updated_by_user_id` | `BIGINT NOT NULL` | `FK fk_ppo_updated_by -> user_account(user_id) ON DELETE RESTRICT` |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC timestamp |

### 2.3 Optional System Scheduler Account Seed (`OD-M06-06` Option A)
*Applied **only** if owner approves `OD-M06-06` Option A:*
- `INSERT INTO user_account (institutional_person_id, institutional_person_id_canonical, username, username_canonical, email, email_canonical, display_name, account_status, auth_version, created_at_utc, updated_at_utc) VALUES ('SYSTEM-SCHEDULER', 'SYSTEM-SCHEDULER', '__iams_system_scheduler__', '__iams_system_scheduler__', 'system-scheduler@internal.invalid', 'system-scheduler@internal.invalid', 'System Scheduler (Non-Login)', 'DEACTIVATED', 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));`
- Zero row in `user_credential`, zero roles in `user_role_assignment`, zero login capability, satisfies `NOT NULL` FKs on `V7.individual_asset.updated_by_user_id` and `V7.quantity_stock_ledger.acted_by_user_id` while `audit_log` records `actor_type = 'SYSTEM'`.

### 2.4 `provision_request` (Request Header & Approval/Fulfillment Lifecycles)

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `request_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `request_code` | `VARCHAR(64) NOT NULL` | `UNIQUE KEY uk_prv_req_code` (`PRV-YYYY-NNNN`) |
| `primary_department_id` | `BIGINT NOT NULL` | Immutable single dept (`FK fk_pr_dept -> department(department_id) ON DELETE RESTRICT`) |
| `linked_parent_request_id` | `BIGINT NULL` | Optional link for multi-dept initiatives (`FK fk_pr_linked_parent -> provision_request(request_id) ON DELETE RESTRICT`; `CHECK (linked_parent_request_id IS NULL OR linked_parent_request_id <> request_id)` — enforced in app if MySQL rejects self-ref CHECK on auto_increment) |
| `copied_from_request_id` | `BIGINT NULL` | Set when copied from `REJECTED` (`FK fk_pr_copied_from -> provision_request(request_id) ON DELETE RESTRICT`) |
| `title` | `VARCHAR(200) NOT NULL` | Request summary title |
| `justification` | `VARCHAR(1000) NOT NULL` | Business need justification |
| `approval_state` | `VARCHAR(32) NOT NULL DEFAULT 'DRAFT'` | `CHECK (approval_state IN ('DRAFT','SUBMITTED','DEPARTMENT_REVIEW','ASSET_REVIEW','NEEDS_CLARIFICATION','REJECTED','APPROVED','PARTIALLY_APPROVED','CANCELLED'))` |
| `fulfillment_state` | `VARCHAR(32) NOT NULL DEFAULT 'NOT_STARTED'` | `CHECK (fulfillment_state IN ('NOT_STARTED','PARTIALLY_FULFILLED','FULFILLED','PARTIALLY_CANCELLED','CANCELLED'))` |
| `approval_cycle` | `INT NOT NULL DEFAULT 1` | Incremented on resubmit from `NEEDS_CLARIFICATION` (`CHECK (approval_cycle >= 1)`) |
| `requester_user_id` | `BIGINT NOT NULL` | `FK fk_pr_requester -> user_account(user_id) ON DELETE RESTRICT` |
| `requester_person_id` | `VARCHAR(64) NOT NULL` | Immutable canonical `institutional_person_id_canonical` snapshot |
| `stage1_approver_user_id` | `BIGINT NULL` | Current-cycle S1 approver (`FK fk_pr_s1_approver -> user_account(user_id) ON DELETE RESTRICT`); cleared on resubmit |
| `stage1_approver_person_id` | `VARCHAR(64) NULL` | Current-cycle canonical person ID snapshot |
| `stage1_decided_at_utc` | `DATETIME(6) NULL` | Current-cycle S1 timestamp |
| `stage2_approver_user_id` | `BIGINT NULL` | Current-cycle S2 approver (`FK fk_pr_s2_approver -> user_account(user_id) ON DELETE RESTRICT`) |
| `stage2_approver_person_id` | `VARCHAR(64) NULL` | Current-cycle canonical person ID snapshot |
| `stage2_decided_at_utc` | `DATETIME(6) NULL` | Current-cycle S2 timestamp |
| `clarification_reason` | `VARCHAR(500) NULL` | Mandatory when `approval_state = 'NEEDS_CLARIFICATION'` |
| `rejection_reason` | `VARCHAR(500) NULL` | Mandatory when `approval_state = 'REJECTED'` |
| `cancellation_reason` | `VARCHAR(500) NULL` | Mandatory on non-`DRAFT` pre-approval cancel (`OD-M06-09`) |
| `priority_rank` | `INT NULL` | *Reserved nullable Phase 2 (`FR-PRV-05`, `OD-M06-03`)* |
| `priority_justification` | `VARCHAR(500) NULL` | *Reserved nullable Phase 2 (`FR-PRV-05`, `OD-M06-03`)* |
| `prioritized_by_user_id` | `BIGINT NULL` | *Reserved nullable Phase 2 (`FK fk_pr_prioritized_by -> user_account(user_id) ON DELETE RESTRICT`)* |
| `prioritized_at_utc` | `DATETIME(6) NULL` | *Reserved nullable Phase 2* |
| `submitted_at_utc` | `DATETIME(6) NULL` | Latest submission UTC timestamp |
| `cancelled_by_user_id` | `BIGINT NULL` | `FK fk_pr_cancelled_by -> user_account(user_id) ON DELETE RESTRICT` |
| `cancelled_at_utc` | `DATETIME(6) NULL` | Pre-approval cancellation timestamp |
| `version` | `BIGINT NOT NULL DEFAULT 0` | Optimistic lock counter (`CHECK (version >= 0)`) |
| `created_at_utc` | `DATETIME(6) NOT NULL` | UTC creation timestamp |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC update timestamp |

**Key Indexes:**
- `UNIQUE KEY uk_prv_req_code (request_code)`
- `INDEX idx_prv_req_dept_state (primary_department_id, approval_state, request_id)`
- `INDEX idx_prv_req_state_fulf (approval_state, fulfillment_state, request_id)`
- `INDEX idx_prv_req_requester (requester_user_id, created_at_utc DESC)`
- `INDEX idx_prv_req_linked_parent (linked_parent_request_id)`
- `INDEX idx_prv_req_copied_from (copied_from_request_id)`

**Pair-Nullability & Null-Safe Three-Person SoD Defense-in-Depth CHECKs (MySQL 8.0 `UNKNOWN` Safe):**
- `chk_pr_s1_pair`: `(stage1_approver_user_id IS NULL AND stage1_approver_person_id IS NULL AND stage1_decided_at_utc IS NULL) OR (stage1_approver_user_id IS NOT NULL AND stage1_approver_person_id IS NOT NULL AND CHAR_LENGTH(TRIM(stage1_approver_person_id)) > 0 AND stage1_decided_at_utc IS NOT NULL)`
- `chk_pr_s2_pair`: `(stage2_approver_user_id IS NULL AND stage2_approver_person_id IS NULL AND stage2_decided_at_utc IS NULL) OR (stage2_approver_user_id IS NOT NULL AND stage2_approver_person_id IS NOT NULL AND CHAR_LENGTH(TRIM(stage2_approver_person_id)) > 0 AND stage2_decided_at_utc IS NOT NULL)`
- `chk_pr_sod_s1`: `stage1_approver_user_id IS NULL OR (stage1_approver_person_id IS NOT NULL AND stage1_approver_user_id <> requester_user_id AND stage1_approver_person_id <> requester_person_id)`
- `chk_pr_sod_s2`: `stage2_approver_user_id IS NULL OR (stage2_approver_person_id IS NOT NULL AND stage1_approver_user_id IS NOT NULL AND stage1_approver_person_id IS NOT NULL AND stage2_approver_user_id <> requester_user_id AND stage2_approver_person_id <> requester_person_id AND stage2_approver_user_id <> stage1_approver_user_id AND stage2_approver_person_id <> stage1_approver_person_id)`
- `chk_pr_reasons`: mandatory non-blank `clarification_reason` in `NEEDS_CLARIFICATION`, `rejection_reason` in `REJECTED`.

### 2.5 `provision_request_line` (Multi-Line Detail, Proposal Resolution & Quantity Accounting)

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `provision_request_line_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` *(matches M03 `V4.acquisition_line.originating_provision_request_line_id` name!)* |
| `request_id` | `BIGINT NOT NULL` | `FK fk_prl_request -> provision_request(request_id) ON DELETE RESTRICT` |
| `line_number` | `INT NOT NULL` | `CHECK (line_number >= 1)`; `UNIQUE KEY uk_prl_req_line_num (request_id, line_number)` |
| `is_removed` | `TINYINT(1) NOT NULL DEFAULT 0` | Soft-removal in `DRAFT`/`NEEDS_CLARIFICATION` (`OD-M06-15`, `CHECK (is_removed IN (0, 1))`) |
| `line_kind` | `VARCHAR(24) NOT NULL` | `CHECK (line_kind IN ('CATALOGUE_TYPE', 'PROPOSED_TYPE'))` |
| `asset_type_id` | `BIGINT NULL` | `FK fk_prl_asset_type -> asset_type(asset_type_id) ON DELETE RESTRICT` (`NOT NULL` for `CATALOGUE_TYPE` or resolved `CREATE_NEW_TYPE`/`MAP_TO_EXISTING_TYPE`) |
| `proposed_category_id` | `BIGINT NULL` | Optional hint (`FK fk_prl_prop_cat -> asset_category(category_id) ON DELETE RESTRICT`) |
| `proposed_type_name` | `VARCHAR(150) NULL` | Free-text proposed model name |
| `proposed_manufacturer` | `VARCHAR(120) NULL` | Optional proposed manufacturer |
| `proposed_model` | `VARCHAR(120) NULL` | Optional proposed model |
| `proposed_inventory_mode` | `VARCHAR(32) NULL` | `CHECK (proposed_inventory_mode IS NULL OR proposed_inventory_mode IN ('INDIVIDUALLY_TRACKED', 'QUANTITY_TRACKED'))` |
| `proposed_specifications` | `VARCHAR(500) NULL` | Free-text justification/specs |
| `proposed_type_status` | `VARCHAR(32) NOT NULL DEFAULT 'NOT_APPLICABLE'` | `CHECK (proposed_type_status IN ('NOT_APPLICABLE','PENDING_REVIEW','CREATED_NEW_TYPE','MAPPED_EXISTING_TYPE','RETURNED_FOR_CLARIFICATION','REJECTED'))` |
| `proposal_resolved_by_user_id` | `BIGINT NULL` | `FK fk_prl_prop_res_by -> user_account(user_id) ON DELETE RESTRICT` |
| `proposal_resolved_at_utc` | `DATETIME(6) NULL` | UTC resolution timestamp |
| `proposal_resolution_notes` | `VARCHAR(500) NULL` | Reason/notes for proposal decision |
| `requested_quantity` | `INT NOT NULL` | `CHECK (requested_quantity >= 1)` |
| `approved_quantity` | `INT NOT NULL DEFAULT 0` | `CHECK (approved_quantity >= 0 AND approved_quantity <= requested_quantity)` |
| `reserved_quantity` | `INT NOT NULL DEFAULT 0` | Maintained projection == sum of active unfulfilled reservations (`CHECK (reserved_quantity >= 0)`) |
| `fulfilled_quantity` | `INT NOT NULL DEFAULT 0` | Cumulative delivered (`CHECK (fulfilled_quantity >= 0)`) |
| `cancelled_quantity` | `INT NOT NULL DEFAULT 0` | Post-approval cancelled unfulfilled (`CHECK (cancelled_quantity >= 0)`) |
| `remaining_quantity` | `INT GENERATED ALWAYS AS (approved_quantity - fulfilled_quantity - cancelled_quantity) STORED` | Canonical SRS formula! |
| `line_fulfillment_state` | `VARCHAR(32) NOT NULL DEFAULT 'NOT_STARTED'` | `CHECK (line_fulfillment_state IN ('NOT_STARTED','PARTIALLY_FULFILLED','FULFILLED','PARTIALLY_CANCELLED','CANCELLED'))` |
| `line_notes` | `VARCHAR(500) NULL` | Optional requester/reviewer notes |
| `created_at_utc` | `DATETIME(6) NOT NULL` | UTC timestamp |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC timestamp |

**Critical Accounting, Proposed-Type & Soft-Removal CHECK Constraints (`FR-PRV-03`, `FR-PRV-08`):**
- `chk_prl_qty_totals`: `CHECK (fulfilled_quantity + cancelled_quantity <= approved_quantity)`
- `chk_prl_reserved_bounds`: `CHECK (reserved_quantity <= (approved_quantity - fulfilled_quantity - cancelled_quantity))`
- `chk_prl_kind_status`: `CHECK ((line_kind = 'CATALOGUE_TYPE' AND asset_type_id IS NOT NULL AND proposed_type_status = 'NOT_APPLICABLE') OR (line_kind = 'PROPOSED_TYPE' AND proposed_type_status IN ('PENDING_REVIEW','CREATED_NEW_TYPE','MAPPED_EXISTING_TYPE','RETURNED_FOR_CLARIFICATION','REJECTED') AND proposed_type_name IS NOT NULL AND CHAR_LENGTH(TRIM(proposed_type_name)) > 0))`
- `chk_prl_resolved_fk`: `CHECK (proposed_type_status NOT IN ('CREATED_NEW_TYPE', 'MAPPED_EXISTING_TYPE') OR (asset_type_id IS NOT NULL AND proposal_resolved_by_user_id IS NOT NULL AND proposal_resolved_at_utc IS NOT NULL))`
- `chk_prl_unresolved_null_type`: `CHECK (line_kind <> 'PROPOSED_TYPE' OR proposed_type_status IN ('CREATED_NEW_TYPE', 'MAPPED_EXISTING_TYPE') OR asset_type_id IS NULL)`
- `chk_prl_removed_zero_qty`: `CHECK (is_removed = 0 OR (approved_quantity = 0 AND reserved_quantity = 0 AND fulfilled_quantity = 0 AND cancelled_quantity = 0))`

**Indexes & Composite Ownership Key:**
- `UNIQUE KEY uk_prl_req_line_num (request_id, line_number)`
- `UNIQUE KEY uk_prl_req_line_pair (request_id, provision_request_line_id)` *(referenced by composite FKs on `provision_reservation` and `provision_fulfillment` to guarantee request-line ownership!)*
- `INDEX idx_prl_req_active (request_id, is_removed, line_number)`
- `INDEX idx_prl_asset_type (asset_type_id)`
- `INDEX idx_prl_proposal_status (proposed_type_status, request_id)`

### 2.6 `provision_approval_history` (Append-Only Audit & Cycle SoD Ledger)

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `approval_history_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `request_id` | `BIGINT NOT NULL` | `FK fk_pah_request -> provision_request(request_id) ON DELETE RESTRICT` |
| `approval_cycle` | `INT NOT NULL` | `CHECK (approval_cycle >= 1)` |
| `action_slot` | `VARCHAR(32) NOT NULL` | `CHECK (action_slot IN ('SUBMIT','RESUBMIT','STAGE1_DECISION','STAGE2_DECISION','PROPOSAL_RESOLUTION','PRE_APPROVAL_CANCEL','POST_APPROVAL_CANCEL'))` |
| `line_id` | `BIGINT NULL` | Set for `PROPOSAL_RESOLUTION` (`FK fk_pah_line -> provision_request_line(provision_request_line_id) ON DELETE RESTRICT`) |
| `decision` | `VARCHAR(32) NOT NULL` | e.g. `SUBMITTED`, `APPROVE`, `PARTIAL_APPROVE`, `REJECT`, `NEEDS_CLARIFICATION`, `CREATE_NEW_TYPE`, `MAP_TO_EXISTING_TYPE`, `CANCEL` |
| `actor_user_id` | `BIGINT NOT NULL` | `FK fk_pah_actor -> user_account(user_id) ON DELETE RESTRICT` |
| `actor_person_id` | `VARCHAR(64) NOT NULL` | Canonical person ID snapshot |
| `from_state` | `VARCHAR(32) NULL` | Previous `approval_state` |
| `to_state` | `VARCHAR(32) NOT NULL` | Resulting `approval_state` |
| `reason` | `VARCHAR(500) NULL` | Decision / clarification / reject / cancel reason |
| `request_id_corr` | `VARCHAR(64) NOT NULL` | HTTP `X-Request-ID` correlation UUID |
| `occurred_at_utc` | `DATETIME(6) NOT NULL` | UTC timestamp |

**SoD Uniqueness Guard:**
- `decision_stage_slot_key VARCHAR(32) GENERATED ALWAYS AS (CASE WHEN action_slot IN ('STAGE1_DECISION', 'STAGE2_DECISION') THEN action_slot ELSE NULL END) STORED`
- `decision_stage_person_key VARCHAR(64) GENERATED ALWAYS AS (CASE WHEN action_slot IN ('STAGE1_DECISION', 'STAGE2_DECISION') THEN actor_person_id ELSE NULL END) STORED`
- `UNIQUE KEY uk_pah_cycle_stage_slot (request_id, approval_cycle, decision_stage_slot_key)` (max 1 S1 and 1 S2 decision per cycle!)
- `UNIQUE KEY uk_pah_cycle_stage_person (request_id, approval_cycle, decision_stage_person_key)` (DB-enforced distinct person IDs between S1 and S2!)

### 2.7 `provision_reservation` (Time-Bounded Central Pool Holds)

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `reservation_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `reservation_code` | `VARCHAR(64) NOT NULL` | `UNIQUE KEY uk_prv_res_code` (`RSV-YYYY-NNNN`) |
| `request_id` | `BIGINT NOT NULL` | `FK fk_pr_res_request -> provision_request(request_id) ON DELETE RESTRICT` |
| `provision_request_line_id` | `BIGINT NOT NULL` | `FK fk_pr_res_line -> provision_request_line(provision_request_line_id) ON DELETE RESTRICT` |
| `reservation_kind` | `VARCHAR(24) NOT NULL` | `CHECK (reservation_kind IN ('INDIVIDUAL_ASSETS', 'QUANTITY_STOCK'))` |
| `source_bucket_id` | `BIGINT NULL` | `FK fk_pr_res_bucket -> quantity_stock_bucket(bucket_id) ON DELETE RESTRICT` (`NOT NULL` iff `QUANTITY_STOCK`) |
| `reserved_quantity` | `INT NOT NULL` | Original reserved units (`CHECK (reserved_quantity >= 1)`) |
| `fulfilled_quantity` | `INT NOT NULL DEFAULT 0` | Consumed via fulfillment (`CHECK (fulfilled_quantity >= 0)`) |
| `released_quantity` | `INT NOT NULL DEFAULT 0` | Released via expiry or cancel (`CHECK (released_quantity >= 0)`) |
| `state` | `VARCHAR(24) NOT NULL DEFAULT 'ACTIVE'` | `CHECK (state IN ('ACTIVE','EXTENDED','PARTIALLY_FULFILLED','FULFILLED','EXPIRED','CANCELLED'))` |
| `policy_duration_days` | `INT NOT NULL` | Snapshot of effective policy default days at creation |
| `max_extensions_snapshot` | `INT NOT NULL` | Snapshot of effective max extensions at creation |
| `max_extension_days_snapshot` | `INT NOT NULL` | Snapshot of effective max extension days at creation |
| `extension_count` | `INT NOT NULL DEFAULT 0` | `CHECK (extension_count >= 0 AND extension_count <= max_extensions_snapshot)` |
| `expires_at_utc` | `DATETIME(6) NOT NULL` | Current UTC expiry instant |
| `reserved_by_user_id` | `BIGINT NOT NULL` | `FK fk_pr_res_by -> user_account(user_id) ON DELETE RESTRICT` |
| `reserved_at_utc` | `DATETIME(6) NOT NULL` | UTC creation instant |
| `closed_at_utc` | `DATETIME(6) NULL` | UTC timestamp when entering terminal state |
| `close_reason` | `VARCHAR(500) NULL` | Cancel or expiry reason |
| `version` | `BIGINT NOT NULL DEFAULT 0` | Optimistic lock counter (`CHECK (version >= 0)`) |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC update instant |

**Composite Ownership FKs & Constraints:**
- `CONSTRAINT fk_pr_res_req_line FOREIGN KEY (request_id, provision_request_line_id) REFERENCES provision_request_line (request_id, provision_request_line_id) ON DELETE RESTRICT` *(DB-guarantees a reservation cannot link a `request_id` to a line owned by a different request!)*
- `chk_pr_res_qty_bounds`: `CHECK (fulfilled_quantity + released_quantity <= reserved_quantity)`
- `chk_pr_res_bucket_kind`: `CHECK ((reservation_kind = 'QUANTITY_STOCK' AND source_bucket_id IS NOT NULL) OR (reservation_kind = 'INDIVIDUAL_ASSETS' AND source_bucket_id IS NULL))`

**Indexes & Composite Ownership Triple Key:**
- `UNIQUE KEY uk_prv_res_req_line_triple (reservation_id, request_id, provision_request_line_id)` *(referenced by `provision_fulfillment` composite FK!)*
- `INDEX idx_prv_res_expiry (state, expires_at_utc, reservation_id)` *(fast 15-min expiry sweep)*
- `INDEX idx_prv_res_line_state (provision_request_line_id, state, reservation_id)`
- `INDEX idx_prv_res_request (request_id, state)`
- `INDEX idx_prv_res_bucket (source_bucket_id, state)`

### 2.8 `provision_reservation_item` (Per-Asset Exclusivity for `INDIVIDUAL_ASSETS`)

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `reservation_item_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `reservation_id` | `BIGINT NOT NULL` | `FK fk_pri_res -> provision_reservation(reservation_id) ON DELETE RESTRICT` |
| `asset_id` | `BIGINT NOT NULL` | `FK fk_pri_asset -> individual_asset(asset_id) ON DELETE RESTRICT` |
| `item_state` | `VARCHAR(24) NOT NULL DEFAULT 'ACTIVE'` | `CHECK (item_state IN ('ACTIVE', 'FULFILLED', 'RELEASED_EXPIRED', 'RELEASED_CANCELLED'))` |
| `active_asset_lock_key` | `BIGINT GENERATED ALWAYS AS (CASE WHEN item_state = 'ACTIVE' THEN asset_id ELSE NULL END) STORED` | **DB-enforced max 1 active reservation per asset!** |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC update instant |

**Indexes:**
- `UNIQUE KEY uk_prv_res_item_active_asset (active_asset_lock_key)`
- `UNIQUE KEY uk_prv_res_item_pair (reservation_id, asset_id)`
- `INDEX idx_prv_res_item_res_state (reservation_id, item_state, asset_id)`

### 2.9 `provision_reservation_extension` (Append-Only Extension Log)

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `extension_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `reservation_id` | `BIGINT NOT NULL` | `FK fk_pre_res -> provision_reservation(reservation_id) ON DELETE RESTRICT` |
| `extension_sequence` | `INT NOT NULL` | `CHECK (extension_sequence >= 1)`; `UNIQUE KEY uk_pre_res_seq (reservation_id, extension_sequence)` |
| `previous_expires_at_utc` | `DATETIME(6) NOT NULL` | Prior expiry |
| `new_expires_at_utc` | `DATETIME(6) NOT NULL` | Revised expiry (`CHECK (new_expires_at_utc > previous_expires_at_utc)`) |
| `days_added` | `INT NOT NULL` | `CHECK (days_added >= 1)` |
| `reason` | `VARCHAR(500) NOT NULL` | Mandatory reason (`FR-PRV-06`) |
| `extended_by_user_id` | `BIGINT NOT NULL` | `FK fk_pre_by -> user_account(user_id) ON DELETE RESTRICT` |
| `extended_at_utc` | `DATETIME(6) NOT NULL` | UTC timestamp |

### 2.10 `provision_fulfillment` (Append-Only Staged Fulfillment Accounting)

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `fulfillment_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `fulfillment_code` | `VARCHAR(64) NOT NULL` | `UNIQUE KEY uk_prv_ful_code` (`FUL-YYYY-NNNN`) |
| `request_id` | `BIGINT NOT NULL` | `FK fk_pf_req -> provision_request(request_id) ON DELETE RESTRICT` |
| `provision_request_line_id` | `BIGINT NOT NULL` | `FK fk_pf_line -> provision_request_line(provision_request_line_id) ON DELETE RESTRICT` |
| `reservation_id` | `BIGINT NULL` | Nullable if fulfilled directly from unreserved Central Pool (`FK fk_pf_res -> provision_reservation(reservation_id) ON DELETE RESTRICT`) |
| `fulfillment_channel` | `VARCHAR(32) NOT NULL` | `CHECK (fulfillment_channel IN ('CENTRAL_POOL_ALLOCATION', 'INTERDEPARTMENTAL_TRANSFER'))` *(Phase 1 uses `CENTRAL_POOL_ALLOCATION` only; `OD-M06-05`)* |
| `bulk_allocation_batch_id` | `BIGINT NULL` | Links to M05 `V8.bulk_allocation_batch(batch_id)` (`FK fk_pf_batch`, `ON DELETE RESTRICT`) |
| `transfer_id` | `BIGINT NULL` | *Reserved nullable future M05 transfer link (`FK fk_pf_transfer -> asset_transfer(transfer_id) ON DELETE RESTRICT`, `OD-M06-05`)* |
| `quantity_fulfilled` | `INT NOT NULL` | `CHECK (quantity_fulfilled >= 1)` |
| `notes` | `VARCHAR(500) NULL` | Optional handover note |
| `fulfilled_by_user_id` | `BIGINT NOT NULL` | `FK fk_pf_by -> user_account(user_id) ON DELETE RESTRICT` |
| `fulfilled_by_person_id` | `VARCHAR(64) NOT NULL` | Canonical person ID snapshot |
| `request_id_corr` | `VARCHAR(64) NOT NULL` | Correlation UUID |
| `fulfilled_at_utc` | `DATETIME(6) NOT NULL` | UTC timestamp |

**Composite Ownership FKs (`MATCH SIMPLE` in MySQL InnoDB):**
- `CONSTRAINT fk_pf_req_line FOREIGN KEY (request_id, provision_request_line_id) REFERENCES provision_request_line (request_id, provision_request_line_id) ON DELETE RESTRICT`
- `CONSTRAINT fk_pf_res_req_line FOREIGN KEY (reservation_id, request_id, provision_request_line_id) REFERENCES provision_reservation (reservation_id, request_id, provision_request_line_id) ON DELETE RESTRICT` *(When `reservation_id IS NULL` for direct unreserved fulfillment, MySQL skips the check cleanly; when `reservation_id IS NOT NULL`, DB enforces exact match of `reservation_id`, `request_id`, and `provision_request_line_id`!)*

**Indexes:**
- `INDEX idx_pf_line (provision_request_line_id, fulfilled_at_utc DESC)`
- `INDEX idx_pf_res (reservation_id)`
- `INDEX idx_pf_batch (bulk_allocation_batch_id)`

### 2.11 Optional `provision_notification` *(Conditional on `OD-M06-16` Option A Only)*

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `notification_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `idempotency_key` | `VARCHAR(128) NOT NULL` | e.g., `EXPIRY:<reservation_id>:<recipient_user_id>` or `STATE:<request_id>:<cycle>:<to_state>` |
| `recipient_user_id` | `BIGINT NOT NULL` | `FK fk_pn_recipient -> user_account(user_id) ON DELETE RESTRICT` *(inserted at **Level 15g** strictly before Levels 16–18; insert acquires InnoDB `S` lock on `user_account`, so callers MUST pre-read, lock at Level 2 `user_id ASC`, and revalidate per `m06-design-specification.md §7.3`)* |
| `event_type` | `VARCHAR(48) NOT NULL` | e.g., `REQUEST_SUBMITTED`, `STAGE1_DECIDED`, `STAGE2_DECIDED`, `RESERVATION_EXPIRED`, `FULFILLMENT_RECORDED` |
| `request_id` | `BIGINT NULL` | `FK fk_pn_request -> provision_request(request_id) ON DELETE RESTRICT` |
| `reservation_id` | `BIGINT NULL` | `FK fk_pn_res -> provision_reservation(reservation_id) ON DELETE RESTRICT` |
| `message` | `VARCHAR(500) NOT NULL` | Non-sensitive summary text |
| `created_at_utc` | `DATETIME(6) NOT NULL` | UTC timestamp |
| `acknowledged_at_utc` | `DATETIME(6) NULL` | Null while unread |

**Indexes:**
- `UNIQUE KEY uk_prv_ntf_event_recipient (idempotency_key, recipient_user_id)` *(zero duplicate alerts on repeated/concurrent expiry runs!)*
- `INDEX idx_prv_ntf_recipient_unread (recipient_user_id, acknowledged_at_utc, created_at_utc DESC)`
- **Phase & Eligibility Rule:** Conditional on `OD-M06-16` Option A, rows are inserted at **Level 15g** (strictly before Level 16 stock ledger, Level 17 M05 movement history, and Level 18 `audit_log`), strictly for pre-locked, revalidated eligible human recipients (`account_status == ACTIVE` + required active role/membership/scope). Inactive/ineligible recipients are uniformly omitted without failing the transaction.

### 2.12 DB-Enforceable vs. Service-Enforced Invariants

| Rule | Enforced By | Mechanism |
|---|---|---|
| Request-line & reservation-fulfillment ownership | **Database (`V9`)** | Composite `UNIQUE` + composite `FOREIGN KEY`s (`fk_pr_res_req_line`, `fk_pf_req_line`, `fk_pf_res_req_line`) |
| Pair-nullability & null-safe 3-person SoD | **Database (`V9`)** + Service | `chk_pr_s1_pair`, `chk_pr_s2_pair`, `chk_pr_sod_s1`, `chk_pr_sod_s2`, `uk_pah_cycle_stage_person` |
| Line quantity bounds & `remaining_quantity` | **Database (`V9`)** + Service | Stored generated column + `chk_prl_qty_totals`, `chk_prl_reserved_bounds` |
| `CATALOGUE_TYPE` vs `PROPOSED_TYPE` field combos | **Database (`V9`)** + Service | `chk_prl_kind_status`, `chk_prl_resolved_fk`, `chk_prl_unresolved_null_type` |
| Single active reservation per individual asset | **Database (`V9`)** + Service | `uk_prv_res_item_active_asset` on stored generated column |
| `linked_parent_request_id <> request_id` | **Service** | MySQL 8.0 forbids `AUTO_INCREMENT` columns in `CHECK` expressions |
| `line.reserved_quantity == SUM(active unfulfilled reservations)` | **Service** (under lock) | Reconciled transactionally under `15d -> 15e FOR UPDATE` |
| `provision_request.fulfillment_state` rollup | **Service** (under lock) | Deterministic function defined in `m06-design-specification.md §4.4` |
| Zero `PENDING_REVIEW` proposals before Stage 2 / reserve | **Service** (under lock) | Checked under `15c -> 15d FOR UPDATE` |
| Active actor / role / membership / dual-boundary scope | **Service** (under lock) | Level 2 `user_account FOR UPDATE` + `FOR SHARE` current reads |

---

## 3. Forward Foreign Key on M03 `V4.acquisition_line`

At the end of `V9__resource_provisioning_and_fulfillment.sql` (matching M05 `V8`'s pattern for `fk_qsl_bulk_batch`):

```sql
ALTER TABLE acquisition_line
    ADD CONSTRAINT fk_acq_line_prov_req_line
        FOREIGN KEY (originating_provision_request_line_id)
        REFERENCES provision_request_line (provision_request_line_id)
        ON DELETE RESTRICT;
```

*Note:* Index `idx_acq_line_prov_req_line` already exists in `V4__asset_catalogue_and_acquisitions.sql` line 125! No duplicate index should be created.

**Pre-deployment / backfill check:** Before applying `V9` to any existing database, verify `SELECT COUNT(*) FROM acquisition_line WHERE originating_provision_request_line_id IS NOT NULL` equals `0` (guaranteed pre-M06 because `FailClosedProvisionRequestLineDirectory` rejected every non-null value with `503`).

---

## 4. Runtime Least-Privilege Grant Additions (`02-grant-runtime-privileges.sql`)

To be added for **both** `iams` and `iams_test` after owner approval (host set: `'localhost'`, `'127.0.0.1'`, `'%'`):

- `SELECT, INSERT, UPDATE` (no `DELETE`): `m06_code_sequence`, `provision_policy_override`, `provision_request`, `provision_request_line`, `provision_reservation`, `provision_reservation_item` *(plus `provision_notification` if `OD-M06-16` Option A approved)*.
- `SELECT, INSERT` (append-only, no `UPDATE`/`DELETE`): `provision_approval_history`, `provision_reservation_extension`, `provision_fulfillment`.
- `system_policy`: `iams_runtime` already holds `SELECT, UPDATE` (seeded rows in `V9` require no new `INSERT` grant).

---

## 5. Canonical 18-Level Lock Hierarchy & Notes

```text
Level 1:     governance_lock (M01)
Level 2:     user_account (user_id ASC FOR UPDATE for actors; FOR SHARE for pre-read notification recipients under OD-M06-16 Option A, distinct from expiry system actor) + FOR SHARE on role/membership/scope
Level 3:     asset_category (category_id ASC FOR UPDATE)
Level 4:     asset_type (asset_type_id ASC FOR UPDATE)
Levels 5-8:  M03 acquisition_code_sequence -> acquisition -> acquisition_line -> acquisition_correction_note
Level 9:     location_hierarchy_lock (M02 only; never acquired by M04/M05/M06)
Level 10:    location (location_id ASC FOR UPDATE)
Level 11:    department (department_id ASC FOR UPDATE)
Level 12:    quantity_stock_bucket (bucket_id ASC FOR UPDATE)
Level 13:    individual_asset (asset_id ASC FOR UPDATE)
Level 14:    M05 m05_code_sequence -> bulk_allocation_batch* -> asset_transfer (transfer_id ASC) + approval (FOR SHARE)
Level 15a:   m06_code_sequence
Level 15b:   provision_policy_override (FOR SHARE)
Level 15c:   provision_request (request_id ASC FOR UPDATE / FOR SHARE)
Level 15d:   provision_request_line (provision_request_line_id ASC FOR UPDATE / FOR SHARE)
Level 15e:   provision_reservation (reservation_id ASC FOR UPDATE)
Level 15f:   provision_reservation_item (reservation_item_id ASC FOR UPDATE)
Level 15g:   provision_approval_history, provision_reservation_extension, provision_fulfillment, provision_notification (conditional on OD-M06-16 Option A; pre-locked & revalidated eligible recipients at Level 2, strictly before Levels 16-18) (INSERT / FOR SHARE)
Level 16:    quantity_stock_ledger (INSERT + FOR SHARE reconciliation)
Level 17:    movement_and_custody_history (INSERT; append-only)
Level 18:    audit_log (INSERT; strictly last)
```

---

## 6. Rejected Schema Alternatives & Rationale

| Alternative Rejected | Why Rejected |
|---|---|
| Single overloaded `status` column on `provision_request` | Violates SRS §2.3 & `FR-PRV-08` (would destroy historical `APPROVED` decision upon post-approval cancel or reservation expiry). |
| Storing per-category overrides in `V3.system_policy` | `V3.system_policy` has `PRIMARY KEY (policy_key)` — physically impossible to hold multiple `CATEGORY` rows per key without altering accepted M01 schema. |
| Copying M05 `bulk_allocation_batch` / `movement_and_custody_history` inside M06 | Violates single-owner rule and duplicates inventory provenance. |
| Merging `FR-BRW` (temporary borrowing) tables into `V9` | Violates SRS Table 1.4 Phase 1 vs Phase 2 boundary and mixes ownership-transferring provisioning with non-transferring short-term loans. |
| Allowing physical `DELETE` on `provision_request` / `provision_reservation` | Violates `NFR-INT-03` (7-year retention) and least-privilege zero-DELETE invariant across M02–M06. |
| Nullable `updated_by_user_id` via `ALTER TABLE individual_asset` (instead of `OD-M06-06` Option A) | Avoids altering accepted M04 `V7` schema (kept as Option B for owner choice in `OD-M06-06`). |
