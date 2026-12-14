# IAMS — M04 Database Design
## Inventory State & Stock Ledger Schema, Invariants, and Least-Privilege Grants

**Implemented Migration Artifact:**
- `iams-server/src/main/resources/db/migration/V7__inventory_state_and_stock_ledger.sql` *(Implemented; `V1`–`V6` unmodified; Flyway `outOfOrder = false`)*

**Existing Migrations (`V1`–`V6`, Unmodified by M04):**
- `V1__init_infrastructure.sql` (M00 — Unmodified)
- `V2__organization_and_locations.sql` (M02 — Unmodified)
- `V3__auth_and_users.sql` (M01 — Unmodified)
- `V4__asset_catalogue_and_acquisitions.sql` (M03 — Unmodified)
- `V5__inventory_scope_category_integration.sql` (M01/M03 — Unmodified)
- `V6__location_custodian_integration.sql` (M02 deferred Location Custodian FK — **Implemented & Verified in M02 Coordination; Unmodified by M04**)

**Database Engine:** MySQL 8.0+ (`InnoDB`, `utf8mb4`, `utf8mb4_unicode_ci`, UTC `DATETIME(6)`)

---

## 1. Flyway `V6` / `V7` Sequencing Constraint (`OD-M04-09`)

`docs/m02-database-design.md` and `V4`/`V5` reserved `V6__location_custodian_integration.sql` for M02's deferred Location Custodian FK. `V6__location_custodian_integration.sql` has now been implemented and verified in M02 (`location_custodian_user_id`, `location_custodian_updated_at_utc`, `location_custodian_updated_by_user_id`, `idx_location_custodian`, `fk_location_custodian`, `fk_location_custodian_updated_by`, and `chk_location_custodian_type`), with Flyway `outOfOrder = false` preserved. M04 must introduce its schema strictly as `V7__inventory_state_and_stock_ledger.sql` and must not modify `V1`–`V6` or enable out-of-order migrations.

---

## 2. Implemented Table Definitions (`V7__inventory_state_and_stock_ledger.sql`)

### 2.1 `individual_asset` (Owner: M04)
Stores one row per uniquely tagged `INDIVIDUALLY_TRACKED` physical unit. Derived Availability is **never** stored as a column.

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `asset_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `asset_tag` | `VARCHAR(64) NOT NULL` | Trimmed display tag (e.g., `AST-00031`), `1..64` chars |
| `asset_tag_canonical` | `VARCHAR(64) NOT NULL` | `rawTag.trim().toUpperCase(Locale.ROOT)`; `UNIQUE KEY uk_individual_asset_tag_canonical` |
| `serial_number` | `VARCHAR(120) NULL` | Optional manufacturer serial number |
| `asset_type_id` | `BIGINT NOT NULL` | `FK fk_ind_asset_type` -> `asset_type(asset_type_id)` (`ON DELETE RESTRICT`) |
| `acquisition_line_id` | `BIGINT NOT NULL` | `FK fk_ind_asset_acq_line` -> `acquisition_line(acquisition_line_id)` (`ON DELETE RESTRICT`) |
| `operational_state` | `VARCHAR(32) NOT NULL DEFAULT 'IN_SERVICE'` | `CHECK (operational_state IN ('IN_SERVICE', 'UNDER_MAINTENANCE', 'RETIRED'))` |
| `asset_condition` | `VARCHAR(32) NOT NULL DEFAULT 'NEW'` | `CHECK (asset_condition IN ('NEW', 'GOOD', 'FAIR', 'DAMAGED', 'UNUSABLE'))` |
| `allocation_state` | `VARCHAR(32) NOT NULL DEFAULT 'UNALLOCATED'` | `CHECK (allocation_state IN ('UNALLOCATED', 'ALLOCATED', 'RESERVED'))` |
| `reviewer_hold_active` | `TINYINT(1) NOT NULL DEFAULT 0` | `CHECK (reviewer_hold_active IN (0, 1))` |
| `reviewer_hold_reason` | `VARCHAR(500) NULL` | Mandatory when `reviewer_hold_active = 1` (`chk_ind_asset_hold_reason`) |
| `responsible_department_id` | `BIGINT NULL` | `NULL` = Central Institutional Pool; `FK fk_ind_asset_dept` -> `department(department_id)` (`ON DELETE RESTRICT`) |
| `individual_custodian_user_id` | `BIGINT NULL` | `FK fk_ind_asset_custodian` -> `user_account(user_id)` (`ON DELETE RESTRICT`) |
| `location_id` | `BIGINT NOT NULL` | `FK fk_ind_asset_location` -> `location(location_id)` (`ON DELETE RESTRICT`) |
| `verification_state` | `VARCHAR(32) NOT NULL DEFAULT 'PENDING'` | `CHECK (verification_state IN ('VERIFIED', 'PENDING', 'DISCREPANCY'))` |
| `last_verified_at_utc` | `DATETIME(6) NULL` | UTC timestamp of last physical verification |
| `retired_at_utc` | `DATETIME(6) NULL` | UTC timestamp set exclusively when `operational_state = 'RETIRED'` (M10) |
| `created_by_user_id` | `BIGINT NOT NULL` | `FK fk_ind_asset_created_by` -> `user_account(user_id)` |
| `updated_by_user_id` | `BIGINT NOT NULL` | `FK fk_ind_asset_updated_by` -> `user_account(user_id)` |
| `created_at_utc` | `DATETIME(6) NOT NULL` | UTC registration timestamp |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC last update timestamp |

**Indexes & Cross-Column `CHECK` Constraints on `individual_asset`:**
- `UNIQUE KEY uk_individual_asset_tag_canonical (asset_tag_canonical)`
- `INDEX idx_ind_asset_type (asset_type_id)`
- `INDEX idx_ind_asset_acq_line (acquisition_line_id)`
- `INDEX idx_ind_asset_dept_state (responsible_department_id, operational_state, allocation_state)`
- `INDEX idx_ind_asset_custodian (individual_custodian_user_id, operational_state, asset_id)` *(supports `JdbcActiveCustodyQuery` `ORDER BY asset_id ASC FOR UPDATE`)*
- `INDEX idx_ind_asset_location (location_id, operational_state)` *(backs `LocationInventoryReferenceQuery` current-read `FOR UPDATE` check)*
- `INDEX idx_ind_asset_serial (serial_number)`
- `INDEX idx_ind_asset_verif_state (verification_state)`
- `CONSTRAINT chk_ind_asset_hold_reason CHECK (reviewer_hold_active = 0 OR (reviewer_hold_reason IS NOT NULL AND CHAR_LENGTH(TRIM(reviewer_hold_reason)) > 0))`
- `CONSTRAINT chk_ind_asset_pool_consistency`:
  ```sql
  CHECK (
      (allocation_state <> 'ALLOCATED' OR responsible_department_id IS NOT NULL)
      AND
      (allocation_state <> 'UNALLOCATED' OR responsible_department_id IS NULL)
  )
  ```
  *Semantics:* `UNALLOCATED` requires `NULL` responsible department; `ALLOCATED` requires non-`NULL` responsible department; `RESERVED` may have either value.
- `CONSTRAINT chk_ind_asset_retired_clean`:
  ```sql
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
  ```
  *Boundary Note:* `RETIRED` transitions and `retired_at_utc` assignment are owned by **M10** via M04's `InventoryAssetLifecycleGateway` SPI; M04 always initializes `operational_state = 'IN_SERVICE'` and `retired_at_utc = NULL`.

---

### 2.2 `quantity_stock_bucket` (Owner: M04)
Authoritative bucket identity, concurrency lock anchor (`FOR UPDATE`), bucket-level verification state, and ledger-derived balance projection.

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `bucket_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `asset_type_id` | `BIGINT NOT NULL` | `FK fk_qsb_asset_type` -> `asset_type(asset_type_id)` (`ON DELETE RESTRICT`) |
| `location_id` | `BIGINT NOT NULL` | `FK fk_qsb_location` -> `location(location_id)` (`ON DELETE RESTRICT`) |
| `responsible_department_id` | `BIGINT NULL` | `NULL` = Central Institutional Pool; `FK fk_qsb_dept` -> `department(department_id)` (`ON DELETE RESTRICT`) |
| `department_scope_key` | `BIGINT GENERATED ALWAYS AS (COALESCE(responsible_department_id, 0)) STORED` | Enables MySQL `UNIQUE KEY` across nullable Central Pool (`0`) and departmental (`> 0`) buckets |
| `on_hand_quantity` | `INT NOT NULL DEFAULT 0` | Range `0 .. 2,147,483,647`; `CHECK (on_hand_quantity >= 0)` |
| `reserved_quantity` | `INT NOT NULL DEFAULT 0` | Range `0 .. on_hand_quantity`; `CHECK (reserved_quantity >= 0 AND reserved_quantity <= on_hand_quantity)` |
| `verification_state` | `VARCHAR(32) NOT NULL DEFAULT 'PENDING'` | `CHECK (verification_state IN ('VERIFIED', 'PENDING', 'DISCREPANCY'))` |
| `last_verified_at_utc` | `DATETIME(6) NULL` | UTC timestamp of last bucket verification |
| `created_at_utc` | `DATETIME(6) NOT NULL` | UTC creation timestamp |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC last update timestamp |

**Indexes:**
- `UNIQUE KEY uk_qsb_identity (asset_type_id, location_id, department_scope_key)`
- `INDEX idx_qsb_dept_type (responsible_department_id, asset_type_id)`
- `INDEX idx_qsb_location (location_id, on_hand_quantity)` *(backs `LocationInventoryReferenceQuery` current-read `FOR UPDATE` check)*
- `INDEX idx_qsb_verif_state (verification_state)`

---

### 2.3 `quantity_stock_ledger` (Owner: M04 — Append-Only)
Immutable, append-only ledger of all stock movements (`FR-ALL-04`). `iams_runtime` has `SELECT, INSERT` **only** (no `UPDATE`, no `DELETE`).

| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `ledger_entry_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `bucket_id` | `BIGINT NOT NULL` | `FK fk_qsl_bucket` -> `quantity_stock_bucket(bucket_id)` (`ON DELETE RESTRICT`) |
| `movement_type` | `VARCHAR(32) NOT NULL` | `CHECK (movement_type IN ('RECEIPT', 'ALLOCATION', 'RESERVATION', 'TRANSFER', 'RETURN', 'DISPOSAL', 'ADJUSTMENT'))` |
| `quantity_delta` | `INT NOT NULL` | Signed physical on-hand delta (`-2,147,483,647 .. +2,147,483,647`) |
| `reserved_delta` | `INT NOT NULL DEFAULT 0` | Signed reservation hold delta (`-2,147,483,647 .. +2,147,483,647`) |
| `acquisition_line_id` | `BIGINT NULL` | `FK fk_qsl_acq_line` -> `acquisition_line(acquisition_line_id)` (`ON DELETE RESTRICT`) |
| `reason_code` | `VARCHAR(64) NULL` | Mandatory non-blank for `ADJUSTMENT` (`FR-ALL-04`) |
| `reason_text` | `VARCHAR(500) NULL` | Mandatory non-blank for `ADJUSTMENT` and `DISPOSAL` |
| `discrepancy_reference_id` | `BIGINT NULL` | Optional M09 verification discrepancy reference |
| `bulk_allocation_batch_id` | `BIGINT NULL` | Optional M05 `bulk_allocation_batch` reference |
| `reference_entity_type` | `VARCHAR(64) NULL` | Originating workflow entity (`ACQUISITION_LINE`, `PROVISION_REQUEST`, `TRANSFER`, `DISPOSAL`, `VERIFICATION_DISCREPANCY`, etc.) |
| `reference_entity_id` | `VARCHAR(64) NULL` | Originating workflow entity ID (links paired `TRANSFER` entries, reservation IDs, disposal IDs) |
| `acted_by_user_id` | `BIGINT NOT NULL` | `FK fk_qsl_actor` -> `user_account(user_id)` |
| `acted_by_person_id` | `VARCHAR(64) NOT NULL` | Snapshot of `AuthenticatedPrincipal.institutionalPersonId()` |
| `request_id` | `VARCHAR(64) NOT NULL` | Server correlation UUID from `RequestCorrelationFilter` |
| `occurred_at_utc` | `DATETIME(6) NOT NULL` | UTC movement timestamp |

**Indexes:**
- `INDEX idx_qsl_bucket_occurred (bucket_id, occurred_at_utc, ledger_entry_id)` *(supports stable paginated ordering with `ledger_entry_id` tie-breaker)*
- `INDEX idx_qsl_acq_line (acquisition_line_id)`
- `INDEX idx_qsl_movement_type (movement_type, occurred_at_utc, ledger_entry_id)`
- `INDEX idx_qsl_ref_entity (reference_entity_type, reference_entity_id)`
- `INDEX idx_qsl_request_id (request_id)`

**Movement-Type-Specific `CHECK` Constraints (Individual-Row Database Enforcement):**
```sql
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
```
**Transactional Service Invariants (Enforced by `StockLedgerGateway`, NOT by MySQL `CHECK` Constraints):**
- Ordinary MySQL `CHECK` constraints validate **single-row** properties only and cannot enforce cross-row pairing.
- For **`TRANSFER`**, `StockLedgerGateway` enforces atomically inside one `TransactionManager` transaction:
  1. Two linked `quantity_stock_ledger` rows sharing one stable `reference_entity_id` (source bucket `quantity_delta = -N`, destination bucket `quantity_delta = +N`, where `N > 0`).
  2. Both buckets locked `FOR UPDATE` in deterministic ascending `bucket_id ASC` order.
  3. Source bucket unreserved balance remains `>= 0`; total institutional stock across both buckets is conserved (`(-N) + (+N) = 0`).
  4. A transfer cannot be persisted as a single ordinary movement changing only one bucket.
- Similarly, paired `ALLOCATION` / `RETURN` conservation and `AssetManager != Inspector` Separation of Duties on `ADJUSTMENT` are enforced transactionally by `StockLedgerGateway`.

---

## 3. Numeric Bounds, Projection Integrity & Least-Privilege Grants

### 3.1 Numeric Bounds
- **Bucket `on_hand_quantity` & `reserved_quantity`:** `INT` (`0 .. 2,147,483,647`), `0 <= reserved_quantity <= on_hand_quantity`.
- **Ledger `quantity_delta` & `reserved_delta`:** `INT` (`-2,147,483,647 .. +2,147,483,647`); single-request `RECEIPT` delta `1 .. 1,000,000`. Java services compute updated projections using `Math.addExact(current, delta)` before SQL `UPDATE` so overflow throws a deterministic `400`/`409` error rather than wrapping.
- **Cumulative Ledger Sum (`SUM(quantity_delta)` / `SUM(reserved_delta)`):** Evaluated as `BIGINT` (`long`) during consistency checks.

### 3.2 Projection Integrity & Recovery
- `QuantityStockRepository` (invoked exclusively by `InventoryRegistrationService` for `RECEIPT` and `StockLedgerGateway` for M05–M10 movements) is the **sole** component permitted to update `quantity_stock_bucket.on_hand_quantity` and `reserved_quantity`.
- Every projection update runs inside `TransactionManager` under `SELECT ... FROM quantity_stock_bucket WHERE bucket_id = ? FOR UPDATE`, paired atomically with `INSERT INTO quantity_stock_ledger`.
- Integrity verification (`verifyProjectionMatchesLedger`) executes an InnoDB locking current read (`SELECT quantity_delta, reserved_delta FROM quantity_stock_ledger WHERE bucket_id = ? ORDER BY ledger_entry_id ASC FOR SHARE`, permitted under `SELECT, INSERT` runtime grants) after ledger `INSERT` and before the bucket `UPDATE`, accumulating `long` (`BIGINT`) totals using `Math.addExact` to prevent stale `REPEATABLE READ` snapshot false positives and cross-bucket gap-lock deadlocks while keeping same-bucket movements serialized. Any mismatch fails closed (`409 CONFLICT` without silent auto-repair), rolls back atomically, and requires an explicit, audited administrator-authorized repair procedure.

### 3.3 Runtime Grants (`02-grant-runtime-privileges.sql`)
For both `iams` and `iams_test` schemas (`iams_runtime`):
- `individual_asset`: `SELECT, INSERT, UPDATE` (**NO `DELETE`**)
- `quantity_stock_bucket`: `SELECT, INSERT, UPDATE` (**NO `DELETE`**)
- `quantity_stock_ledger`: `SELECT, INSERT` (**NO `UPDATE`, NO `DELETE`**)
