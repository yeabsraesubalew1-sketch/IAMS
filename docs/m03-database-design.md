# IAMS — M03 Database Design
## V4 & V5 Schema, Immutability, Global Lock Hierarchy, and Runtime Grants

**Planned Migration Artifacts (Per Frozen `OD-M03-01`):**
- `iams-server/src/main/resources/db/migration/V4__asset_catalogue_and_acquisitions.sql`
- `iams-server/src/main/resources/db/migration/V5__inventory_scope_category_integration.sql`

**Unmodified & Reserved Migrations:**
- `V1__init_infrastructure.sql` (M00 — Unmodified)
- `V2__organization_and_locations.sql` (M02 — Unmodified)
- `V3__auth_and_users.sql` (M01 — Unmodified)
- `V6__location_custodian_integration.sql` (Reserved for M02 deferred Location Custodian FK — **NOT consumed by M03**)

**Database Engine:** MySQL 8.0+ (`InnoDB`, `utf8mb4`, `utf8mb4_unicode_ci`, UTC `DATETIME(6)`, calendar business `DATE`)

---

## 1. Exact V4 vs. V5 Division (`OD-M03-01`)

- **`V4__asset_catalogue_and_acquisitions.sql`** owns every M03 schema table:
  1. `asset_category`
  2. `asset_type`
  3. `acquisition_code_sequence`
  4. `acquisition`
  5. `acquisition_line`
  6. `acquisition_delivery`
  7. `acquisition_correction_note`
- **`V5__inventory_scope_category_integration.sql`** completes M01's deferred Asset Manager category-scope integration without duplicating category data:
  - Creates `asset_manager_scope_category` joining `V3.asset_manager_scope(scope_id)` to `V4.asset_category(category_id)`, enabling `UserInventoryScopeRepository` to persist and query `InventoryScopeDto.categoryIds` and activating `JdbcAssetCategoryDirectory` in `ServerServices`.
  - No alterations to `V3` tables or `location` (`V6` stays reserved).

---

## 2. V4 Table Definitions (`V4__asset_catalogue_and_acquisitions.sql`)

### 2.1 `asset_category` (Owner: M03)
| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `category_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `category_code` | `VARCHAR(64) NULL` | Optional trimmed display code (blank -> `NULL`) |
| `category_code_canonical` | `VARCHAR(64) NULL` | Uppercase trimmed; `UNIQUE KEY uk_asset_category_code_canonical` |
| `category_name` | `VARCHAR(150) NOT NULL` | Required trimmed display name |
| `category_name_canonical` | `VARCHAR(150) NOT NULL` | Collapsed uppercase `Locale.ROOT`; `UNIQUE KEY uk_asset_category_name_canonical` |
| `description` | `VARCHAR(500) NULL` | Optional description |
| `active_status` | `VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'` | `CHECK (active_status IN ('ACTIVE', 'ARCHIVED'))`, indexed `idx_asset_category_status` |
| `created_by_user_id` | `BIGINT NOT NULL` | `FK fk_asset_category_created_by` -> `user_account(user_id)` |
| `updated_by_user_id` | `BIGINT NOT NULL` | `FK fk_asset_category_updated_by` -> `user_account(user_id)` |
| `created_at_utc` | `DATETIME(6) NOT NULL` | UTC creation timestamp |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC last update timestamp |

### 2.2 `asset_type` (Owner: M03)
| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `asset_type_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `category_id` | `BIGINT NOT NULL` | `FK fk_asset_type_category` -> `asset_category(category_id)` (`ON DELETE RESTRICT`) |
| `type_code` | `VARCHAR(64) NULL` | Optional code |
| `type_code_canonical` | `VARCHAR(64) NULL` | Uppercase trimmed; `UNIQUE KEY uk_asset_type_code_canonical` |
| `type_name` | `VARCHAR(150) NOT NULL` | Required display name |
| `type_name_canonical` | `VARCHAR(150) NOT NULL` | Collapsed uppercase name |
| `manufacturer` | `VARCHAR(120) NULL` | Optional manufacturer (`OD-M03-02`; blank -> `NULL`) |
| `manufacturer_canonical` | `VARCHAR(120) NOT NULL DEFAULT ''` | `""` when `manufacturer IS NULL`, else collapsed uppercase (guarantees composite uniqueness) |
| `model` | `VARCHAR(120) NULL` | Optional model (`OD-M03-02`; blank -> `NULL`) |
| `model_canonical` | `VARCHAR(120) NOT NULL DEFAULT ''` | `""` when `model IS NULL`, else collapsed uppercase |
| `description` | `VARCHAR(500) NULL` | Optional description |
| `inventory_mode` | `VARCHAR(32) NOT NULL` | `CHECK (inventory_mode IN ('INDIVIDUALLY_TRACKED', 'QUANTITY_TRACKED'))` |
| `inventory_mode_locked` | `TINYINT(1) NOT NULL DEFAULT 0` | `CHECK (inventory_mode_locked IN (0, 1))`; set permanently to `1` only on first M04 registration (`OD-M03-04`) |
| `inventory_mode_locked_at_utc` | `DATETIME(6) NULL` | UTC timestamp when first locked |
| `borrow_eligible` | `TINYINT(1) NOT NULL DEFAULT 0` | `CHECK (borrow_eligible IN (0, 1))` |
| `mandatory_custodian` | `TINYINT(1) NOT NULL DEFAULT 0` | `CHECK (mandatory_custodian IN (0, 1))` |
| `active_status` | `VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'` | `CHECK (active_status IN ('ACTIVE', 'ARCHIVED'))` |
| `created_by_user_id` | `BIGINT NOT NULL` | `FK fk_asset_type_created_by` -> `user_account(user_id)` |
| `updated_by_user_id` | `BIGINT NOT NULL` | `FK fk_asset_type_updated_by` -> `user_account(user_id)` |
| `created_at_utc` | `DATETIME(6) NOT NULL` | UTC creation timestamp |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC last update timestamp |

Constraints & Indexes:
- `UNIQUE KEY uk_asset_type_identity (category_id, type_name_canonical, manufacturer_canonical, model_canonical)`
- `CONSTRAINT chk_asset_type_quantity_flags CHECK (inventory_mode = 'INDIVIDUALLY_TRACKED' OR (mandatory_custodian = 0 AND borrow_eligible = 0))` (`OD-M03-03`)
- `INDEX idx_asset_type_cat_status (category_id, active_status)`
- `INDEX idx_asset_type_mode_status (inventory_mode, active_status)`

### 2.3 `acquisition_code_sequence` (Owner: M03)
| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `sequence_year` | `INT NOT NULL` | `PRIMARY KEY` (institutional calendar year `YYYY`) |
| `last_sequence` | `BIGINT NOT NULL DEFAULT 0` | `CHECK (last_sequence >= 0)`; upserted & locked `SELECT ... FOR UPDATE` inside creation tx for atomic concurrent `ACQ-YYYY-NNNN` generation (`OD-M03-05`) |

### 2.4 `acquisition` (Owner: M03)
| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `acquisition_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `acquisition_code` | `VARCHAR(64) NOT NULL` | Immutable committed display code |
| `acquisition_code_canonical` | `VARCHAR(64) NOT NULL` | Immutable uppercase trimmed; `UNIQUE KEY uk_acquisition_code_canonical` |
| `acquisition_type` | `VARCHAR(32) NOT NULL` | Immutable committed enum: `CHECK (acquisition_type IN ('PURCHASE', 'DONATION', 'TRANSFER_IN', 'OPENING_INVENTORY', 'OTHER'))` |
| `original_acquisition_date` | `DATE NOT NULL` | **Immutable** committed calendar business date (in `ServerConfig.institutionalTimezone()`) |
| `effective_acquisition_date` | `DATE NOT NULL` | Effective calendar date (mutable exclusively via applied `DATE_CORRECTION` note) |
| `source_details` | `VARCHAR(500) NOT NULL` | **Immutable** committed supplier/donor/count source text |
| `notes` | `VARCHAR(1000) NULL` | Mutable administrative remarks (updatable via `PATCH` notes-only DTO) |
| `created_by_user_id` | `BIGINT NOT NULL` | `FK fk_acquisition_created_by` -> `user_account(user_id)` |
| `created_at_utc` | `DATETIME(6) NOT NULL` | UTC creation timestamp |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC update timestamp |

Indexes: `idx_acquisition_type_date (acquisition_type, effective_acquisition_date)`, `idx_acquisition_effective_date (effective_acquisition_date)`.

### 2.5 `acquisition_line` (Owner: M03)
| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `acquisition_line_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `acquisition_id` | `BIGINT NOT NULL` | `FK fk_acq_line_acquisition` -> `acquisition(acquisition_id)` (`ON DELETE RESTRICT`) |
| `line_number` | `INT NOT NULL` | `CHECK (line_number >= 1)`; `UNIQUE KEY uk_acq_line_number (acquisition_id, line_number)` |
| `asset_type_id` | `BIGINT NOT NULL` | **Immutable** `FK fk_acq_line_asset_type` -> `asset_type(asset_type_id)` (`ON DELETE RESTRICT`) |
| `original_unit_cost` | `DECIMAL(15, 2) NOT NULL` | **Immutable** committed cost; `CHECK (original_unit_cost >= 0.00)` |
| `original_currency` | `CHAR(3) NOT NULL` | **Immutable** committed ISO-4217 currency |
| `effective_unit_cost` | `DECIMAL(15, 2) NOT NULL` | Mutable exclusively upon Admin-approved `COST_CORRECTION`; `CHECK (effective_unit_cost >= 0.00)` |
| `effective_currency` | `CHAR(3) NOT NULL` | Mutable exclusively upon Admin-approved `COST_CORRECTION` |
| `expected_quantity` | `INT NULL` | **Immutable** optional expected count; `CHECK (expected_quantity IS NULL OR expected_quantity >= 1)` |
| `cumulative_received_quantity` | `INT NOT NULL DEFAULT 0` | Updated exclusively by `AcquisitionDelivery` (`+qty`) or audited `RECEIVED_QUANTITY_CORRECTION`; `CHECK (cumulative_received_quantity >= 0)` |
| `cumulative_registered_quantity` | `INT NOT NULL DEFAULT 0` | Updated exclusively by M03 `AcquisitionRegistrationGateway`; `CHECK (cumulative_registered_quantity >= 0)` |
| `originating_provision_request_line_id` | `BIGINT NULL` | Optional future M06 `provision_request_line` ID (no placeholder table/FK in `V4`; indexed `idx_acq_line_prov_req_line`) |
| `line_notes` | `VARCHAR(500) NULL` | Mutable descriptive remarks |
| `created_at_utc` | `DATETIME(6) NOT NULL` | UTC creation timestamp |
| `updated_at_utc` | `DATETIME(6) NOT NULL` | UTC last update timestamp |

Constraints & Indexes:
- `CONSTRAINT chk_acq_line_registered_ceiling CHECK (cumulative_registered_quantity <= cumulative_received_quantity)`
- `INDEX idx_acq_line_asset_type (asset_type_id)`
- `INDEX idx_acq_line_prov_req_line (originating_provision_request_line_id)`

### 2.6 `acquisition_delivery` (Owner: M03 — Strictly Immutable Append-Only Log)
| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `delivery_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `acquisition_line_id` | `BIGINT NOT NULL` | `FK fk_acq_delivery_line` -> `acquisition_line(acquisition_line_id)` (`ON DELETE RESTRICT`) |
| `delivery_sequence` | `INT NOT NULL` | `CHECK (delivery_sequence >= 1)`; `UNIQUE KEY uk_acq_delivery_seq (acquisition_line_id, delivery_sequence)` |
| `delivery_date` | `DATE NOT NULL` | Calendar business date (`1970-01-01 <= delivery_date <= institutionalToday`; may precede acquisition date; unaffected by `DATE_CORRECTION`) |
| `quantity_received` | `INT NOT NULL` | `CHECK (quantity_received >= 1)` |
| `delivery_reference` | `VARCHAR(120) NULL` | Optional GRN / packing slip code |
| `notes` | `VARCHAR(500) NULL` | Optional remarks |
| `recorded_by_user_id` | `BIGINT NOT NULL` | `FK fk_acq_delivery_user` -> `user_account(user_id)` |
| `recorded_at_utc` | `DATETIME(6) NOT NULL` | UTC record creation timestamp |

### 2.7 `acquisition_correction_note` (Owner: M03)
| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `correction_note_id` | `BIGINT NOT NULL AUTO_INCREMENT` | `PRIMARY KEY` |
| `note_code` | `VARCHAR(64) NOT NULL` | Unique reference; `UNIQUE KEY uk_acq_corr_code` |
| `acquisition_id` | `BIGINT NOT NULL` | `FK fk_acq_corr_acquisition` -> `acquisition(acquisition_id)` |
| `acquisition_line_id` | `BIGINT NULL` | Null for `DATE_CORRECTION`; FK -> `acquisition_line(acquisition_line_id)` for line corrections |
| `correction_type` | `VARCHAR(32) NOT NULL` | `CHECK (correction_type IN ('COST_CORRECTION', 'RECEIVED_QUANTITY_CORRECTION', 'DATE_CORRECTION'))` |
| `correction_status` | `VARCHAR(32) NOT NULL` | `CHECK (correction_status IN ('PENDING_APPROVAL', 'APPLIED', 'REJECTED', 'CANCELLED'))` |
| `requires_admin_approval` | `TINYINT(1) NOT NULL` | `1` for `COST_CORRECTION`, `0` for `RECEIVED_QUANTITY_CORRECTION` & `DATE_CORRECTION` (`OD-M03-07`) |
| `before_unit_cost` / `after_unit_cost` | `DECIMAL(15, 2) NULL` | `COST_CORRECTION` baseline & proposed/applied values (`>= 0.00`) |
| `before_currency` / `after_currency` | `CHAR(3) NULL` | `COST_CORRECTION` baseline & proposed/applied currency |
| `before_received_quantity` / `after_received_quantity` | `INT NULL` | `RECEIVED_QUANTITY_CORRECTION` snapshot & applied quantity (`>= 0`) |
| `before_acquisition_date` / `after_acquisition_date` | `DATE NULL` | `DATE_CORRECTION` snapshot & applied calendar date |
| `reason` | `VARCHAR(500) NOT NULL` | Mandatory rationale |
| `submitted_by_user_id` | `BIGINT NOT NULL` | `FK fk_acq_corr_submitter` -> `user_account(user_id)` |
| `submitted_by_person_id` | `VARCHAR(64) NOT NULL` | Submitter canonical person ID snapshot for SoD check |
| `submitted_at_utc` | `DATETIME(6) NOT NULL` | UTC submission timestamp |
| `reviewed_by_user_id` | `BIGINT NULL` | `FK fk_acq_corr_reviewer` -> `user_account(user_id)` (non-null on Admin approve/reject) |
| `reviewed_by_person_id` | `VARCHAR(64) NULL` | Reviewer canonical person ID |
| `reviewed_at_utc` | `DATETIME(6) NULL` | UTC approval/rejection timestamp |
| `review_notes` | `VARCHAR(500) NULL` | Optional approval comment / mandatory rejection rationale |
| `applied_at_utc` | `DATETIME(6) NULL` | UTC timestamp when effective value changed |

Constraints & Indexes:
- `CONSTRAINT chk_acq_corr_target CHECK ((correction_type = 'DATE_CORRECTION' AND acquisition_line_id IS NULL) OR (correction_type IN ('COST_CORRECTION', 'RECEIVED_QUANTITY_CORRECTION') AND acquisition_line_id IS NOT NULL))`
- `CONSTRAINT chk_acq_corr_admin_rule CHECK ((correction_type = 'COST_CORRECTION' AND requires_admin_approval = 1) OR (correction_type <> 'COST_CORRECTION' AND requires_admin_approval = 0))`
- `INDEX idx_acq_corr_status (correction_status, correction_type)`
- `INDEX idx_acq_corr_acq (acquisition_id, acquisition_line_id, correction_status)`

---

## 3. V5 Table Definition (`V5__inventory_scope_category_integration.sql`)

### 3.1 `asset_manager_scope_category` (Owner: M01 Scope Integration)
| Column | Type & Nullability | Constraints / Purpose |
|---|---|---|
| `scope_id` | `BIGINT NOT NULL` | `FK fk_am_scope_cat_scope` -> `V3.asset_manager_scope(scope_id)` (`ON DELETE CASCADE`) |
| `category_id` | `BIGINT NOT NULL` | `FK fk_am_scope_cat_category` -> `V4.asset_category(category_id)` (`ON DELETE RESTRICT`) |
| `PRIMARY KEY` | `(scope_id, category_id)` | Indexed via `idx_am_scope_cat_category (category_id)` |

---

## 4. Global Concurrency Control & Immutability

### 4.1 Single Canonical Global Lock Hierarchy (Mandatory Across All Transactions)
Every M03 and M04-coupled transaction acquiring more than one row lock **must** acquire `SELECT ... FOR UPDATE` locks strictly in this top-down order:

1. `asset_category` (ordered by `category_id ASC`)
2. `asset_type` (ordered by `asset_type_id ASC`)
3. `acquisition_code_sequence` (by `sequence_year ASC`, only on auto-generated acquisition creation)
4. `acquisition` (ordered by `acquisition_id ASC`)
5. `acquisition_line` (ordered by `acquisition_line_id ASC`)
6. `acquisition_correction_note` (ordered by `correction_note_id ASC`)
7. `[Future M04 inventory rows: individual_asset / quantity_stock_ledger]`
8. `audit_log` (append-only `INSERT`)

### 4.2 Exact Locking Sequence per Operation

| Operation | Exact `FOR UPDATE` Sequence & Ordering | Concurrency Guarantees |
|---|---|---|
| Update/Archive `AssetCategory` | `1. asset_category(id)` | Checks active child `asset_type` count safely under parent lock |
| Create `AssetType` | `1. asset_category(catId)` | Rejects archived category concurrently |
| Update/Archive `AssetType` | `1. asset_category(min, max if moving)` -> `2. asset_type(typeId)` | Prevents mode flip during concurrent M04 first registration |
| Create `Acquisition` | `1. asset_type(sorted IDs ASC)` -> `2. acquisition_code_sequence(year)` | Prevents concurrent code collision; `ON DUPLICATE` manual code handled cleanly without check-then-insert race |
| Record Partial Delivery | `1. acquisition(acqId)` -> `2. acquisition_line(lineId)` | Reads `MAX(delivery_sequence) + 1`, inserts `acquisition_delivery`, increments `cumulative_received_quantity` |
| Submit Cost Correction | `1. asset_type(typeId)` -> `2. acquisition(acqId)` -> `3. acquisition_line(lineId)` -> `4. pending acquisition_correction_note check` | Prevents duplicate pending `COST_CORRECTION` on same line |
| Approve / Reject / Cancel Cost Correction | Pre-read `acquisition_id`, `acquisition_line_id` by `noteId`, then lock: `1. acquisition(acqId)` -> `2. acquisition_line(lineId)` -> `3. acquisition_correction_note(noteId)` | Eliminates lock inversion vs. delivery/registration/submission; guarded by `PENDING_APPROVAL` and stale-baseline check |
| Apply Qty Correction | `1. acquisition(acqId)` -> `2. acquisition_line(lineId)` | Enforces `newReceived >= cumulativeRegisteredQuantity` atomically |
| Apply Date Correction | `1. acquisition(acqId)` -> `2. all acquisition_line(lineId ASC) for acquisition` | Verifies category scope across all lines |
| M04 Registration (`AcquisitionRegistrationGateway`) | `1. asset_type(typeId)` -> `2. acquisition(acqId)` -> `3. acquisition_line(lineId)` -> `[4. M04 inserts]` | Serializes competing registrations hitting ceiling; rolls back `registered_qty` & `inventory_mode_locked` atomically on M04 duplicate tag/failure |

### 4.3 Isolation, Error Handling & Immutability Mechanics
- **Isolation & Indexes:** InnoDB `REPEATABLE READ` + `FOR UPDATE` on indexed PK/`(acquisition_id, acquisition_line_id, correction_status)` keys avoids table scans.
- **No Blind Retries:** Unexpected InnoDB deadlock (`SQLState 40001` / `1213`) or lock-wait timeout (`1205`) aborts and rolls back atomically via `TransactionManager`, returning `409 CONFLICT` / `503 SERVICE_UNAVAILABLE` with zero leaked SQL.
- **Immutability Enforcement Without Redundant Triggers:**
  1. `acquisition_delivery` has zero `UPDATE`/`DELETE` privileges for `iams_runtime`.
  2. Repository classes expose **no** SQL `UPDATE` touching Tier 1 columns (`acquisition_code`, `acquisition_type`, `original_acquisition_date`, `source_details`, `asset_type_id`, `original_unit_cost`, `original_currency`, `expected_quantity`), nor any `UPDATE` moving terminal `acquisition_correction_note` rows (`APPLIED`, `REJECTED`, `CANCELLED`).
  3. Protected Tier 3 columns (`effective_*`, `cumulative_*`) change only via dedicated service methods requiring verified permissions, locks, and atomic audit records.

---

## 5. Runtime Least-Privilege Grants (`infrastructure/mysql/02-grant-runtime-privileges.sql`)

Applied to `iams_runtime` on both `iams` and `iams_test`:
- `asset_category`: `SELECT, INSERT, UPDATE` (no `DELETE`)
- `asset_type`: `SELECT, INSERT, UPDATE` (no `DELETE`)
- `acquisition_code_sequence`: `SELECT, INSERT, UPDATE` (no `DELETE`)
- `acquisition`: `SELECT, INSERT, UPDATE` (no `DELETE`)
- `acquisition_line`: `SELECT, INSERT, UPDATE` (no `DELETE`)
- `acquisition_delivery`: `SELECT, INSERT` (**no `UPDATE` and no `DELETE`**)
- `acquisition_correction_note`: `SELECT, INSERT, UPDATE` (no `DELETE`)
- `asset_manager_scope_category`: `SELECT, INSERT, DELETE` (matching `V3.asset_manager_scope_department`)
