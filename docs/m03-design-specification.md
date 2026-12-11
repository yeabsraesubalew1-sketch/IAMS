# IAMS — M03 Design Specification
## Asset Catalogue & Acquisition Management

**Project:** Institutional Asset Management System (IAMS)  
**Institution:** Debre Berhan University  
**Release:** `1.0` (`1.0.0-SNAPSHOT`)  
**Module:** `M03 — Asset Catalogue & Acquisition Management`  
**Phase Status:** Final Design Specification (Owner Decisions `OD-M03-01`–`OD-M03-07` Frozen; Awaiting Approval for Implementation — Not Yet Implemented)  
**Authoritative Requirements Source:** [IAMS-SRS-2026.pdf](../IAMS-SRS-2026.pdf)

---

## 1. Purpose, Scope, and Module Boundaries

### 1.1 Responsibilities (In Scope for M03)
M03 implements the authoritative institutional **Asset Catalogue** and **Acquisition Provenance** foundation required before M04 inventory records and stock movements can be registered:

1. **Three-Level Asset Classification Support (`FR-CAT-01`):**
   - Level 1: **Asset Category** (`AssetCategory`) — top-level classification groupings (e.g., Computing, Furniture, Laboratory Equipment) with unique canonical identity and non-destructive archival.
   - Level 2: **Asset Type** (`AssetType`) — specific equipment/resource definitions storing type name, optional manufacturer and model (`OD-M03-02`), immutable `InventoryMode`, `borrowEligible` flag, `mandatoryCustodian` flag, optional code/description, and active/archive lifecycle.
   - Level 3 Boundary: Individual Assets and Quantity-Tracked Stock (owned by **M04**) inherit their classification, inventory mode, borrow eligibility, and custodian mandate from their `AssetType`.
2. **Dual Inventory Mode Policy & Immutability (`FR-CAT-02`, `FR-CAT-03`):**
   - Strictly classifies every `AssetType` as `INDIVIDUALLY_TRACKED` or `QUANTITY_TRACKED`.
   - Enforces frozen policy `OD-M03-03`: a `QUANTITY_TRACKED` `AssetType` cannot enable `borrowEligible` or `mandatoryCustodian` (`400 VALIDATION_ERROR` + DB `CHECK`).
   - Enforces frozen policy `OD-M03-04`: `inventoryMode` locks permanently (`inventory_mode_locked = 1`) only when the first actual M04 inventory registration (`IndividualAsset` or `QuantityStockLedger` receipt) occurs. Creating an acquisition line or recording a delivery does **not** lock `inventoryMode`, and subsequently retiring or archiving inventory never unlocks it. Automated mode conversion is excluded from Release 1.0.
   - Enforces archive-only retirement (`ACTIVE` -> `ARCHIVED`) without hard deletion.
3. **Multi-Line Acquisitions & Partial Deliveries (`FR-ACQ-01`, `FR-ACQ-02`):**
   - Multi-line acquisition headers with unique human-readable `acquisitionCode` (system-generated `ACQ-YYYY-NNNN` by default, or validated manually supplied uppercase code per `OD-M03-05`), `AcquisitionType` (`PURCHASE`, `DONATION`, `TRANSFER_IN`, `OPENING_INVENTORY`, `OTHER`), `acquisitionDate`, and `sourceDetails`.
   - Per-line `AssetType` reference, committed `unitCost` and `currency`, optional `expectedQuantity`, `cumulativeReceivedQuantity`, `cumulativeRegisteredQuantity`, and optional `originatingProvisionRequestLineId`.
   - Immutable append-only physical delivery records (`AcquisitionDelivery`) supporting multiple partial deliveries and Opening Inventory UI entry (no CSV import per SRS Section 1.3 & 8.1.2).
4. **Received-Quantity Ceiling & M03/M04 Provenance Boundary (`FR-ACQ-03`):**
   - Guarantees `0 <= cumulativeRegisteredQuantity <= cumulativeReceivedQuantity` at transaction-lock and DB-constraint levels.
   - Exposes server-internal `AcquisitionRegistrationGateway` so M04 executes asset/stock creation and acquisition registration accounting inside M04's single ACID JDBC transaction while leaving all M04 authorization and inventory rules strictly inside M04.
5. **Immutable Original & Audited Effective Correction Workflows (`FR-ACQ-04`):**
   - Enforces non-overwritable original committed values (`original_acquisition_date`, `original_unit_cost`, `original_currency`, committed `expected_quantity`, `acquisition_code`, `acquisition_type`, `source_details`) and immutable delivery history (`acquisition_delivery`).
   - Direct `PATCH`/`PUT` modification attempts against protected financial, date, type, or received/registered quantity fields return **`409 CONFLICT`**.
   - Provides structured `CorrectionAdjustmentNote` workflows per `OD-M03-07`:
     - `COST_CORRECTION` (unit cost and/or currency) requires `INSTITUTIONAL_ADMINISTRATOR` approval (`Permission.ACQUISITION_COST_CORRECTION_APPROVE` + Separation of Duties `Submitter != Approver`).
     - `RECEIVED_QUANTITY_CORRECTION` (enforcing `newCumulativeReceivedQuantity >= cumulativeRegisteredQuantity`) and `DATE_CORRECTION` are audited `ASSET_MANAGER` operations applied atomically on submission without routing through administrator approval.
6. **M01 Category-Scope Integration (`OD-M03-01`, `V5`):**
   - Replaces M01's `FailClosedAssetCategoryDirectory` with `JdbcAssetCategoryDirectory` and activates `asset_manager_scope_category` persistence in `UserInventoryScopeRepository` (`V5`) without changing M01 API contracts or `V3`.

### 1.2 Explicit Exclusions (Out of Scope for M03)
- **M04 Ownership:** Individual Asset table (`individual_asset`), global asset tag uniqueness (`AST-*`), serial numbers, 7-dimension asset state, Derived Availability, Quantity Stock Ledger (`quantity_stock_ledger`), and all M04 inventory authorization/state rules.
- **M05 Ownership:** Allocations, bulk allocation batches, interdepartmental transfers, location moves, and custodian changes.
- **M06 Ownership:** Resource Provision Requests, `provision_request_line` tables (zero placeholder tables or FKs in M03), approvals, and reservations.
- **M02 Deferred Work:** Location Custodian FK integration remains reserved in `V6__location_custodian_integration.sql` (`FR-ORG-02`); M03 strictly uses `V4` and `V5`.
- **Release 1.0 Exclusions:** CSV import, purchase orders, financial GL accounting/depreciation, file-upload attachments, SMTP email, and destructive deletion.

---

## 2. Architectural & Dependency Alignment

M03 preserves the Maven multi-module boundary established in M00–M02 (`pom.xml`):
- **`iams-api-contracts`**: Pure immutable Java records, enums, constants, and Jackson annotations (`JsonCodec`-compatible). Zero JDBC, Servlet, or JavaFX dependencies.
- **`iams-server`**: Jakarta Servlet 6.0 WAR (`/api/v1`), MySQL 8.0+ InnoDB, Flyway 10.20.1 (`V4` and `V5`), HikariCP, parameterized JDBC via `TransactionManager`, atomic audit writes via `AuditWriter` / `JdbcAuditWriter`, and existing M01 `AuthorizationService` / `SeparationOfDuties`.
- **`iams-desktop`**: JavaFX 21 UI using `IamsHttpClient` (`sendAsync()`) exclusively over HTTP/JSON. Zero JDBC drivers, SQL, or direct database access.

Unmodified accepted baselines: `V1__init_infrastructure.sql`, `V2__organization_and_locations.sql`, `V3__auth_and_users.sql`, M01 auth/user/scope API DTOs, `Permission`, `RolePermissionCatalog`, `AuthorizationService`, `ResourceScope`, `SeparationOfDuties`, and M02 `DepartmentDirectory` / `LocationService`.

---

## 3. Domain Model & Business Rules

### 3.1 Asset Category (`AssetCategory`)
- **Attributes:** `categoryId`, `categoryName` (required, trimmed whitespace-collapsed, 1–150 chars), `categoryCode` (optional, trimmed, max 64 chars, no whitespace; blank -> `null`), `description` (optional, max 500 chars; blank -> `null`), `status` (`OrganizationStatus.ACTIVE` | `ARCHIVED`), `createdAtUtc`, `updatedAtUtc`.
- **Uniqueness & Canonicalization:**
  - `categoryNameCanonical`: trimmed, internal whitespace collapsed, uppercased in `Locale.ROOT`. Unique across active and archived records (`409 CONFLICT` on collision).
  - `categoryCodeCanonical`: trimmed uppercase `Locale.ROOT` (`null` if omitted). Unique among all non-null codes across active and archived records (`409 CONFLICT` on collision).
- **Lifecycle & Archival:**
  - Archived categories reject `PATCH` updates (`409 CONFLICT`), reject new or moved `AssetType` assignments (`409 CONFLICT`), and fail `JdbcAssetCategoryDirectory` active-validation for new Asset Manager restricted scopes (`400 VALIDATION_ERROR`).
  - Archiving a category with any `ACTIVE` child `AssetType` fails with `409 CONFLICT` (no silent cascading archival). Archived categories retain historical identity (`NFR-INT-03`).

### 3.2 Asset Type (`AssetType`)
- **Attributes:** `assetTypeId`, `categoryId` (FK to active `AssetCategory`), `typeCode` (optional, max 64 chars, unique when non-null), `typeName` (required, 1–150 chars), `manufacturer` (optional, max 120 chars; blank -> `null`, per `OD-M03-02`), `model` (optional, max 120 chars; blank -> `null`, per `OD-M03-02`), `description` (optional, max 500 chars; blank -> `null`), `inventoryMode` (`INDIVIDUALLY_TRACKED` | `QUANTITY_TRACKED`), `inventoryModeLocked` (boolean, default `false`), `borrowEligible` (boolean), `mandatoryCustodian` (boolean), `status` (`ACTIVE` | `ARCHIVED`), `createdAtUtc`, `updatedAtUtc`.
- **Composite Identity Uniqueness:**
  - `(categoryId, typeNameCanonical, manufacturerCanonical, modelCanonical)` where null `manufacturer`/`model` coalesce to `""` in canonical form. Prevents duplicate equipment definitions within a category even when manufacturer and/or model are omitted.
- **Quantity-Tracked Policy Rule (`OD-M03-03`):**
  - When `inventoryMode == QUANTITY_TRACKED`, both `borrowEligible` and `mandatoryCustodian` must be `false`. Requests attempting to set either flag to `true` on create or update are rejected with `400 VALIDATION_ERROR` and backed by database constraint `chk_asset_type_quantity_flags`.
- **Inventory Mode Immutability (`FR-CAT-03`, `OD-M03-04`):**
  - `inventoryMode` locks permanently (`inventory_mode_locked = 1`, `inventory_mode_locked_at_utc` set) when the first actual inventory registration occurs through `AcquisitionRegistrationGateway`.
  - Creating an acquisition line or recording a delivery does **not** set `inventory_mode_locked = 1`.
  - Once locked, archiving or retiring inventory records in M04 never resets `inventory_mode_locked` to `0`.
  - On `PATCH /api/v1/catalogue/types/{id}` changing `inventoryMode`, the backend locks `asset_type` `FOR UPDATE` and rejects the change with `409 CONFLICT` if `inventory_mode_locked == true` **or** `AssetTypeInventoryReferenceQuery.hasInventoryHistory(conn, assetTypeId) == true` (safety cross-check against future M04 `individual_asset` and `quantity_stock_ledger`).
- **Archival:** Archived `AssetType` records reject direct edits (`409 CONFLICT`) and cannot be referenced by new acquisition lines (`400`/`409`), while retaining historical provenance.

### 3.3 Multi-Line Acquisition (`Acquisition` & `AcquisitionLine`)
- **Acquisition Header:**
  - `acquisitionId` (surrogate PK).
  - `acquisitionCode`: Unique canonical reference. When omitted or blank in `CreateAcquisitionRequest`, generated atomically inside the creation transaction as `ACQ-<YYYY>-<NNNN>` (`<YYYY>` in `ServerConfig.institutionalTimezone()`, sequence padded to at least 4 digits via row lock on `acquisition_code_sequence`) per `OD-M03-05`. When manually supplied, normalized to trimmed uppercase `Locale.ROOT` (`[A-Z0-9][A-Z0-9_-]{2,63}`), returning `409 CONFLICT` on duplicate insertion without non-atomic check-then-insert races (`ON DUPLICATE KEY` / `SQLIntegrityConstraintViolationException` `1062` mapped to `409`).
  - `acquisitionType`: `PURCHASE`, `DONATION`, `TRANSFER_IN`, `OPENING_INVENTORY`, `OTHER`.
  - `originalAcquisitionDate` (immutable committed `LocalDate`) and `effectiveAcquisitionDate` (`LocalDate`), both initialized from `acquisitionDate` (`<=` current institutional date).
  - `sourceDetails`: Required non-blank string (1–500 chars: supplier, donor, transferring entity, or physical Opening Inventory reference).
  - `notes`: Optional string (max 1000 chars; the sole mutable descriptive header field via `PATCH`).
- **Acquisition Line:**
  - `acquisitionLineId`, `acquisitionId`, `lineNumber` (1-based contiguous), `assetTypeId` (must reference an existing `ACTIVE` `AssetType`; `404` if missing, `409` if archived).
  - **Immutable Original & Audited Effective Monetary Fields:**
    - `originalUnitCost` (immutable) & `effectiveUnitCost`: `BigDecimal` (`DECIMAL(15, 2)`, scale `<= 2`, `>= 0.00`). Zero permitted for `DONATION` or uncosted `OPENING_INVENTORY`; negative or `> 2` decimal scale rejected with `400 VALIDATION_ERROR`.
    - `originalCurrency` (immutable) & `effectiveCurrency`: Required 3-letter uppercase ISO-4217 code (`CHAR(3)`, e.g., `ETB`, `USD`, `EUR`), validated via `java.util.Currency.getAvailableCurrencies()`. If omitted/blank in create payload, returns `400 VALIDATION_ERROR` (explicit currency required on financial lines for audit clarity).
  - **Quantities:**
    - `expectedQuantity`: Nullable `Integer` (`null` or `>= 1`), immutable once committed.
    - `cumulativeReceivedQuantity`: `int >= 0`, initialized to `0` or atomic `initialReceivedQuantity` (`>= 1` on create creates immutable `Delivery #1` in `acquisition_delivery`, e.g., for single-step `OPENING_INVENTORY` UI entry).
    - `cumulativeRegisteredQuantity`: `int >= 0`, always initialized to `0`, incremented exclusively by M04 via `AcquisitionRegistrationGateway`.
    - **Hard Ceiling Invariant:** `0 <= cumulativeRegisteredQuantity <= cumulativeReceivedQuantity` (`chk_acq_line_registered_ceiling`).
  - `lineNotes`: Optional string (max 500 chars; the sole mutable descriptive line field via `PATCH`).
  - **Optional M06 Provision Request Line Reference (`OD-M03-06`, `FR-ACQ-01`):**
    - `originatingProvisionRequestLineId`: Nullable `Long`, stored as an indexed `BIGINT NULL` column with **no** placeholder M06 table or FK constraint.
    - Validated via server SPI `ProvisionRequestLineDirectory.validateApprovedLine(Connection, long lineId, long assetTypeId)`. Until M06 is implemented, `FailClosedProvisionRequestLineDirectory` rejects any non-null ID with **`503 SERVICE_UNAVAILABLE`** (`SERVICE_UNAVAILABLE`, `"Provision request verification is unavailable until M06 is enabled."`). Once M06 exists, M06 swaps in `JdbcProvisionRequestLineDirectory`, verifying existence (`400`/`404`), approved/partially-approved status (`409`), and matching `assetTypeId` (`400`), plus adds the physical FK in M06's migration.

### 3.4 Partial Deliveries & Delivery-Date Semantics (`FR-ACQ-02`)
All date validations and timestamps maintain a strict distinction between **calendar business dates** (`DATE`, `LocalDate`) and **UTC audit/event timestamps** (`DATETIME(6)`, `Instant`):
- **Authoritative Server Clock & Timezone:** Calendar "today" is computed exclusively server-side as `LocalDate.now(clock.withZone(serverConfig.institutionalTimezone()))` (default `Africa/Addis_Ababa`, per SRS Table 6.3). Client local dates or system timezones never bypass server validation.
- **Business Dates vs. UTC Timestamps:**
  - `acquisitionDate` (`original_acquisition_date` / `effective_acquisition_date`) and `deliveryDate` (`acquisition_delivery.delivery_date`) represent date-only institutional business dates (`YYYY-MM-DD`). Time-of-day is intentionally excluded (`FR-ACQ-01` / `FR-ACQ-02` require dates, not timezones/clocks).
  - `created_at_utc`, `updated_at_utc`, `recorded_at_utc`, `submitted_at_utc`, `reviewed_at_utc`, and `applied_at_utc` represent exact UTC event instants (`DATETIME(6)`).
- **Delivery-Date Validation Rules (Technical Design Interpretation):**
  - *Basis Note:* The SRS mandates recording `acquisitionDate` (`FR-ACQ-01`), multiple partial deliveries (`FR-ACQ-02`), and `OPENING_INVENTORY` UI entry, without prescribing an inequality constraint between `deliveryDate` and `acquisitionDate`. The rules below represent M03's deterministic technical specification:
  1. **Future Dates Prohibited:** Neither `acquisitionDate` nor `deliveryDate` may exceed current institutional date (`date <= institutionalToday`, else `400 VALIDATION_ERROR`). Lower bound rejects invalid pre-modern dates (`date >= 1970-01-01`).
  2. **Delivery Preceding Acquisition Date Permitted:** A `deliveryDate` **may** precede `effectiveAcquisitionDate` without rejection. This directly supports historical `OPENING_INVENTORY` onboarding (where physical assets arrived prior to the Opening Inventory cutoff date), early vendor/donor consignments delivered before invoice/acquisition date, and retroactive `DATE_CORRECTION` adjustments.
  3. **Date Correction Isolation:** Running an audited `DATE_CORRECTION` updates `acquisition.effective_acquisition_date` while leaving all existing `acquisition_delivery.delivery_date` values unchanged.
  4. **Immutability of Delivery Records:** Once recorded, every `acquisition_delivery` row (`delivery_date`, `quantity_received`, `delivery_reference`, `notes`, `recorded_by_user_id`, `recorded_at_utc`) is strictly append-only (`iams_runtime` has `SELECT, INSERT` only — no `UPDATE` or `DELETE` SQL privilege). Corrections to total physical received quantity are performed exclusively via `RECEIVED_QUANTITY_CORRECTION` adjustment notes, preserving the exact initial delivery receipts untouched.
- **Over-Expected Deliveries:** If `expectedQuantity != null` and `newCumulativeReceivedQuantity > expectedQuantity`, the delivery succeeds (FR-ACQ-03 caps `registered <= received`, not `received <= expected`), returning a boolean `overExpected: true` summary attribute for UI visibility.

### 3.5 Original vs. Effective Value Immutability Enforcement
Four distinct value tiers prevent silent rewriting of historical acquisition facts (`FR-ACQ-04`, `NFR-INT-03`):

| Tier | Columns / Records | Mutable Through | Enforcement Layers |
|---|---|---|---|
| **1. Original Committed Values** | `acquisition.acquisition_code`, `acquisition_type`, `original_acquisition_date`, `source_details`; `acquisition_line.asset_type_id`, `original_unit_cost`, `original_currency`, `expected_quantity` | **Never mutable after creation** | API PATCH DTO rejects present protected fields (`409`); repositories contain **zero** `UPDATE` statements touching these columns; DB unique indexes + `CHECK` invariants; tests assert byte-identity after corrections |
| **2. Delivery History Records** | All columns of `acquisition_delivery` | **Append-only (`INSERT` only)** | MySQL privilege enforcement (`iams_runtime` granted only `SELECT, INSERT` on `acquisition_delivery`); no `UPDATE`/`DELETE` SQL in repository |
| **3. Current Effective Values** | `acquisition.effective_acquisition_date`; `acquisition_line.effective_unit_cost`, `effective_currency`, `cumulative_received_quantity`, `cumulative_registered_quantity` | **Correction Adjustment Workflows** (`COST_CORRECTION` upon Admin approval; `RECEIVED_QUANTITY_CORRECTION` / `DATE_CORRECTION` via Asset Manager audited note) + M03 `AcquisitionDelivery` + M04 `AcquisitionRegistrationGateway` | API `PATCH` on acquisitions/lines rejects protected fields (`409 CONFLICT`), permitting only `notes`/`lineNotes`; repository exposes dedicated package/service update methods called strictly after validation & audit append inside `TransactionManager` |
| **4. Proposed & Applied Correction Notes** | `acquisition_correction_note` (`before_*`, `after_*`, `reason`, submitter/reviewer/applied metadata) | Immutable on submission; transitions only `PENDING_APPROVAL -> APPLIED | REJECTED | CANCELLED` | `SELECT ... FOR UPDATE` state guard (`409` on non-pending); `WHERE correction_status = 'PENDING_APPROVAL'` guarded update; no `DELETE` privilege |

*Application-Level vs. Triggers Rationale:* Consistent with M01 (`V3`) and M02 (`V2`), triggers are reserved solely for `V1.audit_log` tamper prevention (`BEFORE UPDATE`/`DELETE`). Because only `iams-server`'s parameterized repository layer holds the `iams_runtime` credentials (`02-grant-runtime-privileges.sql`), keeping `UPDATE` absent from repository SQL for Tier 1 columns (while enforcing `SELECT, INSERT`-only privileges on `acquisition_delivery`) avoids brittle DDL triggers without weakening immutability.

### 3.6 Correction Adjustment Workflows (`FR-ACQ-04`, `OD-M03-07`)
All correction transactions strictly obey the **Global Lock Hierarchy (Section 4.1)**.

#### A. `COST_CORRECTION` (Unit Cost and/or Currency — Requires Institutional Administrator Approval)
1. **Submission (`POST /api/v1/acquisitions/{acqId}/lines/{lineId}/corrections`):**
   - Actor authorization: `Permission.ASSET_CATALOGUE_MANAGE` with `ResourceScope.forInventory(null, lineCategoryId)`.
   - Validation: Requires `newUnitCost != null || newCurrency != null`, valid scale/range (`>= 0.00`, `CHAR(3)` ISO-4217), at least one value differing from current effective values, and non-blank `reason`.
   - Lock order: Lock `asset_type` (`FOR UPDATE`) -> `acquisition` -> `acquisition_line` (`FOR UPDATE`).
   - Duplicate/Concurrency protection: Check `acquisition_correction_note` for an existing `PENDING_APPROVAL` `COST_CORRECTION` on `acquisition_line_id` (`SELECT ... FOR UPDATE`); if one exists, fail with **`409 CONFLICT`** (`"A pending cost correction already exists for this acquisition line."`).
   - Persistence & Audit: Insert `acquisition_correction_note` (`correction_type = COST_CORRECTION`, `correction_status = PENDING_APPROVAL`, `requires_admin_approval = 1`, snapshot `before_*` = current `effective_*`, `after_*` = proposed values). **Do not update `acquisition_line` effective values.** Append `ACQUISITION_COST_CORRECTION_SUBMITTED` (`AuditCategory.BUSINESS`) on the same `Connection` and commit.

2. **Approval (`POST /api/v1/acquisition-corrections/{noteId}/approve`):**
   - Actor authorization: `Permission.ACQUISITION_COST_CORRECTION_APPROVE` (`ScopeConstraint.GLOBAL`).
   - Lock order: Read `note` header to identify `acquisition_id`/`acquisition_line_id`, then lock cleanly in global order: `acquisition` (`FOR UPDATE` shared/row) -> `acquisition_line` (`FOR UPDATE`) -> `acquisition_correction_note` (`FOR UPDATE`)! Re-verify `note.acquisition_line_id` matched after locking (`409` on mismatch).
   - State & SoD checks:
     - Verify `note.correctionType == COST_CORRECTION` (`400`/`409` otherwise) and `note.correctionStatus == PENDING_APPROVAL` (else `409 CONFLICT`).
     - Enforce `SeparationOfDuties.conflictsWithAnyActor(...)` against `submittedByUserId` and `submittedByPersonId` -> **`403 FORBIDDEN`** + `AUTHORIZATION_DENIAL` audit if approver shares user ID or canonical Institutional Person ID with submitter.
   - Stale-baseline check: Verify `line.effectiveUnitCost.compareTo(note.beforeUnitCost) == 0 && line.effectiveCurrency.equals(note.beforeCurrency)`. If another mechanism shifted the baseline, fail with **`409 CONFLICT`** (`"Correction baseline is stale; submit a new correction note against current effective values."`).
   - Atomic Application & Audit: Transition `note` to `APPLIED`, set `reviewed_by_user_id`, `reviewed_by_person_id`, `reviewed_at_utc`, `review_notes`, `applied_at_utc`; update `acquisition_line.effective_unit_cost` & `effective_currency` (leaving `original_*` untouched); append `ACQUISITION_COST_CORRECTION_APPROVED` (`beforeSummary`: old effective cost/currency, `afterSummary`: new effective cost/currency + original values preserved); commit atomically.

3. **Rejection (`POST /api/v1/acquisition-corrections/{noteId}/reject`):**
   - Requires `ACQUISITION_COST_CORRECTION_APPROVE` + SoD (`!= submitter`) + mandatory non-blank `reason`.
   - Lock order: `acquisition` (`FOR UPDATE`) -> `acquisition_line` (`FOR UPDATE`) -> `acquisition_correction_note` (`FOR UPDATE`) (keeps lock order uniform with approval and Section 4.2). Verify `PENDING_APPROVAL` (`409` if already resolved).
   - Set `correction_status = REJECTED`, record reviewer/timestamp/reason, leave `acquisition_line` unchanged, append `ACQUISITION_COST_CORRECTION_REJECTED`, commit atomically.

4. **Cancellation (`POST /api/v1/acquisition-corrections/{noteId}/cancel`):**
   - Actor authorization: `ASSET_CATALOGUE_MANAGE` covering the line's category.
   - Lock order: `asset_type` (`FOR UPDATE`) -> `acquisition` (`FOR UPDATE`) -> `acquisition_line` (`FOR UPDATE`) -> `acquisition_correction_note` (`FOR UPDATE`). Verify `PENDING_APPROVAL` (`409` otherwise).
   - Set `correction_status = CANCELLED`, record optional reason, leave `acquisition_line` unchanged, append `ACQUISITION_COST_CORRECTION_CANCELLED`, commit atomically.

#### B. `RECEIVED_QUANTITY_CORRECTION` (Asset Manager Audited Immediate Application — `OD-M03-07`)
- **Authorization:** `Permission.ASSET_CATALOGUE_MANAGE` (`ResourceScope.forInventory(null, lineCategoryId)`). Does **not** require `ACQUISITION_COST_CORRECTION_APPROVE`.
- **Lock Order & Validation:** Lock `asset_type` (`FOR UPDATE`) -> `acquisition` (`FOR UPDATE`) -> `acquisition_line` (`FOR UPDATE`), and verify category stability. Require non-negative `newCumulativeReceivedQuantity` differing from current `cumulativeReceivedQuantity`, plus mandatory non-blank `reason`.
- **Ceiling Guard (`FR-ACQ-03` / `FR-ACQ-04`):** If `newCumulativeReceivedQuantity < line.cumulativeRegisteredQuantity`, abort with **`409 CONFLICT`** returning structured details (`cumulativeRegisteredQuantity`, `requestedReceivedQuantity`).
- **Atomic Persistence & Audit:** Insert `acquisition_correction_note` (`correction_type = RECEIVED_QUANTITY_CORRECTION`, `correction_status = APPLIED`, `requires_admin_approval = 0`, `applied_at_utc = now`, `before_received_quantity`, `after_received_quantity`), update `acquisition_line.cumulative_received_quantity`, leave `acquisition_delivery` rows and `expected_quantity` untouched, append `ACQUISITION_QUANTITY_CORRECTION_APPLIED`, and commit atomically.

#### C. `DATE_CORRECTION` (Asset Manager Audited Immediate Application — `OD-M03-07`)
- **Authorization:** `Permission.ASSET_CATALOGUE_MANAGE` verified for **all** line categories belonging to the acquisition.
- **Lock Order & Validation:** Pre-read line `assetTypeId` values, then lock distinct `asset_type` rows (`asset_type_id ASC`, `FOR UPDATE`) -> `acquisition` (`FOR UPDATE`) -> all `acquisition_line` rows (`acquisition_line_id ASC`, `FOR UPDATE`), verifying category consistency (`409` on concurrent category shift). Require valid `newAcquisitionDate` (`1970-01-01 <= date <= institutionalToday`), distinct from `effectiveAcquisitionDate`, and mandatory non-blank `reason`.
- **Atomic Persistence & Audit:** Insert `acquisition_correction_note` (`correction_type = DATE_CORRECTION`, `correction_status = APPLIED`, `requires_admin_approval = 0`, `applied_at_utc = now`, `before_acquisition_date`, `after_acquisition_date`), update `acquisition.effective_acquisition_date` (preserving `original_acquisition_date` and existing `acquisition_delivery.delivery_date` values untouched), append `ACQUISITION_DATE_CORRECTION_APPLIED`, and commit atomically.

---

## 4. Global Concurrency & Lock Ordering Architecture

### 4.1 Canonical Global Lock Hierarchy
To eliminate lock-order-inversion deadlocks across all M03 (and M04-integrated) transactions, every operation acquiring multiple row locks **MUST** lock in this exact top-down order (following FK dependency order from parent classification to leaf event rows):

`1. asset_category (category_id ASC)` -> `2. asset_type (asset_type_id ASC)` -> `3. acquisition_code_sequence (sequence_year ASC)` -> `4. acquisition (acquisition_id ASC)` -> `5. acquisition_line (acquisition_line_id ASC)` -> `6. acquisition_correction_note (correction_note_id ASC)` -> `7. [M04 Future Tables: individual_asset / quantity_stock_ledger]` -> `8. audit_log (INSERT)`

*(Note: `acquisition_delivery` is insert-only and never updated; it does not require row locking ahead of `acquisition_line`, only `MAX(delivery_sequence)` read while `acquisition_line` is held `FOR UPDATE`.)*

### 4.2 Per-Operation Lock Acquisition Table

Operations acquire **only the rows they require, in top-down canonical order**, skipping hierarchy levels that are not needed for their authorization or validation invariants (for example, Admin-only cost correction approval/rejection omits `asset_category` and `asset_type`, whereas category-scoped Asset Manager operations lock `asset_type` ahead of `acquisition` to stabilize `category_id`).

| Operation | Rows Locked (`SELECT ... FOR UPDATE`) in Exact Order | Multi-Row Sub-Ordering Rule |
|---|---|---|
| Update / Archive Category | 1. `asset_category` | Single category row (`asset_type` existence check runs inside tx) |
| Create `AssetType` | 1. `asset_category` | Parent category row |
| Update / Archive `AssetType` | 1. `asset_category` (if moving category: lock `MIN(old,new)` then `MAX(old,new)`), 2. `asset_type` | `category_id ASC` when moving categories |
| Create Acquisition | 1. `asset_type` rows, 2. `acquisition_code_sequence` (only if code auto-generated) | Distinct `assetTypeId` values sorted `asset_type_id ASC` before acquiring any lock |
| Update Acquisition Header Notes (`PATCH`) | 1. `asset_type` rows, 2. `acquisition`, 3. `acquisition_line` rows | Distinct `asset_type_id ASC`, then `acquisition`, then `acquisition_line_id ASC` |
| Update Acquisition Line Notes (`PATCH`) | 1. `asset_type`, 2. `acquisition`, 3. `acquisition_line` | Single target line (`asset_type` locked first for category stability) |
| Record Partial Delivery | 1. `asset_type`, 2. `acquisition`, 3. `acquisition_line` | Single target line (`asset_type` locked first for category stability) |
| Apply Date Correction | 1. `asset_type` rows, 2. `acquisition`, 3. `acquisition_line` rows | Distinct `asset_type_id ASC`, then `acquisition`, then `acquisition_line_id ASC` |
| Apply Received Quantity Correction | 1. `asset_type`, 2. `acquisition`, 3. `acquisition_line` | Single target line (`asset_type` locked first for category stability) |
| Submit Cost Correction | 1. `asset_type`, 2. `acquisition`, 3. `acquisition_line`, 4. pending `acquisition_correction_note` check | Single target line (`asset_type` locked first for category stability) |
| Approve / Reject Cost Correction | 1. `acquisition`, 2. `acquisition_line`, 3. `acquisition_correction_note` | Target `noteId` mapped to parent `acquisitionId` / `lineId` via pre-read, then locked top-down and re-verified |
| Cancel Cost Correction | 1. `asset_type`, 2. `acquisition`, 3. `acquisition_line`, 4. `acquisition_correction_note` | Target `noteId` mapped to `assetTypeId` / `acquisitionId` / `lineId` via pre-read, then locked top-down and re-verified |
| M04 Inventory Registration (`AcquisitionRegistrationGateway`) | 1. `asset_type`, 2. `acquisition`, 3. `acquisition_line`, 4. `[M04 inserts/locks]` | Multi-line M04 registration locks distinct `asset_type_id ASC`, then `acquisition_id ASC`, then `acquisition_line_id ASC` |

### 4.3 Isolation, Indexes & Lock-Failure Behavior
- **Transaction Isolation:** MySQL default `REPEATABLE READ` combined with `SELECT ... FOR UPDATE` reads current committed snapshots and blocks concurrent writers cleanly.
- **Index Backing:** All `FOR UPDATE` clauses filter strictly on `PRIMARY KEY` (`category_id`, `asset_type_id`, `sequence_year`, `acquisition_id`, `acquisition_line_id`, `correction_note_id`) or `idx_acq_corr_acq (acquisition_id, acquisition_line_id)`, preventing InnoDB next-key table scans.
- **Deadlock / Lock-Wait Timeout Handling:** IAMS does **not** blindly catch and retry arbitrary `SQLException`s. If an unexpected InnoDB deadlock (`SQLState 40001` / error `1213`) or lock wait timeout (error `1205`) occurs, `TransactionManager` rolls back the entire transaction completely (zero partial DB or audit writes) and surfaces a clean mapped `CONFLICT` / `SERVICE_UNAVAILABLE` error through `HttpStatusMapper` without leaking SQL text (`NFR-USA-01`).

---

## 5. Critical Integration Contracts

### 5.1 M01 & M02 Integration
- **M01 `AssetCategoryDirectory` (`JdbcAssetCategoryDirectory`):** Replaces `FailClosedAssetCategoryDirectory` in `ServerServices`; validates `active_status = 'ACTIVE'` against `V4.asset_category` on the caller's transaction connection.
- **M01 `UserInventoryScopeRepository` (`V5`):** Reads and writes `asset_manager_scope_category` alongside `asset_manager_scope_department`. Zero changes to `InventoryScopeDto`, `UsersServlet`, or `V3`.
- **M01 `ProvisionRequestLineDirectory` SPI (`OD-M03-06`):** Defined in `et.edu.dbu.iams.server.integration`; defaults to fail-closed `503 SERVICE_UNAVAILABLE` until M06 swaps in `JdbcProvisionRequestLineDirectory`.
- **M02 Preservation:** Zero edits to `V2`, `DepartmentDirectory`, `LocationService`, or M02's reserved `V6__location_custodian_integration.sql`.

### 5.2 M03 / M04 Transactional Registration Boundary (`AcquisitionRegistrationGateway`)

**Clear Ownership Split (No Shared Authorization Ownership):**
- **M04 Owns:** All M04 user authorization (`Allocation` / `Inventory` / `Stock` permissions, asset-level state validation, stock ledger balance rules, and global asset-tag uniqueness on `individual_asset.asset_tag_canonical`). M03 **never** evaluates M04 permissions or invents M04 roles inside `AcquisitionRegistrationGateway`.
- **M03 Owns:** Validating acquisition line existence and active `AssetType` alignment (`inventory_mode == expectedInventoryMode`), provenance integrity, received-quantity ceiling (`cumulative_registered_quantity + quantityDelta <= cumulative_received_quantity`), atomic `cumulative_registered_quantity` accounting, permanent `inventory_mode_locked = 1` setting on first actual registration, and M03 provenance audit events.

**Trusted Server-Internal Interface Contract (`et.edu.dbu.iams.server.integration`):**

```java
public interface AcquisitionRegistrationGateway {
    /**
     * Executed strictly on the backend inside M04's already-active TransactionManager transaction
     * after M04 has verified caller authorization for the inventory operation.
     *
     * @param connection active M04 transaction connection (never committed/closed by gateway)
     * @param acquisitionLineId target acquisition line ID
     * @param expectedInventoryMode mode required by the M04 operation (INDIVIDUALLY_TRACKED or QUANTITY_TRACKED)
     * @param quantityDelta positive integer units to register (>= 1)
     * @param actor authenticated principal resolved by AuthenticationFilter & M04 service layer
     * @param requestId server correlation UUID from RequestCorrelationFilter
     * @return verified acquisition line provenance and asset type metadata
     */
    AcquisitionLineProvenance lockAndConsumeRegistrableQuantity(
            Connection connection,
            long acquisitionLineId,
            InventoryMode expectedInventoryMode,
            int quantityDelta,
            AuthenticatedPrincipal actor,
            String requestId
    );
}
```

- **Transaction & Rollback Mechanics:**
  1. M04 authorizes the request, opens `TransactionManager.executeInTransaction(connection -> ...)`, and calls `lockAndConsumeRegistrableQuantity(connection, ...)` **before or alongside** M04's `INSERT` statements.
  2. `actor` (`AuthenticatedPrincipal`, resolved exclusively by M01 `AuthenticationFilter`) and `requestId` (`RequestCorrelationFilter`) cannot be spoofed from HTTP payloads because the gateway is a server-internal Java SPI, not an HTTP endpoint.
  3. M03 acquires locks in global order (`asset_type` -> `acquisition` -> `acquisition_line`), checks existence (`404`), mode match (`400`/`409`), and ceiling (`409` if `registered + delta > received`), increments `cumulative_registered_quantity`, flips `asset_type.inventory_mode_locked = 1` (if `0`) and appends `ASSET_TYPE_MODE_LOCKED` + `ACQUISITION_REGISTRATION_CONSUMED` (`AuditCategory.BUSINESS`) using `actor` and `requestId` on `connection`.
  4. M04 then writes `individual_asset` (with `UNIQUE KEY uk_individual_asset_tag_canonical`) or `quantity_stock_ledger` on `connection`. If M04 hits duplicate tag `1062` or any validation failure, the `TransactionManager` catches the exception and rolls back **every** write across both M04 tables, M03's `cumulative_registered_quantity`, M03's `inventory_mode_locked` flag, and `audit_log`.
- **Reverse Mode-History Check (`AssetTypeInventoryReferenceQuery`):**
  - Interface method: `boolean hasInventoryHistory(Connection connection, long assetTypeId)`.
  - M03 default checks `EXISTS (SELECT 1 FROM acquisition_line WHERE asset_type_id = ? AND cumulative_registered_quantity > 0)`. M04 overrides/composes to check `individual_asset` and `quantity_stock_ledger` as well.

---

## 6. Authorization Matrix & Scope Rules

Reuses M01 `Permission`, `RolePermissionCatalog`, `AuthorizationService`, `ResourceScope`, and `SeparationOfDuties` without change:

| Operation | Required Permission (`RolePermissionCatalog` Scope) | Target `ResourceScope` / SoD Rule | Permitted Roles |
|---|---|---|---|
| Read Categories, Asset Types, Acquisitions, Deliveries, Corrections | `ASSET_CATALOGUE_READ` (`GLOBAL`) | `ResourceScope.none()` | All 7 operational roles (SRS Table 3.2) |
| Create top-level Asset Category (`POST /catalogue/categories`) | `ASSET_CATALOGUE_MANAGE` (`INVENTORY_SCOPE`) | `ResourceScope.none()` (`OD-M03-06`: requires `INSTITUTION_WIDE`) | `ASSET_MANAGER` with `INSTITUTION_WIDE` scope (`RESTRICTED` -> `403`) |
| Update / Archive Category (`{categoryId}`) | `ASSET_CATALOGUE_MANAGE` (`INVENTORY_SCOPE`) | `ResourceScope.forInventory(null, categoryId)` | `ASSET_MANAGER` (`INSTITUTION_WIDE` or `RESTRICTED` containing `categoryId`) |
| Create / Update / Archive Asset Type | `ASSET_CATALOGUE_MANAGE` (`INVENTORY_SCOPE`) | `ResourceScope.forInventory(null, categoryId)` (checks both old & new on category change) | `ASSET_MANAGER` matching category scope |
| Create Acquisition (`1..N` lines) | `ASSET_CATALOGUE_MANAGE` (`INVENTORY_SCOPE`) | `ResourceScope.forInventory(null, lineCategoryId)` checked for every distinct line category | `ASSET_MANAGER` covering all line categories |
| Record Delivery / Apply Qty Correction / Submit or Cancel Cost Correction | `ASSET_CATALOGUE_MANAGE` (`INVENTORY_SCOPE`) | `ResourceScope.forInventory(null, lineAssetTypeCategoryId)` | `ASSET_MANAGER` covering target line category |
| Apply Header Date Correction | `ASSET_CATALOGUE_MANAGE` (`INVENTORY_SCOPE`) | All line categories of acquisition checked | `ASSET_MANAGER` covering all line categories |
| Approve / Reject `COST_CORRECTION` | `ACQUISITION_COST_CORRECTION_APPROVE` (`GLOBAL`) | `SeparationOfDuties.conflictsWithAnyActor(...)` against submitter user ID & canonical person ID | `INSTITUTIONAL_ADMINISTRATOR` (`!= submitter`, else `403`) |

---

## 7. Audit Events Specification (`AuditCategory.BUSINESS`)

Every mutation commits or rolls back its audit event inside the same `TransactionManager` JDBC connection (`FR-AUD-01`):

| Action Type | Target Entity / ID | Summary Contents | Reason Rule |
|---|---|---|---|
| `CATEGORY_CREATED` | `ASSET_CATEGORY` / `{id}` | `after`: name, code, status | Optional |
| `CATEGORY_UPDATED` | `ASSET_CATEGORY` / `{id}` | `before`/`after`: modified fields | Optional |
| `CATEGORY_ARCHIVED` | `ASSET_CATEGORY` / `{id}` | `before`: ACTIVE, `after`: ARCHIVED | Optional |
| `ASSET_TYPE_CREATED` | `ASSET_TYPE` / `{id}` | `after`: categoryId, name, manufacturer, model, mode, flags | Optional |
| `ASSET_TYPE_UPDATED` | `ASSET_TYPE` / `{id}` | `before`/`after`: modified fields | Optional |
| `ASSET_TYPE_ARCHIVED` | `ASSET_TYPE` / `{id}` | `before`: ACTIVE, `after`: ARCHIVED | Optional |
| `ASSET_TYPE_MODE_LOCKED` | `ASSET_TYPE` / `{id}` | `before`: `locked=false`, `after`: `locked=true`, mode, `acquisitionLineId` | System trigger |
| `ACQUISITION_CREATED` | `ACQUISITION` / `{id}` | `after`: acquisitionCode, type, originalDate, lineCount, initialReceivedTotals | Optional |
| `ACQUISITION_NOTES_UPDATED` | `ACQUISITION` / `{id}` | `before`/`after`: mutable `notes` / `lineNotes` changes only | Optional |
| `ACQUISITION_DELIVERY_RECORDED` | `ACQUISITION_LINE` / `{lineId}` | `before`: receivedQty, `after`: deliveryId, deltaQty, newReceivedQty, deliveryDate | Optional |
| `ACQUISITION_REGISTRATION_CONSUMED` | `ACQUISITION_LINE` / `{lineId}` | `before`: registeredQty, `after`: deltaQty, newRegisteredQty, expectedInventoryMode | M04 registration |
| `ACQUISITION_COST_CORRECTION_SUBMITTED` | `CORRECTION_NOTE` / `{noteId}` | `before`: effectiveCost/Currency, `after`: proposedCost/Currency, `PENDING_APPROVAL` | Mandatory |
| `ACQUISITION_COST_CORRECTION_APPROVED` | `CORRECTION_NOTE` / `{noteId}` | `before`: old effectiveCost/Currency, `after`: new effectiveCost/Currency, `APPLIED`, `acquisitionLineId` | Optional note |
| `ACQUISITION_COST_CORRECTION_REJECTED` | `CORRECTION_NOTE` / `{noteId}` | `before`: `PENDING_APPROVAL`, `after`: `REJECTED` | Mandatory |
| `ACQUISITION_COST_CORRECTION_CANCELLED` | `CORRECTION_NOTE` / `{noteId}` | `before`: `PENDING_APPROVAL`, `after`: `CANCELLED` | Optional |
| `ACQUISITION_QUANTITY_CORRECTION_APPLIED` | `CORRECTION_NOTE` / `{noteId}` | `before`: receivedQty, registeredQty, `after`: newReceivedQty, `APPLIED`, `acquisitionLineId` | Mandatory |
| `ACQUISITION_DATE_CORRECTION_APPLIED` | `CORRECTION_NOTE` / `{noteId}` | `before`: effectiveDate, `after`: newDate, `APPLIED`, `acquisitionId` | Mandatory |

---

## 8. HTTP API Endpoints & Error Contracts

All endpoints require authentication (`AuthenticationFilter`), deserialize via `JsonCodec` (`FAIL_ON_UNKNOWN_PROPERTIES = true`), and return structured `ApiErrorResponse` errors:

### 8.1 Asset Catalogue (`/api/v1/catalogue/*`)
- **`CategoriesServlet` (`/api/v1/catalogue/categories`, `/api/v1/catalogue/categories/*`):**
  - `GET` collection (`?q=&status=` -> `CategoryListResponse`, `200 OK`) & single `GET /{id}` (`AssetCategoryDto`, `200`/`404`).
  - `POST` (`CreateAssetCategoryRequest` -> `201 Created`, `400`, `403`, `409`).
  - `PATCH /{id}` (presence-aware `UpdateAssetCategoryRequest` -> `200 OK`; no-op omits DB `UPDATE` & audit).
  - `POST /{id}/archive` (`ArchiveOrganizationRequest` -> `200 OK`; `409` if active child types exist).
- **`AssetTypesServlet` (`/api/v1/catalogue/types`, `/api/v1/catalogue/types/*`):**
  - `GET` collection (`?q=&categoryId=&inventoryMode=&borrowEligible=&status=` -> `AssetTypeListResponse`, `200 OK`) & single `GET /{id}` (`200`/`404`).
  - `POST` (`CreateAssetTypeRequest` -> `201 Created`, `400`, `403`, `404`, `409`).
  - `PATCH /{id}` (presence-aware `UpdateAssetTypeRequest` -> `200 OK`; `409` if `inventoryMode` changed when locked, `400` if `QUANTITY_TRACKED` flags invalid, `403` if outside scope; no-op omits DB `UPDATE` & audit).
  - `POST /{id}/archive` (`200 OK`; `403`/`404`/`409`).

### 8.2 Acquisitions & Corrections (`/api/v1/acquisitions/*`, `/api/v1/acquisition-corrections/*`)
- **`AcquisitionsServlet` (`/api/v1/acquisitions`, `/api/v1/acquisitions/*`):**
  - `GET /api/v1/acquisitions?q=&type=&categoryId=&assetTypeId=&fromDate=&toDate=&pendingRegistrationOnly=` -> `200 OK`.
  - `GET /api/v1/acquisitions/{acquisitionId}` -> `200 OK` (`AcquisitionDetailDto` showing original vs. effective fields, deliveries, and correction history).
  - `POST /api/v1/acquisitions` -> `201 Created` (atomic code gen/override, 1..N lines, optional initial deliveries).
  - `PATCH /api/v1/acquisitions/{acquisitionId}` (`PatchAcquisitionRequest`) and `PATCH /api/v1/acquisitions/{acquisitionId}/lines/{lineId}` (`PatchAcquisitionLineRequest`):
    - Explicitly declare protected fields (`acquisitionDate`, `acquisitionType`, `acquisitionCode`, `sourceDetails`, `unitCost`, `currency`, `expectedQuantity`, `cumulativeReceivedQuantity`, `cumulativeRegisteredQuantity`, `assetTypeId`) with presence tracking so any direct attempt to send or overwrite a protected value deterministically returns **`409 CONFLICT`** (`FR-ACQ-04`) instead of a generic `400` unknown-property error; only descriptive `notes` / `lineNotes` are mutable via ordinary `PATCH`.
  - `POST /api/v1/acquisitions/{acquisitionId}/lines/{lineId}/deliveries` (`RecordDeliveryRequest` -> `201 Created`).
  - `POST /api/v1/acquisitions/{acquisitionId}/corrections` (`CreateDateCorrectionRequest` -> `201 Created` `APPLIED`).
  - `POST /api/v1/acquisitions/{acquisitionId}/lines/{lineId}/corrections` (`CreateLineCorrectionRequest` -> `201 Created`: `PENDING_APPROVAL` for cost, `APPLIED` for received qty).
- **`AcquisitionCorrectionsServlet` (`/api/v1/acquisition-corrections`, `/api/v1/acquisition-corrections/*`):**
  - `GET /api/v1/acquisition-corrections?status=&type=&acquisitionId=` (`200 OK`).
  - `GET /api/v1/acquisition-corrections/{noteId}` (`200 OK` / `404`).
  - `POST /api/v1/acquisition-corrections/{noteId}/approve` (`ApproveCorrectionRequest` -> `200 OK`, `403` on missing perm or SoD violation, `409` on non-pending or stale baseline).
  - `POST /api/v1/acquisition-corrections/{noteId}/reject` (`RejectCorrectionRequest(reason)` -> `200 OK`).
  - `POST /api/v1/acquisition-corrections/{noteId}/cancel` (`ArchiveOrganizationRequest(reason)` -> `200 OK`).

*(Unsupported verbs return `405 METHOD_NOT_ALLOWED`; missing IDs return `404 NOT_FOUND`; unauthenticated calls return `401 UNAUTHORIZED`.)*

---

## 9. Desktop Client Integration (`iams-desktop`)

1. **Navigation (`MainShellController`):** Registers `"Catalogue"` (`NAV_CATALOGUE_ID`) and `"Acquisitions"` (`NAV_ACQUISITIONS_ID`), visible to roles holding `ASSET_CATALOGUE_READ` or `ACQUISITION_COST_CORRECTION_APPROVE`. Edit/create actions enable client-side only for `ASSET_CATALOGUE_MANAGE`, and the Pending Cost Corrections approval panel enables only for `ACQUISITION_COST_CORRECTION_APPROVE` (server remains authoritative).
2. **`CatalogueViewPane`:** Category & Asset Type tables with search, status/category/mode filters; optional `manufacturer`/`model` inputs (`OD-M03-02`); auto-disables Borrow Eligible & Mandatory Custodian checkboxes when `QUANTITY_TRACKED` is selected (`OD-M03-03`); shows lock badge & disables mode selector when `inventoryModeLocked == true` (`OD-M03-04`); confirmation-gated archival; structured error display.
3. **`AcquisitionsViewPane`:** Multi-line acquisition composer (`PURCHASE`, `DONATION`, `TRANSFER_IN`, `OPENING_INVENTORY`, `OTHER`) with optional manual `acquisitionCode` or blank auto-generation (`OD-M03-05`), partial delivery recording with date-only picker (`deliveryDate <= today`, historical dates permitted for Opening Inventory/early receipts), side-by-side Original vs. Effective values, Correction modal distinguishing Admin-approval cost requests from immediate quantity/date corrections (`OD-M03-07`), and Admin Pending Cost Corrections review queue. All calls run async via `IamsHttpClient` (`sendAsync()` + `Platform.runLater(...)`) with zero DB/JDBC code.
