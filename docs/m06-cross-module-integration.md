# IAMS — M06 Cross-Module Integration Architecture
## Ownership Boundaries, SPI Reuse, Additive Extensions, Lock Order & Future Module Seams

> **DOCUMENT STATUS: PROPOSED — NOT OWNER-APPROVED**  
> This document specifies proposed integration boundaries and additive changes for future implementation **only after owner approval**. No existing code, SPI, gateway, `ServerServices` wiring, migration, or accepted document is modified in this design preparation task.

**Project:** Institutional Asset Management System (IAMS), Release 1.0 — Debre Berhan University  
**Proposed Module:** `M06 — Resource Provisioning & Fulfillment`  
**Related Documents:** [m06-requirement-traceability.md](./m06-requirement-traceability.md), [m06-design-specification.md](./m06-design-specification.md), [m06-database-design.md](./m06-database-design.md), [m06-api-contracts.md](./m06-api-contracts.md), [m06-open-decisions.md](./m06-open-decisions.md)

---

## 1. Module Ownership Matrix (M00–M06 & Future Modules)

| Module | Exclusive Table Ownership | M06 Interaction Pattern | Direct SQL Writes by M06? |
|---|---|---|---|
| **M00** (`V1`) | `audit_log`, `flyway_schema_history` | `TransactionManager`, `AuditWriter` (`JdbcAuditWriter`), `ServerConfig`, `AppBootstrapListener`, `RequestCorrelationFilter`, `TransportSecurityFilter`, `BaseApiServlet` | **FORBIDDEN** |
| **M01** (`V3`, `V5`) | `user_account`, `user_credential`, `user_affiliation`, `operational_role`, `user_role_assignment`, `auth_session`, `bootstrap_state`, `governance_lock`, `system_policy`, `user_department_membership`, `asset_manager_scope*` | `AuthenticationFilter`, `AuthorizationService`, `SeparationOfDuties`, `UserAccountRepository` (Level 2 lock), `UserRoleRepository`, `UserMembershipRepository`, `UserInventoryScopeRepository`, `SystemPolicyRepository` (global defaults). Additive hooks in `AccountLifecycleService` & `UserAccountService` (`OD-M06-12`). | **FORBIDDEN** *(except `V9` migration seeding global `system_policy` rows & optional system actor row per `OD-M06-06`/`07`)* |
| **M02** (`V2`, `V6`) | `department`, `location`, `location_hierarchy_lock` | `DepartmentRepository`, `LocationRepository` (Level 10/11 locks). Additive M06 guard inside `DepartmentService.archiveDepartment` (`OD-M06-12`). | **FORBIDDEN** |
| **M03** (`V4`, `V5`) | `asset_category`, `asset_type`, `acquisition_code_sequence`, `acquisition`, `acquisition_line`, `acquisition_delivery`, `acquisition_correction_note` | M06 provides live `JdbcProvisionRequestLineDirectory` (replacing `FailClosedProvisionRequestLineDirectory`); creates new `AssetType` on proposal resolution via M03 TX-scoped service/helper; `V9` attaches `fk_acq_line_prov_req_line` on `V4.acquisition_line`. | **FORBIDDEN** *(M03 creates `asset_type` rows via M03 repository/service inside same TX)* |
| **M04** (`V7`) | `individual_asset`, `quantity_stock_bucket`, `quantity_stock_ledger` | M06 mutates `allocation_state` (`UNALLOCATED <-> RESERVED -> ALLOCATED`) and `reserved_quantity` / `RESERVATION` ledger rows **exclusively via M04 gateways** (`InventoryAssetLifecycleGateway`, `StockLedgerGateway`). | **FORBIDDEN** |
| **M05** (`V8`) | `m05_code_sequence`, `bulk_allocation_batch`, `bulk_allocation_batch_item`, `asset_transfer`, `asset_transfer_approval`, `movement_and_custody_history` | M06 checks `asset_transfer.open_asset_lock_key` on reservation; executes permanent-allocation fulfillment through additive M05 fulfillment SPI/service (writing `bulk_allocation_batch*` + `movement_and_custody_history`). | **FORBIDDEN** |
| **M06** (`V9` Proposed) | `m06_code_sequence`, `provision_policy_override`, `provision_request`, `provision_request_line`, `provision_approval_history`, `provision_reservation`, `provision_reservation_item`, `provision_reservation_extension`, `provision_fulfillment` | Owns all provisioning workflow, reservation, expiry, and fulfillment accounting records. | N/A (Owner) |
| **M08** (Future) | Borrowing tables (`FR-BRW`, Phase 2) | **Separate module.** Shares M04 `DerivedAvailabilityEvaluator` (`activeReservation` vs `activeBorrowing`). | **FORBIDDEN** |

---

## 2. Dependency & Global Lock-Order Diagrams

### 2.1 High-Level Cross-Module Dependency Graph

```mermaid
flowchart LR
    Desktop["iams-desktop (JavaFX 21)"] -->|HTTPS / JSON only| Servlets["M06 Servlets (/api/v1/provision-*)"]
    Servlets --> M06["M06 Services (ProvisionRequest, Proposal, Reservation, Fulfillment, Expiry, Policy)"]
    M06 --> M00["M00 (TransactionManager, AuditWriter, ServerConfig)"]
    M06 --> M01["M01 (AuthorizationService, SoD, User/Role/Membership Repos)"]
    M06 --> M02["M02 (Department & Location Repos)"]
    M06 --> M03["M03 (AssetCategory/Type Repos & TX helper)"]
    M06 --> M04["M04 (InventoryAssetLifecycleGateway, StockLedgerGateway)"]
    M06 --> M05["M05 (Additive ProvisionFulfillmentGateway & open_asset_lock_key query)"]
    M03Acq["M03 AcquisitionService"] -->|ProvisionRequestLineDirectory SPI| M06Dir["JdbcProvisionRequestLineDirectory (M06)"]
    M01Deact["M01 AccountLifecycleService / replaceDepartments"] -->|Proposed M06 Guard SPI| M06Guard["JdbcM06DeactivationProvisionGuard (M06)"]
    M02Arch["M02 DepartmentService.archiveDepartment"] -->|DepartmentInventoryReferenceQuery| M06DeptGuard["M05/M06 Composite Dept Guard"]
    Scheduler["ReservationExpiryScheduler (AppBootstrapListener)"] --> M06
```

### 2.2 Canonical 18-Level Global Lock Hierarchy (Extending M05's 17 Levels)

Every transaction across M00–M06 MUST acquire the subset of lock classes it touches strictly top-down (sorting IDs ascending within each class). Never acquire a lower-numbered lock after holding a higher-numbered lock:

```mermaid
flowchart TD
    L1["Level 1: governance_lock (M01)"] --> L2["Level 2: user_account ASC FOR UPDATE (+ FOR SHARE role/membership/scope reads)"]
    L2 --> L3["Level 3: asset_category ASC FOR UPDATE"]
    L3 --> L4["Level 4: asset_type ASC FOR UPDATE"]
    L4 --> L5["Levels 5-8: M03 acquisition_code_sequence -> acquisition -> acquisition_line -> correction_note"]
    L5 --> L9["Level 9: location_hierarchy_lock (M02 only)"]
    L9 --> L10["Level 10: location ASC FOR UPDATE"]
    L10 --> L11["Level 11: department ASC FOR UPDATE"]
    L11 --> L12["Level 12: quantity_stock_bucket ASC FOR UPDATE"]
    L12 --> L13["Level 13: individual_asset ASC FOR UPDATE"]
    L13 --> L14["Level 14: M05 m05_code_sequence, bulk_allocation_batch*, asset_transfer ASC (+ approval FOR SHARE)"]
    L14 --> L15["Level 15: M06 m06_code_sequence -> provision_policy_override (FOR SHARE) -> provision_request ASC -> line ASC -> reservation ASC -> reservation_item ASC -> history/extension/fulfillment (INSERT / FOR SHARE)"]
    L15 --> L16["Level 16: quantity_stock_ledger (INSERT + FOR SHARE reconciliation)"]
    L16 --> L17["Level 17: movement_and_custody_history (INSERT; append-only)"]
    L17 --> L18["Level 18: audit_log (INSERT; strictly last)"]
```

> [!IMPORTANT]
> M05 previously numbered `quantity_stock_ledger`, `movement_and_custody_history`, and `audit_log` as Levels 15, 16, and 17. Inserting M06 workflow anchors at **Level 15** shifts those three append-only leaf tables to **Levels 16, 17, and 18** without changing the relative ordering of **any** existing M00–M05 lock!

---

## 3. Existing SPI / Gateway Reuse vs. Gaps Found in Source Inspection

| Existing Class / Interface | Current Verified Behavior (Inspected Source) | Gap / Limitation for M06 | Required Disposition |
|---|---|---|---|
| `ProvisionRequestLineDirectory` & `FailClosedProvisionRequestLineDirectory` | `validateApprovedLine(Connection, long lineId, long assetTypeId)` returns `ProvisionRequestLineSummary(lineId, assetTypeId, status)`. Default impl throws `503`. | Called inside `AcquisitionService.createAcquisition` lines 512–517 **before** `nextAcquisitionCode` (Level 5) and **before** `insertAcquisition` (Level 6). | Replace default with **`JdbcProvisionRequestLineDirectory`**; reorder calls in `AcquisitionService.createAcquisition` to **`4 -> 5 -> 6 -> 15c -> 15d -> 7`** (`§4.1`, `OD-M06-13`). |
| `InventoryAssetLifecycleGateway` / `JdbcInventoryAssetLifecycleGateway` | `lockDependenciesAndTypesForUpdate` enforces `2 -> 3 -> 4 -> 10 -> 11 -> 13`, checks `actingUserIds` are `ACTIVE` (`403` otherwise). `updateAssetState` performs its **own** non-locking pre-read and calls `lockUsersAscending` (`2`), `lockLocationsAscending` (`10`), `lockDepartmentsAscending` (`11`), and `lockByIdsForUpdate` (`13`) internally. | (1) No system-actor release path for `FR-PRV-07` expiry (`DEACTIVATED` actor fails `403`). (2) Calling `updateAssetState` after inserting M05 batch (`14`) or M06 records (`15`) re-executes lower-level `FOR UPDATE` queries. | Add (a) **`releaseReservedAssetBySystem(...)`** (`OD-M06-06`) and (b) **`updatePreLockedAssetState(...)`** consuming a single-use `TypedAssetLockResult` proof token with zero re-locking (`§4.4`, `§4.5`). Keep all existing signatures intact. |
| `StockLedgerGateway` / `JdbcStockLedgerGateway` | `recordSingleBucketMovement` locks `location [10] -> bucket [12]` only (skips `2, 3, 4, 11`), requires non-null `AuthenticatedPrincipal actor`. `preparePairedMovement` checks `onHand - qty >= reserved` (`line 554`). | (1) `recordSingleBucketMovement` skips Levels 2, 3, 4, 11 and runs Level 16 ledger insert immediately! (2) `preparePairedMovement` **cannot consume reserved stock** for fulfillment! (3) No system-actor release path for `FR-PRV-07` expiry! | Add **split-phase reservation & reserved-fulfillment methods** on `StockLedgerGateway` (detailed in §4.4). |
| `AllocationService.allocateIndividualAssets` | Rejects any asset where `allocationState != UNALLOCATED` (`line 617`) or `openTransferAssetIds.contains(assetId)`. | Cannot allocate an M06-reserved Central Pool asset (`allocationState == RESERVED && responsible_department_id IS NULL`). | Add narrow M05 internal gateway `ProvisionFulfillmentGateway` (detailed in §4.5) rather than weakening `allocateIndividualAssets`. |
| `AssetTypeService.createAssetType` | Opens its **own** `transactionManager.executeInTransaction(...)` (`line 202`). | Cannot be called inside M06's `resolveProposal` transaction without splitting into 2 transactions (risking orphan `AssetType` if M06 update fails!). | Extract package/public connection-scoped helper `createAssetTypeOnConnection(Connection, ...)` reused by both `AssetTypeService` and M06 (`OD-M06-11`). |
| `UserRoleRepository` / `UserMembershipRepository` / `UserInventoryScopeRepository` | Plain `SELECT` (MVCC snapshot read under InnoDB `REPEATABLE READ`). | Plain `SELECT` after acquiring `user_account FOR UPDATE` can still return a stale snapshot if an earlier read started the MVCC view! | Add `FOR SHARE` current-read methods (`findActiveRolesForShare`, `findActiveDepartmentIdsForShare`, `findScopeForShare`) for M06 Level 2 checks. |
| `AccountLifecycleService.deactivateUser` & `UserAccountService.replaceDepartments` | `ESCALATED_WORKFLOW_ROLES` = `{TECHNICIAN, INSPECTOR}` only. `DeactivationTransferGuard` checks M05 `asset_transfer` only. `DepartmentCustodyReferenceQuery` checks M04/M05 custody only. | Does **not** check pending M06 Stage 1 `provision_request` rows where the user is sole eligible supervisor (`OD-M06-12`). | Add proposed SPI `ProvisionDeactivationGuard` invoked after Level 14 inside `deactivateUser` & `replaceDepartments` (fail-safe no-op pre-M06; `409` under M06 per `OD-M06-12`). |
| `DepartmentService.archiveDepartment` & `JdbcM05DepartmentInventoryReferenceQuery` | Checks `quantity_stock_bucket`, `individual_asset`, and `asset_transfer` (`Levels 12 -> 13 -> 14`). | Does **not** check open M06 `provision_request` rows for `primary_department_id`. | Compose M06 check into `DepartmentInventoryReferenceQuery` (checking `provision_request` at Level 15c after Level 14 `asset_transfer`, `OD-M06-12`). |
| `JdbcM05MandatoryCustodianChangeGuardQuery` | Checks `("ALLOCATED".equals(allocationState) || "RESERVED".equals(allocationState)) && custodianUserId == null`. | **Already works for M06!** Blocks flipping `mandatory_custodian: false -> true` while an uncustodied Central Pool asset is M06-`RESERVED`. | Reuse as-is; add IT covering M06-reserved asset! |
| `JdbcLocationInventoryReferenceQuery` | Checks `on_hand_quantity > 0` and `operational_state <> 'RETIRED'`. | **Already works for M06!** Blocks archiving locations holding M06-reserved stock or individual assets. | Reuse as-is; add IT covering M06-reserved stock/asset! |
| `SystemPolicyRepository` | Hardcoded to `SESSION_INACTIVITY_TIMEOUT_MINUTES` (`V3.system_policy` PK = `(policy_key)`). | Cannot store multiple `CATEGORY` rows for the same `policy_key`; `iams_runtime` lacks `INSERT` grant on `system_policy`. | Keep `system_policy` for global defaults (seeded in `V9`); add M06 `provision_policy_override` (`PRIMARY KEY (category_id)`) (`OD-M06-07`). |
| `OpenWorkflowAssignmentGateway` & `EscalationQueueGateway` | Currently `FailClosedOpenWorkflowAssignmentGateway` & `FailClosedEscalationQueueGateway` (`503`). | Still unimplemented (future M07 Escalation Queue module). | Keep fail-closed for `TECHNICIAN`/`INSPECTOR`; M06 does **not** take over `FR-USR-04`. |

---

## 4. Detailed Integration Specifications & Proposed Additive SPIs

### 4.1 M03 `ProvisionRequestLineDirectory` Implementation Plan (`OD-M06-13`)

**Proposed Class:** `et.edu.dbu.iams.server.provisioning.JdbcProvisionRequestLineDirectory` (implements existing `ProvisionRequestLineDirectory`).

**Exact Reconciled `AcquisitionService.createAcquisition` Sequence (Narrow Insertion/FK Exception):**

> **Hierarchy Classification:** This sequence is a **narrowly justified insertion/FK exception** to the ordinary ascending 18-level lock hierarchy because Step 7 (`INSERT INTO acquisition_line`, Level 7) runs after Steps 5–6 (`15c -> 15d`). It is **not** strictly monotonic across Levels `6/7` and `15c/15d`, and is safe solely because of the specific lock properties verified below.

1. **Non-locking pre-read:** For every line with non-null `originatingProvisionRequestLineId`, read `(provision_request_line_id, request_id)` without locks to discover parent `request_id`s.
2. **Level 4 (`asset_type ASC FOR UPDATE`):** Lock all distinct `assetTypeId`s; verify `ACTIVE` status and `ASSET_CATALOGUE_MANAGE` category scope (existing M03 behavior).
3. **Level 5 (`acquisition_code_sequence FOR UPDATE`):** Generate `ACQ-YYYY-NNNN` if no manual code supplied (existing M03 `AcquisitionRepository.nextAcquisitionCode`).
4. **Level 6 (`INSERT INTO acquisition`):** Insert the **new** acquisition header row (exclusive `X` lock on the newly inserted row only; `uk_acquisition_code_canonical` serializes duplicate manual codes immediately before touching M06).
5. **Level 15c (`provision_request ASC FOR SHARE`):** Lock all distinct discovered `request_id`s in ascending `request_id ASC` order using `FOR SHARE`.
6. **Level 15d (`provision_request_line ASC FOR SHARE`):** Lock all distinct `originatingProvisionRequestLineId`s in ascending `provision_request_line_id ASC` order using `FOR SHARE`, re-verifying:
   - Row exists (**`404 NOT_FOUND`** if missing).
   - `prl.request_id` matches the pre-read parent `request_id` (**`409 CONFLICT`** if mismatched).
   - `pr.approval_state IN ('APPROVED', 'PARTIALLY_APPROVED')` (**`409 CONFLICT`** otherwise).
   - `prl.approved_quantity > 0` (**`409 CONFLICT`** otherwise).
   - `prl.asset_type_id == acquisitionLine.assetTypeId` (**`400 VALIDATION_ERROR`** otherwise).
   - *(Per `OD-M06-13` Option A)* `prl.remaining_quantity > 0` (**`409 CONFLICT`** otherwise).
7. **Level 7 (`INSERT INTO acquisition_line`):** Insert each **new** `acquisition_line` (and optional `acquisition_delivery`).
   - **Exact insert & FK locks:** `INSERT` takes an `X` lock on the new `acquisition_line` row; `fk_acq_line_acquisition` takes an `S` lock on the new `acquisition` row already `X`-locked at Step 4; `fk_acq_line_asset_type` takes an `S` lock on `asset_type` already `X`-locked at Step 2; `fk_acq_line_prov_req_line` takes an `S` lock on `provision_request_line` already `S`-locked at Step 6. Zero new locks on pre-existing rows are acquired.

**Source-Verified Deadlock Justification (`AcquisitionService`, `CorrectionAdjustmentService`, `JdbcAcquisitionRegistrationGateway`):**
- Repository search across `iams-server/src/main/java` confirms that **only** M03 classes (`AcquisitionService`, `CorrectionAdjustmentService`, `JdbcAcquisitionRegistrationGateway`, `DefaultAssetTypeInventoryReferenceQuery`) and M04's `JdbcAssetTypeInventoryReferenceQuery` lock or query `acquisition` / `acquisition_line`. Neither M04 `InventoryRegistrationService` (outside `JdbcAcquisitionRegistrationGateway`) nor any M05 class locks `acquisition` or `acquisition_line`.
- M06 workflows never lock Levels `5`, `6`, or `7` while holding `15c`/`15d`.
- Two concurrent `AcquisitionService.createAcquisition` calls touching the same M06 line share `FOR SHARE` locks compatibly (or serialize at Step 4 if sharing a manual `acquisition_code`).
- Competing M06 workflows (cancel/fulfill) acquire `15c -> 15d FOR UPDATE` in the exact same ascending order and wait cleanly until the acquisition transaction commits or rolls back.
- Note: Any future workflow that locks an *existing* `acquisition` (`6`) or `acquisition_line` (`7`) while holding `15c`/`15d` would break this exception and must be prohibited.
- If `validateApprovedLine` throws, `TransactionManager` rolls back the new `acquisition` row and `acquisition_code_sequence` increment atomically.

**Cross-check with `fk_acq_line_prov_req_line`:** Inserting `acquisition_line` *before* Step 5 (`15c`) would be unsafe because InnoDB's FK check would acquire an `S` lock on `15d` before `15c`, inverting `15c -> 15d`. Keeping Step 7 strictly after Steps 5–6 preserves `15c -> 15d` unconditionally.

### 4.2 M01 Additive Governance & Current-Read Extensions

1. **Current-read repository helpers (`[PROPOSED EXTENSION - EXISTING MODULE]`):**
   - `UserRoleRepository.findActiveRolesForShare(Connection, long userId)` (`SELECT ... FOR SHARE`)
   - `UserMembershipRepository.findActiveDepartmentIdsForShare(Connection, long userId)` (`SELECT ... FOR SHARE`)
   - `UserInventoryScopeRepository.findScopeForShare(Connection, long userId)` (`SELECT ... FOR SHARE`)
   - Invoked strictly **after** Level 2 `user_account FOR UPDATE` to defeat InnoDB `REPEATABLE READ` stale snapshots!
2. **Deactivation & membership-removal guard SPI (`OD-M06-12`):**
   - Proposed interface `ProvisionDeactivationGuard` in `et.edu.dbu.iams.server.integration`:
     `List<String> findAndLockBlockingProvisionRequestCodes(Connection conn, long userId, String personIdCanonical, Set<Long> removedDepartmentIds)`
   - Default pre-M06 impl: returns `List.of()`.
   - M06 impl (`JdbcM06DeactivationProvisionGuard`): locks open `DEPARTMENT_REVIEW` requests for `removedDepartmentIds` in `request_id ASC FOR UPDATE` (Level 15c). To avoid acquiring Level 2 `user_account` / `user_role_assignment` locks after Level 14 `asset_transfer`, it follows the established `JdbcM05DeactivationTransferGuard.existsAlternativeEligibleSupervisor` pattern: a plain `SELECT` executed while M01's `AccountLifecycleService.deactivateUser` (line 173) or `UserAccountService.replaceDepartments` (line 692) already holds `governance_lock` (Level 1). Because `governance_lock` is acquired before any read and serializes all M01 role, membership, and deactivation mutations, no concurrent governance change can commit mid-check. M06 normal request/approval transactions never acquire `governance_lock`.
3. **Optional System Actor handling (`OD-M06-06`):**
   - If Option A is approved, ensure `UserAccountService.listUsers` / `activateUser` / `updateRoles` exclude or block mutating the non-login `__iams_system_scheduler__` row (`403`/`409`).

### 4.3 M03 Proposed Asset Type Atomic Creation Helper (`OD-M06-11`)

- Extract `AssetTypeRecord createAssetTypeOnConnection(Connection conn, AuthenticatedPrincipal principal, CreateAssetTypeRequest request, Instant now, String requestId)` inside `AssetTypeService` (reusing exact `CatalogueNormalizer`, `validateQuantityModePolicy`, category `FOR UPDATE` at Level 3, and `ASSET_TYPE_CREATED` audit!).
- M06 `ProvisionProposalService.resolveProposal(CREATE_NEW_TYPE)` calls this helper on the outer M06 transaction connection **after** acquiring Level 2 `user_account` and **before** Level 15 `provision_request` / `provision_request_line` locks -> strictly atomic! If linking the line fails, the new `AssetType` rolls back cleanly with zero orphans!

### 4.4 M04 Additive `StockLedgerGateway` & `InventoryAssetLifecycleGateway` Extensions

**Why needed:** M06 must NOT write directly to `individual_asset`, `quantity_stock_bucket`, or `quantity_stock_ledger`, and must NOT invoke `recordSingleBucketMovement` out of lock order (`10 -> 12 -> 16` before `15`).

**Proposed additive methods on `StockLedgerGateway` (`[PROPOSED EXTENSION - EXISTING MODULE]`):**
1. **`prepareReservationChange(Connection, PrepareReservationCommand)` -> `PreparedReservationChange`** (Phase 1, Levels 2 -> 3 -> 4 -> 10 -> 11 -> 12):
   - Supports human actor (validates `ACTIVE` `403`) OR explicit system-actor path (`OD-M06-06`, only for negative `reservedDelta` release!).
   - Locks `user_account [2] -> asset_category [3] -> asset_type [4] -> location [10] -> department [11] -> quantity_stock_bucket [12]`.
   - Validates `QUANTITY_TRACKED`, Central Pool (`responsible_department_id IS NULL`), active location for positive `+delta` reservations (archived-location handling for negative `-delta` expiry release is governed by `OD-M06-06`), and bounds (`0 <= reserved + delta <= onHand`).
   - Does **NOT** write `quantity_stock_ledger` yet (deferred to Level 16).
2. **`recordPreparedReservationChange(Connection, PreparedReservationChange, String refType, String refId, String reasonText, String requestId)` -> `StockLedgerEntryDto`** (Phase 2, Level 16):
   - Single-use `AtomicBoolean consumed` + same `Connection` check (matches M05 `PreparedPairedMovement` pattern verbatim!).
   - Inserts `RESERVATION` row (`quantity_delta = 0, reserved_delta = +/-Q`) and updates `quantity_stock_bucket.reserved_quantity`, reconciling via `SELECT ... FOR SHARE`.
3. **`prepareReservedFulfillmentPairedMovement(Connection, PreparePairedMovementCommand)` -> `PreparedPairedMovement`** (Phase 1, Levels 2 -> 3 -> 4 -> 10 -> 11 -> 12):
   - Identical to M05's `preparePairedMovement`, **except** checks `sourceBucket.reservedQuantity() >= command.quantity()` and `(long) sourceBucket.onHandQuantity() - command.quantity() >= 0` (instead of requiring `onHand - qty >= reserved`).
   - **Phase 2 (`recordPreparedReservedFulfillment`):** atomically inserts inside Level 16 on the same locked source/dest buckets:
     1. `RESERVATION` entry (`quantity_delta = 0, reserved_delta = -Q`, `reference_entity_type = 'PROVISION_RESERVATION'`, `reference_entity_id = reservationCode`) — reducing `reserved_quantity` by `Q`.
     2. Paired `ALLOCATION` entries (`-Q` source, `+Q` destination, `bulk_allocation_batch_id = batchId`, `reference_entity_type = 'BULK_ALLOCATION_BATCH'`, `reference_entity_id = batchCode`).
     3. Reconciles BOTH `on_hand_quantity` and `reserved_quantity` via `SELECT ... FOR SHARE`.
   - **Total conservation guarantee:** `on_hand` conserved across source/dest; `reserved` drops by exact `Q`; ledger sum matches bucket projection 100%.

**Proposed additive methods on `InventoryAssetLifecycleGateway` (`[PROPOSED EXTENSION - EXISTING MODULE]`):**
1. **`updatePreLockedAssetState(Connection, PreLockedAssetStateMutation)` -> `IndividualAssetRecord`**:
   - Accepts a single-use, same-`Connection`-bound proof token produced by `lockDependenciesAndTypesForUpdate` (verifying `!autoCommit`, exact `Connection` identity, `assetId` present in locked assets, and every target `locationId`/`departmentId`/`custodianUserId`/`updatedByUserId` present in the locked maps).
   - Executes **zero** additional `SELECT ... FOR UPDATE` queries; directly validates state/pool/retirement invariants and issues `individualAssetRepository.updateState(...)`. Prevents re-entering Levels 2, 10, 11, or 13 after Level 14/15 writes.
2. **`releaseReservedAssetBySystem(Connection, SystemReservationReleaseCommand)` -> `IndividualAssetRecord`** (`OD-M06-06`):
   - Only transitions `allocation_state: RESERVED -> UNALLOCATED` when `responsible_department_id IS NULL` (never touches M05 departmental transfers) and `operational_state != RETIRED`.
   - Uses the seeded non-login system actor `user_id` for `updated_by_user_id` without triggering the human `ACTIVE` `403` check.
   - Preserves `operational_state`, `condition`, `reviewer_hold_active`, `location_id`, and `verification_state` untouched.

### 4.5 M05 Additive Split-Phase Fulfillment Integration (`ProvisionFulfillmentGateway`)

**Why needed:** M05 owns `m05_code_sequence`, `bulk_allocation_batch`, `bulk_allocation_batch_item`, and `movement_and_custody_history`. M06 must NOT write directly to M05 tables and cannot call `AllocationService.allocateIndividualAssets` (which rejects `allocationState == RESERVED`).

**Proposed Interface:** `et.edu.dbu.iams.server.integration.ProvisionFulfillmentGateway` (implemented by M05 `JdbcProvisionFulfillmentGateway`). Both `INDIVIDUAL_ASSETS` and `QUANTITY_STOCK` follow a strict, monotonic split-phase contract on the caller's single `TransactionManager` `Connection`:

1. **`PreparedFulfillmentBatch createFulfillmentBatchHeader(Connection conn, FulfillmentBatchHeaderCommand cmd)`** (Level 14):
   - Requires caller to have already locked Levels `2..12` (stock) or `2..13` (individual assets) on `conn`, validated dual-boundary scope (`OD-M05-01`), mandatory custodian policy, active custodian eligibility, and open-transfer absence (`asset_transfer.open_asset_lock_key`).
   - Allocates `BAT-YYYY-NNNN` via `m05_code_sequence FOR UPDATE` (Level 14), inserts `bulk_allocation_batch` (`batch_kind = 'INDIVIDUAL_ASSETS' | 'QUANTITY_STOCK'`), and for `INDIVIDUAL_ASSETS` inserts `bulk_allocation_batch_item` rows (one per asset, ordered `0..n-1`).
   - Returns single-use, connection-bound `PreparedFulfillmentBatch` token (`boundConnection == conn`, `!autoCommit`, `AtomicBoolean consumed`, immutable `batchId`/`batchCode`/item snapshots).
2. **`void appendFulfillmentHistory(Connection conn, PreparedFulfillmentBatch prepared, String reason, String requestId)`** (Level 17):
   - Consumes `prepared` **exactly once** on the same non-autocommit `Connection` (throws `IllegalStateException` on wrong connection, closed/autocommit connection, or replay).
   - Inserts `movement_and_custody_history` rows for `INDIVIDUAL_ASSETS` reusing existing `V8` CHECK values (`CENTRAL_POOL_ALLOCATION` for 1 asset, `BULK_ALLOCATION` for 2+ assets; `reason` carries `requestCode` + `fulfillmentCode`).
   - Rollback behavior: any failure in Levels 14–18 rolls back the entire outer `TransactionManager` transaction, leaving zero orphaned batch headers, fulfillment rows, ledger entries, or history records.

**Exact Phased Execution Order (Zero Lock Inversions):**

| Phase | Lock Level(s) | Individual-Asset Fulfillment | Quantity-Stock Fulfillment |
|---|---|---|---|
| **0. Pre-read** | None | Read `provision_request`, `line`, optional `reservation` + `item`s to collect IDs | Read `provision_request`, `line`, optional `reservation` + `source_bucket_id` |
| **1. Inventory Locks** | `2 -> 3 -> 4 -> 10 -> 11 -> 12/13` | `lockDependenciesAndTypesForUpdate` (`TypedAssetLockRequest`); validate dual-boundary scope, mandatory custodian, active custodian, eligibility, and `asset_transfer.open_asset_lock_key` (14 read check) | `prepareReservedFulfillmentPairedMovement` (if linked) OR `preparePairedMovement` (if direct); validate dual-boundary scope & Central Pool source |
| **2. M05 Batch Header** | `14` | `createFulfillmentBatchHeader` (`m05_code_sequence`, `bulk_allocation_batch`, `bulk_allocation_batch_item`) | `createFulfillmentBatchHeader` (`m05_code_sequence`, `bulk_allocation_batch`) |
| **3. M06 Accounting & Notify** | `15c -> 15d -> 15e -> 15f -> 15g` | Lock `request`, `line`, optional `reservation` + `item`s; revalidate versions/states/IDs; insert `provision_fulfillment` (with `batchId`); flip `item`s `ACTIVE -> FULFILLED`; update `line`/`reservation`/`fulfillment_state`; insert optional `provision_notification` rows at **Level 15g** for pre-locked, revalidated eligible recipients (`OD-M06-16` Option A) | Lock `request`, `line`, optional `reservation`; revalidate versions/states/qty; insert `provision_fulfillment` (with `batchId`); update `line`/`reservation`/`fulfillment_state`; insert optional `provision_notification` rows at **Level 15g** for pre-locked, revalidated eligible recipients (`OD-M06-16` Option A) |
| **4. Asset Row Write** | *(No new locks!)* | `updatePreLockedAssetState` (`RESERVED`/`UNALLOCATED` -> `ALLOCATED`, target dept/loc/custodian) using Phase 1 proof token | N/A |
| **5. Stock Ledger** | `16` | N/A | `recordPreparedReservedFulfillment` (if linked: `RESERVATION -Q` + paired `ALLOCATION -Q/+Q`) OR `recordPreparedPairedMovement` (`ALLOCATION -Q/+Q`); `FOR SHARE` reconciliation |
| **6. M05 History** | `17` | `appendFulfillmentHistory` (`movement_and_custody_history`) | N/A (stock provenance lives in `quantity_stock_ledger`) |
| **7. Audit** | `18` | `auditWriter.append(...)` *(final DB operation, strictly last)* | `auditWriter.append(...)` *(final DB operation, strictly last)* |

*Important Note:* `V8.movement_and_custody_history` CHECK constraint `chk_mch_event_type` already permits `'CENTRAL_POOL_ALLOCATION'` and `'BULK_ALLOCATION'`, so zero changes to `V8` are required.

---

## 5. Expected `ServerServices` Composition Changes (Future Implementation Only)

When M06 is implemented later, `ServerServices` will:
1. Replace `new FailClosedProvisionRequestLineDirectory()` in `createDefault(...)` with `new JdbcProvisionRequestLineDirectory()` (keeping existing constructor overloads backward-compatible!).
2. Wire `ProvisionDeactivationGuard` (`new JdbcM06DeactivationProvisionGuard()`) into `AccountLifecycleService` & `UserAccountService` (defaulting to no-op in legacy overloads).
3. Wrap/compose `DepartmentInventoryReferenceQuery` so `archiveDepartment` checks both M05 (`JdbcM05DepartmentInventoryReferenceQuery`) and M06 (`JdbcM06DepartmentInventoryReferenceQuery`).
4. Instantiate and expose:
   - `ProvisionPolicyService`
   - `ProvisionRequestService`
   - `ProvisionProposalService`
   - `ProvisionReservationService`
   - `ProvisionFulfillmentService`
   - `ReservationExpiryService`
5. Wire `ReservationExpiryScheduler` lifecycle in `AppBootstrapListener.contextInitialized` / `contextDestroyed` (stopping the scheduler **before** closing `DatabaseManager`!).
6. Keep `FailClosedOpenWorkflowAssignmentGateway` and `FailClosedEscalationQueueGateway` unchanged (still owned by future M07).

---

## 6. Failure Modes, Fail-Closed Behavior & Regression Risks

| Failure Scenario | Expected Behavior | Regression Risk & Mitigation |
|---|---|---|
| M06 uninitialized / disabled in tests using M01–M05 legacy `ServerServices.create(...)` overloads | `FailClosedProvisionRequestLineDirectory` remains default (`503`); M06 deactivation/dept guards default to no-op. | Zero regression for existing 164 M00–M05 tests! |
| `AuditWriter.append(...)` fails inside any M06 transaction | Entire TX rolls back: workflow state, reservations, M04 inventory/ledger, M05 batch/history all revert atomically (`NFR-CON-02`). | Covered by forced `AuditWriter` failure ITs. |
| Scheduler throws uncaught exception on one reservation | Caught, logged safely (no SQL/secrets), that reservation TX rolls back; scheduler continues to next due reservation and next 15-min tick. | Never kills `ScheduledExecutorService` thread! |
| M04 `recordSingleBucketMovement` / expiry release with archived location | Rejected with `409` for positive holds; negative-delta expiry release follows `OD-M06-06` disposition. | Prevents permanently stranded reservations. |
| M03 `AcquisitionService.createAcquisition` lock order | Reconciled sequence `4 -> 5 -> 6 -> 15c -> 15d -> 7` guarantees zero lock inversion with M06. | Re-run `M03CatalogueAndAcquisitionsIT` (`10/10`) unchanged. |
| Concurrent M05 temporary transfer vs M06 reservation | Strictly disjoint: M06 checks `responsible_department_id IS NULL` + `open_asset_lock_key`; M05 checks `responsible_department_id IS NOT NULL` + `allocation_state == ALLOCATED`. | Zero collision; covered by concurrency IT. |
| Concurrent M05 `AllocationService` vs M06 reservation on same Central Pool asset | Both lock `individual_asset` at Level 13 `FOR UPDATE`; first flips `UNALLOCATED -> ALLOCATED` or `RESERVED`; loser gets `409`. | Covered by barrier-synchronized concurrency IT. |
| Concurrent M03 `mandatory_custodian: false -> true` vs M06 reserve | Both lock `asset_type` [4] -> `individual_asset` [13]; `JdbcM05MandatoryCustodianChangeGuardQuery` already blocks on `RESERVED && custodian == null` (`409`). | Reuse existing M05 guard; add M06 IT. |

---

## 7. Future Module Relationships

### 7.1 Temporary Borrowing (`FR-BRW-01`–`04`, Phase 2 — Designated **M08**)

| Dimension | M06 — Resource Provisioning (`FR-PRV`) | Future M08 — Temporary Borrowing (`FR-BRW`) |
|---|---|---|
| **SRS Phase** | Phase 1 Core MVP (`01–04, 06–08`) | Phase 2 |
| **Ownership Effect** | Permanent transfer of accountability from Central Pool -> Department | **No ownership transfer** (retains Central Pool or owning Dept) |
| **Inventory Modes** | Both `INDIVIDUALLY_TRACKED` and `QUANTITY_TRACKED` | Individual borrow-eligible assets only (`borrow_eligible = 1`) |
| **Approval Model** | Single-department 2-stage 3-person (`Requester != S1 != S2`) | Asset-ownership-scoped 1-stage (`Central Pool -> Asset Mgr`, `Dept -> Owning Dept Sup`, `Approver != Borrower`) |
| **Key Lifecycle Differences** | Draft -> Stage 1 -> Proposal Review -> Stage 2 -> Time-bounded Reservation -> Staged Fulfillment / Partial Cancel | Requested -> Approved/Reserved -> Handover + Borrower Accept -> Overdue -> Return Condition Inspection -> Completed / Incident |
| **Shared Touchpoints** | M04 `DerivedAvailabilityEvaluator` (`activeReservation`), `individual_asset.allocation_state` | M04 `DerivedAvailabilityEvaluator` (`activeBorrowing`), `individual_asset` (`responsible_department_id` unchanged!) |

**Recommendation:** Keep **FR-BRW strictly separate in M08**. Do **not** merge borrowing tables, endpoints, or state machines into M06. When M08 is designed later, it will check M06's `provision_reservation_item.active_asset_lock_key` (and `allocation_state`) under Level 13/15 lock just as M06 checks M05's `asset_transfer.open_asset_lock_key`.

### 7.2 Notifications (`FR-NTF-01`), Escalation (`FR-USR-04`), & Reporting (`FR-RPT-01`)
- **Notifications (`OD-M06-16` / future M07):** SRS Scenarios E and F specify persisted in-app notifications including zero-duplicate expiry alerts, whereas Table 1.4 classifies `FR-NTF-01` as Phase 2. The owner has expressed a preference for minimal M06-specific notification support while keeping future M07 as the owner of the general notification subsystem. Pending formal owner disposition of `OD-M06-16`, Option A proposes a minimal M06-local `provision_notification` table (with Option B deferring notifications to M07 and Option C proposing a minimal shared `NotificationPublisher` SPI).
- **Notification Insertion Phase & Recipient Policy (`provision_notification.recipient_user_id` FK -> `user_account`):** Conditional on formal approval of `OD-M06-16` Option A:
  1. **Insertion Phase:** `provision_notification` rows are inserted at **Level 15g** inside the M06 accounting phase — **strictly before** Level 16 (`quantity_stock_ledger`), Level 17 (`movement_and_custody_history`), and Level 18 (`audit_log`, always the final DB operation).
  2. **Pre-Level-2 Discovery:** Before entering Level 2 locking, every notification-producing workflow (including scheduled expiry) performs a non-locking read to identify candidate `recipient_user_id`s. Expiry keeps its non-login system actor strictly separate from human recipients.
  3. **Ascending Level 2 Locking:** Candidate `recipient_user_id`s are merged into the transaction's single sorted ascending **Level 2 `user_account`** lock set (`FOR UPDATE` for acting users; `FOR SHARE` for non-acting recipients). **Zero** new `user_account`, role, membership, or scope locks may be acquired after entering Level 15.
  4. **Deterministic Recipient Eligibility (Proposed Default; see `OD-M06-16`):** While holding Level 2 locks, re-read `user_role_assignment`, `user_department_membership`, and `asset_manager_scope*` via `FOR SHARE`. Require `account_status == ACTIVE` plus active required role/membership/scope (`REQUESTER` + `primary_department_id` for requesters, `DEPARTMENT_SUPERVISOR` + `primary_department_id` for supervisors, `ASSET_MANAGER` + matching `INVENTORY_SCOPE` for Asset Managers). Inactive or ineligible recipients are **uniformly omitted** across all event types without failing the workflow transaction; skipped recipients are **not** written to a separate table (optional `skippedNotificationRecipientCount` in Level 18 `audit_log` summary per `OD-M06-16`).
- **Escalation Queue (future M07):** Replaces `FailClosedOpenWorkflowAssignmentGateway` / `FailClosedEscalationQueueGateway` when implemented; integrates cleanly with M06's `DEPARTMENT_REVIEW` routing (`OD-M06-02`, `OD-M06-12`).
- **Reporting (future):** Queries M06 tables read-only enforcing Table 3.2 scope (`Operational Reports`: pending requests, approved-but-unfulfilled quantities; `Acquisition & Cost Reports`: non-accounting estimates).
