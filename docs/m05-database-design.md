# IAMS — M05 Database Design
## Schema, Constraints, Snapshot Immutability, Lock Hierarchy Integration & Grants (`V8`)

**Module:** `M05 — Allocations, Transfers & Inventory Movements`  
**Proposed Migration Artifact:** `iams-server/src/main/resources/db/migration/V8__allocations_transfers_and_movements.sql`  
**Database Engine:** MySQL 8.0+ (`InnoDB`, `utf8mb4`, `utf8mb4_unicode_ci`, UTC `DATETIME(6)`)  
**Phase Status:** **Final Design Correction Complete — Awaiting Independent Review** *(Implementation Not Authorized; M04 Formally Accepted per [m04-acceptance-record.md](./m04-acceptance-record.md); All `OD-M05-01`–`OD-M05-13` `DECIDED`)*

**Preserved Existing Migrations (`V1`–`V7`, Strictly Unmodified; Flyway `outOfOrder = false`):**
- `V1__init_infrastructure.sql` (M00: `audit_log`)
- `V2__organization_and_locations.sql` (M02: `department`, `location`, `location_hierarchy_lock`)
- `V3__auth_and_users.sql` (M01: `user_account`, `operational_role`, `user_role_assignment`, `user_department_membership`, `asset_manager_scope*`, `governance_lock`)
- `V4__asset_catalogue_and_acquisitions.sql` (M03: `asset_category`, `asset_type`, `acquisition*`)
- `V5__inventory_scope_category_integration.sql` (M01/M03: `asset_manager_scope_category`)
- `V6__location_custodian_integration.sql` (M02: `location_custodian_user_id` on `location`)
- `V7__inventory_state_and_stock_ledger.sql` (M04: `individual_asset`, `quantity_stock_bucket`, `quantity_stock_ledger`)

> [!NOTE]
> Zero tables are pre-created or altered in `V7` for M05, and zero circular migration dependencies are introduced (`V8` depends strictly on `V1`–`V7` and attaches FK `fk_qsl_bulk_batch` forward from `V7.quantity_stock_ledger.bulk_allocation_batch_id` to `V8.bulk_allocation_batch.batch_id`).

---

## 1. Schema Ownership Boundaries

1. **Owned by M04 (Never Directly Written by M05 SQL):**
   - `individual_asset`, `quantity_stock_bucket`, and `quantity_stock_ledger` remain exclusively owned by M04. M05 executes **zero** direct `INSERT`/`UPDATE`/`DELETE` SQL on M04 tables; all M04 state and ledger changes execute exclusively through `InventoryAssetLifecycleGateway` and `StockLedgerGateway` (`[EXISTING - VERIFIED BASELINE]` baseline contracts plus explicitly tagged `[PROPOSED EXTENSION - EXISTING MODULE]` additions) on the outer `TransactionManager` `Connection`.
2. **Owned by M05 (`V8__allocations_transfers_and_movements.sql`):**
   - `m05_code_sequence` *(year-scoped atomic generator for `BAT-YYYY-NNNN` and `TRF-YYYY-NNNN`)*
   - `bulk_allocation_batch` *(immutable header for strictly separated `INDIVIDUAL_ASSETS` or `QUANTITY_STOCK` allocations per `OD-M05-13`)*
   - `bulk_allocation_batch_item` *(immutable per-asset batch membership for `INDIVIDUAL_ASSETS` allocations)*
   - `asset_transfer` *(permanent & temporary interdepartmental transfer state machine for individual assets, with DB-enforced single-open-transfer exclusivity)*
   - `asset_transfer_approval` *(strictly append-only multi-party approval/rejection log for initial transfers and conversions)*
   - `movement_and_custody_history` *(strictly append-only movement, custody, handover, and return inspection history)*
3. **Referential Link on `V7` Reserved Column (`quantity_stock_ledger.bulk_allocation_batch_id`):**
   - `V7` defined `quantity_stock_ledger.bulk_allocation_batch_id BIGINT NULL` without an FK.
   - `V8` executes `ALTER TABLE quantity_stock_ledger ADD INDEX idx_qsl_bulk_batch (bulk_allocation_batch_id), ADD CONSTRAINT fk_qsl_bulk_batch FOREIGN KEY (bulk_allocation_batch_id) REFERENCES bulk_allocation_batch(batch_id) ON DELETE RESTRICT`.
   - **Lock & Sequencing Impact (`OD-M05-13`, Technical Fix C3):** Inserting a row into `quantity_stock_ledger` with non-null `bulk_allocation_batch_id` acquires an InnoDB shared lock on `bulk_allocation_batch(batch_id)` due to `fk_qsl_bulk_batch`. Therefore, stock allocation executes split-phase on the same outer `Connection`: Phase 1 (`preparePairedMovement` `[PROPOSED EXTENSION - EXISTING MODULE]`) validates actors/categories/types/locations/departments and acquires/creates locked buckets at Level 12; M05 then generates `BAT-YYYY-NNNN` and inserts `bulk_allocation_batch` at Level 14; Phase 2 (`recordPreparedPairedMovement` `[PROPOSED EXTENSION - EXISTING MODULE]`) inserts ledger rows at Level 15 (pointing to the already-inserted `batch_id`), reconciles sums via `SELECT ... FOR SHARE`, and updates bucket projections without acquiring lower-level locks. Single-use safety combines Java-level enforcement (`Connection` identity, `!autoCommit`, actor match, `AtomicBoolean consumed`) with database-level enforcement (held `FOR UPDATE` bucket locks, `V7` non-negative `CHECK` constraints, `FOR SHARE` ledger reconciliation, `uk_bulk_alloc_batch_code`, and `fk_qsl_bulk_batch`).

---

## 2. Proposed Table Definitions (`V8__allocations_transfers_and_movements.sql`)

### 2.1 `m05_code_sequence` (Code Sequence Anchor)
Matches M03 `acquisition_code_sequence` locking semantics (`PRIMARY KEY (sequence_kind, sequence_year) FOR UPDATE`).

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `sequence_kind` | `VARCHAR(16) NOT NULL` | `CHECK (sequence_kind IN ('BATCH', 'TRANSFER'))` |
| `sequence_year` | `INT NOT NULL` | Institutional calendar year (`CHECK (sequence_year BETWEEN 2020 AND 2999)`) |
| `next_number` | `BIGINT NOT NULL DEFAULT 1` | Monotonic counter (`CHECK (next_number >= 1)`) |

**Primary Key:** `PRIMARY KEY (sequence_kind, sequence_year)` -> formats `BAT-<YYYY>-<NNNN>` and `TRF-<YYYY>-<NNNN>` (`>= 4` zero-padded digits).

---

### 2.2 `bulk_allocation_batch` (Owner: M05 — Insert-Only)
Authoritative header for atomic `INDIVIDUAL_ASSETS` (`POST /api/v1/inventory/allocations`) or `QUANTITY_STOCK` (`POST /api/v1/inventory/stock-allocations`) Central Pool allocations (`OD-M05-13`).

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `batch_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `batch_code` | `VARCHAR(64) NOT NULL` | Normalized trimmed uppercase code (`BAT-YYYY-NNNN` or client-supplied); `UNIQUE KEY uk_bulk_alloc_batch_code` *(duplicate rejection `409` only per `OD-M05-12` — not idempotent response replay)* |
| `batch_kind` | `VARCHAR(32) NOT NULL` | `CHECK (batch_kind IN ('INDIVIDUAL_ASSETS', 'QUANTITY_STOCK'))` *(never `MIXED`, per `OD-M05-13`)* |
| `target_department_id` | `BIGINT NOT NULL` | `FK fk_bab_target_dept` -> `department(department_id)` (`ON DELETE RESTRICT`) |
| `target_location_id` | `BIGINT NOT NULL` | Default destination location (`FK fk_bab_target_loc` -> `location(location_id)` `ON DELETE RESTRICT`; overridable per item on `bulk_allocation_batch_item` or stock line) |
| `target_custodian_user_id` | `BIGINT NULL` | Optional default custodian for `INDIVIDUAL_ASSETS` batches (`NULL` for `QUANTITY_STOCK`); `FK fk_bab_target_cust` -> `user_account(user_id)` (`ON DELETE RESTRICT`) |
| `item_count` | `INT NOT NULL` | Count of allocated individual assets or stock allocation lines (`CHECK (item_count >= 1)`) |
| `total_quantity` | `INT NOT NULL` | Equals `item_count` for `INDIVIDUAL_ASSETS`, or sum of allocated units for `QUANTITY_STOCK` (`CHECK (total_quantity >= 1)`) |
| `status` | `VARCHAR(24) NOT NULL DEFAULT 'COMPLETED'` | `CHECK (status IN ('COMPLETED'))` *(failed batches roll back cleanly)* |
| `reason` | `VARCHAR(500) NULL` | Optional allocation justification |
| `acted_by_user_id` | `BIGINT NOT NULL` | `FK fk_bab_actor` -> `user_account(user_id)` (`ON DELETE RESTRICT`) |
| `acted_by_person_id` | `VARCHAR(64) NOT NULL` | Snapshot of `AuthenticatedPrincipal.institutionalPersonId()` |
| `request_id` | `VARCHAR(64) NOT NULL` | Request correlation UUID |
| `created_at_utc` | `DATETIME(6) NOT NULL` | UTC commit timestamp |

**Cross-Column `CHECK` & Indexes:**
- `CONSTRAINT chk_bab_stock_custodian CHECK (batch_kind <> 'QUANTITY_STOCK' OR target_custodian_user_id IS NULL)`
- `UNIQUE KEY uk_bulk_alloc_batch_code (batch_code)`
- `INDEX idx_bab_dept_created (target_department_id, created_at_utc, batch_id)`
- `INDEX idx_bab_actor (acted_by_user_id, created_at_utc)`
- `INDEX idx_bab_request_id (request_id)`

---

### 2.3 `bulk_allocation_batch_item` (Owner: M05 — Insert-Only)
Per-item allocation provenance for `INDIVIDUAL_ASSETS` batches (`QUANTITY_STOCK` lines link via `quantity_stock_ledger.bulk_allocation_batch_id`).

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `batch_item_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `batch_id` | `BIGINT NOT NULL` | `FK fk_babi_batch` -> `bulk_allocation_batch(batch_id)` (`ON DELETE RESTRICT`) |
| `item_order` | `INT NOT NULL` | Zero-based original request index (`CHECK (item_order >= 0)`) |
| `asset_id` | `BIGINT NOT NULL` | `FK fk_babi_asset` -> `individual_asset(asset_id)` (`ON DELETE RESTRICT`) |
| `source_location_id` | `BIGINT NOT NULL` | `FK fk_babi_src_loc` -> `location(location_id)` (`ON DELETE RESTRICT`) |
| `target_location_id` | `BIGINT NOT NULL` | `FK fk_babi_tgt_loc` -> `location(location_id)` (`ON DELETE RESTRICT`) |
| `assigned_custodian_user_id` | `BIGINT NULL` | `FK fk_babi_custodian` -> `user_account(user_id)` (`ON DELETE RESTRICT`) |

**Indexes:**
- `UNIQUE KEY uk_babi_batch_asset (batch_id, asset_id)`
- `UNIQUE KEY uk_babi_batch_order (batch_id, item_order)`
- `INDEX idx_babi_asset (asset_id, batch_id)`

---

### 2.4 `asset_transfer` (Owner: M05 — Controlled Transition Table)
Authoritative state machine for `PERMANENT` and `TEMPORARY` individual-asset transfers (`OD-M05-07`, `OD-M05-08`, `OD-M05-11`, SRS Table 2.4). *(Quantity stock never creates rows here per `OD-M05-08`.)*

| Column | Type & Nullability | Mutability Classification | Constraints / Purpose |
|---|---|---|---|
| `transfer_id` | `BIGINT NOT NULL AUTO_INCREMENT` | Immutable PK | `PRIMARY KEY` |
| `transfer_code` | `VARCHAR(64) NOT NULL` | **Immutable Snapshot** | `TRF-YYYY-NNNN`; `UNIQUE KEY uk_asset_transfer_code` |
| `transfer_mode` | `VARCHAR(16) NOT NULL` | **Mutable ONLY on Conversion** | `CHECK (transfer_mode IN ('PERMANENT', 'TEMPORARY'))` (`TEMPORARY -> PERMANENT` allowed solely in `ACTIVE` via 3-party conversion) |
| `original_transfer_mode` | `VARCHAR(16) NOT NULL` | **Immutable Snapshot** | `CHECK (original_transfer_mode IN ('PERMANENT', 'TEMPORARY'))` — never overwritten |
| `asset_id` | `BIGINT NOT NULL` | **Immutable Snapshot** | `FK fk_at_asset` -> `individual_asset(asset_id)` (`ON DELETE RESTRICT`) |
| `status` | `VARCHAR(24) NOT NULL` | **Mutable (Workflow)** | `CHECK (status IN ('REQUESTED', 'APPROVED', 'DISPATCHED', 'ACTIVE', 'RETURNED', 'COMPLETED', 'REJECTED', 'CANCELLED'))` |
| `open_asset_lock_key` | `BIGINT GENERATED ALWAYS AS (CASE WHEN status IN ('REQUESTED', 'APPROVED', 'DISPATCHED', 'ACTIVE', 'RETURNED') THEN asset_id ELSE NULL END) STORED` | **DB-Generated** | **`UNIQUE KEY uk_asset_transfer_open_asset`** — enforces `<= 1` open transfer per asset in InnoDB |
| `source_department_id` | `BIGINT NOT NULL` | **Immutable Snapshot** | `FK fk_at_src_dept` -> `department(department_id)` (`ON DELETE RESTRICT`) |
| `destination_department_id` | `BIGINT NOT NULL` | **Immutable Snapshot** | `FK fk_at_dst_dept` -> `department(department_id)` (`ON DELETE RESTRICT`) |
| `source_location_id` | `BIGINT NOT NULL` | **Immutable Snapshot** | `FK fk_at_src_loc` -> `location(location_id)` (`ON DELETE RESTRICT`) |
| `destination_location_id` | `BIGINT NOT NULL` | **Immutable Snapshot** | `FK fk_at_dst_loc` -> `location(location_id)` (`ON DELETE RESTRICT`) |
| `source_custodian_user_id` | `BIGINT NULL` | **Immutable Snapshot** | Snapshot of source custodian at initiation (`FK fk_at_src_cust` -> `user_account(user_id)`); preserved unmodified through `ACTIVE`, `RETURNED`, `COMPLETED`, and conversion, and evaluated strictly as a candidate on `ACTIVE -> RETURNED` |
| `destination_custodian_user_id` | `BIGINT NULL` | **Immutable Snapshot** | Proposed receiving custodian (`FK fk_at_dst_cust` -> `user_account(user_id)`) |
| `expected_return_date` | `DATE NULL` | **Immutable Snapshot** | Institutional date (`YYYY-MM-DD`), mandatory when `original_transfer_mode = 'TEMPORARY'`; never altered/cleared on conversion |
| `return_location_id` | `BIGINT NULL` | **Mutable Once on Return** | `FK fk_at_ret_loc` -> `location(location_id)` |
| `return_condition` | `VARCHAR(32) NULL` | **Mutable Once on Return** | `CHECK (return_condition IS NULL OR return_condition IN ('NEW', 'GOOD', 'FAIR', 'DAMAGED', 'UNUSABLE'))` |
| `return_notes` | `VARCHAR(500) NULL` | **Mutable Once on Return** | Physical inspection notes captured upon return |
| `conversion_status` | `VARCHAR(24) NOT NULL DEFAULT 'NONE'` | **Mutable (Conversion)** | `CHECK (conversion_status IN ('NONE', 'PENDING', 'APPROVED', 'REJECTED'))` |
| `conversion_requested_by_user_id` | `BIGINT NULL` | **Mutable Once on Conversion Req** | `FK fk_at_conv_req_by` -> `user_account(user_id)` |
| `conversion_requested_by_person_id` | `VARCHAR(64) NULL` | **Mutable Once on Conversion Req** | Enforces requester-vs-approver SoD across conversion approvals (`OD-M05-11`) |
| `conversion_requested_at_utc` | `DATETIME(6) NULL` | **Mutable Once on Conversion Req** | UTC conversion request time |
| `conversion_reason` | `VARCHAR(500) NULL` | **Mutable Once on Conversion Req** | Justification for conversion |
| `requested_by_user_id` | `BIGINT NOT NULL` | **Immutable Snapshot** | `FK fk_at_req_by` -> `user_account(user_id)` (`ON DELETE RESTRICT`) |
| `requested_by_person_id` | `VARCHAR(64) NOT NULL` | **Immutable Snapshot** | Canonical person ID of requester (`OD-M05-03` SoD) |
| `request_reason` | `VARCHAR(500) NOT NULL` | **Immutable Snapshot** | Required justification |
| `requested_at_utc` | `DATETIME(6) NOT NULL` | **Immutable Snapshot** | UTC request timestamp |
| `approved_at_utc` | `DATETIME(6) NULL` | **Mutable Once (`APPROVED`)** | UTC timestamp when 3rd initial approval completed |
| `dispatched_by_user_id` | `BIGINT NULL` | **Mutable Once (`DISPATCHED`)** | `FK fk_at_disp_by` -> `user_account(user_id)` |
| `dispatched_at_utc` | `DATETIME(6) NULL` | **Mutable Once (`DISPATCHED`)** | UTC handover timestamp |
| `accepted_by_user_id` | `BIGINT NULL` | **Mutable Once (`ACTIVE`/`COMPLETED`)** | `FK fk_at_acc_by` -> `user_account(user_id)` |
| `accepted_at_utc` | `DATETIME(6) NULL` | **Mutable Once (`ACTIVE`/`COMPLETED`)** | UTC receiving acceptance timestamp |
| `returned_by_user_id` | `BIGINT NULL` | **Mutable Once (`RETURNED`)** | `FK fk_at_ret_by` -> `user_account(user_id)` |
| `returned_at_utc` | `DATETIME(6) NULL` | **Mutable Once (`RETURNED`)** | UTC physical return arrival timestamp |
| `completed_by_user_id` | `BIGINT NULL` | **Mutable Once (`COMPLETED`)** | `FK fk_at_comp_by` -> `user_account(user_id)` |
| `completed_at_utc` | `DATETIME(6) NULL` | **Mutable Once (`COMPLETED`)** | UTC completion timestamp |
| `closed_reason` | `VARCHAR(500) NULL` | **Mutable Once (Terminal)** | Rejection, cancellation (`OD-M05-11`), or return closure notes |
| `version` | `BIGINT NOT NULL DEFAULT 0` | **Mutable (Workflow)** | Monotonically incremented on every state transition (`WHERE transfer_id = ? AND version = ?`) |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | **Mutable (Workflow)** | UTC last transition timestamp |

**Cross-Column `CHECK` Constraints on `asset_transfer`:**
```sql
CONSTRAINT chk_at_distinct_depts CHECK (source_department_id <> destination_department_id),
CONSTRAINT chk_at_expected_return CHECK (
    (original_transfer_mode = 'TEMPORARY' AND expected_return_date IS NOT NULL)
    OR
    (original_transfer_mode = 'PERMANENT' AND transfer_mode = 'PERMANENT' AND expected_return_date IS NULL)
),
CONSTRAINT chk_at_mode_state_rules CHECK (
    transfer_mode = 'TEMPORARY'
    OR status NOT IN ('ACTIVE', 'RETURNED')
),
CONSTRAINT chk_at_conversion_state CHECK (
    conversion_status = 'NONE'
    OR original_transfer_mode = 'TEMPORARY'
),
CONSTRAINT chk_at_conversion_req_fields CHECK (
    conversion_status = 'NONE'
    OR (
        conversion_requested_by_user_id IS NOT NULL
        AND conversion_requested_by_person_id IS NOT NULL
        AND CHAR_LENGTH(TRIM(conversion_requested_by_person_id)) > 0
        AND conversion_requested_at_utc IS NOT NULL
    )
),
CONSTRAINT chk_at_return_condition_state CHECK (
    status NOT IN ('RETURNED', 'COMPLETED')
    OR transfer_mode = 'PERMANENT'
    OR (
        return_condition IS NOT NULL
        AND return_location_id IS NOT NULL
        AND returned_by_user_id IS NOT NULL
        AND returned_at_utc IS NOT NULL
    )
),
CONSTRAINT chk_at_conversion_approved CHECK (
    original_transfer_mode <> 'TEMPORARY'
    OR transfer_mode <> 'PERMANENT'
    OR (conversion_status = 'APPROVED' AND status = 'COMPLETED')
)
```

**Indexes on `asset_transfer`:**
- `UNIQUE KEY uk_asset_transfer_code (transfer_code)`
- `UNIQUE KEY uk_asset_transfer_open_asset (open_asset_lock_key)`
- `INDEX idx_at_asset_history (asset_id, requested_at_utc DESC, transfer_id DESC)`
- `INDEX idx_at_src_dept_status (source_department_id, status, transfer_id)`
- `INDEX idx_at_dst_dept_status (destination_department_id, status, transfer_id)`
- `INDEX idx_at_overdue (status, transfer_mode, expected_return_date)`
- `INDEX idx_at_src_custodian (source_custodian_user_id, status, transfer_id)`
- `INDEX idx_at_dst_custodian (destination_custodian_user_id, status, transfer_id)`

---

### 2.5 Enforceable Snapshot Immutability Model (`asset_transfer`)
> [!IMPORTANT]
> **Disclosure of Enforcement Boundary:** Because `iams_runtime` holds `SELECT, INSERT, UPDATE` on `asset_transfer` (to advance `status`, `version`, stage timestamps, and conversion state), MySQL table-level privileges alone **cannot** block a malformed `UPDATE` from touching snapshot columns. Immutability of snapshot columns (`transfer_code`, `original_transfer_mode`, `asset_id`, `source_department_id`, `destination_department_id`, `source_location_id`, `destination_location_id`, `source_custodian_user_id`, `destination_custodian_user_id`, `expected_return_date`, `requested_by_user_id`, `requested_by_person_id`, `request_reason`, `requested_at_utc`) is therefore **application-enforced inside `AssetTransferRepository`** using strictly scoped, transition-specific `UPDATE` statements — **zero generic `updateRow(...)` method exists**. DB `BEFORE UPDATE` triggers are intentionally omitted to stay consistent with M00–M04's pure Java/JDBC governance model unless the owner explicitly requests DB trigger enforcement.

| Repository Transition Method | Required Pre-State (`WHERE`) | Exact `SET` Column Whitelist (Snapshots Never Included) |
|---|---|---|
| `markApproved` | `status = 'REQUESTED' AND version = ?` | `status = 'APPROVED'`, `approved_at_utc`, `version = version + 1`, `updated_at_utc` |
| `markRejected` | `status = 'REQUESTED' AND version = ?` | `status = 'REJECTED'`, `closed_reason`, `version = version + 1`, `updated_at_utc` |
| `markCancelled` | `status IN ('REQUESTED', 'APPROVED') AND version = ?` | `status = 'CANCELLED'`, `closed_reason`, `version = version + 1`, `updated_at_utc` |
| `markDispatched` | `status = 'APPROVED' AND version = ?` | `status = 'DISPATCHED'`, `dispatched_by_user_id`, `dispatched_at_utc`, `version = version + 1`, `updated_at_utc` |
| `markAcceptedPermanent` | `status = 'DISPATCHED' AND transfer_mode = 'PERMANENT' AND version = ?` | `status = 'COMPLETED'`, `accepted_by_user_id`, `accepted_at_utc`, `completed_by_user_id`, `completed_at_utc`, `version = version + 1`, `updated_at_utc` |
| `markAcceptedTemporary` | `status = 'DISPATCHED' AND transfer_mode = 'TEMPORARY' AND version = ?` | `status = 'ACTIVE'`, `accepted_by_user_id`, `accepted_at_utc`, `version = version + 1`, `updated_at_utc` |
| `markReturned` | `status = 'ACTIVE' AND transfer_mode = 'TEMPORARY' AND version = ?` | `status = 'RETURNED'`, `return_location_id`, `return_condition`, `return_notes`, `returned_by_user_id`, `returned_at_utc`, `version = version + 1`, `updated_at_utc` |
| `markCompletedReturn` | `status = 'RETURNED' AND transfer_mode = 'TEMPORARY' AND version = ?` | `status = 'COMPLETED'`, `completed_by_user_id`, `completed_at_utc`, `closed_reason`, `version = version + 1`, `updated_at_utc` |
| `markConversionRequested` | `status = 'ACTIVE' AND transfer_mode = 'TEMPORARY' AND conversion_status = 'NONE' AND version = ?` | `conversion_status = 'PENDING'`, `conversion_requested_by_user_id`, `conversion_requested_by_person_id`, `conversion_requested_at_utc`, `conversion_reason`, `version = version + 1`, `updated_at_utc` |
| `markConversionRejected` | `status = 'ACTIVE' AND conversion_status = 'PENDING' AND version = ?` | `conversion_status = 'REJECTED'`, `version = version + 1`, `updated_at_utc` |
| `markConvertedPermanent` | `status = 'ACTIVE' AND transfer_mode = 'TEMPORARY' AND conversion_status = 'PENDING' AND version = ?` | `transfer_mode = 'PERMANENT'`, `conversion_status = 'APPROVED'`, `status = 'COMPLETED'`, `completed_by_user_id`, `completed_at_utc`, `version = version + 1`, `updated_at_utc` *(preserves `original_transfer_mode = 'TEMPORARY'` & `expected_return_date`)* |

---

### 2.6 `asset_transfer_approval` (Owner: M05 — Strictly Append-Only, DB-Enforced)
Immutable multi-party decision rows for `INITIAL_TRANSFER` and `PERMANENT_CONVERSION`. `iams_runtime` holds `SELECT, INSERT` **only**.

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `approval_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `transfer_id` | `BIGINT NOT NULL` | `FK fk_ata_transfer` -> `asset_transfer(transfer_id)` (`ON DELETE RESTRICT`) |
| `approval_phase` | `VARCHAR(32) NOT NULL` | `CHECK (approval_phase IN ('INITIAL_TRANSFER', 'PERMANENT_CONVERSION'))` |
| `required_party` | `VARCHAR(32) NOT NULL` | `CHECK (required_party IN ('SENDING_DEPARTMENT', 'RECEIVING_DEPARTMENT', 'ASSET_MANAGER'))` |
| `decision` | `VARCHAR(16) NOT NULL` | `CHECK (decision IN ('APPROVE', 'REJECT'))` |
| `decided_by_user_id` | `BIGINT NOT NULL` | `FK fk_ata_decider` -> `user_account(user_id)` (`ON DELETE RESTRICT`) |
| `decided_by_person_id` | `VARCHAR(64) NOT NULL` | Canonical person ID enforcing person-level SoD |
| `decision_notes` | `VARCHAR(500) NULL` | Mandatory non-blank when `decision = 'REJECT'` |
| `request_id` | `VARCHAR(64) NOT NULL` | Correlation UUID |
| `decided_at_utc` | `DATETIME(6) NOT NULL` | UTC decision time |

**Constraints & Indexes:**
- `UNIQUE KEY uk_ata_phase_party (transfer_id, approval_phase, required_party)`
- `UNIQUE KEY uk_ata_phase_person (transfer_id, approval_phase, decided_by_person_id)` *(prevents same person deciding >1 party slot in the same phase)*
- `CONSTRAINT chk_ata_reject_notes CHECK (decision <> 'REJECT' OR (decision_notes IS NOT NULL AND CHAR_LENGTH(TRIM(decision_notes)) > 0))`
- `INDEX idx_ata_decider (decided_by_user_id, decided_at_utc)`

---

### 2.7 `movement_and_custody_history` (Owner: M05 — Strictly Append-Only, DB-Enforced)
Immutable movement/custody log (`SELECT, INSERT` only for `iams_runtime`). Physical returns, custody restoration/clearing outcomes, custody replacements, or conversions append new events and never erase prior history.
- **`TRANSFER_RETURN_RECEIVED` (`ACTIVE -> RETURNED`):** Appends `from_custodian_user_id = destination_custodian_user_id`, `to_custodian_user_id = source_custodian_user_id` (when eligibility restoration succeeds) **or** `NULL` (when `source_custodian_user_id` is null or ineligible), `from_allocation_state = 'RESERVED'`, `to_allocation_state = 'RESERVED'`, with `reason` documenting return inspection notes and restoration outcome/ineligibility details.
- **`TRANSFER_RETURN_CLOSED` (`RETURNED -> COMPLETED`):** Appends workflow completion transition (`from_allocation_state = 'RESERVED'`, `to_allocation_state = 'ALLOCATED'`), preserving the Step 1 post-return custodian identically across `from_custodian_user_id` and `to_custodian_user_id`.

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `history_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `event_type` | `VARCHAR(40) NOT NULL` | `CHECK (event_type IN ('CENTRAL_POOL_ALLOCATION', 'BULK_ALLOCATION', 'LOCATION_MOVE', 'CUSTODIAN_ASSIGNED', 'CUSTODIAN_CHANGED', 'CUSTODIAN_REMOVED', 'TRANSFER_DISPATCHED', 'TRANSFER_ACCEPTED', 'TRANSFER_RETURN_RECEIVED', 'TRANSFER_RETURN_CLOSED', 'TRANSFER_CONVERTED_PERMANENT'))` |
| `asset_id` | `BIGINT NOT NULL` | `FK fk_mch_asset` -> `individual_asset(asset_id)` (`ON DELETE RESTRICT`) |
| `bulk_allocation_batch_id` | `BIGINT NULL` | `FK fk_mch_batch` -> `bulk_allocation_batch(batch_id)` (`ON DELETE RESTRICT`) |
| `transfer_id` | `BIGINT NULL` | `FK fk_mch_transfer` -> `asset_transfer(transfer_id)` (`ON DELETE RESTRICT`) |
| `from_department_id` | `BIGINT NULL` | `FK fk_mch_from_dept` -> `department(department_id)` |
| `to_department_id` | `BIGINT NULL` | `FK fk_mch_to_dept` -> `department(department_id)` |
| `from_location_id` | `BIGINT NOT NULL` | `FK fk_mch_from_loc` -> `location(location_id)` |
| `to_location_id` | `BIGINT NOT NULL` | `FK fk_mch_to_loc` -> `location(location_id)` |
| `from_custodian_user_id` | `BIGINT NULL` | `FK fk_mch_from_cust` -> `user_account(user_id)` |
| `to_custodian_user_id` | `BIGINT NULL` | `FK fk_mch_to_cust` -> `user_account(user_id)` |
| `from_allocation_state` | `VARCHAR(32) NOT NULL` | `CHECK (from_allocation_state IN ('UNALLOCATED', 'ALLOCATED', 'RESERVED'))` |
| `to_allocation_state` | `VARCHAR(32) NOT NULL` | `CHECK (to_allocation_state IN ('UNALLOCATED', 'ALLOCATED', 'RESERVED'))` |
| `asset_condition_at_event` | `VARCHAR(32) NOT NULL` | `CHECK (asset_condition_at_event IN ('NEW', 'GOOD', 'FAIR', 'DAMAGED', 'UNUSABLE'))` |
| `reason` | `VARCHAR(500) NULL` | Movement or inspection reason |
| `acted_by_user_id` | `BIGINT NOT NULL` | `FK fk_mch_actor` -> `user_account(user_id)` |
| `acted_by_person_id` | `VARCHAR(64) NOT NULL` | Canonical person ID of acting user |
| `request_id` | `VARCHAR(64) NOT NULL` | Request correlation UUID |
| `occurred_at_utc` | `DATETIME(6) NOT NULL` | UTC event timestamp |

**Indexes:**
- `INDEX idx_mch_asset_timeline (asset_id, occurred_at_utc DESC, history_id DESC)`
- `INDEX idx_mch_transfer (transfer_id, history_id ASC)`
- `INDEX idx_mch_batch (bulk_allocation_batch_id, history_id ASC)`
- `INDEX idx_mch_custodians (to_custodian_user_id, occurred_at_utc DESC)`
- `INDEX idx_mch_request_id (request_id)`

---

## 3. Canonical Global Lock Hierarchy (M00–M05 Reconciled Order)

Every multi-lock transaction acquires **only** the subset of lock classes it touches, strictly top-down (and ascending by ID within each class), with **zero** lower-level parent locks ever acquired after holding a bucket, asset, or M05 workflow row lock:

1. `governance_lock (singleton_id = 1)` *(M01)*
2. `user_account (user_id ASC)` *(M01 — acting user + current/target custodians + transfer participants)*
3. `asset_category (category_id ASC)` *(M03 — locked when category scope/provenance requires lock-time stability)*
4. `asset_type (asset_type_id ASC)` *(M03 — locked BEFORE locations/departments/buckets when checking mutable `mandatory_custodian` / `category_id` or resolving/creating a destination `quantity_stock_bucket`!)*
5. `acquisition_code_sequence (sequence_year ASC)` *(M03)*
6. `acquisition (acquisition_id ASC)` *(M03)*
7. `acquisition_line (acquisition_line_id ASC)` *(M03)*
8. `acquisition_correction_note (correction_note_id ASC)` *(M03)*
9. `location_hierarchy_lock (singleton_id = 1)` *(M02 hierarchy/archive only — **never** acquired by M04/M05)*
10. `location (location_id ASC)` *(M02)*
11. `department (department_id ASC)` *(M02)*
12. `quantity_stock_bucket (bucket_id ASC)` *(M04 — precedes `individual_asset`; destination bucket creation via `lockOrCreateBucket` executes strictly here after Levels 2/3/4/10/11 are locked)*
13. `individual_asset (asset_id ASC)` *(M04 — via `InventoryAssetLifecycleGateway`, `JdbcActiveCustodyQuery`, and M01/M04 `DepartmentCustodyReferenceQuery`)*
14. **M05 Workflow Anchors (`m05_code_sequence`, `asset_transfer ASC`, `bulk_allocation_batch`, `bulk_allocation_batch_item`, `asset_transfer_approval`):**
    - Inserted or `FOR UPDATE`-locked strictly **after** Levels 2..13 *(including `JdbcDispatchedTransferCustodyQuery` [`status = 'DISPATCHED' AND destination_custodian_user_id = ? FOR UPDATE`], `OpenWorkflowAssignmentGateway` [`409` supervisor blocking], `JdbcDepartmentCustodyReferenceQuery`, and `JdbcDepartmentInventoryReferenceQuery`)*!
15. `quantity_stock_ledger (INSERT / FOR SHARE reconciliation)` *(M04 — strictly after `bulk_allocation_batch` [Level 14] when `fk_qsl_bulk_batch` is non-null)*
16. `movement_and_custody_history (INSERT)` *(M05 — append-only)*
17. `audit_log (INSERT)` *(M00 — append-only; strictly last)*

### Key Lock-Order Safety Rules Across M01 / M02 / M04 / M05
1. **Individual Asset Operations vs. `asset_type` (`C4` — Single Proposed M04 Extension):** Current `[EXISTING - VERIFIED BASELINE]` `AssetLockRequest` contains `(actingUserIds, userIds, targetCustodianUserIds, targetLocationIds, targetDepartmentIds, assetIds)` and **has no `assetTypeIds` field**. Baseline `JdbcInventoryAssetLifecycleGateway.lockDependenciesAndAssetsForUpdate` locks `user_account (2) -> location (10) -> department (11) -> individual_asset (13)`. Because M05 allocation, transfer acceptance, and custody mutations require locked `asset_type` stability (`mandatory_custodian`, `category_id`) alongside asset mutations, M05 specifies one clean additive `[PROPOSED EXTENSION - EXISTING MODULE]` method on `InventoryAssetLifecycleGateway`: `lockDependenciesAndTypesForUpdate(Connection connection, TypedAssetLockRequest request)` (where `TypedAssetLockRequest` adds `Set<Long> assetTypeIds` without modifying baseline `AssetLockRequest`). It locks strictly top-down: `user_account ASC (2)` (with `ACTIVE` actor & target custodian checks) -> `asset_category ASC (3)` (if requested) -> `asset_type ASC (4)` -> `location ASC (10)` -> `department ASC (11)` -> `individual_asset ASC (13)` -> dependency re-verification against locked asset rows. M05 transfer rows (`asset_transfer` Level 14) and history rows (`movement_and_custody_history` Level 16) are touched only after Level 13 succeeds.
2. **Stock Operations vs. `asset_type` & `bulk_allocation_batch` (`C2` & `C3`):** Split-phase `[PROPOSED EXTENSION - EXISTING MODULE]` methods on `StockLedgerGateway`: Phase 1 (`preparePairedMovement`) validates & locks `user_account (2)` (`ACTIVE` actor) -> `asset_category ASC (3)` / `asset_type ASC (4)` -> `location ASC (10)` -> `department ASC (11)` -> `lockOrCreateBucket / bucket ASC (12)` and returns `PreparedPairedMovement`. M05 then locks `m05_code_sequence` and inserts `bulk_allocation_batch` (Level 14). Phase 2 (`recordPreparedPairedMovement`) inserts `quantity_stock_ledger` (Level 15, holding `X` on batch [14]), runs `SELECT quantity_delta, reserved_delta ... FOR SHARE` ledger reconciliation, and updates bucket projections without acquiring any lower-level parent/bucket locks. Java state (`boundConnection`, `!autoCommit`, actor match, `AtomicBoolean consumed`) guards API misuse, while database correctness rests on the single TX `Connection`, held Level 12 `FOR UPDATE` locks, `V7` `CHECK`s, `FOR SHARE` reconciliation, `uk_bulk_alloc_batch_code`, and `fk_qsl_bulk_batch`.
3. **M01 `UserAccountService.replaceDepartments` (`DepartmentCustodyReferenceQuery` — `C5`):** Existing `[EXISTING - VERIFIED BASELINE]` user-wide `ActiveCustodyQuery` is **insufficient** because it checks `individual_custodian_user_id` globally without department context and ignores temporary receiving custody. Proposed M01 extension `DepartmentCustodyReferenceQuery` runs inside `UserAccountService.replaceDepartments` under `governance_lock (1) -> user_account (2) -> individual_asset ASC (13) -> asset_transfer ASC (14)`, blocking (`409 CONFLICT`) removal of a department membership ONLY under two accurate rules:
   - *(a) Current Asset Custody (`individual_asset` ASC `FOR UPDATE`, Level 13):* `individual_custodian_user_id = ? AND operational_state <> 'RETIRED' AND responsible_department_id IN (...)` — protecting permanent custody, pre-acceptance open transfers (`REQUESTED`/`APPROVED`/`DISPATCHED`), and successfully restored returns (`RETURNED`/`COMPLETED`).
   - *(b) Active/In-Transit Receiving Custody (`asset_transfer` ASC `FOR UPDATE`, Level 14):* `status IN ('DISPATCHED', 'ACTIVE') AND destination_custodian_user_id = ? AND destination_department_id IN (...)` — protecting active temporary possession and irreversible in-transit handover while **never** blocking on `REQUESTED`, `APPROVED`, `RETURNED` (receiving custody released at return), or terminal states.
   - *(c) Immutable `source_custodian_user_id` Never Blocks:* `DepartmentCustodyReferenceQuery` **never** queries `asset_transfer.source_custodian_user_id`; an immutable historical source snapshot never blocks Dept A membership removal during `ACTIVE` temporary possession or after failed return restoration (`individual_custodian_user_id = NULL`).
   - **Return-Restoration Lock Compatibility (`POST .../return`):** Temporary return locks `source_custodian_user_id` via `TypedAssetLockRequest.userIds` (`user_account ASC [2]`) -> `3/4 -> 10 -> 11 -> 13 -> 14` before inspecting `user_account`/`user_role_assignment`/`user_department_membership` and calling `InventoryAssetLifecycleGateway.updateAssetState`. Matching `2 -> 13 -> 14` serializes cleanly against M01 `replaceDepartments` (`1 -> 2 -> 13 -> 14`) and `deactivateUser` (`1 -> 2 -> 13 -> 14`) without TOCTOU races or deadlocks.
4. **M01 `AccountLifecycleService.deactivateUser` & `UserAccountService.revokeRole`/`replaceRoles` (`DispatchedTransferCustodyQuery` Option A / P1-A & `OpenWorkflowAssignmentGateway` C6 / P2):**
   - **Shared `DispatchedTransferCustodyQuery` Guard (`deactivateUser` + `enforceLastAdminAndCustodyRemovalGuards`):** Just as existing M01 shares `ActiveCustodyQuery` between `AccountLifecycleService.deactivateUser` and `UserAccountService.enforceLastAdminAndCustodyRemovalGuards` (`revokeRole` and `replaceRoles`), both paths lock strictly top-down: `governance_lock (1) -> user_account (2, FOR UPDATE) -> ActiveCustodyQuery (13, individual_asset ASC FOR UPDATE) -> DispatchedTransferCustodyQuery (14, asset_transfer ASC FOR UPDATE)`. On `revokeRole` / `replaceRoles`, `DispatchedTransferCustodyQuery` executes **only** when removing `OperationalRoleCode.ASSET_CUSTODIAN` (never for unrelated roles). Concrete `JdbcDispatchedTransferCustodyQuery` runs `SELECT transfer_code FROM asset_transfer WHERE destination_custodian_user_id = ? AND status = 'DISPATCHED' ORDER BY transfer_id ASC FOR UPDATE` (using `idx_at_dst_custodian`). Any match rejects **`409 CONFLICT`** (`{"transferCodes": [...]}`). Both `dispatch` (`APPROVED -> DISPATCHED`) and `accept` (`DISPATCHED -> ACTIVE/COMPLETED`) lock `destination_custodian_user_id` at Level 2 (`user_account ASC FOR UPDATE`) and `asset_category [3] -> asset_type [4]` via `lockDependenciesAndTypesForUpdate` BEFORE Levels `10..14`: if M01 wins Level 2 pre-dispatch, `dispatch` rejects `409`; if `dispatch` wins Level 2, M01 hits `DispatchedTransferCustodyQuery` (`409`); and if `accept` wins Level 2 and commits out of `DISPATCHED`, M01 sees `DispatchedTransferCustodyQuery` empty and hands off immediately to M04's authoritative `ActiveCustodyQuery (13)` (failed `accept` retains Level 14 protection).
   - **Supervisor `OpenWorkflowAssignmentGateway` Scope (`C6` & `P2`):** Inside `deactivateUser`, `OpenWorkflowAssignmentGateway.findAndLockBlockingSupervisorAssignments(Connection, long userId)` executes under exclusive `governance_lock (1)` after Level 2 and Level 13, blocking **`409 CONFLICT`** strictly for **Category A** (user-specific supervisor step, zero rows in `V8`) and **Category C** (sole active SoD-eligible `DEPARTMENT_SUPERVISOR` for an open transfer step or `RETURNED` closure), while permitting **Category B** (multi-supervisor departments with >= 1 remaining eligible supervisor). `TECHNICIAN` and `INSPECTOR` retain `503` via `EscalationQueueGateway`.
   - **M03 `AssetTypeService.updateAssetType` (`OD-M05-P01` Approved Extension, `P1-B`):** Locks `asset_category ASC (3) -> asset_type (4)` in identical relative order to `lockDependenciesAndTypesForUpdate` (`2 -> 3 -> 4 -> 10 -> 11 -> 13`), serializing `mandatory_custodian` checks on `REQUESTED` creation, `dispatch`, and `accept`. Strictly when changing `mandatory_custodian` from `false` to `true`, approved `[PROPOSED EXTENSION - EXISTING MODULE]` M03 SPI `MandatoryCustodianChangeGuardQuery` (`JdbcMandatoryCustodianChangeGuardQuery`) acquires ordered locking current reads `individual_asset ASC FOR UPDATE (13)` (blocking `ALLOCATED`/`RESERVED` non-retired `NULL`-custodian assets) -> `asset_transfer ASC FOR UPDATE (14)` (blocking open `REQUESTED`..`RETURNED` `destination_custodian_user_id IS NULL` transfers) and returns **`409 CONFLICT`**, keeping `3 -> 4 -> 13 -> 14` deadlock-free and leaving unrelated `AssetType` updates unchanged. *(Not yet implemented in accepted M03.)*
5. **M02 `DepartmentService.archiveDepartment` (`DepartmentInventoryReferenceQuery` — `C7`):** Existing M02 `LocationInventoryReferenceQuery` protects physical locations only and does not protect departments. Proposed M02 extension `DepartmentInventoryReferenceQuery` runs inside `DepartmentService.archiveDepartment` locking `department (11) -> quantity_stock_bucket ASC (12) -> individual_asset ASC (13) -> asset_transfer ASC (14)` and returns **`409 CONFLICT`** if non-retired assets, positive stock buckets, or open M05 transfer workflows reference the department.

---

## 4. Runtime Least-Privilege Grants (`infrastructure/mysql/02-grant-runtime-privileges.sql`)

In both `iams` and `iams_test`, `iams_runtime` receives:

| Object | Runtime Privileges | Enforcement Guarantee |
|---|---|---|
| `m05_code_sequence` | `SELECT, INSERT, UPDATE` | Monotonic sequence generation; zero `DELETE` |
| `bulk_allocation_batch` | `SELECT, INSERT` | DB-enforced insert-only provenance; zero `UPDATE`, zero `DELETE` |
| `bulk_allocation_batch_item` | `SELECT, INSERT` | DB-enforced insert-only batch lines; zero `UPDATE`, zero `DELETE` |
| `asset_transfer` | `SELECT, INSERT, UPDATE` | Transition-only updates via whitelisted repository methods; snapshot immutability application-enforced (§2.5); zero `DELETE` |
| `asset_transfer_approval` | `SELECT, INSERT` | DB-enforced append-only approvals; zero `UPDATE`, zero `DELETE` |
| `movement_and_custody_history` | `SELECT, INSERT` | DB-enforced append-only movement/custody log; zero `UPDATE`, zero `DELETE` |
| `quantity_stock_ledger` *(existing V7)* | Unchanged (`SELECT, INSERT`) | Retains strict append-only privilege after `V8` adds `fk_qsl_bulk_batch` |
