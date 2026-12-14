# IAMS — M04 Open Decisions
## Decision Log & Cross-Module Coordination Registry

**Module:** `M04 — Inventory State & Stock Ledger`  
**Status Note (Updated 2026-12-14):** All M04 architectural decisions below were incorporated into the M04 implementation and subsequent Correction & Finalization Pass (**M04 implemented, awaiting owner acceptance** — see [m04-implementation-report.md](./m04-implementation-report.md)). Historical **`Owner-approved`** and coordination-pass provenance labels are preserved below.

---

### `OD-M04-01`: Individual Asset Registration API Granularity & Tag Entry Mode
- **Status:** **Owner-approved (Design Correction Pass 2)**
- **Decision:** Single atomic endpoint `POST /api/v1/inventory/assets` accepting `{ acquisitionId, acquisitionLineId, assetTypeId, items: [{ assetTag, serialNumber?, locationId, condition? }] }` (1..N items in one ACID transaction) with explicit Asset Manager tag entry canonicalized via `AssetTagNormalizer` (`^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`, trim + `toUpperCase(Locale.ROOT)`).

### `OD-M04-02`: Quantity Stock Bucket Identity & `NULL` Department Handling
- **Status:** **Resolved by this correction pass**
- **Decision:** Stored generated column `department_scope_key BIGINT GENERATED ALWAYS AS (COALESCE(responsible_department_id, 0)) STORED` with `UNIQUE KEY uk_qsb_identity (asset_type_id, location_id, department_scope_key)`.

### `OD-M04-03`: Ledger Balance Calculation vs. Maintained Projection
- **Status:** **Resolved by this correction pass**
- **Decision:** Maintain `on_hand_quantity` and `reserved_quantity` (`INT`, `0 .. 2,147,483,647`, `Math.addExact` overflow-checked) on `quantity_stock_bucket` updated exclusively by `QuantityStockRepository` inside `TransactionManager` under `bucket_id FOR UPDATE` alongside append-only `INSERT INTO quantity_stock_ledger`, enforced by `CHECK (on_hand_quantity >= 0)` and `CHECK (reserved_quantity >= 0 AND reserved_quantity <= on_hand_quantity)`. Mismatches against `SUM(quantity_delta)` / `SUM(reserved_delta)` (`BIGINT`) fail closed without silent auto-repair.

### `OD-M04-04`: Ledger Movement Immutability & Correction Strategy
- **Status:** **Resolved by this correction pass**
- **Decision:** `quantity_stock_ledger` is strictly append-only (`SELECT, INSERT` only for `iams_runtime`). Errors are corrected only via compensating `ADJUSTMENT` movements (`FR-ALL-04`).

### `OD-M04-05`: Initial `RECEIPT` Ownership & Movement-Specific Ledger Invariants
- **Status:** **Resolved by this correction pass** (M05/M06/M09/M10 workflow implementations remain **Deferred to a later module**)
- **Decision:** M04 implements `RECEIPT` directly and enforces single-row DB `CHECK` constraints across all 7 types (`RECEIPT`, `RESERVATION` via `reserved_delta` with `quantity_delta = 0`, `ALLOCATION`, `TRANSFER`, `RETURN`, `DISPOSAL`, `ADJUSTMENT`). Cross-row invariants—specifically paired `TRANSFER` entries (`-N` source, `+N` destination sharing `reference_entity_id`, locked in `bucket_id ASC` order, single-bucket transfers forbidden)—are enforced transactionally by `StockLedgerGateway`.

### `OD-M04-06`: State-Dimension Ownership & Mutation Guard Boundary (M04–M10)
- **Status:** **Owner-approved (Design Correction Pass 2)**
- **Decision:** M04 owns `individual_asset` and `quantity_stock_bucket` tables and exposes `InventoryAssetLifecycleGateway` and `StockLedgerGateway` SPIs; M05–M10 must mutate M04 state exclusively through these SPIs on their `TransactionManager` `Connection`.

### `OD-M04-07`: Initial `operational_state` and `asset_condition` Defaults
- **Status:** **Owner-approved (Design Correction Pass 2)**
- **Decision:** Always initialize `operational_state = IN_SERVICE`; default `asset_condition = NEW` when omitted; allow `{NEW, GOOD, FAIR}` for `PURCHASE`/`DONATION`/`TRANSFER_IN`/`OTHER` and `{NEW, GOOD, FAIR, DAMAGED, UNUSABLE}` for `OPENING_INVENTORY`.

### `OD-M04-08`: Location Type Preservation, Active Location Requirement & M02 Archive Guard
- **Status:** **Owner-approved & Implemented in M02 + M04 (Hardened in Correction Pass)**
- **Decision:**
  1. Preserve M02's accepted `LocationType` enum (`SITE`, `BUILDING`, `FLOOR`, `ROOM`, `STORAGE_AREA`, `OTHER`); do **not** add `LABORATORY`, `WORKSHOP`, or `OUTDOOR_AREA` (represent those via `OTHER` and descriptive fields).
  2. Require `ACTIVE` `location_id`s locked `FOR UPDATE` in sorted `location_id ASC` order during M04 registration/stock receipt (preserving request item order in response) and across M04 SPI mutation boundaries (`InventoryAssetLifecycleGateway`, `StockLedgerGateway`), initializing `responsible_department_id = NULL` (Central Institutional Pool).
  3. Adopt the location archive guard: M02 owns `LocationInventoryReferenceQuery` and invokes `inventoryReferenceQuery.hasActiveInventory(connection, locationId)` inside `LocationService.archiveLocation` under `location_hierarchy_lock → location FOR UPDATE` (failing with `409 CONFLICT` if `true`). Concrete M04 implementation `JdbcLocationInventoryReferenceQuery` is wired in `ServerServices` and executes indexed `FOR UPDATE` current reads in `quantity_stock_bucket → individual_asset` order against `V7` tables.
  4. Verified against live `V7` tables in `M04InventoryAndStockLedgerIT` (`@Order(5)`, `@Order(10)`) including `REPEATABLE READ` earlier-snapshot archive checks and active-location SPI rejection.

### `OD-M04-09`: Flyway `V6` / `V7` Sequencing & M02 Deferred Location Custodian
- **Status:** **Owner-approved & Implemented (`V6` in M02, `V7` in M04; `V1`–`V6` Unmodified)**
- **Decision:** `V6__location_custodian_integration.sql` (implemented and verified in M02) strictly precedes `V7__inventory_state_and_stock_ledger.sql` (implemented in M04). Flyway `outOfOrder` remains `false`.

### `OD-M04-10`: Single Outer Transaction & M03 Split-Phase Audit Ordering
- **Status:** **Owner-approved & Implemented across M03/M04**
- **Decision:** M04 owns the single outer `TransactionManager` transaction (`autoCommit = false`). `AcquisitionRegistrationGateway` / `JdbcAcquisitionRegistrationGateway` run in two phases (`lockAndConsumeRegistrableQuantity` -> M04 writes -> `appendRegistrationAudits` once on the exact same `Connection`, actor, and `requestId` -> M04 audit events), verified end-to-end in `M03CatalogueAndAcquisitionsIT` `@Order(10)` and `M04InventoryAndStockLedgerIT`.

### `OD-M04-11`: Complete Canonical Global Lock Hierarchy & Deadlock Policy
- **Status:** **Owner-approved & Enforced in M00–M04 (Relatively Ordered Per Transaction)**
- **Decision:** Enforce the 15-level top-down hierarchy (`governance_lock → user_account (user_id ASC) → asset_category → asset_type → acquisition_code_sequence → acquisition → acquisition_line → acquisition_correction_note → location_hierarchy_lock → location (location_id ASC) → department (department_id ASC) → quantity_stock_bucket (bucket_id ASC) → individual_asset (asset_id ASC) → quantity_stock_ledger (INSERT / FOR SHARE) → audit_log (INSERT)`). Each transaction orders the subset of lock classes it actually acquires without acquiring unrelated earlier locks (and M04 registration / SPIs explicitly do **not** acquire M02's `location_hierarchy_lock`), preventing lock-order inversions among participating operations (including future M05–M10 SPI callers) without claiming MySQL can never report a deadlock. Deadlocks/timeouts roll back the entire outer transaction without blind sub-operation retries.

### `OD-M04-12`: Inventory Search, Filtering & Stable Ledger Pagination
- **Status:** **Owner-approved (Design Correction Pass 2)**
- **Decision:** Default `size = 25`, max `size = 100`, `page >= 0`; ledger queries always order deterministically with `ledger_entry_id` as the unique tie-breaker (`ORDER BY occurred_at_utc DESC, ledger_entry_id DESC` or `ASC`).

### `OD-M04-13`: M04 Permission Mapping & Central Pool Visibility (M01 Coordination)
- **Status:** **Owner-approved & Implemented across M01 + M04**
- **Decision (Reusing Existing M01 Permissions — No New `Permission` Constants):**
  - Individual asset registration & quantity stock receipt reuse `Permission.ASSET_CATALOGUE_MANAGE` via `AuthorizationService.authorizeCentralPoolIntake(principal, categoryId, ...)`.
  - Inventory & stock reads reuse `Permission.ALLOCATION_READ` via `AuthorizationService.authorizeInventoryRead(...)` (single object) and `AuthorizationService.authorizeInventoryCollectionQuery(...)` -> `InventoryCollectionScope.appendSqlPredicate(...)` (SQL-enforced list queries).
- **Central Pool Intake vs. Read Isolation Behavior (`AuthorizationService`, `InventoryCollectionScope`):**
  1. An Asset Manager can perform Central Pool intake (`departmentIds` empty) only when `INSTITUTION_WIDE` or their `inventoryScope.categoryIds` authorizes `asset_type`'s `categoryId`; a department-only restricted Asset Manager is denied intake (`403 FORBIDDEN`).
  2. Holding `ASSET_CATALOGUE_MANAGE` intake permission never grants unrestricted Central Pool collection read visibility. `InventoryCollectionScope.appendSqlPredicate` restricts `OWN_DEPARTMENT` and `department`-only Asset Managers to `dept_col IN (...)`, automatically excluding Central Pool (`dept_col IS NULL`) rows; `centralPoolOnly = true` requires `GLOBAL`/`INSTITUTION_WIDE` or non-empty `categoryIds` covering any requested category (`403 FORBIDDEN` + denial audit otherwise).
  3. No `collectionQuery() == true` bypass is used for M04 inventory endpoints (`AuthorizationServiceTest` + `M01SecurityAndGovernanceIT` `@Order(9)` MySQL parameterized query test verify SQL-level enforcement).

### `OD-M04-14`: Database Constraints & Least-Privilege Runtime Grants
- **Status:** **Owner-approved (Design Correction Pass 2)**
- **Decision:** `iams_runtime` receives `SELECT, INSERT, UPDATE` (no `DELETE`) on `individual_asset` and `quantity_stock_bucket`, and `SELECT, INSERT` only (no `UPDATE`, no `DELETE`) on `quantity_stock_ledger`.

### `OD-M04-15`: Consolidated Remaining Open Items & Authorization Gate
- **Status:** **M04 Prerequisites & Implementation Complete (Final Lock-Order Correction Finalized) — Awaiting Owner Acceptance**
- **Reconciled Status:**
  1. Pre-M04 cross-module coordination in M01 (`OD-M04-13`), M02 (`LocationInventoryReferenceQuery` + `V6`), and M03 (split-phase `AcquisitionRegistrationGateway`) was completed and verified.
  2. M04 implementation (`V7__inventory_state_and_stock_ledger.sql`, concrete M01/M02/M03 SPIs, `InventoryAssetLifecycleGateway`, `StockLedgerGateway`, `InventoryRegistrationService`, `InventoryQueryService`, servlets, desktop `InventoryViewPane`, and full MySQL + desktop tests) and the Correction & Finalization Passes (P1 `FOR SHARE` ledger reconciliation, P1 active-location SPI invariant, P1 M01/M04 `user_account ASC -> location ASC -> department ASC -> individual_asset ASC` lock ordering + `lockDependenciesAndAssetsForUpdate` with explicit `actingUserIds` and locked `AccountStatus.ACTIVE` `403 FORBIDDEN` actor validation, and P2 `long` pagination offset fix) are complete (`docs/m04-implementation-report.md`).
  3. **Only remaining gate:** Formal owner review and acceptance of M04 (plus live Tomcat deployment / native Linux build verification if required beyond embedded servlet/MySQL ITs). M05+ work remains unstarted pending M04 acceptance.
