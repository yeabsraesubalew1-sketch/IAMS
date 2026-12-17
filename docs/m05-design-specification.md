# IAMS — M05 Design Specification
## Allocations, Transfers & Inventory Movements

**Project:** Institutional Asset Management System (IAMS), Release 1.0  
**Institution:** Debre Berhan University  
**Module:** `M05 — Allocations, Transfers & Inventory Movements`  
**M05 Status:** **DESIGN CORRECTION COMPLETE — AWAITING INDEPENDENT REVIEW** *(Implementation Not Authorized)*  
**Implementation Status:** **Not Implemented** *(No M05 code, migrations, tests, or UI implemented)*  
**Authoritative Baseline:** Accepted M00–M04 (`V1`–`V7` unmodified; M04 formally accepted per [m04-acceptance-record.md](./m04-acceptance-record.md); proposed M05 migration `V8__allocations_transfers_and_movements.sql`)  
**Authoritative Requirements Source:** [IAMS-SRS-2026.pdf](../IAMS-SRS-2026.pdf) *(Sections 2.2, 2.3, 3.1, 4.1–4.2, 4.5–4.6, 4.14, 7.1–7.4, Tables 2.2, 2.4, 3.2, `UC-05`, Scenarios C & D)*

> [!IMPORTANT]
> Every policy decision (`OD-M05-01`–`OD-M05-13` and `OD-M05-P01`) in [m05-open-decisions.md](./m05-open-decisions.md) is **DECIDED / APPROVED** (`OD-M05-P02` is **DEFERRED** as not required for V8). None of the additive cross-module coordination prerequisites listed in §2.2 is implemented in the current M00–M04 repository; all are explicitly labeled as **`[PROPOSED EXTENSION - EXISTING MODULE]`** pre-implementation gates and must be authorized at Gate 3 and built before M05 implementation slices depending on them.

---

## 1. Purpose, Scope & Exclusions

### 1.1 M05 Responsibilities (In Scope)
M05 provides accountable, transactional, and audited workflows for allocating and moving institutional inventory (`INDIVIDUALLY_TRACKED` and `QUANTITY_TRACKED`) across the Central Institutional Pool, departments, individual custodians, and physical locations:

1. **Central Pool Allocation (`FR-ALL-01`, `FR-ALL-06`):** Allocate eligible Central Pool (`responsible_department_id IS NULL`) individual assets (`UNALLOCATED -> ALLOCATED`) and quantity stock to an `ACTIVE` department and `ACTIVE` physical location, preserving distinct departmental responsibility vs. physical location vs. individual custody.
2. **Atomic Bulk Allocation (`FR-ALL-03`, `NFR-PRF-03`, `OD-M05-13`):** Allocate `1..N` individual assets (`POST /api/v1/inventory/allocations`) OR quantity-tracked stock (`POST /api/v1/inventory/stock-allocations`) inside strictly separated single-mode atomic batches (`bulk_allocation_batch`: `BAT-YYYY-NNNN`) with zero partial commits and duplicate-asset rejection listing offending tags.
3. **Location-Only Movements (`FR-ALL-01`, `OD-M05-06`):** Execute direct, single-transaction moves of individual assets and quantity stock between `ACTIVE` physical locations without changing `responsible_department_id` or `individual_custodian_user_id`.
4. **Custodian Assignment, Replacement & Removal (`FR-ALL-01`, `FR-ALL-06`, `OD-M05-05`):** Assign, replace, or (when `mandatory_custodian = 0`) remove `individual_custodian_user_id`, requiring `ACTIVE` account + `ASSET_CUSTODIAN` role + department membership while recording permanent `movement_and_custody_history`.
5. **Interdepartmental Transfers — Individual Assets (`FR-ALL-02`, `FR-ALL-05`, SRS Table 2.4, `OD-M05-03`, `OD-M05-04`, `OD-M05-07`, `OD-M05-11`):** Permanent (`REQUESTED -> APPROVED -> DISPATCHED -> COMPLETED`) and Temporary (`REQUESTED -> APPROVED -> DISPATCHED -> ACTIVE -> RETURNED -> COMPLETED`) lifecycle workflows with 3-party approvals, strict requester/approver SoD, no post-dispatch cancellation, dynamic overdue calculation, and mandatory two-step return inspection.
6. **Quantity-Stock Paired Movements (`FR-ALL-04`, `OD-M05-08`):** Direct atomic paired `ALLOCATION`, `TRANSFER`, `RETURN`, and intra-department location-move operations executed strictly through M04's Stock Gateway (zero `asset_transfer` records or 3-party workflows for quantity stock).
7. **Authorized Temporary-to-Permanent Conversion (`FR-ALL-02`, `OD-M05-11`):** Convert `ACTIVE` temporary transfers via fresh 3-party sign-off while preserving `original_transfer_mode = 'TEMPORARY'`, `expected_return_date`, and all temporary history.

### 1.2 Explicit Exclusions (Out of Scope for M05)
- **M04 Ownership:** Individual registration (`POST /api/v1/inventory/assets`), stock receipts (`POST /api/v1/inventory/stock-receipts`), `DerivedAvailability` calculation, and direct SQL mutations on `individual_asset`, `quantity_stock_bucket`, or `quantity_stock_ledger`.
- **M09 Ownership (`OD-M05-09`):** General quantity-stock `ADJUSTMENT` HTTP endpoints, physical verification campaigns, and discrepancy resolution remain deferred to **M09**.
- **M06 / M07 / M08 / M10 Ownership:** Provisioning requests/reservations (`M06`), maintenance work orders (`M07`), short-term user borrowing (`M08`), scheduled notification delivery (`FR-NTF-02` — M05 provides dynamic `isOverdue` queries only), and disposal/`RETIRED` transitions (`M10`).
- **Response-Replay Idempotency (`OD-M05-12`):** Full HTTP `Idempotency-Key` response caching/replay is out of scope (`batchCode` provides duplicate rejection `409` only).

---

## 2. Reused Contracts vs. Proposed Additive Extensions (API Status Classification)

Every cross-module or M05 interface below is explicitly classified as one of:
- **`[EXISTING - VERIFIED BASELINE]`**: Inspected directly in current `iams-server` / `iams-api-contracts` source.
- **`[PROPOSED EXTENSION - EXISTING MODULE]`**: Additive change to an existing M01/M02/M03/M04 contract required before M05 implementation (not yet present in repo).
- **`[NEW M05 CONTRACT]`**: Owned and created by M05 during M05 implementation.

### 2.1 Existing Verified Baseline APIs
1. **`[EXISTING - VERIFIED BASELINE]` `M00 TransactionManager` & `AuditWriter`:**
   - [TransactionManager.java](file:///C:/Users/3440/OneDrive/Documents/Projects/Year%203%20Projects/advanced%20programming/final%20project/IAMS/iams-server/src/main/java/et/edu/dbu/iams/server/db/TransactionManager.java)
   - [AuditWriter.java](file:///C:/Users/3440/OneDrive/Documents/Projects/Year%203%20Projects/advanced%20programming/final%20project/IAMS/iams-server/src/main/java/et/edu/dbu/iams/server/audit/AuditWriter.java) — single outer JDBC `Connection` (`autoCommit = false`) and same-connection `AuditCategory.BUSINESS` appends.
2. **`[EXISTING - VERIFIED BASELINE]` M01 Authorization & SoD:**
   - [Permission.java](file:///C:/Users/3440/OneDrive/Documents/Projects/Year%203%20Projects/advanced%20programming/final%20project/IAMS/iams-server/src/main/java/et/edu/dbu/iams/server/authorization/Permission.java) (contains `ALLOCATION_MANAGE`, `ALLOCATION_READ`, `LOCATION_CUSTODIAN_CHANGE`, `TRANSFER_APPROVE`, `TRANSFER_HANDOVER`, etc.)
   - [AuthorizationService.java](file:///C:/Users/3440/OneDrive/Documents/Projects/Year%203%20Projects/advanced%20programming/final%20project/IAMS/iams-server/src/main/java/et/edu/dbu/iams/server/authorization/AuthorizationService.java), [InventoryCollectionScope.java](file:///C:/Users/3440/OneDrive/Documents/Projects/Year%203%20Projects/advanced%20programming/final%20project/IAMS/iams-server/src/main/java/et/edu/dbu/iams/server/authorization/InventoryCollectionScope.java), [SeparationOfDuties.java](file:///C:/Users/3440/OneDrive/Documents/Projects/Year%203%20Projects/advanced%20programming/final%20project/IAMS/iams-server/src/main/java/et/edu/dbu/iams/server/authorization/SeparationOfDuties.java)
3. **`[EXISTING - VERIFIED BASELINE]` M04 `InventoryAssetLifecycleGateway` & `JdbcInventoryAssetLifecycleGateway`:**
   - [InventoryAssetLifecycleGateway.java](file:///C:/Users/3440/OneDrive/Documents/Projects/Year%203%20Projects/advanced%20programming/final%20project/IAMS/iams-server/src/main/java/et/edu/dbu/iams/server/integration/InventoryAssetLifecycleGateway.java):
     - `lockAssetsForUpdate(Connection connection, List<Long> assetIds)`
     - `lockActiveLocationsAndAssetsForUpdate(Connection connection, List<Long> targetLocationIds, List<Long> assetIds)`
     - `lockDependenciesAndAssetsForUpdate(Connection connection, AssetLockRequest request)`
     - `updateAssetState(Connection connection, AssetStateMutation mutation)`
   - **Exact existing `AssetLockRequest` fields:** `(List<Long> actingUserIds, List<Long> userIds, List<Long> targetCustodianUserIds, List<Long> targetLocationIds, List<Long> targetDepartmentIds, List<Long> assetIds)` (+ 5-arg overload defaulting `userIds = List.of()`). *Note: Current `AssetLockRequest` does NOT contain `assetTypeIds` or `categoryIds`.*
   - Enforces non-locking pre-reads -> `user_account ASC -> location ASC -> department ASC -> individual_asset ASC`, `403 FORBIDDEN` on deactivated `actingUserIds`/`updatedByUserId`, `409 CONFLICT` on inactive `targetCustodianUserIds`/locations/departments, and pre-read dependency drift checks (`409`).
4. **`[EXISTING - VERIFIED BASELINE]` M04 `StockLedgerGateway` & `JdbcStockLedgerGateway`:**
   - [StockLedgerGateway.java](file:///C:/Users/3440/OneDrive/Documents/Projects/Year%203%20Projects/advanced%20programming/final%20project/IAMS/iams-server/src/main/java/et/edu/dbu/iams/server/integration/StockLedgerGateway.java):
     - `recordSingleBucketMovement(Connection connection, SingleBucketMovementCommand command)`
     - `recordPairedMovement(Connection connection, PairedMovementCommand command)`
   - *Verified limitations vs. M05 requirements:* Current `JdbcStockLedgerGateway` locks `location ASC -> quantity_stock_bucket ASC -> quantity_stock_ledger` only (does not lock `user_account`, `asset_category`/`asset_type`, or `department`), requires destination `bucketId` to already exist (`404` otherwise), and executes bucket locking + ledger insertion in one combined call (incompatible with `V8.fk_qsl_bulk_batch`, which requires M05's `bulk_allocation_batch` header insert between bucket locking and ledger insertion).

---

### 2.2 Proposed Cross-Module & M04 Additive Extensions (Required Pre-Implementation Gates)

All items below are **proposed prerequisites** (zero changes yet in repo):

#### Prerequisite 1 — `[PROPOSED EXTENSION - EXISTING MODULE]` M04 `StockLedgerGateway`: Split-Phase Stock Movement SPI & Hardened Parent Locking
- **Rationale (`C2` & `C3`):** Because `V8` attaches `fk_qsl_bulk_batch` from `quantity_stock_ledger` (Level 15) to `bulk_allocation_batch` (Level 14), M05 must create the batch header **between** resolving/locking buckets (Level 12) and inserting ledger rows (Level 15), and `asset_category`/`asset_type` + `user_account` + `department` must all be locked cleanly before buckets (Level 12).
- **Proposed Additions on `StockLedgerGateway`:**
  1. **Harden existing `recordSingleBucketMovement` & `recordPairedMovement`** (backward-compatible for M04/M09): add `user_account` lock (`actingUser` `ACTIVE` -> else `403 FORBIDDEN`) -> `asset_type` -> `location ASC` -> `department ASC` (destination/retained `ACTIVE` -> else `409 CONFLICT`) -> `quantity_stock_bucket ASC` -> `quantity_stock_ledger`.
  2. **Add explicit two-phase paired stock SPI:**
     - **Phase 1 — Prepare & Lock:**
       ```java
       PreparedPairedMovement preparePairedMovement(
               Connection connection,
               PreparePairedMovementCommand command
       );
       ```
       - `PreparePairedMovementCommand(long sourceBucketId, long assetTypeId, long destinationLocationId, Long destinationDepartmentId, StockMovementType movementType, int quantity, String reasonCode, String reasonText, AuthenticatedPrincipal actor, Instant occurredAtUtc)`
       - Validates `movementType IN (ALLOCATION, TRANSFER, RETURN)`, `quantity > 0`, non-same source/destination identity, non-locking pre-read of `sourceBucketId` (discovering `sourceLocationId`, `sourceDepartmentId`, `assetTypeId`) and matching `assetTypeId` ->
       - Acquires locks strictly top-down: `user_account (actor.userId())` (`403` if not `ACTIVE`) -> `asset_category (catId)` (optional/if needed) -> `asset_type (assetTypeId)` (`409` if `ARCHIVED` when creating new destination bucket, verifies `QUANTITY_TRACKED`) -> `location ASC (sourceLoc, destLoc)` (`409` if archived dest or archived source retaining stock) -> `department ASC (non-null source/dest depts)` (`409` if dest archived or source retaining stock while archived) -> resolves/creates destination bucket via `QuantityStockRepository.lockOrCreateBucket(...)` (at Level 12!) -> locks `{sourceBucketId, destinationBucketId}` in **`bucket_id ASC FOR UPDATE`** order ->
       - Verifies locked source bucket matches pre-read location/department/assetType (`409` on drift) and `sourceBucket.onHandQuantity() - sourceBucket.reservedQuantity() >= quantity` (`409` otherwise).
       - Returns immutable single-use `PreparedPairedMovement` containing locked `sourceBucket`, `destinationBucket`, `categoryId`, `actor`, `movementType`, `quantity`, `occurredAtUtc`, `Connection` reference check, and `AtomicBoolean consumed` token.
     - *(M05 executes Level 14 in between Phase 1 and Phase 2: allocates `BAT-YYYY-NNNN` via `m05_code_sequence` and inserts `bulk_allocation_batch` on the exact same `Connection`.)*
     - **Phase 2 — Record Ledger Entries & Update Projections (Level 15, Zero Lower-Level Locks):**
       ```java
       PairedMovementResult recordPreparedPairedMovement(
               Connection connection,
               PreparedPairedMovement prepared,
               Long bulkAllocationBatchId,
               String referenceEntityType,
               String referenceEntityId,
               String requestId
       );
       ```
       - Validates `prepared != null`, exact same JDBC `Connection` instance (`connection == prepared.boundConnection()`), transaction open (`!connection.getAutoCommit()`), non-blank `referenceEntityId`, and single-use `prepared.markConsumed()` (`IllegalStateException` if reused).
       - **Acquires ZERO lower-level parent locks (`user_account`, `asset_type`, `location`, `department`) and resolves/creates ZERO buckets.**
       - Directly invokes `QuantityStockRepository.applyLockedBucketMovement(...)` (`INSERT INTO quantity_stock_ledger` referencing optional `bulkAllocationBatchId` -> `SELECT quantity_delta, reserved_delta ... FOR SHARE` BIGINT reconciliation -> `UPDATE quantity_stock_bucket`) for source (`-quantity`) and destination (`+quantity`) using the already-locked bucket snapshots.
       - **Single-Use Enforcement Disclosure (Java vs. Database):** Java object state (`boundConnection == connection`, `!connection.getAutoCommit()`, actor check, `AtomicBoolean consumed`) prevents accidental reuse or cross-connection replay inside the JVM, but **Java object state alone does not provide database-level enforcement**. Database-level correctness is guaranteed by: (a) the single outer `TransactionManager` transaction (`autoCommit = false`), (b) `FOR UPDATE` row locks held on source and destination `quantity_stock_bucket` rows from Phase 1 until commit/rollback, (c) `V7` non-negative bucket `CHECK` constraints, (d) `SELECT ... FOR SHARE` ledger reconciliation, (e) `UNIQUE KEY uk_bulk_alloc_batch_code`, and (f) `V8.fk_qsl_bulk_batch`.

#### Prerequisite 2 — `[PROPOSED EXTENSION - EXISTING MODULE]` M04 `InventoryAssetLifecycleGateway`: AssetType / Category Lock Extension (`C4`)
- **Rationale (`C2` & `C4` Lock Order):** Baseline `[EXISTING - VERIFIED BASELINE]` `AssetLockRequest` contains `(actingUserIds, userIds, targetCustodianUserIds, targetLocationIds, targetDepartmentIds, assetIds)` with **no `assetTypeIds` or `categoryIds` field**, and must remain unmodified. Because `JdbcInventoryAssetLifecycleGateway.lockDependenciesAndAssetsForUpdate` locks `user_account (2)` internally before returning, locking `asset_type (4)` in M05 *before* invoking that baseline method would invert `4 -> 2`.
- **Single Proposed Additive Contract (`[PROPOSED EXTENSION - EXISTING MODULE]`):** Add one additive method on `InventoryAssetLifecycleGateway` (without altering existing `AssetLockRequest` or baseline method signatures):
  ```java
  LockedTypedAssets lockDependenciesAndTypesForUpdate(
          Connection connection,
          TypedAssetLockRequest request
  );
  ```
  - `TypedAssetLockRequest` carries `(actingUserIds, userIds, targetCustodianUserIds, assetCategoryIds, assetTypeIds, targetLocationIds, targetDepartmentIds, assetIds)` and executes strictly top-down on the caller's existing `Connection`: `user_account ASC (2)` -> `asset_category ASC (3)` -> `asset_type ASC (4)` -> `location ASC (10)` -> `department ASC (11)` -> `individual_asset ASC (13)` -> dependency re-verification against locked asset rows, returning locked `AssetType` policy flags (`mandatoryCustodian`, `categoryId`) alongside locked asset snapshots.

#### Prerequisite 3 — `[PROPOSED EXTENSION - EXISTING MODULE]` M01 Authorization, Membership Guard & Supervisor Deactivation
- **New Permissions & Capability Codes (`OD-M05-02`):** Add unconditionally to `CapabilityCode`, `Permission`, and `RolePermissionCatalog`:
  - `ASSET_MOVEMENT_MANAGE`: `ASSET_MANAGER` (`INVENTORY_SCOPE`), `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`).
  - `INDIVIDUAL_CUSTODY_MANAGE`: `ASSET_MANAGER` (`INVENTORY_SCOPE`), `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`).
  - `TRANSFER_REQUEST`: `ASSET_MANAGER` (`INVENTORY_SCOPE`), `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`), `ASSET_CUSTODIAN` (`OWN_DEPARTMENT`). *(Note: existing M01 `UserAccountService.validateDepartmentMinimums` requires `departmentIds` for `DEPARTMENT_SUPERVISOR` and `REQUESTER` only; if an `ASSET_CUSTODIAN` lacks any `user_department_membership` row, `OWN_DEPARTMENT` scope denies `TRANSFER_REQUEST` with `403 FORBIDDEN` until assigned a department.)*
- **Dual-Boundary Scope Helper (`OD-M05-01`):** Add additive method `AuthorizationService.authorizeDualBoundaryMutation(AuthenticatedPrincipal, Permission, Long sourceDeptId, Long sourceCategoryId, Long destinationDeptId, String targetEntityType, String targetEntityId, String requestId)` enforcing BOTH source boundary (`categoryIds` for Central Pool, `departmentIds` for department source) AND destination boundary (`departmentIds`), leaving M01–M04 `evaluate(...)` semantics untouched.
- **M01 Membership-Removal Protection (`OD-M05-05`, Technical Fix `C5`):**
  - **Why Baseline `ActiveCustodyQuery` Is Insufficient:** Baseline `[EXISTING - VERIFIED BASELINE]` `ActiveCustodyQuery` checks `individual_custodian_user_id` institution-wide without department filtering and does not inspect `asset_transfer` temporary receiving custody. Also, `UserAccountService.replaceDepartments` currently locks `user_account` directly without acquiring `governance_lock`.
  - **Proposed M01-Owned SPI (`DepartmentCustodyReferenceQuery`):**
    ```java
    public interface DepartmentCustodyReferenceQuery {
        List<String> findAndLockActiveDepartmentCustodyTags(
                Connection connection, long userId, Set<Long> removedDepartmentIds);
    }
    ```
    - Invoked inside `UserAccountService.replaceDepartments` under `governance_lock (1) -> user_account (2, FOR UPDATE)` before mutating `user_department_membership`.
    - Concrete implementation (`[NEW M05 CONTRACT]` `JdbcDepartmentCustodyReferenceQuery`) evaluates two distinct clauses strictly inside the caller's outer transaction:
      1. **Current Asset Custody (`individual_asset`, Level 13 `ORDER BY asset_id ASC FOR UPDATE`):** matches `individual_custodian_user_id = ? AND operational_state <> 'RETIRED' AND responsible_department_id IN (...)`. This protects normal allocations, pre-acceptance open transfers (`REQUESTED`, `APPROVED`, `DISPATCHED`), **and** successfully restored source custody (`RETURNED`, `COMPLETED`). It naturally excludes `ACTIVE` temporary possession (where `individual_custodian_user_id` is Dept B's custodian) and failed-restoration returns (`individual_custodian_user_id IS NULL`).
      2. **Active/In-Transit Receiving Custody (`asset_transfer`, Level 14 `ORDER BY transfer_id ASC FOR UPDATE`):** matches `status IN ('DISPATCHED', 'ACTIVE') AND destination_custodian_user_id = ? AND destination_department_id IN (...)`. Receiving-custodian references are thus evaluated strictly according to active/in-transit responsibility: `REQUESTED`, `APPROVED`, `RETURNED` (receiving custody already ended at physical return), and terminal states **do not block** Dept B membership removal.
      3. **No Snapshot Blocking (`source_custodian_user_id`):** `JdbcDepartmentCustodyReferenceQuery` **never** matches `asset_transfer.source_custodian_user_id`. An immutable historical source snapshot never blocks Dept A membership removal during `ACTIVE` temporary possession or after failed return restoration (`NULL`).
      4. Any match from (1) or (2) rejects atomically with **`409 CONFLICT`** listing affected asset tags / transfer codes.
- **M01 Dispatched Destination-Custodian Deactivation & `ASSET_CUSTODIAN` Role-Revocation Blocking (`OD-M05-05` Option A & `P1-A`):**
  - **Gap in Baseline:** Baseline M01 `AccountLifecycleService.deactivateUser` (line 144) and `UserAccountService.enforceLastAdminAndCustodyRemovalGuards` (line 777, called by both `UserAccountService.revokeRole` [line 441] and `UserAccountService.replaceRoles` [line 519] whenever removing `OperationalRoleCode.ASSET_CUSTODIAN`) consult M04 `ActiveCustodyQuery`, which inspects `individual_asset` only. While a transfer is `DISPATCHED` (before `POST .../accept` commits), `individual_asset.individual_custodian_user_id` still holds `source_custodian_user_id`, so baseline `ActiveCustodyQuery` misses `destination_custodian_user_id`. Meanwhile, cancellation is prohibited once `DISPATCHED` (`OD-M05-11`), and automatic/acceptance-time custodian replacement is disallowed.
  - **Proposed M01-Owned SPI (`DispatchedTransferCustodyQuery` — `[PROPOSED EXTENSION - EXISTING MODULE]`, fulfilling the role of `DispatchedTransferRoleRevocationQuery` and deactivation blocking cleanly via repository structure):**
    ```java
    public interface DispatchedTransferCustodyQuery {
        List<String> findAndLockDispatchedDestinationTransferCodes(
                Connection connection, long userId);
    }
    ```
    *(Justified by M01 repository evidence: M01 already shares one narrow `ActiveCustodyQuery` interface across `AccountLifecycleService.deactivateUser` and `UserAccountService.enforceLastAdminAndCustodyRemovalGuards`; keeping one focused `DispatchedTransferCustodyQuery` contract with a pre-M05 default returning `List.of()` avoids duplicating an identical M01-to-M05 query.)*
    - **Caller & Lock Order (`1 -> 2 -> 13 -> 14`):**
      1. `AccountLifecycleService.deactivateUser`: `governance_lock (1) -> user_account (2, FOR UPDATE) -> ActiveCustodyQuery (13, individual_asset ASC FOR UPDATE) -> DispatchedTransferCustodyQuery (14, asset_transfer ASC FOR UPDATE) -> OpenWorkflowAssignmentGateway (14, Category A/C supervisor 409 / tech+inspector 503)`.
      2. `UserAccountService.revokeRole` & `UserAccountService.replaceRoles`: `governance_lock (1) -> user_account (2, FOR UPDATE) -> ActiveCustodyQuery (13, when removing ASSET_CUSTODIAN) -> DispatchedTransferCustodyQuery (14, when removing ASSET_CUSTODIAN)`. Unrelated role revocations (roles other than `ASSET_CUSTODIAN`) **never** invoke `DispatchedTransferCustodyQuery` and retain exact M01 behavior.
    - **Transaction, Current-Read & Blocking Behavior:** Concrete implementation (`[NEW M05 CONTRACT]` `JdbcDispatchedTransferCustodyQuery`) executes an indexed locking current read on the caller's existing `TransactionManager` `Connection` (never reading a stale `REPEATABLE READ` snapshot):
      ```sql
      SELECT transfer_code
      FROM asset_transfer
      WHERE destination_custodian_user_id = ?
        AND status = 'DISPATCHED'
      ORDER BY transfer_id ASC
      FOR UPDATE
      ```
      *(backed by `idx_at_dst_custodian (destination_custodian_user_id, status, transfer_id)`).*
    - **Conflict, Acceptance Handoff & Lifetime:** Non-empty results reject atomically with **`409 CONFLICT`** exposing only `{"transferCodes": [...]}` (no unauthorized asset/department details). Protection applies strictly while `status = 'DISPATCHED'`: failed `accept` leaves `DISPATCHED` intact and preserves the `409` block; successful `accept` atomically updates `individual_asset.individual_custodian_user_id = destination_custodian_user_id` via M04 and promotes `asset_transfer` out of `DISPATCHED`, ending `DispatchedTransferCustodyQuery`'s block and handing off immediately to M04's authoritative `ActiveCustodyQuery (13)`.
- **M01 Supervisor Deactivation Blocking (`OD-M05-10`, Technical Fix `C6` & `P2` Precision Scope):**
  - Under `OD-M05-10`, update `AccountLifecycleService.deactivateUser` (`[PROPOSED EXTENSION - EXISTING MODULE]`) after `governance_lock (1) -> user_account (2, FOR UPDATE) -> ActiveCustodyQuery (13) -> DispatchedTransferCustodyQuery (14)`: for `DEPARTMENT_SUPERVISOR`, invoke `[PROPOSED EXTENSION - EXISTING MODULE]` `OpenWorkflowAssignmentGateway.findAndLockBlockingSupervisorAssignments(Connection connection, long userId)` (Level 14 `asset_transfer ASC FOR UPDATE`) preserving `EscalationQueueGateway` (`503 SERVICE_UNAVAILABLE`) strictly for `TECHNICIAN` (M07) and `INSPECTOR` (M09).
  - **Exact Supervisor Category Distinction (Never Broadened to All Department Supervisors):**

    | Category | Scope & Exact Blocking Predicate | Reassignment / Audit | Gateway, Lock Order & Conflict Response |
    |---|---|---|---|
    | **A. Individual Responsibility** | Any unresolved M05 workflow step/task explicitly assigned individually to `userId` (`V8` initial/conversion approvals and `close-return` are department-party-scoped, so Category A matches zero `V8` rows unless an explicit user-assigned supervisor step exists) | **Not permitted** inside `deactivateUser` (`OD-M05-P02` **`DEFERRED`** — no reassignment endpoint/engine in M05); cleared by completion/rejection prior to deactivation | Checked by M05 `OpenWorkflowAssignmentGateway` (`1 -> 2 -> 13 -> 14`, `asset_transfer ASC FOR UPDATE`); blocks **`409 CONFLICT`** (`{"transferCodes": [...]}`) |
    | **B. Department-Level Responsibility (Non-Sole Eligible Supervisor)** | Open `asset_transfer` in a department of `userId` (`REQUESTED` awaiting dept `INITIAL_TRANSFER` approval, `ACTIVE` with `conversion_status = PENDING` awaiting dept `PERMANENT_CONVERSION` approval, or `RETURNED` awaiting dept closure) where **>= 1 other active eligible `DEPARTMENT_SUPERVISOR`** (active account, role, dept membership, and **not excluded by `OD-M05-03` SoD** `requested_by_person_id` / `conversion_requested_by_person_id` / `uk_ata_phase_person`) remains | Not needed (`0` block) | Evaluated under exclusive M01 `governance_lock (1)` + Level-14 `asset_transfer FOR UPDATE`; **does NOT block** deactivation (`200 OK` if no Category A/C or custody block exists) |
    | **C. Sole Eligible Supervisor** | Any open `asset_transfer` in (B) where deactivating `userId` would leave **0 remaining active eligible `DEPARTMENT_SUPERVISOR`s** for that department's pending step (including SoD exclusion of another supervisor who is the requester or already holds another slot on that transfer) | **Not permitted** (`OD-M05-10`); cleared by approving/rejecting, closing `RETURNED`, or M01 provisioning another active eligible supervisor | Locked via M05 `OpenWorkflowAssignmentGateway` (`1 -> 2 -> 13 -> 14`); `governance_lock (1)` serializes against concurrent M01 role/membership edits to sibling supervisors; blocks **`409 CONFLICT`** (`{"transferCodes": [...]}`) |

#### Prerequisite 4 — `[PROPOSED EXTENSION - EXISTING MODULE]` M02 Department Archive Protection (`C7`)
- **Proposed M02-Owned SPI (`DepartmentInventoryReferenceQuery`, `OD-M05-10`):**
  ```java
  public interface DepartmentInventoryReferenceQuery {
      boolean hasActiveInventoryOrOpenWorkflows(Connection connection, long departmentId);
  }
  ```
  - Invoked by `DepartmentService.archiveDepartment` after locking `department (FOR UPDATE)` (Level 11).
  - Concrete M04+M05 implementation (`JdbcDepartmentInventoryReferenceQuery`) executes indexed locking current reads in order `quantity_stock_bucket` (`responsible_department_id = ? AND on_hand_quantity > 0 LIMIT 1 FOR UPDATE`, Level 12) -> `individual_asset` (`responsible_department_id = ? AND operational_state <> 'RETIRED' LIMIT 1 FOR UPDATE`, Level 13) -> `asset_transfer` (`(source_department_id = ? OR destination_department_id = ?) AND status IN ('REQUESTED','APPROVED','DISPATCHED','ACTIVE','RETURNED') LIMIT 1 FOR UPDATE`, Level 14). Rejects archive with **`409 CONFLICT`** if `true`.

#### Prerequisite 5 — `[PROPOSED EXTENSION - EXISTING MODULE]` M03 `AssetType` Lock Helper & Approved `MandatoryCustodianChangeGuardQuery` (`OD-M05-P01`, `P1-B`)
- **Required M03 Batch-Lock Helper (`[PROPOSED EXTENSION - EXISTING MODULE]`):** Add `AssetTypeRepository.lockByIdsAscendingForUpdate(Connection connection, Collection<Long> assetTypeIds)` (`ORDER BY asset_type_id ASC FOR UPDATE`) invoked by M04's `lockDependenciesAndTypesForUpdate(...)` at Level 4 so M05 allocation, transfer creation (`REQUESTED`), dispatch (`APPROVED -> DISPATCHED`), acceptance, and custody changes lock `asset_category [3] -> asset_type [4]` before downstream locks (`10 -> 11 -> 13 -> 14`), serializing cleanly with M03 `AssetTypeService.updateAssetType` (`asset_category ASC [3] -> asset_type [4]`).
- **Approved M03 Guard Extension (`OD-M05-P01` — Owner-Approved Additive Coordination, Not Yet in Accepted M03 Code):**
  - M03 `AssetTypeService.updateAssetType` must invoke `[PROPOSED EXTENSION - EXISTING MODULE]` M03-owned SPI `MandatoryCustodianChangeGuardQuery`:
    ```java
    public interface MandatoryCustodianChangeGuardQuery {
        boolean hasUncustodiedActiveInventoryOrOpenTransfers(
                Connection connection, long assetTypeId);
    }
    ```
    **strictly** when changing `mandatory_custodian` from `false` to `true` (`!existing.mandatoryCustodian() && targetCustodian`), leaving all unrelated `AssetType` edits (`name`, `code`, `description`, `borrowEligible`, `true -> false`, no-ops) completely unaffected and preserving M03's existing `TransactionManager` boundary.
  - Concrete implementation (`[NEW M05 CONTRACT]` `JdbcMandatoryCustodianChangeGuardQuery`, with an M04 pre-M05 implementation covering `individual_asset`) executes ordered locking current reads (never stale `REPEATABLE READ` snapshots) strictly after M03's existing `asset_category ASC (3) -> asset_type (4, FOR UPDATE)` locks:
    1. **Level 13 (`individual_asset` ASC `FOR UPDATE`):** locks non-retired `individual_asset` rows with `asset_type_id = ?` (`ORDER BY asset_id ASC FOR UPDATE`), checking if any row has `allocation_state IN ('ALLOCATED', 'RESERVED') AND individual_custodian_user_id IS NULL`.
    2. **Level 14 (`asset_transfer` ASC `FOR UPDATE`):** checks open transfers (`status IN ('REQUESTED', 'APPROVED', 'DISPATCHED', 'ACTIVE', 'RETURNED')`) on those locked `asset_id` rows (`ORDER BY transfer_id ASC FOR UPDATE`) where `destination_custodian_user_id IS NULL`.
  - If either condition is true, M03 rejects `updateAssetType` with **`409 CONFLICT`** (`"Cannot enable mandatory_custodian while uncustodied active assets or open NULL-custodian transfers exist."`). Locking `3 -> 4 -> 13 -> 14` matches M05 `REQUESTED`, `dispatch`, and `accept` (`2 -> 3 -> 4 -> 10 -> 11 -> 13 -> 14`), serializing cleanly with zero lock inversion. *(Accepted M03 implementation is NOT modified during this documentation pass.)*

---

## 3. Actors, Permissions & Scoped Visibility

| Operation | Authorized Role(s) | Permission & Origin | Scope & SoD Rules |
|---|---|---|---|
| **Central Pool & Bulk Allocation** (`individual` & `stock`) | `ASSET_MANAGER` | `ALLOCATION_MANAGE` `[EXISTING - VERIFIED BASELINE]` | Dual-boundary `OD-M05-01`: `categoryIds` covers item category (or `INSTITUTION_WIDE`) AND `departmentIds` covers target department (or `INSTITUTION_WIDE`) |
| **Individual Asset Location-Only Move** | `ASSET_MANAGER`, `DEPARTMENT_SUPERVISOR` | `ASSET_MOVEMENT_MANAGE` `[PROPOSED EXTENSION - EXISTING MODULE]` | Asset Mgr: dual-boundary (`deptIds` & `categoryIds`); Dept Sup: `OWN_DEPARTMENT` matching asset `responsibleDepartmentId` (Central Pool denied `403`) |
| **Stock Bucket Location-Only Move** | `ASSET_MANAGER` | `ALLOCATION_MANAGE` `[EXISTING - VERIFIED BASELINE]` | `OD-M05-01` scope matching bucket `responsibleDepartmentId` (or `categoryIds` for Central Pool) & `assetType.categoryId()` |
| **Individual Custodian Change** | `ASSET_MANAGER`, `DEPARTMENT_SUPERVISOR` | `INDIVIDUAL_CUSTODY_MANAGE` `[PROPOSED EXTENSION - EXISTING MODULE]` | Non-Central-Pool only; Asset Mgr (`INVENTORY_SCOPE`), Dept Sup (`OWN_DEPARTMENT` matching `responsibleDepartmentId`) |
| **Transfer Request (`REQUESTED`)** | `ASSET_MANAGER`, Sending `DEPARTMENT_SUPERVISOR`, Sending `ASSET_CUSTODIAN` | `TRANSFER_REQUEST` `[PROPOSED EXTENSION - EXISTING MODULE]` | Asset Mgr: dual-boundary source & dest (`OD-M05-01`); Dept Sup/Custodian: active membership in `sourceDepartmentId` (+ custody if Custodian); **rejects `NULL` `destinationCustodianUserId` (`400`) when locked `asset_type.mandatory_custodian == 1`** |
| **Transfer Approve / Reject** | Sending `DEPARTMENT_SUPERVISOR`, Receiving `DEPARTMENT_SUPERVISOR`, `ASSET_MANAGER` | `TRANSFER_APPROVE` `[EXISTING - VERIFIED BASELINE]` | Party slot match (`SENDING_DEPARTMENT`, `RECEIVING_DEPARTMENT`, `ASSET_MANAGER`); **requester barred across all 3 slots** (`SeparationOfDuties`); distinct person per slot |
| **Transfer Cancel** | Requester, Sending `DEPARTMENT_SUPERVISOR`, `ASSET_MANAGER` | `TRANSFER_REQUEST` / `TRANSFER_APPROVE` / `ALLOCATION_MANAGE` | Allowed **only** while `status IN ('REQUESTED', 'APPROVED')` (`OD-M05-11`); caller must be requester (`TRANSFER_REQUEST` matching `requested_by_user_id`), scoped Sending `DEPARTMENT_SUPERVISOR` (`TRANSFER_APPROVE`), or dual-scoped `ASSET_MANAGER` (`ALLOCATION_MANAGE`) |
| **Transfer Dispatch (`APPROVED -> DISPATCHED`)** | Sending `ASSET_CUSTODIAN`, Sending `DEPARTMENT_SUPERVISOR`, `ASSET_MANAGER` | `TRANSFER_HANDOVER` `[EXISTING - VERIFIED BASELINE]` (custodian) / `TRANSFER_APPROVE` or `ALLOCATION_MANAGE` `[EXISTING - VERIFIED BASELINE]` (sup/mgr) | Source department / custody match; **revalidates locked `asset_type.mandatory_custodian` (`409` if `true` with `NULL` destination custodian) and destination custodian `ACTIVE` + `ASSET_CUSTODIAN` + dest dept membership under Level-2 lock** *(see note below on `TRANSFER_HANDOVER`)* |
| **Transfer Accept (`DISPATCHED -> COMPLETED` or `ACTIVE`)** | Receiving `ASSET_CUSTODIAN`, Receiving `DEPARTMENT_SUPERVISOR`, `ASSET_MANAGER` | `TRANSFER_HANDOVER` `[EXISTING - VERIFIED BASELINE]` (custodian) / `TRANSFER_APPROVE` or `ALLOCATION_MANAGE` `[EXISTING - VERIFIED BASELINE]` (sup/mgr) | Destination department membership / Asset Mgr dual scope; validates eligible receiving custodian *(see note below)* |
| **Temporary Return & Closure** | Return dispatch: Receiving Custodian/Sup; `close-return`: Owning `DEPARTMENT_SUPERVISOR` / `ASSET_MANAGER` | `TRANSFER_HANDOVER` (return) / `TRANSFER_APPROVE` or `ALLOCATION_MANAGE` (return & close) `[EXISTING - VERIFIED BASELINE]` | Return matches `destinationDepartmentId` (`ACTIVE -> RETURNED`); closure matches `sourceDepartmentId` (`RETURNED -> COMPLETED`) |
| **Temp -> Permanent Conversion** | Initiation: Asset Mgr or Sending/Receiving Sup; Approvals: all 3 distinct parties | `TRANSFER_APPROVE` `[EXISTING - VERIFIED BASELINE]` | `ACTIVE` temporary transfers only (`OD-M05-11`); fresh 3-party SoD (`uk_ata_phase_person`); requester barred |
| **Quantity Stock Transfers & Returns** | `ASSET_MANAGER` | `ALLOCATION_MANAGE` `[EXISTING - VERIFIED BASELINE]` | Direct paired stock ops (`OD-M05-08`), dual-boundary `OD-M05-01`; no stock `ADJUSTMENT` (`OD-M05-09`) |
| **Scoped Reads (`allocations`, `movements`, `transfers`)** | `INSTITUTIONAL_ADMINISTRATOR`, `ASSET_MANAGER`, `DEPARTMENT_SUPERVISOR`, `ASSET_CUSTODIAN` | `ALLOCATION_READ` `[EXISTING - VERIFIED BASELINE]` | SQL-enforced `InventoryCollectionScope` (transfers visible where scope matches `sourceDepartmentId`, `destinationDepartmentId`, or `custodianUserId`; receiving dept inspects temporary-possession assets via `GET /api/v1/inventory/transfers?destinationDepartmentId=...&status=ACTIVE`; Central Pool hidden from dept-restricted callers) |

> [!NOTE]
> **Authorization & Visibility Baseline Boundaries (Explicit Coordination Notes):**
> 1. **`TRANSFER_HANDOVER` Role Grant (`ASSIGNED_USER`):** In accepted M01 `RolePermissionCatalog`, `TRANSFER_HANDOVER` is granted solely to `ASSET_CUSTODIAN` (`ScopeType.ASSIGNED_USER`), whereas `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`) and `ASSET_MANAGER` (`INVENTORY_SCOPE`) hold `TRANSFER_APPROVE` / `ALLOCATION_MANAGE`. Custodian handovers authorize via `TRANSFER_HANDOVER` (assigned custodian match), while uncustodied/departmental supervisor or manager handovers authorize via `TRANSFER_APPROVE` / `ALLOCATION_MANAGE` (`ASSET_CUSTODIAN` on an uncustodied asset cannot invoke `TRANSFER_HANDOVER` unless explicitly extended during Gate 3 coordination).
> 2. **Receiving-Department Temporary Visibility (`OD-M05-07`):** Because `responsible_department_id` stays equal to `source_department_id` during `ACTIVE` temporary transfers, accepted M04 `GET /api/v1/inventory/assets?departmentId={deptB}` returns permanently responsible assets of Dept B only. Receiving department users view temporarily possessed assets via M05 `GET /api/v1/inventory/transfers?destinationDepartmentId={deptB}&status=ACTIVE` (`ALLOCATION_READ`).

> [!CAUTION]
> **Under-Lock Active Actor Rule:** Every M05 write validates `principal.userId()` as `AccountStatus.ACTIVE` (`403 FORBIDDEN` if deactivated concurrently by M01) under `user_account (Level 2)` row locks inside M04 gateways (`actingUserIds` / `PreparePairedMovementCommand.actor()`), never trusting earlier authentication checks alone.

---

## 4. Workflows, Invariants & State Machines (`[NEW M05 CONTRACT]`)

### 4.1 Orthogonal Separation of Responsibility, Location & Custody
- **`responsible_department_id`:** Permanent accountable institutional unit (`NULL` = Central Institutional Pool). Changes ONLY upon Central Pool allocation, permanent transfer acceptance, temporary-to-permanent conversion, or approved Central Pool return. Remains **unchanged** throughout `TEMPORARY` transfers (`OD-M05-07`).
- **`location_id`:** Active physical placement (`ACTIVE` M02 `location`). Moves directly via `location-move` (`OD-M05-06`) or during temporary transfer possession (`ACTIVE`).
- **`individual_custodian_user_id`:** Eligible `ACTIVE` user holding active `ASSET_CUSTODIAN` role + active `user_department_membership` in `responsible_department_id` (permanent allocations, custodian changes, pre-acceptance open transfers, and restored returns) or `destination_department_id` (`ACTIVE` temporary possession) per `OD-M05-05`. Upon physical temporary return (`ACTIVE -> RETURNED`), M05 attempts restoration to `asset_transfer.source_custodian_user_id`, or sets `individual_custodian_user_id = NULL` if ineligible so Dept A can subsequently assign a replacement custodian (`PUT .../custodian`).

### 4.2 Central Pool & Atomic Bulk Allocations (`OD-M05-01`, `OD-M05-12`, `OD-M05-13`)
1. **Individual Assets (`POST /api/v1/inventory/allocations`):**
   - Strictly `INDIVIDUALLY_TRACKED` assets (`1..10,000` per batch; supports 30-desktop lab setup `< 10s` per `NFR-PRF-03`).
   - Duplicate `assetId` values in the request payload are rejected before lock acquisition (`400 VALIDATION_ERROR` listing duplicate asset IDs).
   - All target assets locked in ascending `asset_id ASC` order; every item must be `IN_SERVICE`, `UNALLOCATED` (`responsible_department_id IS NULL`), `!reviewer_hold_active`, `asset_condition IN (NEW, GOOD, FAIR)`, and have zero open `asset_transfer` rows.
   - If `asset_type.mandatory_custodian == 1` (checked under Level 4 locks), an eligible `ASSET_CUSTODIAN` member of `targetDepartmentId` is mandatory (`400 VALIDATION_ERROR` if missing, `409 CONFLICT` if ineligible).
   - **All-or-Nothing Rollback:** Failure on any item collects offending tags/IDs into `ApiErrorResponse.details.offendingAssetTags` (`409 CONFLICT`) and rolls back the entire transaction (zero `bulk_allocation_batch` or `individual_asset` writes).
   - **Duplicate `batchCode` (`OD-M05-12`):** Optional client `batchCode` triggers `409 CONFLICT` on collision via `uk_bulk_alloc_batch_code` (not replay idempotency).
2. **Quantity-Tracked Stock (`POST /api/v1/inventory/stock-allocations`):**
   - Strictly `QUANTITY_TRACKED` stock (`OD-M05-13`). Source bucket must have `responsible_department_id IS NULL` (`409` if departmental) and unreserved balance `on_hand - reserved >= quantity`.
   - Executes split-phase via proposed `StockLedgerGateway` (`preparePairedMovement` [Level 2..12] -> insert `bulk_allocation_batch` [Level 14] -> `recordPreparedPairedMovement` [Level 15, `StockMovementType.ALLOCATION` linking `bulk_allocation_batch_id`] -> audit [Level 17]).

### 4.3 Location-Only Movements (`OD-M05-06`) & Custodian Changes (`OD-M05-05`)
- **Location-Only Move (`POST /api/v1/inventory/assets/{assetId}/location-move` & `.../stock-buckets/{bucketId}/location-move`):**
  - Atomic single transaction without destination custodian acknowledgement.
  - Asset moves require `operational_state <> RETIRED`, `!reviewer_hold_active`, and **no open `asset_transfer`** (`REQUESTED`, `APPROVED`, `DISPATCHED`, `ACTIVE`, `RETURNED` all reject `409 CONFLICT` to keep transfer snapshots intact).
  - Mutates `location_id` only; preserves `responsible_department_id`, `individual_custodian_user_id`, and `allocation_state`; appends `LOCATION_MOVE` to `movement_and_custody_history` + audit.
- **Individual Custodian Change (`PUT /api/v1/inventory/assets/{assetId}/custodian`):**
  - Requires `operational_state <> RETIRED`, `responsible_department_id IS NOT NULL` (allocated), and **no open `asset_transfer`** (`409 CONFLICT`).
  - No-op check: if `targetCustodianUserId` already equals `individual_custodian_user_id`, skip asset `UPDATE`, emit zero `movement_and_custody_history` rows, and emit zero `audit_log` events (returning `200 OK` with current asset summary, consistent with M02/M03 no-op semantics).
  - If `targetCustodianUserId == null`: rejected (`409 CONFLICT`) whenever `asset_type.mandatory_custodian == 1` (replacement only while allocated; `400 VALIDATION_ERROR` applies only when omitting custodian during initial `POST /allocations` or `POST /transfers/{id}/accept`; note that if a prior failed temporary-return restoration left `individual_custodian_user_id == NULL` on a mandatory-custodian asset, `PUT .../custodian` permits `NULL -> eligibleUserId` once `COMPLETED`); otherwise emits `CUSTODIAN_REMOVED`.
  - If non-null: validates `AccountStatus.ACTIVE` + active `ASSET_CUSTODIAN` role + active `user_department_membership` in `responsible_department_id` (`409` otherwise); emits `CUSTODIAN_ASSIGNED` or `CUSTODIAN_CHANGED`.

### 4.4 Individual-Asset Interdepartmental Transfer State Machine (SRS Table 2.4)
```
REQUESTED --(reject / cancel)--> REJECTED / CANCELLED  [terminal; release RESERVED -> ALLOCATED; custodian stays sourceCustodian]
    |
    v  (3 distinct approvals: Sending Dept Sup + Receiving Dept Sup + Scoped Asset Mgr)
APPROVED --(cancel)--> CANCELLED  [terminal; last point cancellation is allowed (OD-M05-11); custodian stays sourceCustodian]
    |
    v  (physical handover; cancel strictly forbidden from here onward; custodian stays sourceCustodian)
DISPATCHED
    |
    +---[PERMANENT]---> COMPLETED  [responsibleDepartmentId = destDept, location = destLoc,
    |                               custodian = destCustodian, allocationState = ALLOCATED]
    |
    +---[TEMPORARY]---> ACTIVE     [responsibleDepartmentId STAYS sourceDept (OD-M05-07),
                           |        location = destLoc, custodian = destCustodian (dept B),
                           |        allocationState = RESERVED, isOverdue computed dynamically]
                           |
                           +---[3-party PERMANENT_CONVERSION (OD-M05-11)]---> COMPLETED (mode=PERMANENT,
                           |                                                  custodian stays destCustodian)
                           |
                           v  (Step 1: physical return + returnCondition + returnLocation + atomic custodian restoration)
                        RETURNED   [location = returnLoc, allocationState = RESERVED,
                           |        if DAMAGED/UNUSABLE => reviewerHoldActive = true,
                           |        custodian = sourceCustodian (if ACTIVE + ASSET_CUSTODIAN + dept A member) else NULL]
                           v  (Step 2: distinct inspection verification & workflow closure)
                        COMPLETED  [allocationState = ALLOCATED, reviewerHoldActive preserved if held,
                                    custodian stays post-return value (sourceCustodian or NULL);
                                    immutable source_custodian_user_id snapshot never modified]
```

**Temporary Transfer `individual_custodian_user_id` Matrix Across States:**

| Temporary Transfer State | `individual_asset.responsible_department_id` | `individual_asset.individual_custodian_user_id` | `allocation_state` | Immutable `asset_transfer.source_custodian_user_id` & Custody Protection Effect |
|---|---|---|---|---|
| `REQUESTED` / `APPROVED` / `DISPATCHED` *(or `REJECTED` / `CANCELLED`)* | `source_department_id` | `source_custodian_user_id` (or `NULL` if originally uncustodied) | `RESERVED` *(then `ALLOCATED` if `REJECTED`/`CANCELLED`)* | Source custodian protected as current asset custodian (`individual_asset`). Proposed `destination_custodian_user_id` protected in Dept B upon `DISPATCHED`. |
| `ACTIVE` | `source_department_id` *(unchanged)* | **`destination_custodian_user_id`** (Dept B custodian, or `NULL` if optional) | `RESERVED` | `source_custodian_user_id` is **not** current custodian and **does not** block Dept A membership removal (`DepartmentCustodyReferenceQuery`). `destination_custodian_user_id` blocks Dept B removal. |
| `RETURNED` *(Step 1 Physical Return)* | `source_department_id` | **Restored `source_custodian_user_id`** *(if `ACTIVE` + `ASSET_CUSTODIAN` + Dept A member under Level 2 lock)* **OR `NULL`** *(if originally `NULL` or ineligible)* | `RESERVED` *(awaiting Step 2 inspection closure)* | Dept B `destination_custodian_user_id` released. If restored, normal current-custody protection resumes (`individual_asset`). If cleared (`NULL`), historical `source_custodian_user_id` snapshot remains unmodified and non-blocking. |
| `COMPLETED` *(Step 2 Closure)* | `source_department_id` | Retains Step 1 value (`source_custodian_user_id` or `NULL`; Dept A may subsequently call `PUT .../custodian` if `NULL`) | `ALLOCATED` | Workflow closed (`allocation_state -> ALLOCATED`); restored custodian holds normal current-custody protection. |
| `COMPLETED` *(3-Party Conversion)* | `destination_department_id` | `destination_custodian_user_id` | `ALLOCATED` | Permanent Dept B ownership (`original_transfer_mode = 'TEMPORARY'`, `source_custodian_user_id` untouched historical snapshot). |

**Step 1 vs. Step 2 Return Semantics & Atomic Custodian Restoration (`ACTIVE -> RETURNED` vs. `RETURNED -> COMPLETED`):**
1. **Step 1 — Physical Return & Custody Restoration (`POST /api/v1/inventory/transfers/{transferId}/return`, `ACTIVE -> RETURNED`):**
   - Represents physical dock/department arrival back at owning `source_department_id` (`return_location_id` validated `ACTIVE` in `source_department_id`), initial physical condition capture (`return_condition`, `return_notes`), and automatic damage hold (`DAMAGED`/`UNUSABLE` sets `reviewer_hold_active = true`).
   - Atomically in the **same single outer transaction**, M05 locks users via `TypedAssetLockRequest` passing `actingUserIds = [actor]`, `userIds = [non-null sourceCustodianUserId, non-null destinationCustodianUserId]` (Level 2 `user_account ASC FOR UPDATE` — never placing `sourceCustodianUserId` in `targetCustodianUserIds` so an inactive former custodian clears smoothly instead of throwing `409 CONFLICT`), followed by `asset_category/asset_type (3/4) -> location ASC (10) -> department ASC (11) -> individual_asset (13) -> asset_transfer (14 FOR UPDATE)`.
   - While holding the Level 2 `user_account` lock, M05 validates whether non-null `source_custodian_user_id` satisfies all 3 rules: (a) `AccountStatus.ACTIVE`, (b) active `OperationalRoleCode.ASSET_CUSTODIAN`, and (c) active `user_department_membership` in `individual_asset.responsible_department_id` (`source_department_id`).
   - Calls M04 `InventoryAssetLifecycleGateway.updateAssetState(Connection, ...)` on that same `Connection`: setting `location_id = return_location_id`, `individual_custodian_user_id = source_custodian_user_id` (if all 3 pass) **or `NULL`** (if `source_custodian_user_id == NULL` or any check fails, even when `mandatory_custodian == 1`), `reviewer_hold_active` (if damaged/unusable), keeping `responsible_department_id = source_department_id` and `allocation_state = RESERVED`.
   - Calls `AssetTransferRepository.markReturned` (never modifying immutable `source_custodian_user_id`), appends `TRANSFER_RETURN_RECEIVED` in `movement_and_custody_history`, and writes Level 17 `audit_log` events (`ASSET_TRANSFER_RETURN_RECEIVED` + `ASSET_CUSTODIAN_RESTORED_ON_RETURN` or `ASSET_CUSTODIAN_RESTORATION_FAILED`). Any exception rolls back the entire transaction atomically.
2. **Step 2 — Inspection Verification & Workflow Completion (`POST /api/v1/inventory/transfers/{transferId}/close-return`, `RETURNED -> COMPLETED`):**
   - Semantically distinct administrative closure confirming post-return inspection completion by owning `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`) or scoped `ASSET_MANAGER` (`ALLOCATION_MANAGE`).
   - Transitions `asset_transfer.status = COMPLETED` (`markCompletedReturn`) and calls M04 `updateAssetState` strictly to release `allocation_state`: `RESERVED -> ALLOCATED` (preserving `reviewer_hold_active` if held and **preserving the Step 1 post-return `individual_custodian_user_id` untouched**). Once `COMPLETED`, `open_asset_lock_key` clears so Dept A may call `PUT /api/v1/inventory/assets/{assetId}/custodian` to assign a new custodian if Step 1 cleared custody to `NULL`.

**Mandatory Guards:**
- Transfers cover `INDIVIDUALLY_TRACKED` assets only (`OD-M05-08`). Extension of `expectedReturnDate` on `ACTIVE` temporary transfers is excluded from M05 (must return or convert).
- **Transfer Request Guard (`POST /transfers`, `REQUESTED` — `P1-B`):** Executes non-locking pre-reads and invokes `InventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate(Connection, TypedAssetLockRequest)` on the single outer `Connection`, locking `user_account [2] -> asset_category [3] -> asset_type [4] -> location [10] -> department [11] -> individual_asset [13]` before inserting `asset_transfer` (Level 14). Validates `lockedAssetType.mandatoryCustodian()` under Level-4 lock: if `true` and `destinationCustodianUserId == null`, rejects **`400 VALIDATION_ERROR`** and rolls back cleanly; if `destinationCustodianUserId != null`, verifies `ACTIVE` + `ASSET_CUSTODIAN` + `destination_department_id` membership (`409 CONFLICT` otherwise).
- **Transfer Dispatch Guard (`POST /transfers/{id}/dispatch`, `APPROVED -> DISPATCHED` — `P1-B` & `Level 2` Serialization):** Before transitioning `asset_transfer.status` from `APPROVED` to `DISPATCHED`, `TransferWorkflowService.dispatch` performs non-locking pre-reads (`transferId`, `assetId`) and invokes `InventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate(Connection, TypedAssetLockRequest)` on that single outer `Connection` with `actingUserIds = [actor]`, `targetCustodianUserIds = [non-null destination_custodian_user_id]`, and `userIds = [non-null source_custodian_user_id]` (alongside `assetCategoryIds`, `assetTypeIds`, `targetLocationIds` [source & destination locations], `targetDepartmentIds` [source & destination departments], and `assetIds`). This acquires `user_account ASC FOR UPDATE` at **Level 2** (`destination_custodian_user_id` included) and **`asset_category [3] -> asset_type [4]` `FOR UPDATE`** strictly before Levels `10 -> 11 -> 13 -> 14`, **revalidates `lockedAssetType.mandatoryCustodian()` under lock (requiring non-null `destination_custodian_user_id`; rejecting `NULL` from any stale/corrupted fixture or prior toggle with `409 CONFLICT` before entering `DISPATCHED`)**, validates non-null `destination_custodian_user_id` is `AccountStatus.ACTIVE` + holds active `ASSET_CUSTODIAN` role + holds active `destination_department_id` membership (`409 CONFLICT` otherwise), verifies `verifyLockedParentDependencies`, locks `asset_transfer (Level 14 FOR UPDATE WHERE transfer_id = ? AND status = 'APPROVED' AND version = ?)`, calls `AssetTransferRepository.markDispatched(...)` (`APPROVED -> DISPATCHED`), and appends `TRANSFER_DISPATCHED` (`movement_and_custody_history`, Level 16) + `ASSET_TRANSFER_DISPATCHED` (`audit_log`, Level 17) atomically. Any validation, mandatory-custodian, or lock failure rolls back the transaction cleanly, leaving the transfer outside `DISPATCHED` (in `APPROVED`) with zero `DISPATCHED` history/audit rows.
- **Transfer Acceptance Guard (`DISPATCHED -> COMPLETED / ACTIVE`):** Preserved as final integrity check (`lockedAssetType.mandatoryCustodian()` + `ACTIVE` + `ASSET_CUSTODIAN` + `destination_department_id` membership). No automatic custodian reassignment or acceptance-time custodian replacement is permitted. `POST /transfers/{id}/accept` locks `targetCustodianUserIds = [destination_custodian_user_id]` (if non-null) alongside `actingUserIds` at Level 2 (`user_account ASC FOR UPDATE`) via `InventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate(...)` before locking `3/4 -> 10 -> 11 -> 13 (individual_asset) -> 14 (asset_transfer)`, validates eligibility under lock, and atomically establishes `individual_asset.individual_custodian_user_id = destination_custodian_user_id` via M04 `updateAssetState(...)` inside the exact same transaction as `AssetTransferRepository.markAcceptedPermanent`/`markAcceptedTemporary`.
- Transfer snapshots (`transfer_code`, `original_transfer_mode`, departments, locations, `expected_return_date`, requester, `destination_custodian_user_id`) are preserved across all updates strictly via whitelisted transition `UPDATE` methods (`AssetTransferRepository`, §2.5 of [m05-database-design.md](./m05-database-design.md)).
- Quantity-stock interdepartmental `TRANSFER` and `RETURN` operations run through separate endpoints (`POST /api/v1/inventory/stock-transfers`, `POST /api/v1/inventory/stock-returns`) executing M04's split-phase/paired `StockLedgerGateway` directly without creating `asset_transfer` records (`OD-M05-08`).

---

## 5. Concurrency Hazards & Canonical Serialization Guarantees

Using the **17-level canonical lock hierarchy** ([m05-database-design.md §3](./m05-database-design.md)) inside a single `TransactionManager` transaction (`user_account [2] -> asset_category [3] -> asset_type [4] -> location [10] -> department [11] -> quantity_stock_bucket [12] -> individual_asset [13] -> M05 workflow rows [14] -> quantity_stock_ledger [15] -> movement_and_custody_history [16] -> audit_log [17]`):
- **Individual-asset workflows** invoke M04 `lockDependenciesAndTypesForUpdate(Connection, TypedAssetLockRequest)` (`[PROPOSED EXTENSION - EXISTING MODULE]`) so Levels `2 -> 3 -> 4 -> 10 -> 11 -> 13` execute strictly top-down before M05 touches `asset_transfer` / `bulk_allocation_batch` (Level 14), appends history (Level 16), and appends audits (Level 17).
- **Split-phase stock allocations** invoke Phase 1 `preparePairedMovement` (Levels `2..12`) -> M05 batch header insert (Level 14) -> Phase 2 `recordPreparedPairedMovement` (Level 15 `quantity_stock_ledger` + `FOR SHARE` reconciliation, acquiring zero lower-level locks) -> audit (Level 17).

1. **Simultaneous Asset Allocation:** Two threads race on the same `UNALLOCATED` asset -> serialize on `individual_asset (13)` -> winner allocates (`ALLOCATED`); loser observes `ALLOCATED` (`409 CONFLICT`) and rolls back cleanly.
2. **Concurrent Stock Allocation / Bucket Creation (`uk_qsb_identity`):** Split-phase `StockLedgerGateway.preparePairedMovement` locks `user_account (2) -> asset_category (3) -> asset_type (4) -> location ASC (10) -> department ASC (11) -> lockOrCreateBucket / bucket ASC (12)` before Level 14 batch header insert and Level 15 ledger insert (`FOR SHARE` reconciliation). Simultaneous allocations serialize cleanly on destination `location (10)` / `bucket (12)` locks.
3. **Simultaneous Asset Transfers:** `individual_asset (13)` + `UNIQUE KEY uk_asset_transfer_open_asset (open_asset_lock_key)` on `asset_transfer (14)` strictly prohibit `> 1` open transfer per asset (`409 CONFLICT`).
4. **Cancellation vs. Dispatch Race:** Both lock `user (2) -> loc (10) -> dept (11) -> asset (13) -> asset_transfer (14 FOR UPDATE)` with `AND version = ?`; winner advances to `DISPATCHED` (or `CANCELLED`) while loser detects stale `status`/`version` (`409`). Post-`DISPATCHED` cancellation is explicitly disallowed (`OD-M05-11`).
5. **Custodian Deactivation, Role Revocation & Membership Removal vs. Dispatch, Acceptance, Assignment & Return Restoration (`C5`, `C6`, `OD-M05-05` Option A & `P1-A`):**
   - M01 `deactivateUser`, `revokeRole`/`replaceRoles` (`ASSET_CUSTODIAN` only), and `replaceDepartments` and M05 custodian / **dispatch** / acceptance / temporary-return operations all acquire **`user_account (2, FOR UPDATE)` FIRST** before `individual_asset (13)` and `asset_transfer (14)` (`ActiveCustodyQuery`, `DispatchedTransferCustodyQuery`, `DepartmentCustodyReferenceQuery`, `OpenWorkflowAssignmentGateway`, `InventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate`), eliminating any transfer/asset/user lock inversion.
   - **Deactivation / `ASSET_CUSTODIAN` Role Revocation vs. `APPROVED -> DISPATCHED` Dispatch (`POST .../dispatch`):**
     - *Case A (`deactivateUser` or `revokeRole`/`replaceRoles` locks `user_account [2]` first while `APPROVED`):* `DispatchedTransferCustodyQuery` (`14`) sees no `DISPATCHED` row yet (`APPROVED`) and M01 commits (`DEACTIVATED` or removes `ASSET_CUSTODIAN`). Waiting `TransferWorkflowService.dispatch` acquires `user_account (2)` inside `lockDependenciesAndTypesForUpdate`, detects inactive account / missing `ASSET_CUSTODIAN`, rejects **`409 CONFLICT`**, and rolls back without entering `DISPATCHED`.
     - *Case B (`dispatch` locks `user_account [2]` first):* `dispatch` validates `ACTIVE` + `ASSET_CUSTODIAN` + Dept B membership (and locked `mandatory_custodian`), transitions `APPROVED -> DISPATCHED` at Level 14, and commits. Waiting `deactivateUser` or `revokeRole`/`replaceRoles` (`ASSET_CUSTODIAN`) acquires `user_account (2)` -> `ActiveCustodyQuery (13)` -> `DispatchedTransferCustodyQuery (14)`, immediately detects the `DISPATCHED` row, and rejects **`409 CONFLICT`** (`{"transferCodes": [...]}`).
     - *Case C (`dispatch` fails / rolls back):* `asset_transfer.status` stays `APPROVED` and M01 proceeds cleanly if no other block remains.
   - **Deactivation / `ASSET_CUSTODIAN` Role Revocation vs. `DISPATCHED` Acceptance (`POST .../accept`):**
     - *Case A (M01 locks `user_account [2]` first while `DISPATCHED`):* `DispatchedTransferCustodyQuery` (`14`) locks the `DISPATCHED` `asset_transfer` row (`FOR UPDATE`), detects `destination_custodian_user_id = targetUserId`, and rejects **`409 CONFLICT`** (`{"transferCodes": [...]}`), preserving active `user_account`/`ASSET_CUSTODIAN` so `accept` succeeds cleanly. *(Defense-in-depth: if an ineligible state ever existed in a pre-existing corrupted/stale fixture while `DISPATCHED`, `accept` acquires Level 2, detects ineligibility, and fails **`409 CONFLICT`** keeping `DISPATCHED`.)*
     - *Case B (`accept` locks `user_account [2]` first):* When `accept` commits (`DISPATCHED -> ACTIVE` or `COMPLETED`), M04 atomically sets `individual_asset.individual_custodian_user_id = destination_custodian_user_id`; waiting M01 `deactivateUser` or `revokeRole`/`replaceRoles` (`ASSET_CUSTODIAN`) acquires `user_account (2)`, sees `DispatchedTransferCustodyQuery (14)` return empty, and immediately invokes M04 **`JdbcActiveCustodyQuery (13)`** — whose authoritative active-custody check rejects with **`409 CONFLICT` (`{"assetTags": [...]}`)**. Zero unprotected window exists between M05 `DISPATCHED` protection and M04 active-custody protection.
     - *Case C (`accept` fails / rolls back):* `asset_transfer.status` remains `DISPATCHED` and `individual_asset` is unchanged; M01 still hits `DispatchedTransferCustodyQuery (14)` -> **`409 CONFLICT`**.
     - *Transitions Out of `DISPATCHED`:* Because `CANCELLED` (`OD-M05-11`) and `REJECTED` (`REQUESTED`-only) are disallowed in `DISPATCHED`, acceptance is the sole exit from `DISPATCHED`. `DispatchedTransferCustodyQuery` protection ends strictly upon leaving `DISPATCHED` (e.g., once a temporary transfer later returns via `ACTIVE -> RETURNED` and releases Dept B custody with no other active assets, revocation/deactivation succeeds).
   - **Concurrent `AssetTypeService.updateAssetType` (`mandatory_custodian: false -> true`) vs. M05 Transfer Creation, Dispatch & Acceptance (`OD-M05-P01`, `P1-B`):** Both M03 `updateAssetType` (`3 -> 4 -> 13 -> 14`) and M05 `REQUESTED` creation / `dispatch` / `accept` (`2 -> 3 -> 4 -> 10 -> 11 -> 13 -> 14`) acquire `asset_category ASC (3) -> asset_type (4)` BEFORE Level-13 `individual_asset` and Level-14 `asset_transfer`. If `updateAssetType` commits `mandatory_custodian = true` first, waiting `REQUESTED` creation (`400`), `dispatch` (`409`), or `accept` (`409`) reads `true` under Level-4 lock and rejects `NULL`-custodian transfers; if M05 `REQUESTED`/`dispatch`/`accept` holds Level 4 first and commits an open `NULL`-custodian transfer (or leaves an uncustodied `ALLOCATED`/`RESERVED` asset), M03 `MandatoryCustodianChangeGuardQuery` immediately detects it at Levels 13–14 and rejects `false -> true` with **`409 CONFLICT`**, preventing post-`DISPATCHED` stranding with zero deadlocks.
   - **Return Restoration vs. M01 Deactivation / Membership Removal & Supervisor P2 Scope:** Because `POST .../return` locks `source_custodian_user_id` at Level 2 via `TypedAssetLockRequest.userIds` before reading `user_account`/`user_role_assignment`/`user_department_membership` and writing `individual_asset` (`13`), concurrent `deactivateUser` or `replaceDepartments` (`1 -> 2 -> 13 -> 14`) serializes deterministically: either M01 commits first (and Step 1 clears custody to `NULL` + emits `ASSET_CUSTODIAN_RESTORATION_FAILED`) or Step 1 restores custody first (and subsequent M01 removal blocks `409`). Supervisor deactivation blocks **`409 CONFLICT`** strictly for Category A (individual) and Category C (sole eligible supervisor) responsibilities (never blocking Category B multi-supervisor departments), while `TECHNICIAN`/`INSPECTOR` stay `503`.
6. **Department / Location Archival vs. Movement (`OD-M05-10`):** `LocationService.archiveLocation` locks `location_hierarchy_lock (9) -> location (10) -> bucket (12) -> asset (13)`; `DepartmentService.archiveDepartment` (`DepartmentInventoryReferenceQuery`) locks `department (11) -> bucket (12) -> asset (13) -> asset_transfer (14)`; M05 locks `10 -> 11 -> 12 -> 13 -> 14` (never acquiring lock `9`). Zero inversions.
7. **Atomic Bulk Failure (`30`-Asset Scenario):** All `N` assets are locked ascending (`asset_id ASC`) and validated before inserting `bulk_allocation_batch` or updating any asset. Failure on 1 item triggers full JDBC rollback (`409` with `offendingAssetTags`).
8. **Duplicate Submissions vs. Retry Risks (`OD-M05-12`):** Optional unique `batchCode` rejects duplicate batch submissions (`409 CONFLICT`) without replaying prior responses; non-batch endpoints (`stock-transfers`, `stock-returns`, `stock-buckets/{id}/location-move`, asset moves, custodian updates, transfer actions) have no `batchCode` duplicate protection and rely on workflow/state preconditions where applicable (non-batch stock moves carry duplicate-execution risk on post-commit client retries).

---

## 6. Proposed HTTP/JSON Surface (`[NEW M05 CONTRACT]`)

All endpoints enforce `ApiErrorResponse` (`VALIDATION_ERROR` 400, `UNAUTHORIZED` 401, `FORBIDDEN` 403, `NOT_FOUND` 404, `METHOD_NOT_ALLOWED` 405, `CONFLICT` 409), `X-Request-Id`, `page >= 0` (`size` default `25`, max `100`, `long` SQL offsets), and reject client `derivedAvailability` (`400`).

| Method & Path | Purpose | Status & Response |
|---|---|---|
| `POST /api/v1/inventory/allocations` | Atomic Central Pool individual bulk allocation (`1..N`, separated from stock per `OD-M05-13`) | `201 Created` (`AllocateIndividualAssetsResponse`) |
| `POST /api/v1/inventory/stock-allocations` | Atomic Central Pool quantity-stock allocation (`ALLOCATION` paired ledger entries via `PreparedPairedMovement`) | `201 Created` (`AllocateStockResponse`) |
| `GET /api/v1/inventory/allocations` | Scoped list of `bulk_allocation_batch` headers | `200 OK` (`BulkAllocationBatchListResponse`) |
| `GET /api/v1/inventory/allocations/{batchId}` | Batch detail with individual items or linked ledger entries | `200 OK` (`BulkAllocationBatchDetailDto`) |
| `POST /api/v1/inventory/assets/{assetId}/location-move` | Direct atomic individual asset location move (`OD-M05-06`) | `200 OK` (`AssetMovementResultDto`) |
| `POST /api/v1/inventory/stock-buckets/{bucketId}/location-move` | Paired stock location move preserving department (`OD-M05-08`) | `200 OK` (`PairedStockMovementResponse`) |
| `POST /api/v1/inventory/stock-transfers` | Direct paired interdepartmental stock transfer (`OD-M05-08`) | `201 Created` (`PairedStockMovementResponse`) |
| `POST /api/v1/inventory/stock-returns` | Direct paired quantity-stock return to Central Pool (`OD-M05-08`) | `201 Created` (`PairedStockMovementResponse`) |
| `PUT /api/v1/inventory/assets/{assetId}/custodian` | Assign, replace, or remove custodian (`OD-M05-05`) | `200 OK` (`AssetMovementResultDto`) |
| `GET /api/v1/inventory/assets/{assetId}/movements` | Paginated `MovementAndCustodyHistory` timeline for an asset | `200 OK` (`MovementHistoryListResponse`) |
| `GET /api/v1/inventory/movements` | Scoped cross-asset `MovementAndCustodyHistory` search | `200 OK` (`MovementHistoryListResponse`) |
| `POST /api/v1/inventory/transfers` | Initiate Permanent or Temporary transfer (`REQUESTED`) | `201 Created` (`AssetTransferDto`) |
| `GET /api/v1/inventory/transfers` | Scoped list (`status`, `transferMode`, `overdueOnly`, `sourceDepartmentId`, `destinationDepartmentId`, `assetId`, `page`, `size`) | `200 OK` (`AssetTransferListResponse`) |
| `GET /api/v1/inventory/transfers/{transferId}` | Transfer detail (`originalTransferMode`, `isOverdue`, approvals, inspection metadata) | `200 OK` (`AssetTransferDetailDto`) |
| `POST /api/v1/inventory/transfers/{transferId}/approve` | Record distinct party approval (`APPROVE` -> promotes on 3rd distinct party) | `200 OK` (`AssetTransferDetailDto`) |
| `POST /api/v1/inventory/transfers/{transferId}/reject` | Reject `REQUESTED` transfer (`REJECTED`, mandatory reason) | `200 OK` (`AssetTransferDetailDto`) |
| `POST /api/v1/inventory/transfers/{transferId}/cancel` | Cancel `REQUESTED` or `APPROVED` transfer only (`OD-M05-11`, mandatory reason) | `200 OK` (`AssetTransferDetailDto`) |
| `POST /api/v1/inventory/transfers/{transferId}/dispatch` | Physical handover (`APPROVED -> DISPATCHED`) | `200 OK` (`AssetTransferDetailDto`) |
| `POST /api/v1/inventory/transfers/{transferId}/accept` | Receiving acceptance (`DISPATCHED -> COMPLETED` permanent or `ACTIVE` temp) | `200 OK` (`AssetTransferDetailDto`) |
| `POST /api/v1/inventory/transfers/{transferId}/return` | Step 1 physical return: capture condition/location, set damage hold if needed, attempt atomic `source_custodian_user_id` restoration or clear to `NULL` (`ACTIVE -> RETURNED`) | `200 OK` (`AssetTransferDetailDto`) |
| `POST /api/v1/inventory/transfers/{transferId}/close-return` | Step 2 inspection closure: finalize return & release `RESERVED -> ALLOCATED` keeping hold & Step 1 custodian (`RETURNED -> COMPLETED`) | `200 OK` (`AssetTransferDetailDto`) |
| `POST /api/v1/inventory/transfers/{transferId}/convert-to-permanent` | Request conversion while `ACTIVE` (`conversionStatus = PENDING`) | `200 OK` (`AssetTransferDetailDto`) |
| `POST /api/v1/inventory/transfers/{transferId}/conversion-decisions` | Record 3-party conversion approval/rejection (`OD-M05-11`) | `200 OK` (`AssetTransferDetailDto`) |

*(Note: Per `OD-M05-09`, no `POST /api/v1/inventory/stock-adjustments` endpoint exists in M05.)*

---

## 7. Audit Events (`AuditCategory.BUSINESS` via M00 `AuditWriter`)

Appended at Level 17 on the exact same `TransactionManager` `Connection` as the state/ledger mutation (rolled back atomically on error):
- `BULK_ALLOCATION_BATCH_COMPLETED` (`BULK_ALLOCATION_BATCH`) & `ASSET_ALLOCATED_FROM_CENTRAL_POOL` (`INDIVIDUAL_ASSET`)
- `STOCK_ALLOCATED_FROM_CENTRAL_POOL`, `STOCK_LOCATION_MOVED`, `STOCK_TRANSFERRED`, `STOCK_RETURNED` (`QUANTITY_STOCK_BUCKET` / `BULK_ALLOCATION_BATCH`)
- `ASSET_LOCATION_MOVED` (`INDIVIDUAL_ASSET`)
- `ASSET_CUSTODIAN_ASSIGNED`, `ASSET_CUSTODIAN_CHANGED`, `ASSET_CUSTODIAN_REMOVED` (`INDIVIDUAL_ASSET`)
- `ASSET_TRANSFER_REQUESTED`, `ASSET_TRANSFER_APPROVAL_RECORDED`, `ASSET_TRANSFER_APPROVED`, `ASSET_TRANSFER_REJECTED`, `ASSET_TRANSFER_CANCELLED`, `ASSET_TRANSFER_DISPATCHED`, `ASSET_TRANSFER_ACCEPTED`, `ASSET_TRANSFER_RETURN_RECEIVED`, `ASSET_TRANSFER_RETURN_CLOSED`, `ASSET_TRANSFER_CONVERSION_REQUESTED`, `ASSET_TRANSFER_CONVERSION_DECIDED`, `ASSET_TRANSFER_CONVERTED_PERMANENT`
- **Temporary-Return Custodian Restoration Audit Metadata (`POST .../return`):**
  - `ASSET_TRANSFER_RETURN_RECEIVED` (`targetEntityType = "ASSET_TRANSFER"`) includes `beforeSummary` (`status: "ACTIVE"`, `locationId`, `custodianUserId`) and `afterSummary` (`status: "RETURNED"`, `returnLocationId`, `returnCondition`, `reviewerHoldActive`, `sourceCustodianUserId`, `restoredCustodianUserId`, `custodianRestorationOutcome` in `{"RESTORED", "CLEARED_NO_SOURCE_CUSTODIAN", "CLEARED_INELIGIBLE"}`, `custodianRestorationFailureReasons`).
  - When `source_custodian_user_id != null` passes all checks: emits **`ASSET_CUSTODIAN_RESTORED_ON_RETURN`** (`targetEntityType = "INDIVIDUAL_ASSET"`, `beforeSummary` = previous custodian, `afterSummary` = restored custodian & `transferCode`).
  - When `source_custodian_user_id != null` fails any check: emits **`ASSET_CUSTODIAN_RESTORATION_FAILED`** (`targetEntityType = "INDIVIDUAL_ASSET"`, `beforeSummary`: `{previousCustodianUserId, attemptedRestoreCustodianUserId, responsibleDepartmentId}`, `afterSummary`: `{individualCustodianUserId: null, failureReasons: [<among ACCOUNT_NOT_ACTIVE, ASSET_CUSTODIAN_ROLE_MISSING, DEPARTMENT_MEMBERSHIP_MISSING>], transferId, transferCode}`, and `reason`), guaranteeing the failed restoration is explicitly searchable in institutional audit history.

---

## 8. Desktop (`iams-desktop`) Integration Contract

- Communicates **strictly** via `IamsHttpClient` (`java.net.http.HttpClient`) over HTTP/JSON (`Allocation` & `Transfer` workspace views + row actions on `InventoryViewPane`).
- Zero JDBC, MySQL, HikariCP, Flyway, or Jakarta Servlet dependencies (`dependency:tree` isolated).
- Enforces client-side hints only while displaying authoritative server errors (`409` `offendingAssetTags`, `batchCode` collision notice without claiming full retry idempotency, overdue indicators, 3-party approval progress, and return-condition inspection inputs).
