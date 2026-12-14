# IAMS — M04 Cross-Module Coordination Readiness Report *(Historical Pre-M04 Snapshot + Post-M04 Reconciliation)*

**Original Snapshot Date:** 2026-12-14 *(Baseline at end of Cross-Module Coordination Pass prior to M04 implementation)*  
**Current Repository Status Notice (Updated 2026-12-14):** **HISTORICAL PRE-M04 SNAPSHOT — SUPERSEDED BY COMPLETED M04 IMPLEMENTATION + CORRECTION PASS.** M04 (`V7`, individual asset registration, quantity stock receipts, scoped queries, M01/M02/M03 concrete SPIs, M05–M10 lifecycle/ledger SPIs, desktop UI, and P1/P2 correction-pass fixes) is now **implemented and awaiting owner acceptance**. See [m04-implementation-report.md](../m04-implementation-report.md) for current M04 status, implemented files, verification results, and archive details. The remainder of this document is preserved as the historical record of the Coordination Pass (`M01`, `M02`/`V6`, `M03`) that unblocked M04.

---

## 1. Executive Summary & Final Readiness Verdict

| Area | Coordination Scope | Implementation Status | Integration-Test Status | Readiness / Acceptance Status |
|---|---|---|---|---|
| **M01 (`OD-M04-13`)** | Reuse `ASSET_CATALOGUE_MANAGE` (Central Pool intake) & `ALLOCATION_READ` (reads); add SQL-level scope predicate & block department-restricted unrestricted Central Pool leakage | **Implemented and tested** | **Tested against MySQL 8.0.44** (`AuthorizationServiceTest`, `M01SecurityAndGovernanceIT` `@Order(9)`) | **Pending owner review & formal acceptance** |
| **M02 Archive Guard** | M02-owned `LocationInventoryReferenceQuery` SPI integrated into `LocationService.archiveLocation` + `DefaultLocationInventoryReferenceQuery` pre/post-M04 handler | **Implemented and tested** (live M04 table paths verified via test fixture `it_loc_qsb_fixture` / `it_loc_asset_fixture`; real `individual_asset`/`quantity_stock_bucket` deferred to M04) | **Tested against MySQL 8.0.44** (`M02OrganizationAndLocationsIT` `@Order(8)`: `EXPLAIN` plan + `REPEATABLE READ` snapshot regression) | **Implemented in M02; live M04-table integration deferred until `V7`; pending owner review** |
| **M02 `V6` Migration** | `V6__location_custodian_integration.sql` + Location Custodian API (`GET`/`PUT /api/v1/locations/{id}/custodian`) + type-change conflict guard (`409`) | **Implemented and tested** | **Tested against MySQL 8.0.44** (`MySqlFoundationIT`, `M02OrganizationAndLocationsIT` `@Order(9)`) | **Pending owner review & formal acceptance** |
| **M03 Split-Phase Gateway** | Split `AcquisitionRegistrationGateway` into Phase 1 (`lockAndConsumeRegistrableQuantity` -> `AcquisitionRegistrationConsumptionResult` with `PendingRegistrationAudit`) and Phase 2 (`appendRegistrationAudits`) | **Implemented and tested** (with M03 IT harness calling Phase 1 + Phase 2 in `TransactionManager`; live M04 caller deferred to M04) | **Tested against MySQL 8.0.44** (`M03CatalogueAndAcquisitionsIT` `@Order(10)` + `@Order(1..9)`) | **Pending owner review & formal acceptance** |
| **M04 Design Docs** | Reconcile `docs/m04-*.md` with verified M01–M03 coordination APIs | **Historical:** Design only *(Current: Reconciled with M04 implementation + correction pass)* | N/A | **Historical Coordination Snapshot (M04 now implemented, awaiting owner acceptance)** |
| **M04 Implementation** | `V7__inventory_state_and_stock_ledger.sql`, `individual_asset`, `quantity_stock_bucket`, `quantity_stock_ledger`, M04 SPIs (`JdbcActiveCustodyQuery`, `JdbcAssetTypeInventoryReferenceQuery`, `JdbcLocationInventoryReferenceQuery`), M04 services/servlets/UI | **Historical:** Not implemented at time of Coordination Pass *(Current: Implemented + correction pass complete)* | **Historical:** Not run then *(Current: Verified in [m04-implementation-report.md](../m04-implementation-report.md))* | **M04 implemented, awaiting owner acceptance** |

### Verdict *(Historical Coordination Pass Verdict — Now Completed)*
- **At the end of the Coordination Pass (historical snapshot):** All three technical M01/M02/M03 coordination dependencies were implemented and verified passing (`96/96` tests, 0 failures, 0 errors, 0 skipped) in `mvnw clean verify -Pintegration-tests` against MySQL 8.0.44 prior to M04 implementation.
- **Current status:** Those coordination commits were incorporated, M04 (`V7` + production modules + desktop UI + P1/P2 correction pass) has since been implemented and verified, and **M04 is implemented, awaiting owner acceptance** (see [m04-implementation-report.md](../m04-implementation-report.md)).

---

## 2. Exact Accepted Baseline & Working-Tree State

- **Git Branch:** `main`
- **HEAD Commit (Pre-Coordination Accepted Baseline):** `9cafaeb` (`M03: lock-hierarchy correction, controlled lock-stage IT, and spec alignment`)
- **Accepted Migrations `V1`–`V5`:** Unmodified on disk.
- **Working-Tree Modifications (Coordination Pass + M04 Design Package):**
  - **Modified (11 existing files):**
    - `iams-server/src/main/java/et/edu/dbu/iams/server/authorization/AuthorizationService.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/organization/LocationRepository.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/organization/LocationService.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/servlet/organization/LocationsServlet.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/integration/AcquisitionRegistrationGateway.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/acquisition/JdbcAcquisitionRegistrationGateway.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/bootstrap/ServerServices.java`
    - `iams-server/src/test/java/et/edu/dbu/iams/server/authorization/AuthorizationServiceTest.java`
    - `iams-server/src/test/java/et/edu/dbu/iams/server/M01SecurityAndGovernanceIT.java`
    - `iams-server/src/test/java/et/edu/dbu/iams/server/M02OrganizationAndLocationsIT.java`
    - `iams-server/src/test/java/et/edu/dbu/iams/server/M03CatalogueAndAcquisitionsIT.java`
  - **Untracked New Coordination Files (8 files):**
    - `iams-api-contracts/src/main/java/et/edu/dbu/iams/contracts/AssignLocationCustodianRequest.java`
    - `iams-api-contracts/src/main/java/et/edu/dbu/iams/contracts/LocationCustodianDto.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/authorization/InventoryCollectionScope.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/integration/AcquisitionRegistrationConsumptionResult.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/integration/PendingRegistrationAudit.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/integration/LocationInventoryReferenceQuery.java`
    - `iams-server/src/main/java/et/edu/dbu/iams/server/integration/DefaultLocationInventoryReferenceQuery.java`
    - `iams-server/src/main/resources/db/migration/V6__location_custodian_integration.sql`
  - **Untracked Design/Coordination Documentation (M04 Design Package + This Report + Kickoff Prompt):**
    - `docs/m04-database-design.md`, `docs/m04-design-specification.md`, `docs/m04-implementation-plan.md`, `docs/m04-open-decisions.md`, `docs/m04-requirement-traceability.md`
    - `docs/cross-module/m04-coordination-readiness-report.md`
    - `docs/prompts/M04-implementation-kickoff.md`
- **Desktop Dependency Isolation Verified:** `.\mvnw.cmd -pl iams-desktop -am dependency:tree "-Dincludes=com.mysql,com.zaxxer,org.flywaydb,jakarta.servlet"` exited `0` with zero matching dependencies in `iams-desktop`.

---

## 3. M01 Permission Mapping & Central Pool Scope Behavior (`OD-M04-13`)

- **Reused Permissions (`Permission.java`, `RolePermissionCatalog.java` unmodified):**
  - Individual asset registration & quantity stock receipt: `Permission.ASSET_CATALOGUE_MANAGE`.
  - Inventory & stock reads (single object & collection): `Permission.ALLOCATION_READ`.
  - Zero new permissions (`INVENTORY_REGISTER`, `INVENTORY_READ`) or role-catalog mutations were introduced.
- **Central Pool Intake vs. Collection Read Isolation:**
  - `AuthorizationService.authorizeCentralPoolIntake(principal, categoryId, targetEntityType, targetEntityId, requestId)` authorizes against `Permission.ASSET_CATALOGUE_MANAGE` with `ResourceScope.forInventory(null, categoryId)`. A department-restricted `AssetManager` without `categoryIds` matching `categoryId` fails with `403 FORBIDDEN` + denial audit; an `INSTITUTION_WIDE` or category-authorized `AssetManager` is allowed to perform Central Pool intake.
  - `AuthorizationService.authorizeInventoryRead(principal, responsibleDepartmentId, categoryId, individualCustodianUserId, ...)` authorizes single-item reads against `Permission.ALLOCATION_READ` with the object's department, category, and custodian IDs.
  - `AuthorizationService.authorizeInventoryCollectionQuery(principal, requestedDepartmentId, requestedCategoryId, centralPoolOnly, ...)` returns `InventoryCollectionScope` **without** relying on `ResourceScope.forCollectionQuery()`:
    - Validates `centralPoolOnly=true` cannot be combined with `requestedDepartmentId != null` (`400 VALIDATION_ERROR`).
    - Rejects `centralPoolOnly=true` with `403 FORBIDDEN` (+ `AUTHORIZATION_DENIED` audit) unless the caller holds `GLOBAL`/`INSTITUTION_WIDE` scope or non-empty `allowedCategoryIds` matching any `requestedCategoryId`.
    - Rejects explicit `requestedDepartmentId` / `requestedCategoryId` filters outside the caller's authorized scope (`403 FORBIDDEN`).
  - `InventoryCollectionScope.appendSqlPredicate(departmentColumn, categoryColumn, custodianColumn, params)` builds parameterized SQL `WHERE` fragments:
    - `GLOBAL` / `INSTITUTION_WIDE` -> `"1 = 1"`.
    - Restricted `department`-only caller (`allowedCategoryIds` empty) -> `"dept_col IN (?)"`, which naturally evaluates to false for Central Pool (`dept_col IS NULL`) rows in SQL.
    - Category-restricted / mixed `AssetManager` -> `"dept_col IN (...) OR cat_col IN (...)"` (never exposes unrelated Central Pool categories).
    - `AssetCustodian` (`ASSIGNED_USER`) -> `"custodian_col = ?"`.

---

## 4. M01 Files Changed & Tests Verified

- **Files Changed / Added:**
  - Added `iams-server/src/main/java/et/edu/dbu/iams/server/authorization/InventoryCollectionScope.java`.
  - Modified `iams-server/src/main/java/et/edu/dbu/iams/server/authorization/AuthorizationService.java` (added `authorizeCentralPoolIntake`, `authorizeInventoryRead`, `authorizeInventoryCollectionQuery`, `denyCollectionQuery`, `isInstitutionWideValid`, `isRestrictedScopeValid`).
  - Modified `iams-server/src/test/java/et/edu/dbu/iams/server/authorization/AuthorizationServiceTest.java` (added `odM0413CentralPoolIntakeVsCollectionQueryScopePreventsUnrestrictedCentralPoolLeakage`).
  - Modified `iams-server/src/test/java/et/edu/dbu/iams/server/M01SecurityAndGovernanceIT.java` (added `@Order(9) inventoryCollectionScopeEnforcesCentralPoolAndDepartmentBoundariesInSql` + FK drop-order fix in `dropAllTestTables`).
- **Verification:**
  - `AuthorizationServiceTest`: **5/5 passed** (`odM0413...` + existing 4 tests).
  - `M01SecurityAndGovernanceIT`: **9/9 passed** against MySQL 8.0.44 (`@Order(9)` executes parameterized SQL queries against fixture table `it_scope_fixture` verifying that an `INSTITUTION_WIDE` manager sees Central Pool rows, a department-only manager sees only department rows and gets `0` Central Pool rows + `403` on `centralPoolOnly=true`, a category-scoped manager is restricted by `category_id` in Central Pool, a `DEPARTMENT_SUPERVISOR` sees only `OWN_DEPARTMENT`, and an `ASSET_CUSTODIAN` sees only `ASSIGNED_USER`).

---

## 5. M02 Archive Guard Status, SQL/Index Evidence & Test Coverage

- **Ownership & Integration:**
  - M02 owns `LocationInventoryReferenceQuery` (`iams-server/src/main/java/et/edu/dbu/iams/server/integration/LocationInventoryReferenceQuery.java`), returning `boolean hasActiveInventory(Connection connection, long locationId)`.
  - `LocationService.archiveLocation` (`iams-server/src/main/java/et/edu/dbu/iams/server/organization/LocationService.java`) acquires:
    1. `location_hierarchy_lock` (`locationRepository.lockHierarchySingleton(connection)`),
    2. target `location (FOR UPDATE)` (`locationRepository.lockByIdForUpdate`),
    3. active status & `countActiveDescendants(connection, locationId)`,
    4. `inventoryReferenceQuery.hasActiveInventory(connection, locationId)` on the exact same `Connection`, throwing `ApiException(409, ApiErrorCodes.CONFLICT, "Cannot archive location while active inventory references it.", Map.of("locationId", locationId))` if `true`.
  - Wired in `ServerServices.java` using `DefaultLocationInventoryReferenceQuery`:
    - When neither `quantity_stock_bucket` nor `individual_asset` exists (pre-M04 schema), returns `false`.
    - When only one table exists (partial initialization), fails closed with `503 SERVICE_UNAVAILABLE`.
    - When both M04 tables exist, runs indexed current reads (`FOR UPDATE`) in canonical hierarchy order:
      1. `SELECT 1 FROM quantity_stock_bucket WHERE location_id = ? AND on_hand_quantity > 0 LIMIT 1 FOR UPDATE`
      2. `SELECT 1 FROM individual_asset WHERE location_id = ? AND operational_state <> 'RETIRED' LIMIT 1 FOR UPDATE`
- **SQL / Index & `REPEATABLE READ` Evidence (`M02OrganizationAndLocationsIT` `@Order(8)`):**
  - Executed against MySQL 8.0.44 using isolated test fixture tables `it_loc_qsb_fixture (INDEX idx_qsb_location (location_id, on_hand_quantity))` and `it_loc_asset_fixture (INDEX idx_ind_asset_location (location_id, operational_state))`:
    - `EXPLAIN SELECT 1 FROM it_loc_qsb_fixture ... FOR UPDATE` reported `key = "idx_qsb_location"`.
    - `EXPLAIN SELECT 1 FROM it_loc_asset_fixture ... FOR UPDATE` reported `key = "idx_ind_asset_location"`.
    - Under `Connection.TRANSACTION_REPEATABLE_READ`, transaction `txA` took an earlier consistent-read snapshot (`COUNT(*) == 0`), transaction `txB` inserted & committed an active asset at that location, a non-locking `SELECT ... LIMIT 1` in `txA` still observed `0` rows (stale snapshot), while the `FOR UPDATE` current read detected the committed row (`true`), and `LocationService.archiveLocation` rejected archival with HTTP `409` (`CONFLICT`) when active bucket/asset fixture rows existed while permitting archive when only zero-on-hand buckets or `RETIRED` assets remained.
- **Remaining Deferred M04 Verification:** `DefaultLocationInventoryReferenceQuery` against real `V7` `quantity_stock_bucket` and `individual_asset` tables (and M04-provided `JdbcLocationInventoryReferenceQuery` if separated) can only be integration-tested after `V7` is implemented.

---

## 6. `V6` Status, Migration Ordering & Test Evidence

- **Migration Created:** `iams-server/src/main/resources/db/migration/V6__location_custodian_integration.sql`
  - Adds nullable `location_custodian_user_id`, `location_custodian_updated_at_utc`, `location_custodian_updated_by_user_id` to `location`.
  - Adds `idx_location_custodian`, `fk_location_custodian` (`REFERENCES user_account (user_id) ON DELETE RESTRICT`), `fk_location_custodian_updated_by` (`ON DELETE RESTRICT`), and `chk_location_custodian_type CHECK (location_custodian_user_id IS NULL OR location_type IN ('ROOM', 'STORAGE_AREA', 'OTHER'))`.
- **Sequencing:** `V1`–`V5` unmodified; `V6` follows `V5`; `DatabaseManager` keeps Flyway default `outOfOrder = false`; `V7` has not been created yet.
- **Contracts & Service Behavior:**
  - Added `AssignLocationCustodianRequest` and `LocationCustodianDto` in `iams-api-contracts` (leaving existing 14-arg `LocationDto` untouched to preserve existing M02 API compatibility).
  - `LocationsServlet` serves `GET /api/v1/locations/{id}/custodian` (`ORG_POLICY_READ`) and `PUT /api/v1/locations/{id}/custodian` (`ORG_POLICY_MANAGE` or `INSTITUTION_WIDE` `LOCATION_CUSTODIAN_CHANGE`, returning `405` on unsupported verbs).
  - `LocationService.assignLocationCustodian` enforces canonical lock order (`user_account FOR UPDATE` if custodian provided -> `location_hierarchy_lock` -> `location FOR UPDATE`), validates `ACTIVE` user with `ASSET_CUSTODIAN` role and custodian-eligible `location_type` (`ROOM`, `STORAGE_AREA`, `OTHER`), and writes `LOCATION_CUSTODIAN_UPDATED` audit events.
  - `LocationService.updateLocation` rejects changing `location_type` to non-eligible types (`SITE`, `BUILDING`, `FLOOR`) with `409 CONFLICT` while a Location Custodian is assigned.
- **Test Evidence:**
  - `MySqlFoundationIT`: **7/7 passed** (verifies clean Flyway `V1`–`V6` migration sequence and schema validity against MySQL 8.0.44).
  - `M02OrganizationAndLocationsIT`: **9/9 passed**, including `@Order(9) v6LocationCustodianSchemaConstraintsFksAndAuthorizationWorkEndToEnd` verifying `400` on non-custodian / non-eligible type, `403` on Department Supervisor, `200` + audit via `INSTITUTION_WIDE` Asset Manager, `409` on type change (`OTHER -> BUILDING`) with assigned custodian, MySQL enforcement of `chk_location_custodian_type` and `fk_location_custodian`, and clean custodian clearing (`200`).
  - **Note on Existing Test Teardown Fix:** Because `V6` adds `fk_location_custodian` (`location -> user_account`), `dropAllTestTables` in `M01SecurityAndGovernanceIT`, `M02OrganizationAndLocationsIT`, and `M03CatalogueAndAcquisitionsIT` was updated to drop `location_hierarchy_lock` and `location` before `user_account` (`MySqlFoundationIT` already uses `SET FOREIGN_KEY_CHECKS = 0`).

---

## 7. M03 Split-Phase Gateway Status, Contract, Flow & Test Evidence

- **Files Changed / Added:**
  - Added `iams-server/src/main/java/et/edu/dbu/iams/server/integration/PendingRegistrationAudit.java` (immutable record holding `modeLockedAudit`, `beforeRegistered`, `afterRegistered`, `received`, `expectedInventoryMode`).
  - Added `iams-server/src/main/java/et/edu/dbu/iams/server/integration/AcquisitionRegistrationConsumptionResult.java` (immutable provenance handle bound to `System.identityHashCode(connection)`, `actorUserId`, and `requestId`, guarded by an internal `AtomicBoolean appendConsumed` single-use token via package/gateway `consumeAppendToken(connection, actor, requestId)`).
  - Modified `iams-server/src/main/java/et/edu/dbu/iams/server/integration/AcquisitionRegistrationGateway.java` & `iams-server/src/main/java/et/edu/dbu/iams/server/acquisition/JdbcAcquisitionRegistrationGateway.java`:
    - **Phase 1 — `lockAndConsumeRegistrableQuantity(conn, lineId, expectedMode, delta, actor, requestId)`:** Locks `asset_type -> acquisition -> acquisition_line` in canonical order, validates existence/mode/received ceiling, updates `cumulative_registered_quantity` and `inventory_mode_locked`, and returns `AcquisitionRegistrationConsumptionResult` **without** writing `audit_log`.
    - **Phase 2 — `appendRegistrationAudits(conn, result, actor, requestId)`:** Verifies exact same `Connection` instance identity, non-blank matching `actorUserId` and `requestId`, and unconsumed token (`consumeAppendToken`), then exclusively constructs and appends `ASSET_TYPE_MODE_LOCKED` (if locked by this call) and `ACQUISITION_REGISTRATION_CONSUMED` via M03's `AuditWriter` on the same `Connection`.
- **Transaction Sequence Enforced for Future M04 Caller:**
  1. M04 authorization & request validation ->
  2. M04 sorted `location_id ASC FOR UPDATE` locks & `ACTIVE` checks ->
  3. M03 `lockAndConsumeRegistrableQuantity(...)` ->
  4. M04 provenance/mode checks ->
  5. M04 `individual_asset` / `quantity_stock_bucket` / `quantity_stock_ledger` writes ->
  6. M03 `appendRegistrationAudits(...)` ->
  7. M04 `AuditWriter.append(...)` ->
  8. Single outer `TransactionManager` commit (or atomic full rollback on any exception).
- **Test Evidence (`M03CatalogueAndAcquisitionsIT` — 10/10 passed):**
  - Updated existing IT helper `executeSplitPhaseRegistration(...)` to execute Phase 1 + Phase 2 in `services.transactionManager().executeInTransaction(...)`.
  - Added `@Order(10) splitPhaseRegistrationGatewayEnforcesDelayedAuditOwnershipContextAndAtomicRollback`:
    1. Proves Phase 1 updates M03 state while writing **zero** `audit_log` rows for `reqId` until Phase 2 runs, Phase 2 appends both `ASSET_TYPE_MODE_LOCKED` & `ACQUISITION_REGISTRATION_CONSUMED` with actor identity preserved, and a duplicate Phase 2 call fails (`IllegalStateException`).
    2. Proves Phase 2 rejects mismatched `actor`, mismatched `requestId`, and a different JDBC `Connection` (`IllegalStateException`).
    3. Proves a Phase-2 `AuditWriteException` rolls back the entire outer `TransactionManager` transaction (`cumulative_registered_quantity == 0`, `inventory_mode_locked == false`, zero `audit_log` rows for `reqIdFail`).

---

## 8. M04 Document Changes

Reconciled all five M04 design documents to match verified M01/M02/M03 coordination APIs without altering any Pass 3 design decisions or starting M04 implementation:
- `docs/m04-database-design.md`: Updated `V6` status as implemented & verified in M02 prior to planned `V7` (`outOfOrder = false`).
- `docs/m04-open-decisions.md`: Updated `OD-M04-08`, `OD-M04-09`, `OD-M04-10`, `OD-M04-13`, `OD-M04-15` to record implemented/verified coordination outcomes while gating M04 start on review/acceptance.
- `docs/m04-design-specification.md`: Updated header Baseline/Status, Section 2 (`Observed Implementation Realities`), Section 4.1 (split-phase gateway), and Section 4.2 (`LocationInventoryReferenceQuery`).
- `docs/m04-implementation-plan.md`: Updated prerequisite checklist in Slice 1 & servlet dependency note in Slice 4.
- `docs/m04-requirement-traceability.md`: Updated `NFR-SEC-02` row to reference `InventoryCollectionScope.appendSqlPredicate(...)` and `AuthorizationService.authorizeCentralPoolIntake` / `authorizeInventoryCollectionQuery`.

---

## 9. Full Test Suite Execution & Deviations

### Latest Clean Verification Run (Full Suite)
- **Command:** `$env:IAMS_IT_DB_URL = "jdbc:mysql://127.0.0.1:3307/iams_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"; $env:IAMS_IT_MIGRATION_PASSWORD = ...; $env:IAMS_IT_RUNTIME_PASSWORD = ...; .\mvnw.cmd clean verify -Pintegration-tests` against ephemeral MySQL `8.0.44`
- **Results (`exit 0`, zero failures, zero errors, zero skipped):**
  - `iams-api-contracts` (Surefire unit): **10 run**, 0 failed, 0 errors, 0 skipped (`ApiContractsSerializationTest` 3, `M02ContractsSerializationTest` 4, `M03ContractsSerializationTest` 3)
  - `iams-server` (Surefire unit): **38 run**, 0 failed, 0 errors, 0 skipped (`AuditEventTest` 5, `IdentityAndPasswordTest` 5, `AuthorizationServiceTest` 5, `M03ValidationTest` 3, `ServerConfigTest` 4, `LocationHierarchyPolicyTest` 2, `BackendWebInfrastructureTest` 5, `M01WebContractTest` 3, `M03WebContractTest` 3, `OrganizationWebContractTest` 3)
  - `iams-server` (Failsafe MySQL 8.0.44 ITs): **35 run**, 0 failed, 0 errors, 0 skipped (`M01SecurityAndGovernanceIT` 9, `M02OrganizationAndLocationsIT` 9, `M03CatalogueAndAcquisitionsIT` 10, `MySqlFoundationIT` 7)
  - `iams-desktop` (Surefire unit + JavaFX UI): **13 run**, 0 failed, 0 errors, 0 skipped (`DesktopConfigTest` 3, `IamsHttpClientTest` 3, `AuthAndSessionFlowTest` 2, `DesktopShellSmokeTest` 2, `M02OrganizationFlowTest` 2, `M03CatalogueAndAcquisitionsFlowTest` 1)
  - **Grand Total:** **96 run, 0 failures, 0 errors, 0 skipped.**

### Deviations & Honest Disclosures
1. **Unmodified Desktop UI Test Flake Observed Once Earlier:** During the run immediately preceding the final green build, pre-existing `iams-desktop` test `M02OrganizationFlowTest.organizationViewsExecuteDepartmentAndLocationCrudAndDisplayConflictsOverHttp` failed once at line 252 (race between `Thread.sleep(100)` and background `refreshDepartmentsAsync()` overwriting `feedbackLabel`). No `iams-desktop` files were touched; isolated re-run passed (`2/2`) and the subsequent clean `clean verify -Pintegration-tests` passed (`96/96`).
2. **Pre-M04 Fixture Substitution for Absent `V7` Tables:** Because M04 tables (`individual_asset`, `quantity_stock_bucket`) are not created in this pass, `M02OrganizationAndLocationsIT` `@Order(8)` proved index selection (`EXPLAIN`) and `REPEATABLE READ` current-read semantics using identically indexed fixture tables (`it_loc_qsb_fixture`, `it_loc_asset_fixture`), and `DefaultLocationInventoryReferenceQuery` guards pre-M04 runs via `information_schema.TABLES` until `V7` creates both M04 tables.
3. **Host OS Packaging:** No ZIP archive was produced in this pass per instructions; future M04 Linux ZIP packaging must be explicitly verified on Linux or disclosed if only packaged on Windows.

---

## 10. Remaining Blockers

1. **Formal Coordination Review & Owner Acceptance:** M01 (`OD-M04-13`), M02 (`LocationInventoryReferenceQuery` + `V6`), and M03 (split-phase `AcquisitionRegistrationGateway`) working-tree changes await independent review and commit/acceptance.
2. **M04-Owned Cross-Module Implementations (Execute Inside M04 Scope):**
   - `V7__inventory_state_and_stock_ledger.sql` & `02-grant-runtime-privileges.sql` updates.
   - `JdbcActiveCustodyQuery` replacing `FailClosedActiveCustodyQuery`.
   - `JdbcAssetTypeInventoryReferenceQuery` replacing `DefaultAssetTypeInventoryReferenceQuery`.
   - Live MySQL integration verification of `DefaultLocationInventoryReferenceQuery` / `JdbcLocationInventoryReferenceQuery` against real `V7` tables.

---

## 11. Historical M04 Authorization Gate & Superseded Kickoff Note

- **Historical State (2026-12-14 Coordination Pass):** M04 implementation was gated behind review of M01/M02/M03 coordination commits (`96/96` passing).
- **Current State:** M04 has now been **implemented, verified, and updated through the M04 Correction & Finalization Pass** (`docs/m04-implementation-report.md`). The pre-M04 kickoff prompt (`docs/prompts/M04-implementation-kickoff.md`) is **superseded**. **M04 is implemented, awaiting owner acceptance.**

---

## 12. Historical Pre-M04 Next Steps *(Superseded — Preserved for Record)*

1. Independently review the coordination diff (`M01`, `M02`/`V6`, `M03` gateway, and updated `docs/m04-*.md`) and commit the accepted coordination changes cleanly. *(Completed prior to M04.)*
2. Open a fresh conversation and paste `docs/prompts/M04-implementation-kickoff.md`. *(Completed; prompt now superseded.)*
3. Implement M04 Slices 1–5 with full MySQL 8.0+ and desktop verification. *(Completed + correction pass finalized; current status: **M04 implemented, awaiting owner acceptance** — see [m04-implementation-report.md](../m04-implementation-report.md).)*
