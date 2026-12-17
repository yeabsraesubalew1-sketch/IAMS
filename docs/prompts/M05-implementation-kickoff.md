# IAMS — M05 Implementation Kickoff Prompt *(PRE-IMPLEMENTATION PREPARATION — GATED)*
## Allocations, Transfers & Inventory Movements (`M05`)

> [!CAUTION]
> **IMPLEMENTATION BLOCKED — DO NOT WRITE CODE OR MIGRATIONS YET.**  
> Generating this prompt is **pre-implementation preparation only** and does **not** authorize starting M05 implementation. Before modifying any Java file, SQL migration, contract, POM, or test:
> 1. **Formal M04 Acceptance:** **SATISFIED (2026-12-16)** — See [m04-acceptance-record.md](../m04-acceptance-record.md).
> 2. **Independent M05 Design Review Approval:** **PENDING** — Independent review of all five corrected M05 design docs (`docs/m05-*.md`) must pass cleanly.
> 3. **Cross-Module Prerequisites & Baseline Notes Reviewed:** **PENDING** — Independent reviewers must confirm Notes 1–4 in [m05-dependency-and-impact-checklist.md §3](../cross-module/m05-dependency-and-impact-checklist.md#3-reconciled-design-items--remaining-gate-3-coordination-notes) and explicitly authorize all owner-approved `[PROPOSED EXTENSION - EXISTING MODULE]` M01, M02, M03 (including `OD-M05-P01` `MandatoryCustodianChangeGuardQuery`), and M04 SPI/permission extensions *(note: `OD-M05-P02` supervisor reassignment is deferred and excluded from V8/M05)*.
> 4. **Plan-First Gate:** Inspect the actual repository before editing anything, submit a verified file-by-file plan covering Slice 1 prerequisites first, and wait for explicit approval.

---

You are implementing **M05: Allocations, Transfers & Inventory Movements** for the Institutional Asset Management System (IAMS), Release 1.0, at Debre Berhan University.

Your authoritative baseline is **M00–M04 formally accepted** (`V1`–`V7`, verified passing `116/116` tests against MySQL `8.0.44` with `iams-desktop` isolated from JDBC/MySQL/Flyway/Servlet).

---

## 1. Immutable Architecture & Settled Owner Decisions (`OD-M05-01` – `OD-M05-13`)

Preserve the Release 1.0 stack: Java 21 LTS, Maven multi-module (`iams-api-contracts`, `iams-server`, `iams-desktop`), JavaFX 21 (`IamsHttpClient` async HTTP/JSON only), Jakarta Servlet 6.0 WAR (Tomcat 10.1), MySQL 8.0+ InnoDB (`utf8mb4`, `utf8mb4_unicode_ci`, UTC `DATETIME(6)`), HikariCP, Flyway (`outOfOrder = false`), `TransactionManager`, and same-connection `AuditWriter`.

All 13 M05 decisions in [m05-open-decisions.md](../m05-open-decisions.md) are **DECIDED** and must **never** be reopened or altered without explicit owner instruction:
- `OD-M05-01`: Dual-boundary `INVENTORY_SCOPE` (`categoryIds` for Central Pool source + `departmentIds` for destination; both required when bridging; category permission never grants Central Pool read visibility; department-only scope never allows Central Pool withdrawal).
- `OD-M05-02`: Explicit permission separation — do **not** overload `LOCATION_CUSTODIAN_CHANGE` for individual asset moves (`ASSET_MOVEMENT_MANAGE`) or individual custody (`INDIVIDUAL_CUSTODY_MANAGE`).
- `OD-M05-03`: Transfers may be initiated by scoped Asset Manager, Sending Dept Supervisor, or Sending Dept Custodian; **requester is barred from approving across all three approval roles**.
- `OD-M05-04`: Both `PERMANENT` and `TEMPORARY` transfers require three distinct approvals (Sending Dept Supervisor, Receiving Dept Supervisor, Scoped Asset Manager) in any order; missing eligible approver returns `409 CONFLICT` (zero bypass).
- `OD-M05-05`: Assigned individual custodian must be `ACTIVE` + hold `OperationalRoleCode.ASSET_CUSTODIAN` + hold active `user_department_membership` (`responsible_department_id` permanent / `destination_department_id` temporary); mandatory custodian is checked at `REQUESTED` creation (`400`), revalidated under locked `asset_type` at `dispatch` (`409` if `NULL`), revalidated at `accept`, and replacement-only when allocated (narrow fallback clearing to `NULL` strictly at temporary return `ACTIVE -> RETURNED` when former source custodian fails eligibility checks); M01 department membership removal blocks (`409`) only on current/restored custody (`individual_asset`) and `DISPATCHED`/`ACTIVE` receiving custody (`never` on immutable `source_custodian_user_id` snapshots); and **M01 account deactivation (`deactivateUser`) AND `ASSET_CUSTODIAN` role removal (`revokeRole`/`replaceRoles`) block (`409 CONFLICT`) when the target user is `destination_custodian_user_id` of a `DISPATCHED` transfer** (Option A / `P1-A` via `DispatchedTransferCustodyQuery`, handing off atomically at `accept` to M04 `ActiveCustodyQuery` with zero silent reassignment).
- `OD-M05-10`: `DepartmentService.archiveDepartment` blocks (`409`) when active assets, positive stock, or open M05 transfers/approvals reference the department; M01 `DEPARTMENT_SUPERVISOR` deactivation blocks (`409 CONFLICT`, never `503`) strictly under **Category A** (individual assigned responsibility) and **Category C** (sole remaining active SoD-eligible supervisor), never blocking **Category B** multi-supervisor departments (`OD-M05-P02` supervisor-step reassignment is **DEFERRED — NOT REQUIRED FOR CURRENT V8 SCOPE**).
- `OD-M05-P01` *(Approved)*: M03 `AssetTypeService.updateAssetType` must invoke `MandatoryCustodianChangeGuardQuery` (`asset_category [3] -> asset_type [4] -> individual_asset ASC [13] -> asset_transfer ASC [14]`) strictly on `mandatory_custodian: false -> true`, returning **`409 CONFLICT`** if non-retired uncustodied `ALLOCATED`/`RESERVED` assets or open `NULL`-custodian transfers exist (unrelated updates untouched).
- `OD-M05-11`: No cancellation once `DISPATCHED`; `ACTIVE`-only 3-party temporary-to-permanent conversion preserving immutable `original_transfer_mode` & `expected_return_date`.
- `OD-M05-12`: Optional unique `batchCode` (`409 CONFLICT` on collision) provides duplicate-submission conflict protection only — **never** claim or implement full response-replay idempotency under it; non-batch stock move retries remain outside duplicate protection.
- `OD-M05-13`: Strictly separate `INDIVIDUALLY_TRACKED` (`/allocations`) and `QUANTITY_STOCK` (`/stock-allocations`) batches/endpoints (`MIXED` forbidden).

---

## 2. Exact Baseline Contracts vs. Proposed Additive Prerequisites vs. New M05 Scope

Consult [m05-dependency-and-impact-checklist.md](../cross-module/m05-dependency-and-impact-checklist.md) for the complete verified file inventory.

### A. `[EXISTING - VERIFIED BASELINE]` (Use Directly — Do Not Break or Bypass)
- **M00:** `TransactionManager`, `AuditWriter`/`JdbcAuditWriter`, `AuditEvent`, `AuditCategory`, `BaseApiServlet`, `ApiErrorCodes` (`VALIDATION_ERROR`, `UNAUTHORIZED`, `FORBIDDEN`, `NOT_FOUND`, `METHOD_NOT_ALLOWED`, `CONFLICT`).
- **M01:** `AuthorizationService`, `Permission`, `RolePermissionCatalog`, `InventoryCollectionScope`, `SeparationOfDuties`, `UserAccountRepository`, `UserRoleRepository`, `UserMembershipRepository`.
- **M02:** `DepartmentRepository`, `LocationRepository`, `LocationService.archiveLocation` + `JdbcLocationInventoryReferenceQuery`.
- **M03:** `AssetTypeRepository`, `AssetCategoryRepository` (`asset_type.mandatory_custodian`, `inventory_mode`, `category_id`).
- **M04 (`V7`):** `IndividualAssetRepository`, `QuantityStockRepository`, `DerivedAvailabilityEvaluator`, `InventoryServletParams`, `InventoryQueryService`:
  - `InventoryAssetLifecycleGateway` (`lockAssetsForUpdate`, `lockActiveLocationsAndAssetsForUpdate`, `lockDependenciesAndAssetsForUpdate(Connection, AssetLockRequest)`, `updateAssetState(Connection, AssetStateMutation)`), where `AssetLockRequest` currently has `(actingUserIds, userIds, targetCustodianUserIds, targetLocationIds, targetDepartmentIds, assetIds)` (**no `assetTypeIds` yet**).
  - `StockLedgerGateway` (`recordSingleBucketMovement`, `recordPairedMovement`), where current `JdbcStockLedgerGateway` locks `location ASC -> bucket ASC -> ledger (INSERT + FOR SHARE)`.

### B. `[PROPOSED EXTENSION - EXISTING MODULE]` (Implement Only After Gate 3 Approval — Slice 1)
1. **M01:** Add `ASSET_MOVEMENT_MANAGE`, `INDIVIDUAL_CUSTODY_MANAGE`, and `TRANSFER_REQUEST` (`ASSET_CUSTODIAN` `OWN_DEPARTMENT`) to `CapabilityCode`/`Permission`/`RolePermissionCatalog`; add `AuthorizationService.authorizeDualBoundaryMutation(...)`; define `DepartmentCustodyReferenceQuery` SPI + wire into `UserAccountService.replaceDepartments` (`governance_lock [1] -> user_account [2] -> individual_asset [13] -> asset_transfer [14]`, checking current/restored custody + `DISPATCHED`/`ACTIVE` receiving custody only); define **`DispatchedTransferCustodyQuery`** SPI + wire into BOTH `AccountLifecycleService.deactivateUser` AND `UserAccountService.enforceLastAdminAndCustodyRemovalGuards` (`revokeRole` / `replaceRoles` strictly when removing `ASSET_CUSTODIAN`, `1 -> 2 -> 13 -> 14`, **`409 CONFLICT`** on `DISPATCHED` transfers); and add `OpenWorkflowAssignmentGateway.findAndLockBlockingSupervisorAssignments(...)` in `AccountLifecycleService.deactivateUser` returning **`409 CONFLICT`** strictly for Category A (individual) & Category C (sole eligible supervisor accounting for SoD), permitting Category B non-sole supervisors (keeping `TECHNICIAN`/`INSPECTOR` fail-closed `503` and unrelated M01 cases unchanged).
2. **M02:** Define `DepartmentInventoryReferenceQuery` SPI + wire into `DepartmentService.archiveDepartment` (`department [11] -> bucket [12] -> asset [13] -> asset_transfer [14]`).
3. **M03:** Add `AssetTypeRepository.lockByIdsAscendingForUpdate(Connection, Collection<Long>)` and owner-approved **`MandatoryCustodianChangeGuardQuery`** inside `AssetTypeService.updateAssetType` (`3 -> 4 -> 13 -> 14`, **`409 CONFLICT`** strictly on `mandatory_custodian: false -> true` when uncustodied active inventory or open `NULL`-custodian transfers exist per `OD-M05-P01`, preserving unrelated `AssetType` updates).
4. **M04:**
   - Harden `StockLedgerGateway` parent locks (`user_account -> asset_category/asset_type -> location ASC -> department ASC -> bucket ASC`) and add split-phase **`preparePairedMovement(...) -> PreparedPairedMovement`** + **`recordPreparedPairedMovement(...)`** (single-use JVM + DB-enforced guards, zero lower locks in Phase 2 so `bulk_allocation_batch` can insert at Level 14 before `quantity_stock_ledger` at Level 15 satisfies `fk_qsl_bulk_batch`).
   - Add `InventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate(Connection, TypedAssetLockRequest)` (`user_account [2] -> asset_category [3] -> asset_type [4] -> location [10] -> department [11] -> individual_asset [13]`), leaving baseline `AssetLockRequest` untouched.

### C. `[NEW M05 CONTRACT]` (Do Not Mutate M04 Tables Directly)
- **`V8__allocations_transfers_and_movements.sql` (`V1`–`V7` unmodified):** `m05_code_sequence`, `bulk_allocation_batch`, `bulk_allocation_batch_item`, `asset_transfer` (`uk_asset_transfer_open_asset`), `asset_transfer_approval` (`uk_ata_phase_party`, `uk_ata_phase_person`), `movement_and_custody_history`, plus `ALTER TABLE quantity_stock_ledger ADD INDEX idx_qsl_bulk_batch, ADD CONSTRAINT fk_qsl_bulk_batch ...`.
- **Grants (`02-grant-runtime-privileges.sql`):** `iams_runtime` receives zero `DELETE` anywhere, `SELECT, INSERT` only on `bulk_allocation_batch*`, `asset_transfer_approval`, `movement_and_custody_history`, and `SELECT, INSERT, UPDATE` on `m05_code_sequence`, `asset_transfer`.
- **Snapshot Immutability (`C4`):** Enforce immutable snapshot columns on `asset_transfer` using strictly whitelisted transition-specific `UPDATE` statements (`AssetTransferRepository`) guarded by `AND version = ?` (never expose a generic update row method).
- **Services, Servlets & Desktop:** `AllocationService`, `InventoryMovementService`, `TransferWorkflowService` (no supervisor reassignment endpoint or generic reassignment engine — `OD-M05-P02` deferred), concrete `JdbcDepartmentInventoryReferenceQuery` / `JdbcDepartmentCustodyReferenceQuery` / `JdbcDispatchedTransferCustodyQuery` / `JdbcMandatoryCustodianChangeGuardQuery` / M05 `OpenWorkflowAssignmentGateway`, M05 servlets & `web.xml`, `IamsHttpClient` + `AllocationsViewPane` / `TransfersViewPane` / `InventoryViewPane` actions.

---

## 3. Canonical Lock Order & Concurrency Rules (17 Levels)

Every M05 transaction must preserve strict top-down ordering of the subset of locks it touches:
`1. governance_lock -> 2. user_account (ASC) -> 3. asset_category (ASC) -> 4. asset_type (ASC) -> 5..8. M03 acquisitions -> 9. location_hierarchy_lock (M02 only, never M04/M05) -> 10. location (ASC) -> 11. department (ASC) -> 12. quantity_stock_bucket (ASC; lockOrCreateBucket) -> 13. individual_asset (ASC) -> 14. M05 workflow rows (m05_code_sequence, asset_transfer ASC, bulk_allocation_batch*) -> 15. quantity_stock_ledger (INSERT / FOR SHARE) -> 16. movement_and_custody_history (INSERT) -> 17. audit_log (INSERT)`.

### Mandatory `TransferWorkflowService.dispatch` vs. M01 `AccountLifecycleService.deactivateUser` Serialization
All implementations of `TransferWorkflowService.dispatch` (`APPROVED -> DISPATCHED`) **must** enforce the following contract inside one outer `TransactionManager` transaction:
1. Resolve `destination_custodian_user_id` (along with `assetId`, source/destination departments & locations, asset category/type, and `source_custodian_user_id`) via a **non-locking pre-read**. (`POST /transfers` `REQUESTED` creation must also lock `asset_type` at Level 4 via `lockDependenciesAndTypesForUpdate` and reject `NULL` `destinationCustodianUserId` with `400` when `mandatory_custodian == 1`.)
2. On that same outer `Connection`, invoke **`InventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate(Connection, TypedAssetLockRequest)`**.
3. Pass non-null `destination_custodian_user_id` in **`targetCustodianUserIds`** so the destination `user_account` row is locked at **Level 2 (`FOR UPDATE` ascending)** and **`asset_category [3] -> asset_type [4]`** are locked strictly before Levels 10–14 (`actingUserIds` and non-null `source_custodian_user_id` in `userIds` lock in that same ascending Level-2 query).
4. While holding the Level-4 `asset_type` and Level-2 `user_account` locks, revalidate:
   - if `lockedAssetType.mandatoryCustodian() == true`, `destination_custodian_user_id` must be non-null (**`409 CONFLICT`** if `NULL`), and
   - if `destination_custodian_user_id != null`: `account_status == AccountStatus.ACTIVE`, active `OperationalRoleCode.ASSET_CUSTODIAN`, and active `user_department_membership` in `destination_department_id` (**`409 CONFLICT`** otherwise).
5. **Only after** all required parent locks (`Levels 2..11`) and `individual_asset` (`Level 13`) locks are acquired and parent dependencies revalidated (`verifyLockedParentDependencies`), lock `asset_transfer` at **Level 14** (`WHERE transfer_id = ? AND status = 'APPROVED' AND version = ? FOR UPDATE`) and execute the whitelisted `APPROVED -> DISPATCHED` transition (`AssetTransferRepository.markDispatched`).
6. Commit the `APPROVED -> DISPATCHED` transition, `movement_and_custody_history` (`TRANSFER_DISPATCHED`), and `audit_log` (`ASSET_TRANSFER_DISPATCHED`) atomically in that same transaction.
7. Any failed mandatory-custodian check, eligibility check, stale dependency/version conflict, or transaction failure must roll back cleanly, leaving the transfer **outside `DISPATCHED`** with zero `DISPATCHED` history/audit rows.

**Preserved Two-Order Concurrency Invariant (`Level 2` Serialization):**
- If `AccountLifecycleService.deactivateUser` or `UserAccountService.revokeRole`/`replaceRoles` (`ASSET_CUSTODIAN`) obtains the Level-2 `user_account` lock first and commits -> `dispatch` subsequently detects the inactive account / revoked role and fails with **`409 CONFLICT`** without entering `DISPATCHED`.
- If `TransferWorkflowService.dispatch` obtains the Level-2 `user_account` lock first and commits `DISPATCHED` -> `deactivateUser` or `revokeRole`/`replaceRoles` (`ASSET_CUSTODIAN`) subsequently discovers the `DISPATCHED` assignment via `DispatchedTransferCustodyQuery` (`Level 14`) and fails with **`409 CONFLICT`**.
- **Accept vs. Role Revocation (`P1-A`):** `DISPATCHED` blocks `ASSET_CUSTODIAN` revocation (`409`); when `accept` wins Level 2 and commits out of `DISPATCHED`, `DispatchedTransferCustodyQuery` returns empty and M04 `ActiveCustodyQuery` (`13`) authoritatively determines/blocks revocation; failed `accept` leaves `DISPATCHED` `409` intact.

---

## 4. Phased Delivery & Verification Rules

Follow the 6 vertical slices in [m05-implementation-plan.md](../m05-implementation-plan.md):
1. **Slice 1** (Approved cross-module M01/M02/M03/M04 SPI extensions + full M00–M04 regression).
2. **Slice 2** (`V8`, grants, whitelisted M05 repositories, snapshot-immutability repository tests, concrete M01/M02 SPIs).
3. **Slice 3** (`iams-api-contracts` M05 enums/DTOs + `M05ContractsSerializationTest`).
4. **Slice 4** (M05 services enforcing the explicit `TransferWorkflowService.dispatch` Level-2 lock & validation contract above, dual-boundary authorization, same-connection audits, `ServerServices`/`web.xml` + `M05DomainLogicTest` + `M05WebContractTest`).
5. **Slice 5** (`M05AllocationsAndTransfersIT`: deterministic `CountDownLatch`/`CyclicBarrier` MySQL 8.0+ tests covering 30-item bulk rollback `< 10s`, split-phase stock ledger & `fk_qsl_bulk_batch`, all 8 concurrency hazards, SoD, missing-supervisor `409`, no post-dispatch cancel, temp ownership/2-step return with Step 1 source-custodian restoration & `ASSET_CUSTODIAN_RESTORATION_FAILED` fallback/damage hold/3-party conversion, **both lock-winning orders** of `APPROVED -> DISPATCHED` vs `deactivateUser`/`revokeRole` [`409` on M01-first failure and `409` on dispatch-first detection], `P1-A` `revokeRole`/`replaceRoles` Case A & Case B [`DISPATCHED` `409` block & atomic `accept` handoff to M04 `ActiveCustodyQuery`], `P1-B` & `OD-M05-P01` mandatory-custodian tests [`REQUESTED` `400`, stale `NULL` dispatch `409`, optional `NULL` allowed, `updateAssetType` `false -> true` `409` guard with unrelated edits unaffected, concurrent `updateAssetType` racing with `REQUESTED`/`dispatch`/`accept` `3 -> 4 -> 13 -> 14`], `DISPATCHED` destination-custodian `409` deactivation block & atomic `accept` handoff & failed-accept retention, supervisor Category B allowed vs Category C/A `409`, M01 membership races, M02 `archiveDepartment` `409`, and privilege denials).
6. **Slice 6** (`iams-desktop` views + `M05AllocationsAndTransfersFlowTest`, `dependency:tree` isolation, `.\mvnw.cmd clean verify -Pintegration-tests "-Djavafx.cachedir=target/openjfx-cache"` against MySQL 8.0+, and final Linux-verified ZIP + `docs/m05-implementation-report.md`).
