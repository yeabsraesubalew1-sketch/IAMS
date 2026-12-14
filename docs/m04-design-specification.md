# IAMS — M04 Design Specification
## Inventory State & Stock Ledger

**Project:** Institutional Asset Management System (IAMS), Release 1.0  
**Institution:** Debre Berhan University  
**Module:** `M04 — Inventory State & Stock Ledger`  
**Phase:** Implemented + Correction & Finalization Pass Complete (**M04 Implemented, Awaiting Owner Acceptance**)  
**Authoritative Baseline:** Accepted M00–M02 + M03 + Coordinated M01/M02/M03 Prerequisites (`V1`–`V6` preserved unmodified; `V7__inventory_state_and_stock_ledger.sql` implemented)  
**Status:** **M04 Implemented & Correction Pass Complete — Awaiting Owner Acceptance** *(M04 Slices 1–5 plus P1/P2 correction-pass fixes are implemented and verified against MySQL 8.0.44; historical design & coordination-pass provenance preserved below. See [m04-implementation-report.md](./m04-implementation-report.md).)*

---

## 1. Module Responsibilities & Explicit Scope Boundaries

### 1.1 M04 Responsibilities
M04 is the authoritative system of record for **individually tracked assets** (`INDIVIDUALLY_TRACKED`) and **movement-based quantity stock** (`QUANTITY_TRACKED`), plus **initial inventory registration** from M03 acquisition lines:
1. **Individual Asset Registry (`individual_asset`):** Surrogate `asset_id`, canonical unique `asset_tag` (`asset_tag_canonical`), optional `serial_number`, `asset_type_id`, mandatory `acquisition_line_id` provenance, mandatory active `location_id`, `responsible_department_id` (`NULL` = Central Institutional Pool), optional `individual_custodian_user_id`, and 6 stored state dimensions.
2. **Quantity Stock Buckets & Append-Only Ledger (`quantity_stock_bucket`, `quantity_stock_ledger`):** Bucket identity `(asset_type_id, location_id, department_scope_key)` with maintained `on_hand_quantity` and `reserved_quantity` projections updated exclusively alongside append-only ledger entries. M04 implements `RECEIPT` directly and exposes `StockLedgerGateway` SPI for M05, M06, M09, and M10.
3. **Computed `DerivedAvailability`:** Dynamically evaluates `AllocationEligibility` and `BorrowingEligibility` per SRS Table 2.2; never persisted or manually writable.
4. **M03/M02/M01 Integrations:** Owns the outer `TransactionManager` transaction for registration, invokes M03's `AcquisitionRegistrationGateway`, implements M03's `AssetTypeInventoryReferenceQuery` (`JdbcAssetTypeInventoryReferenceQuery`) and M01's `ActiveCustodyQuery` (`JdbcActiveCustodyQuery`), and coordinates location lifecycle checks with M02.
5. **Scoped Search & Read APIs:** Paginated, server-scope-filtered search/detail endpoints for individual assets, stock buckets, and deterministic ledger history.

### 1.2 Explicit Scope Exclusions
M04 **does not** implement M05–M10 workflows: permanent allocations, atomic `BulkAllocationBatch`, interdepartmental transfers, location-only moves, custodian changes (`M05`); provision requests, reservations, fulfillment (`M06`); temporary borrowing (`M08`); physical verification, discrepancies, incidents, Reviewer Holds, maintenance (`M09`); controlled disposal or `RETIRED` transitions (`M10`).

---

## 2. Reused Contracts & Observed Implementation Realities

Inspected directly in M00–M03 source code:
- **M00 (`TransactionManager`, `JdbcAuditWriter`):** `TransactionManager.executeInTransaction` owns a single JDBC `Connection` (`autoCommit = false`). `JdbcAuditWriter.append` executes `INSERT INTO audit_log` on that `Connection` (never `FOR UPDATE`-locking `audit_log` or committing independently).
- **M01 (`AuthorizationService`, `InventoryCollectionScope`, `RolePermissionCatalog`, `AccountLifecycleService`):**
  - `AccountLifecycleService.deactivateUser` locks `governance_lock → user_account (FOR UPDATE) → activeCustodyQuery.findAndLockActiveCustodyTags(...)` (locking `individual_asset FOR UPDATE`).
  - Reusing existing permissions (`OD-M04-13`), M04 registration & stock receipt require `ASSET_CATALOGUE_MANAGE` via `AuthorizationService.authorizeCentralPoolIntake(principal, categoryId, ...)`, and M04 inventory/stock reads require `ALLOCATION_READ` via `AuthorizationService.authorizeInventoryRead(...)` (single resource) and `AuthorizationService.authorizeInventoryCollectionQuery(...)` returning `InventoryCollectionScope` whose `appendSqlPredicate(...)` enforces SQL-level `GLOBAL` / `OWN_DEPARTMENT` / `INVENTORY_SCOPE` / `ASSIGNED_USER` filtering without exposing unrestricted Central Pool (`NULL` department) inventory to department-restricted users. Neither `INVENTORY_REGISTER` nor `INVENTORY_READ` was added.
- **M02 (`LocationService`, `LocationRepository`, `LocationInventoryReferenceQuery`, `DefaultLocationInventoryReferenceQuery`, `V6`):** `LocationService.archiveLocation` locks `location_hierarchy_lock → location (FOR UPDATE)`, checks `countActiveDescendants`, and calls `inventoryReferenceQuery.hasActiveInventory(connection, locationId)` on the same transaction `Connection`, returning `409 CONFLICT` on active inventory. `DefaultLocationInventoryReferenceQuery` currently implements pre/post-M04 table-presence checks and indexed `FOR UPDATE` current reads; `V6__location_custodian_integration.sql` and custodian assignment (`GET`/`PUT /api/v1/locations/{id}/custodian`) are implemented and verified. See Section 4.2 & `OD-M04-08`.
- **M03 (`AcquisitionRegistrationGateway`, `JdbcAcquisitionRegistrationGateway`, `AcquisitionRegistrationConsumptionResult`, `PendingRegistrationAudit`, `DefaultAssetTypeInventoryReferenceQuery`):** Coordinated into split-phase execution: Phase 1 `lockAndConsumeRegistrableQuantity(...)` pre-reads `acquisition_line`, locks `asset_type → acquisition → acquisition_line`, checks authoritative mode and received ceiling, updates `cumulative_registered_quantity` and `inventory_mode_locked`, and returns `AcquisitionRegistrationConsumptionResult` without writing `audit_log`; Phase 2 `appendRegistrationAudits(...)` constructs and appends M03 `ASSET_TYPE_MODE_LOCKED` and `ACQUISITION_REGISTRATION_CONSUMED` events via M03 `AuditWriter` strictly once per token on the same `Connection`/actor/`requestId`. See Section 4.1.

---

## 3. Canonical Asset-Tag Rules, Numeric Bounds & State Model

### 3.1 Canonical Asset-Tag Algorithm
- **Input & Charset:** Required non-blank string; trimmed length `1..64`; must match `^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$` (rejects internal spaces, control characters, and leading punctuation with `400 BAD REQUEST`).
- **Normalization:** `asset_tag = rawTag.trim()`; `asset_tag_canonical = asset_tag.toUpperCase(Locale.ROOT)`. Both are persisted explicitly; `uk_individual_asset_tag_canonical` enforces DB-level uniqueness.
- **Duplicate Handling:** Intra-request duplicates or MySQL `1062` on `uk_individual_asset_tag_canonical` return `409 CONFLICT` (`ApiErrorCodes.CONFLICT`) with structured `details` (`offendingAssetTag`) and roll back the entire transaction.

### 3.2 Seven Orthogonal State Dimensions & `DerivedAvailability`
1. `operationalState`: `IN_SERVICE` (M04 init), `UNDER_MAINTENANCE` (M09), `RETIRED` (M10 terminal; requires `UNALLOCATED`, `responsibleDepartmentId = null`, `reviewerHoldActive = false`, `individualCustodianUserId = null`, `retiredAtUtc != null`).
2. `condition`: `NEW`, `GOOD`, `FAIR`, `DAMAGED`, `UNUSABLE` (M04 init default `NEW`; see `OD-M04-07`).
3. `allocationState` + `reviewerHoldActive`: `UNALLOCATED` (requires `responsibleDepartmentId == null`), `ALLOCATED` (requires `responsibleDepartmentId != null`), `RESERVED` (either); `reviewerHoldActive` (`false` at init; `true` requires non-blank `reviewerHoldReason`).
4. `custody`: `responsibleDepartmentId` (`NULL` = Central Pool at M04 init) + `individualCustodianUserId` (`NULL` at M04 init).
5. `physicalLocation`: Mandatory `ACTIVE` `locationId`.
6. `verificationState`: `PENDING` (+ `lastVerifiedAtUtc = NULL`) at M04 init for both `individual_asset` and `quantity_stock_bucket`.
7. `derivedAvailability`: Read-only computed projection per SRS Table 2.2 (`AllocationEligibility` + `BorrowingEligibility`); any client payload attempting to set `derivedAvailability` returns `400 BAD REQUEST`.

---

## 4. Critical Integration & Concurrency Contracts

### 4.1 M03 Acquisition Registration Gateway & Split-Phase Audit Ordering Contract
- **Coordinated M03 Behavior (Implemented & Test-Verified in Coordination Pass):**
  1. Phase 1 (`AcquisitionRegistrationGateway.lockAndConsumeRegistrableQuantity`): Validates and locks `asset_type → acquisition → acquisition_line`, derives authoritative `inventoryMode` from locked M03 provenance, verifies `expectedInventoryMode` (failing before any M04 writes), updates M03 state on M04's `Connection`, and returns an immutable `AcquisitionRegistrationConsumptionResult` containing `AcquisitionLineProvenance` plus immutable `PendingRegistrationAudit` descriptors (`modeLockedJustNow`, `beforeRegistered`, `afterRegistered`, `received`, `expectedInventoryMode`, bound `actorUserId`, `actorPersonId`, `requestId`, and `connectionIdentity` / single-use `consumeAppendToken()`) **without** calling `auditWriter.append(...)` yet.
  2. M04 completes its sorted `location` locks, `individual_asset` / `quantity_stock_bucket` / `quantity_stock_ledger` writes, and prepares M04 `AuditEvent`s on the same `Connection`.
  3. Phase 2 (`AcquisitionRegistrationGateway.appendRegistrationAudits`): Before committing, M04 invokes M03-owned `appendRegistrationAudits(Connection, AcquisitionRegistrationConsumptionResult, AuthenticatedPrincipal, String requestId)` on the exact same `Connection`. M03 exclusively constructs and appends `ASSET_TYPE_MODE_LOCKED` / `ACQUISITION_REGISTRATION_CONSUMED` via M03's `AuditWriter` **exactly once** per consumption result (enforcing matching `Connection`, `actorUserId`, and `requestId` and rejecting reuse via `consumeAppendToken()`), strictly after all state and ledger writes, followed by M04's audit inserts.
  4. Any audit append failure throws and aborts M04's outer `TransactionManager` transaction, rolling back all M03 + M04 state and audit rows atomically. No independent commit, second connection, asynchronous append, or blind retry is permitted.
- **Readiness & Implementation Status:** M03 unit/MySQL contract tests, `M03CatalogueAndAcquisitionsIT` (`@Order(10)`), and live M04 + M03 registration integration tests (`M04InventoryAndStockLedgerIT`) are implemented and passing.

### 4.2 M02 Location Lifecycle Coordination Contract
Two independent guarantees are required across M02 (`location` lifecycle owner) and M04 (`individual_asset` / `quantity_stock_bucket` owner):

1. **Prevent Registration / Archive Races (Compatible Locking):**
   - **M02 `LocationService.archiveLocation` (Existing):** Locks `location_hierarchy_lock (singleton_id = 1 FOR UPDATE)` → `location (location_id FOR UPDATE)`.
   - **M04 Registration & Stock Receipt:** Inside M04's outer transaction (after M03 gateway locks `asset_type → acquisition → acquisition_line`), M04 collects all distinct requested `locationId`s, sorts them in ascending numeric order (`location_id ASC`), acquires `SELECT ... FROM location WHERE location_id = ? FOR UPDATE` and verifies `active_status == ACTIVE` for every location (`409 CONFLICT` if `ARCHIVED`, `404 NOT FOUND` if missing) **before** performing any M04 inventory writes, while preserving the original request-item ordering in the response.
   - **Compatibility:** Both M02 and M04 acquire `location (FOR UPDATE)` **before** inspecting/mutating M04 inventory rows, and M04 never touches `location_hierarchy_lock`, preventing any lock-order inversion.

2. **Prevent Archiving Locations Referenced by Active Inventory (`LocationInventoryReferenceQuery`):**
   - **Lifecycle Rule:** M02 must reject archiving a location (`409 CONFLICT`) while active inventory references that location.
   - **Coordinated M02-Owned SPI (`LocationInventoryReferenceQuery` — Implemented & Verified in M02 Coordination):**
     - **Active Inventory Definition:** Counts `individual_asset` rows where `location_id = ? AND operational_state <> 'RETIRED'` (`RETIRED` assets do **not** block archive) and `quantity_stock_bucket` rows where `location_id = ? AND on_hand_quantity > 0` (`on_hand_quantity = 0` buckets and historical `quantity_stock_ledger` entries alone do **not** block archive).
     - **InnoDB Current-Read Guarantee & Serialization:** Under InnoDB `REPEATABLE READ`, an ordinary non-locking `SELECT` can read an earlier transaction consistent-read snapshot and miss newly committed M04 inventory. Both M02's `DefaultLocationInventoryReferenceQuery` (when M04 tables exist) and M04's concrete `JdbcLocationInventoryReferenceQuery` execute indexed **locking reads (`FOR UPDATE`)** in canonical hierarchy order (`quantity_stock_bucket` before `individual_asset`):
       1. `SELECT 1 FROM quantity_stock_bucket WHERE location_id = ? AND on_hand_quantity > 0 LIMIT 1 FOR UPDATE` (`idx_qsb_location`)
       2. `SELECT 1 FROM individual_asset WHERE location_id = ? AND operational_state <> 'RETIRED' LIMIT 1 FOR UPDATE` (`idx_ind_asset_location`)
       `LocationService.archiveLocation` invokes this SPI on its `TransactionManager` `Connection` **after** locking `location_hierarchy_lock → location (location_id FOR UPDATE)`, preserving `location_hierarchy_lock → location → quantity_stock_bucket → individual_asset` with zero lock-order inversion.
     - **Conflict Reporting:** On `true`, `LocationService.archiveLocation` throws `ApiException(409, ApiErrorCodes.CONFLICT, ...)` and rolls back cleanly.
- **Readiness & Implementation Status:** M02 SPI, `V6`, `M02OrganizationAndLocationsIT` (`@Order(8)`, `@Order(9)`), and live M04 `JdbcLocationInventoryReferenceQuery` wiring + archive-versus-registration tests against `V7` tables (`M04InventoryAndStockLedgerIT`) are implemented and passing. Active-location locking (`location_id ASC FOR UPDATE`) is also enforced across `InventoryAssetLifecycleGateway` and `StockLedgerGateway`.

### 4.3 Acquisition-Line Provenance & Inventory-Mode Verification
Under `AcquisitionRegistrationGateway` locks (`asset_type → acquisition → acquisition_line`):
1. **Authoritative Inventory Mode:** `INDIVIDUALLY_TRACKED` is required for individual asset registration (`POST /api/v1/inventory/assets`), and `QUANTITY_TRACKED` is required for quantity stock receipt (`POST /api/v1/inventory/stock-receipts`). The authoritative `inventoryMode` is derived strictly from locked M03 provenance (`AcquisitionLineProvenance`), never from client-supplied asset type IDs or expected-mode fields. Any mismatch fails (`409 CONFLICT`) **before** any M04 inventory or ledger writes and rolls back the complete outer transaction.
2. **Line & Type Provenance Match:** Request `acquisitionId` and `assetTypeId` are verified against locked `AcquisitionLineProvenance` (`409 CONFLICT` if `acquisitionLineId` does not belong to `acquisitionId` or `assetTypeId` mismatches).
3. **Ceiling & Scope Re-Verification:** Gateway enforces `cumulative_registered_quantity + delta <= cumulative_received_quantity` (`409` otherwise). M04 authorizes the acting Asset Manager against `provenance.categoryId()` (Central Pool) both on pre-read and re-verified after `lockAndConsumeRegistrableQuantity` returns (`403` / rollback on concurrent category shift).

---

## 5. Movement-Type Ledger Invariants & Projection Ownership

### 5.1 Stock Movement Semantics (`FR-ALL-04`)
- `RECEIPT` (M04): `quantity_delta > 0`, `reserved_delta = 0`, `acquisition_line_id NOT NULL`. Increments `on_hand_quantity`.
- `RESERVATION` (M06 via SPI): `quantity_delta = 0`, `reserved_delta <> 0`, `reference_entity_id NOT NULL`. Positive `reserved_delta` creates/increases hold (`reserved_quantity + delta <= on_hand_quantity`); negative `reserved_delta` releases/expires/consumes hold (`reserved_quantity + delta >= 0`).
- `ALLOCATION` (M05 via SPI): `quantity_delta <> 0`, `reserved_delta = 0`. Paired source (`-N`) and destination (`+N`) entries conserve institutional stock.
- `TRANSFER` (M05 via SPI): `quantity_delta <> 0`, `reserved_delta = 0`, `reference_entity_id NOT NULL`. Committed atomically in one transaction as **two linked ledger entries** sharing `reference_entity_id` (source bucket `-N`, destination bucket `+N`), locking both buckets in `bucket_id ASC` order, ensuring source bucket never goes negative and conserving total institutional stock (`(-N) + (+N) = 0`). Single-bucket transfer entries are prohibited by `StockLedgerGateway` (cross-row pairing/conservation are transactional service invariants; single-row `CHECK`s enforce local `quantity_delta <> 0`, `reserved_delta = 0`, and non-blank `reference_entity_id`).
- `RETURN` (M05 via SPI): `quantity_delta <> 0`, `reserved_delta = 0`. Paired department (`-N`) and Central Pool (`+N`) entries.
- `DISPOSAL` (M10 via SPI): `quantity_delta < 0`, `reserved_delta = 0`, `reference_entity_id NOT NULL`, `reason_text NOT NULL`. Reduces unreserved `on_hand_quantity`.
- `ADJUSTMENT` (M05/M09 via SPI): `quantity_delta <> 0`, `reserved_delta = 0`, `reason_code NOT NULL`, `reason_text NOT NULL`. Restricted to `AssetManager` (`!=` reporting `Inspector`).

### 5.2 Projection Integrity
`QuantityStockRepository` is the exclusive writer of `quantity_stock_bucket.on_hand_quantity` and `reserved_quantity`. Every update executes under `bucket_id FOR UPDATE`, uses `Math.addExact`, and pairs atomically with `INSERT INTO quantity_stock_ledger`. Consistency verification (`verifyProjectionMatchesLedger`) executes an InnoDB locking current read (`SELECT quantity_delta, reserved_delta FROM quantity_stock_ledger WHERE bucket_id = ? ORDER BY ledger_entry_id ASC FOR SHARE`, permitted under `iams_runtime`'s append-only `SELECT, INSERT` grant) after inserting the ledger movement and before updating `quantity_stock_bucket` (eliminating cross-bucket `FOR SHARE` gap-lock deadlocks), aggregating with exact `BIGINT` (`long`, `Math.addExact`) arithmetic so prior `REPEATABLE READ` snapshots cannot cause false mismatches while concurrent same-bucket movements stay serialized; real mismatches fail closed (`409 CONFLICT`) without silent auto-repair and roll back atomically.

---

## 6. Complete Canonical Global Lock Hierarchy & Deadlock Policy

Every multi-lock transaction across M00–M04 (and future M05–M10) **must** preserve the relative ordering of whichever lock classes in this 15-level hierarchy it actually acquires (sorting multiple IDs ascending within each class). An operation is **not** required to acquire unrelated earlier lock classes; it simply never acquires an earlier-level lock class after holding a later-level lock class. In particular, **M04 registration and M04 SPI gateways intentionally do NOT acquire M02's `location_hierarchy_lock` (level 9)**, acquiring `location (level 10)` directly before bucket/asset locks:

1. `governance_lock (singleton_id = 1)` *(Owner: M01)*
2. `user_account (user_id ASC)` *(Owner: M01 — precedes `location`, `department`, `quantity_stock_bucket`, and `individual_asset` because `AccountLifecycleService.deactivateUser` locks `governance_lock → user_account → ActiveCustodyQuery(individual_asset)` and `InventoryAssetLifecycleGateway` locks target/current custodian and acting `user_account` rows in `user_id ASC` order before locations/departments/assets)*
3. `asset_category (category_id ASC)` *(Owner: M03)*
4. `asset_type (asset_type_id ASC)` *(Owner: M03)*
5. `acquisition_code_sequence (sequence_year ASC)` *(Owner: M03)*
6. `acquisition (acquisition_id ASC)` *(Owner: M03)*
7. `acquisition_line (acquisition_line_id ASC)` *(Owner: M03)*
8. `acquisition_correction_note (correction_note_id ASC)` *(Owner: M03)*
9. `location_hierarchy_lock (singleton_id = 1)` *(Owner: M02 — acquired by M02 hierarchy/archive operations only; never acquired by M04)*
10. `location (location_id ASC)` *(Owner: M02 — locked by M04 registration and M04 SPIs before `quantity_stock_bucket` / `individual_asset`)*
11. `department (department_id ASC)` *(Owner: M02)*
12. `quantity_stock_bucket (bucket_id ASC)` *(Owner: M04 — precedes `individual_asset` when any operation touches both)*
13. `individual_asset (asset_id ASC)` *(Owner: M04)*
14. `quantity_stock_ledger (INSERT / FOR SHARE)` *(Owner: M04 — append-only)*
15. `audit_log (INSERT)` *(Owner: M00/M03/M04 — append-only; strictly after all state and ledger writes)*

### 6.1 Operation-Level Verification Against Implemented M00–M04 Operations
- **M01 `AccountLifecycleService.deactivateUser`:** `governance_lock → user_account → individual_asset (asset_id ASC via JdbcActiveCustodyQuery) → audit_log`. *(Orders subset 1 → 2 → 13 → 15; zero conflict.)*
- **M02 `LocationService` (create/update/parent-change):** `location_hierarchy_lock → location (location_id ASC) → audit_log`. *(Orders subset 9 → 10 → 15; zero conflict.)*
- **M02 `LocationService.archiveLocation` (with `JdbcLocationInventoryReferenceQuery`):** `location_hierarchy_lock → location (location_id ASC) → quantity_stock_bucket (FOR UPDATE) → individual_asset (FOR UPDATE) → audit_log`. *(Orders subset 9 → 10 → 12 → 13 → 15; zero conflict.)*
- **M03 `AssetTypeService` / `AcquisitionService` / `CorrectionAdjustmentService`:** Orders subset `asset_category → asset_type → acquisition_code_sequence → acquisition → acquisition_line → acquisition_correction_note → audit_log`. *(Subset 3..8 → 15; zero conflict.)*
- **M04 Register Individual Assets (`POST /api/v1/inventory/assets`):** `asset_type → acquisition → acquisition_line → location (distinct location_id ASC FOR UPDATE, without location_hierarchy_lock) → individual_asset (INSERT) → M03/M04 audit_log (INSERT)` *(requires M03 split-phase coordination in Section 4.1 so `audit_log` stays at step 15; response preserves original request item order; subset 4 → 6 → 7 → 10 → 13 → 15)*.
- **M04 Record Stock Receipt (`POST /api/v1/inventory/stock-receipts`):** `asset_type → acquisition → acquisition_line → location (FOR UPDATE, without location_hierarchy_lock) → quantity_stock_bucket (bucket_id ASC FOR UPDATE) → quantity_stock_ledger (INSERT + FOR SHARE verification) → M03/M04 audit_log (INSERT)`. *(Subset 4 → 6 → 7 → 10 → 12 → 14 → 15.)*
- **M04 State & Stock SPIs (`InventoryAssetLifecycleGateway`, `StockLedgerGateway`):** `InventoryAssetLifecycleGateway` (`updateAssetState` and `lockDependenciesAndAssetsForUpdate` with explicit `actingUserIds` in `AssetLockRequest`) performs non-locking pre-reads first and then locks affected `user_account (user_id ASC FOR UPDATE)` -> `location (location_id ASC FOR UPDATE)` -> `department (department_id ASC FOR UPDATE)` -> `individual_asset (asset_id ASC FOR UPDATE)`, validating under row locks that every acting user (`updatedByUserId` / `actingUserIds`) is `ACTIVE` (`403 FORBIDDEN` if deactivated, distinct from `409 CONFLICT` on inactive target custodians), validating `ACTIVE` status for target custodians, active/relocated locations, and target departments, and verifying pre-read parent dependencies match the locked asset before mutating; `StockLedgerGateway` locks affected `location (location_id ASC FOR UPDATE)` before `quantity_stock_bucket (bucket_id ASC FOR UPDATE)` before `quantity_stock_ledger (INSERT + FOR SHARE verification)`. Future **M05–M10** implementations must preserve this relative ordering (`bucket_id ASC` preceding `asset_id ASC` if both are touched).

### 6.2 Deadlock, Timeout & Retry Policy
- **Prevention:** Strict adherence to the 15-level hierarchy and ascending ID sub-ordering **prevents lock-order inversions among participating operations**, though it does **not** guarantee that MySQL InnoDB can never report a deadlock (e.g., from secondary-index gap/next-key locks or unexpected contention).
- **No Blind Sub-Operation Retries (Consistent with M03 Section 4.3):** `TransactionManager` never catches and retries partial sub-operations. If an unexpected InnoDB deadlock (`SQLState 40001` / error `1213`) or lock-wait timeout (error `1205`) occurs, the **entire** outer transaction rolls back cleanly (zero partial M03/M04/audit writes) and surfaces a mapped `409 CONFLICT` / `503 SERVICE_UNAVAILABLE` via `HttpStatusMapper` without exposing SQL text.
- **Idempotency Note:** Current `iams-api-contracts` do **not** define a client `Idempotency-Key` header, so automatic server-side retry loops are not performed; safe client re-submission is protected by unique constraints (`uk_individual_asset_tag_canonical`) and `AcquisitionRegistrationGateway`'s received-quantity ceiling. Adding an `Idempotency-Key` contract for automatic bounded retries is deferred unless requested by the owner.

---

## 7. Endpoints, Pagination & Audit Events

- `POST /api/v1/inventory/assets` -> `201 Created` (atomic batch of 1..N units from one `acquisitionLineId`)
- `POST /api/v1/inventory/stock-receipts` -> `201 Created` (`RECEIPT` movement + bucket creation/increment)
- `GET /api/v1/inventory/assets` & `GET /api/v1/inventory/assets/{assetId}` -> `200 OK` (paginated `page >= 0`, `size` `1..100` default `25`, ordered by `asset_id DESC`)
- `GET /api/v1/inventory/stock-buckets` -> `200 OK` (paginated `page >= 0`, `size` `1..100` default `25`, ordered by `bucket_id ASC`)
- `GET /api/v1/inventory/stock-buckets/{bucketId}/ledger` -> `200 OK` (paginated `page >= 0`, `size` `1..100` default `25`, deterministic `ORDER BY occurred_at_utc DESC, ledger_entry_id DESC` or `ASC` with `ledger_entry_id` tie-breaker)
- **Audit Events (`AuditCategory.BUSINESS`):** `INDIVIDUAL_ASSET_REGISTERED`, `QUANTITY_STOCK_BUCKET_CREATED`, `QUANTITY_STOCK_RECEIPT_RECORDED` (written on caller's `Connection`; rolled back atomically on failure).
