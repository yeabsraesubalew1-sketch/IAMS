# IAMS — M05 Implementation & Finalization Report
## Module `M05 — Allocations, Transfers & Inventory Movements` (Slices 1–6 Consolidated)

**Date:** 2026-12-18  
**Project:** Institutional Asset Management System (IAMS) — Debre Berhan University, Release 1.0  
**Module Status:** **Slices 1–6 implemented & verified (awaiting final formal M05 owner acceptance)**  
**Baseline:** M00–M04 accepted + `V8__allocations_transfers_and_movements.sql` (`V1`–`V7` preserved untouched; Flyway sequential migration at `v8`, `outOfOrder=false`)  
**Target Environment Preserved:** Java 21, JavaFX 21, Jakarta Servlet 6.0 (Tomcat 10.1 WAR), MySQL 8.0+ (`InnoDB`, `utf8mb4`, UTC `DATETIME(6)`), HikariCP, Flyway.

---

## 1. Executive Summary

All six implementation slices of **M05 — Allocations, Transfers & Inventory Movements** are complete and verified against real MySQL 8.0+ and headless JavaFX 21 across the full Maven multi-module reactor (`iams-api-contracts`, `iams-server`, `iams-desktop`):

1. **Slice 1 — Cross-Module Prerequisites & M04 Typed/Split-Phase Extensions (`b76e08e`):** Implemented additive M01 permissions/dual-boundary authorization (`ASSET_MOVEMENT_MANAGE`, `INDIVIDUAL_CUSTODY_MANAGE`, `TRANSFER_REQUEST`, `authorizeDualBoundaryMutation`), M01/M02/M03/M05 governance guards (`DepartmentCustodyReferenceQuery`, `DispatchedTransferCustodyQuery`, unified `DeactivationTransferGuard`, `DepartmentInventoryReferenceQuery`, `MandatoryCustodianChangeGuardQuery`), M04 `TypedAssetLockRequest` + `lockDependenciesAndTypesForUpdate`, and M04 split-phase stock SPI (`preparePairedMovement` / `recordPreparedPairedMovement`), preserving all M00–M04 signatures and callers.
2. **Slice 2 — V8 Schema, Runtime Grants, Repositories & Concrete SPIs (`f93e8ac`):** Implemented `V8__allocations_transfers_and_movements.sql` (`m05_code_sequence`, `bulk_allocation_batch`, `bulk_allocation_item`, `asset_transfer`, `asset_transfer_approval`, `movement_and_custody_history`, generated columns & uniqueness guards), hardened `infrastructure/mysql/02-grant-runtime-privileges.sql` least-privilege grants (reconciling `iams_test` / `iams` schema privileges), implemented whitelisted M05 repositories enforcing immutable snapshot protection, and wired concrete M01/M02/M03 M05-aware SPIs in `ServerServices`.
3. **Slice 3 — Shared Public API Contracts (`597982f`):** Added all 37 M05 immutable DTOs/enums and `M05ContractsSerializationTest` in `iams-api-contracts` with `@JsonProperty("isOverdue")` fidelity and strict separation of `INDIVIDUAL_ASSETS` vs `QUANTITY_STOCK` batches.
4. **Slice 4 — Business Services & HTTP Endpoints:** Implemented `AllocationService`, `InventoryMovementService`, `TransferWorkflowService`, `M05ReadProjectionLoader`, `M05ServiceSupport`, and servlets (`InventoryAllocationsServlet`, `StockMovementsServlet`, `InventoryMovementsServlet`, `AssetTransfersServlet`, plus M05 routes on `InventoryAssetsServlet` and `StockBucketsServlet` wired in `web.xml` and `ServerServices`), followed by four targeted owner-review corrections (multi-category batch authorization, requester cancellation routing through `AuthorizationService`, dual-filter transfer list scoping, and removal of premature Phase-1 `verifyProjectionMatchesLedger` reads before Level-14 header insertion).
5. **Slice 5 — Real MySQL 8.0 Integration, Rollback & Concurrency Verification:** Added `M05AllocationsAndTransfersIT` (12 end-to-end MySQL tests covering permanent transfer acceptance, two-step temporary return restoration and `OD-M05-07` damaged-hold behavior, missing supervisor `409`, cross-department same-person SoD `403` on initial and conversion approvals, split-phase quantity-stock workflows, 30-item atomic bulk rollback, forced audit-failure rollback, and 5 deterministic barrier/latch concurrency scenarios).
6. **Slice 6 — JavaFX Desktop Integration & Final Verification:** Added typed M05 endpoints in `IamsHttpClient`, shared `DesktopErrorSupport` (`400`/`401`/`403`/`404`/`409`/`5xx` + Conflict Refresh UX), modular UI panes (`AllocationsViewPane`, `MovementsViewPane`, `TransfersViewPane`), `MainShellController` navigation & capability hints, and `M05HttpClientTest` + `M05WorkflowsFlowTest`.

**Final Clean Reactor Run (`mvnw clean verify -Pintegration-tests`):** **164 tests run, 0 failures, 0 errors, 0 skipped — `BUILD SUCCESS`.**

---

## 2. Settled Owner Decisions Compliance Summary (`OD-M05-01` – `OD-M05-13`, `P01`, `P02`)

| Decision ID | Summary of Owner Decision | Verified Implementation Alignment |
|---|---|---|
| `OD-M05-01` | Dual-boundary `INVENTORY_SCOPE` (Central Pool constrained by `categoryIds`, destination constrained by `departmentIds`) | `AuthorizationService.authorizeDualBoundaryMutation`, `M05DomainLogicTest`, `M05Slice1CrossModuleIT` |
| `OD-M05-02` | Dedicated `ASSET_MOVEMENT_MANAGE` & `INDIVIDUAL_CUSTODY_MANAGE`; `LOCATION_CUSTODIAN_CHANGE` preserved for M02 | `Permission`, `CapabilityCode`, `RolePermissionCatalog` |
| `OD-M05-03` | Transfer initiation by scoped Asset Manager, Sending Supervisor, or Sending Custodian; strict requester/approver SoD | `TransferWorkflowService`, `M05AllocationsAndTransfersIT` |
| `OD-M05-04` | 3 distinct initial approval parties (`SENDING_DEPARTMENT`, `RECEIVING_DEPARTMENT`, `ASSET_MANAGER`) for Permanent & Temporary transfers | `AssetTransferRepository`, `TransferWorkflowService`, `M05AllocationsAndTransfersIT` |
| `OD-M05-05` | Custodian `ACTIVE` + `ASSET_CUSTODIAN` + dept membership; `DISPATCHED` dest custodian guarded against deactivation/role/membership loss | `UserAccountService`, `AccountLifecycleService`, `JdbcM05DeactivationTransferGuard`, `JdbcDispatchedTransferCustodyQuery` |
| `OD-M06-06` / `OD-M05-06` | Direct atomic location-only moves without Location Custodian acknowledgement; preserves department & custodian | `InventoryMovementService.moveAssetLocation`, `moveStockLocation`, `MovementsViewPane` |
| `OD-M05-07` | Temporary transfer keeps `responsible_department_id` on source dept; `RESERVED` until closure/conversion; two-step return (`ACTIVE -> RETURNED -> COMPLETED`); `closeTransferReturn` releases `RESERVED -> ALLOCATED` preserving `reviewer_hold_active = true` | `TransferWorkflowService.returnTransfer`, `TransferWorkflowService.closeTransferReturn`, `M05AllocationsAndTransfersIT` |
| `OD-M05-08` | Paired quantity-stock operations via M04 split-phase stock gateway; zero `asset_transfer` workflows for stock | `AllocationService.allocateQuantityStock`, `InventoryMovementService`, `M05AllocationsAndTransfersIT` |
| `OD-M05-09` | General stock `ADJUSTMENT` deferred to M09; no general adjustment endpoint or UI exposed | Confirmed 404/omitted in `StockMovementsServlet` & `MovementsViewPane` |
| `OD-M05-10` | `archiveDepartment` guarded against active inventory/open workflows; supervisor deactivation Category B/C eligibility check under `governance_lock` | `DepartmentService`, `AccountLifecycleService`, `JdbcM05DepartmentInventoryReferenceQuery`, `JdbcM05DeactivationTransferGuard` |
| `OD-M05-11` | Pre-dispatch cancellation cutoff (`REQUESTED`/`APPROVED` only); `ACTIVE` temp-to-permanent conversion via fresh 3-party SoD preserving original snapshot | `TransferWorkflowService.cancelTransfer`, `requestConversion`, `decideConversion` |
| `OD-M05-12` | Optional unique `batchCode` (`409` on duplicate; non-replay semantics) | `BulkAllocationRepository`, `AllocationService`, `M05AllocationsAndTransfersIT` |
| `OD-M05-13` | Strictly separate `INDIVIDUAL_ASSETS` vs `QUANTITY_STOCK` endpoints, batches, and UI views | `InventoryAllocationsServlet`, `StockMovementsServlet`, `AllocationsViewPane` |
| `OD-M05-P01` | **APPROVED:** Guard `AssetTypeService.updateAssetType` against `mandatory_custodian: false -> true` when uncustodied active assets or NULL-custodian open transfers exist | `MandatoryCustodianChangeGuardQuery`, `JdbcM05MandatoryCustodianChangeGuardQuery`, `M05Slice2DatabaseAndRepositoriesIT` |
| `OD-M05-P02` | **DEFERRED:** Individually assigned supervisor-step reassignment excluded from M05 `V8` | Confirmed absent (department-party-scoped approvals preserved) |

---

## 3. Slice-by-Slice Architecture & Correction Log

### Slice 1 — Cross-Module Prerequisites & M04 SPI Extensions
- **Files:** `Permission.java`, `CapabilityCode.java`, `RolePermissionCatalog.java`, `AuthorizationService.java`, `UserAccountService.java`, `AccountLifecycleService.java`, `DepartmentService.java`, `AssetCategoryRepository.java`, `AssetTypeRepository.java`, `AssetTypeService.java`, `InventoryAssetLifecycleGateway.java` (additive `TypedAssetLockRequest` / `lockDependenciesAndTypesForUpdate`), `JdbcInventoryAssetLifecycleGateway.java`, `StockLedgerGateway.java` / `JdbcStockLedgerGateway.java` (additive `preparePairedMovement` / `recordPreparedPairedMovement`), M01/M02/M03 SPI interfaces & pre-M05 defaults, `M05Slice1CrossModuleIT.java`.
- **Correction Applied:** Unified `AccountLifecycleService.deactivateUser` Level-14 transfer locking into `DeactivationTransferGuard` so dispatched-custodian and supervisor-eligibility queries lock all matching `asset_transfer` rows in one globally ascending `transfer_id ASC` pass inside the `governance_lock -> user_account -> individual_asset -> asset_transfer` hierarchy.

### Slice 2 — Database Foundation, Grants & Repositories
- **Migration (`V8__allocations_transfers_and_movements.sql`):** Created `m05_code_sequence`, `bulk_allocation_batch`, `bulk_allocation_item`, `asset_transfer` (`open_asset_lock_key` generated column enforcing max one open transfer per asset, immutable snapshot fields), `asset_transfer_approval` (`uk_ata_transfer_phase_party`, `uk_ata_transfer_phase_person`), and `movement_and_custody_history`.
- **Grants (`02-grant-runtime-privileges.sql`):** Table-level least privilege for `iams_runtime`: `SELECT, INSERT` (append-only) on `bulk_allocation_item`, `asset_transfer_approval`, `movement_and_custody_history`, and `quantity_stock_ledger`; narrow update grants on workflow tables. Reconciled and verified schema grants cleanly on `iams` and `iams_test`.
- **Repositories & Live SPIs:** `M05CodeSequenceRepository`, `BulkAllocationRepository`, `AssetTransferRepository` (narrow whitelisted state-transition methods only; no general snapshot overwrite), `MovementHistoryRepository`, `JdbcM05DepartmentCustodyReferenceQuery`, `JdbcDispatchedTransferCustodyQuery`, `JdbcM05DeactivationTransferGuard`, `JdbcM05DepartmentInventoryReferenceQuery`, `JdbcM05MandatoryCustodianChangeGuardQuery`, wired through `ServerServices`.

### Slice 3 — Public Contracts (`iams-api-contracts`)
- Added 37 DTOs and enums (`BulkBatchKind`, `TransferMode`, `TransferStatus`, `TransferApprovalPhase`, `TransferApprovalParty`, `ApprovalDecision`, `ConversionStatus`, `InventoryMovementEventType`, allocation/movement/transfer request & response records including `@JsonProperty("isOverdue")` on `AssetTransferDto`), verified in `M05ContractsSerializationTest`.

### Slice 4 — Backend Business Services & HTTP Servlets
- **Services (`et.edu.dbu.iams.server.movement`):** `AllocationService`, `InventoryMovementService`, `TransferWorkflowService`, `M05ReadProjectionLoader`, `M05ServiceSupport`.
- **Servlets & Routing:** `InventoryAllocationsServlet` (`/api/v1/inventory/allocations`, `/api/v1/inventory/allocations/{batchId}`), `StockMovementsServlet` (`/api/v1/inventory/stock-allocations`, `/api/v1/inventory/stock-transfers`, `/api/v1/inventory/stock-returns`), `InventoryMovementsServlet` (`/api/v1/inventory/movements`), `AssetTransfersServlet` (`/api/v1/inventory/transfers/*`), plus sub-routes in `InventoryAssetsServlet` (`/location-move`, `/custodian`, `/movements`) and `StockBucketsServlet` (`/location-move`), all mapped in `web.xml` and wired in `ServerServices`.
- **Review Targeted Corrections Applied:**
  1. `AllocationService.getBatchDetail`: authorizes against **all** distinct category IDs in the batch plus target department scope (failed closed instead of checking only the first category).
  2. `TransferWorkflowService.authorizeCancelActor`: routes requester cancellation through `AuthorizationService.requireAuthorized(principal, Permission.TRANSFER_REQUEST, ...)` instead of checking `RolePermissionCatalog` directly.
  3. `TransferWorkflowService.listTransfers`: honors receiving-department callers when both `sourceDepartmentId` and `destinationDepartmentId` are supplied while preserving SQL `InventoryCollectionScope` filtering.
  4. `JdbcStockLedgerGateway.preparePairedMovement`: removed premature Phase-1 Level-15 `verifyProjectionMatchesLedger` reads so Phase 1 stays strictly at Levels 1–12 before Level-14 `bulk_allocation_batch` header insert, reserving Level-15 ledger insert & `FOR SHARE` reconciliation atomically for Phase 2 (`recordPreparedPairedMovement`).

### Slice 5 — MySQL Integration, Rollback & Concurrency Tests
- Added `M05AllocationsAndTransfersIT.java` (15 ITs executed as `iams_runtime` on V1–V8 `iams_test`).
- **Owner Ruling Applied (`OD-M05-07`):** Reconciled `damagedTemporaryReturnAppliesReviewerHoldBlocksNewMovesAndRecordsHistoryAndAudit` to assert `OD-M05-07`: `returnTransfer(DAMAGED)` persists `reviewer_hold_active = true` and blocks movement (`409`); `closeTransferReturn` closes `RETURNED -> COMPLETED` and releases `RESERVED -> ALLOCATED` while keeping `reviewer_hold_active = true`, its reason, and restored custody intact; post-closure asset movements remain blocked (`409`).

### Slice 6 — JavaFX Desktop Integration
- Extended `IamsHttpClient` with all M05 async endpoints.
- Added `DesktopErrorSupport`, `AllocationsViewPane`, `MovementsViewPane`, `TransfersViewPane`, and `MainShellController` navigation/capability gating (`NAV_ALLOCATIONS_ID`, `NAV_MOVEMENTS_ID`, `NAV_TRANSFERS_ID`).
- Enforced client-side non-authoritativeness: server-supplied `isOverdue`, server-supplied `version()` for `expectedVersion`, double-submit prevention (`mutationInFlight`), conflict (`409`) Refresh action, and `401` session expiration redirect.
- Added `M05HttpClientTest` and `M05WorkflowsFlowTest`.

### Consolidated Final Correction Pass (Post-Slice 6 Review Findings)
1. **Current-Read Approval & Deactivation Protection (`AssetTransferRepository`, `TransferWorkflowService`, `JdbcM05DeactivationTransferGuard`):** Added `AssetTransferRepository.findApprovalsForShare(...)` (`ORDER BY approval_id ASC FOR SHARE`) strictly after Level 14 `asset_transfer` locking, updated `decideInitialTransfer` and `decideConversion` to read committed approval sets via `FOR SHARE`, and updated `JdbcM05DeactivationTransferGuard` to read `asset_transfer_approval FOR SHARE` after acquiring Level 14 `asset_transfer FOR UPDATE` locks (preserving least-privilege `SELECT, INSERT` grants on `asset_transfer_approval`).
2. **`RETURNED` Transfer Owning-Supervisor Guard (`JdbcM05DeactivationTransferGuard`):** Extended the Level 14 unified `transfer_id ASC FOR UPDATE` query and evaluation logic to protect `RETURNED` temporary transfers awaiting owning-department (`source_department_id`) `close-return` closure while never blocking non-owning receiving-department supervisors or alternative-supervisor cases.
3. **Overdue Filter & `assetId` Queue Query (`AssetTransferRepository`, `M05ReadProjectionLoader`, `TransferWorkflowService`, `AssetTransfersServlet`, `IamsHttpClient`, `TransfersViewPane`):** Restricted `overdueOnly` in `AssetTransferRepository.listTransfers` strictly to `t.status = 'ACTIVE' AND t.transfer_mode = 'TEMPORARY' AND t.expected_return_date < ?`, and added optional `assetId` filtering end-to-end across REST (`GET /api/v1/inventory/transfers?assetId=...`), service, repository, projection count, HTTP client, and desktop queue filters while preserving collection-scope isolation and existing method overloads.
4. **Desktop Selection Race Guard (`TransfersViewPane`):** Added generation-token and active-selection correlation (`detailRequestGeneration`, `activeSelectionTransferId`, `suppressSelectionEvents`) across async detail loads and workflow actions so late responses or errors from an earlier transfer selection cannot overwrite newer selection details or status messages.
5. **Lock-Hierarchy Reconciliation:** Reconciled Section 4 of this report to the canonical 17-level global lock hierarchy matching `docs/m05-database-design.md`.

---

## 4. Global Lock Hierarchy Preserved

Every cross-module and M05 transaction adheres strictly to top-down ascending lock ordering:

```
Level 1:  governance_lock
Level 2:  user_account (user_id ASC; acting users validated ACTIVE before downstream locks)
Level 3:  asset_category (category_id ASC)
Level 4:  asset_type (asset_type_id ASC)
Level 5–8: acquisition_code_sequence -> acquisition -> acquisition_line -> acquisition_correction_note
Level 9:  location_hierarchy_lock (M02 only)
Level 10: location (location_id ASC; validated ACTIVE)
Level 11: department (department_id ASC; validated ACTIVE)
Level 12: quantity_stock_bucket (bucket_id ASC)  <-- split-phase M05 preparePairedMovement ends here
Level 13: individual_asset (asset_id ASC)
Level 14: M05 workflow anchors: `m05_code_sequence`, `bulk_allocation_batch`, `asset_transfer` (`transfer_id ASC FOR UPDATE`), and `asset_transfer_approval` (`FOR SHARE` current read strictly after Level 14 transfer lock)
Level 15: quantity_stock_ledger (INSERT -> FOR SHARE reconciliation strictly after `bulk_allocation_batch` [Level 14])
Level 16: movement_and_custody_history (INSERT; append-only)
Level 17: audit_log (INSERT; strictly last)
```

---

## 5. Final Full Reactor Verification (`mvnw clean verify -Pintegration-tests` vs MySQL 8.0)

Executed after Consolidated Final Correction Pass edits:
`.\mvnw.cmd clean verify -Pintegration-tests "-Djavafx.cachedir=target/openjfx-cache" "-Diams.it.migration.password=CHANGE_ME_MIGRATION_PASSWORD" "-Diams.it.runtime.password=CHANGE_ME_RUNTIME_PASSWORD"`

| Module / Phase | Test Class Summary | Passed | Failures | Errors | Skipped |
|---|---|---:|---:|---:|---:|
| `iams-api-contracts` (Surefire) | `ApiContractsSerializationTest` (3), `M02ContractsSerializationTest` (4), `M03ContractsSerializationTest` (3), `M04ContractsSerializationTest` (3), `M05ContractsSerializationTest` (3) | **16** | 0 | 0 | 0 |
| `iams-server` (Surefire) | `AuditEventTest` (5), `IdentityAndPasswordTest` (5), `AuthorizationServiceTest` (6), `M03ValidationTest` (3), `ServerConfigTest` (4), `M04DomainLogicTest` (2), `M05Slice1ContractsAndGuardsTest` (2), `M05DomainLogicTest` (8), `M05Slice2RepositoryContractsTest` (2), `LocationHierarchyPolicyTest` (2), `BackendWebInfrastructureTest` (5), `M01WebContractTest` (3), `M03WebContractTest` (3), `M04WebContractTest` (2), `M05WebContractTest` (3), `OrganizationWebContractTest` (3) | **58** | 0 | 0 | 0 |
| `iams-server` (Failsafe MySQL 8.0 ITs) | `M01SecurityAndGovernanceIT` (9), `M02OrganizationAndLocationsIT` (9), `M03CatalogueAndAcquisitionsIT` (10), `M04InventoryAndStockLedgerIT` (12), `M05AllocationsAndTransfersIT` (15), `M05Slice1CrossModuleIT` (5), `M05Slice2DatabaseAndRepositoriesIT` (4), `MySqlFoundationIT` (7) | **71** | 0 | 0 | 0 |
| `iams-desktop` (Surefire + JavaFX 21) | `DesktopConfigTest` (3), `IamsHttpClientTest` (3), `M05HttpClientTest` (2), `AuthAndSessionFlowTest` (2), `DesktopShellSmokeTest` (2), `M02OrganizationFlowTest` (2), `M03CatalogueAndAcquisitionsFlowTest` (1), `M04InventoryFlowTest` (1), `M05WorkflowsFlowTest` (3) | **19** | 0 | 0 | 0 |
| **Total Reactor** | **All Modules (`BUILD SUCCESS`)** | **164** | **0** | **0** | **0** |

---

## 6. Architecture, Boundary & Git Hygiene Verification

- **Database Isolation in Desktop:** Verified zero `jdbc:`, `mysql`, `DriverManager`, or credential artifacts in `iams-desktop`; `AuthAndSessionFlowTest#desktopModuleContainsNoDatabaseDriverOrPasswordHashingLibrary` passes.
- **V1–V7 Migration Immutability:** `V1`–`V7` migrations remain unmodified; sequential Flyway migration sits cleanly at `V8`.
- **Clean Slice History:** Slices 1 through 6 plus this consolidated report are committed sequentially and pushed to GitHub (`origin`), and `IAMS-M05-Full-Project.zip` packages the entire clean tracked repository (M00–M05 sources, tests, migrations `V1`–`V8`, infrastructure SQL scripts, `docs/`, Maven wrapper, and POMs).
