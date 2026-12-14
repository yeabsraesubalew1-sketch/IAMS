# IAMS — M04 Implementation & Finalization Report
## Module `M04 — Inventory State & Stock Ledger` (Including Correction & Finalization Pass)

**Status:** **M04 implemented, awaiting owner acceptance**  
**Baseline:** M00–M03 accepted/coordinated + `V7__inventory_state_and_stock_ledger.sql` (`V1`–`V6` preserved unmodified; Flyway sequential migration at `v7`, `outOfOrder=false` default)  
**Target Environment Preserved:** Java 21, JavaFX 21, Jakarta Servlet 6 (Tomcat 10.1 WAR), MySQL 8.0+ (`InnoDB`, `utf8mb4`, `utf8mb4_unicode_ci`, UTC `DATETIME(6)`), HikariCP, Flyway.

> [!NOTE]
> No M04 acceptance record has been created. Formal acceptance remains the project owner's decision, and no M05+ work has been started.

---

## 1. Executive Summary

All 5 M04 vertical slices (`V7` schema & grants, `iams-api-contracts` DTOs/enums, `iams-server` repositories/services/servlets & M01–M10 SPIs, `iams-desktop` inventory UI, and full MySQL 8.0+ / JavaFX verification) plus the **M04 Correction & Finalization Pass** are complete:

1. **P1 Stale-Snapshot Ledger Reconciliation Fixed:** Replaced non-locking `SUM(...)` in `QuantityStockRepository.verifyProjectionMatchesLedger(...)` with an InnoDB locking current read (`SELECT quantity_delta, reserved_delta FROM quantity_stock_ledger WHERE bucket_id = ? ORDER BY ledger_entry_id ASC FOR SHARE`, permitted under `iams_runtime`'s append-only `SELECT, INSERT` grant), executed after ledger `INSERT` and before `UPDATE quantity_stock_bucket` using exact `Math.addExact(long, long)` (`BIGINT`) aggregation.
2. **P1 Active-Location, Actor-Status & M01/M04 Parent-to-Child SPI Lock Ordering:** Hardened `InventoryAssetLifecycleGateway` (adding `lockDependenciesAndAssetsForUpdate` + `AssetLockRequest` with explicit `actingUserIds` while preserving `lockAssetsForUpdate` and `lockActiveLocationsAndAssetsForUpdate`) / `JdbcInventoryAssetLifecycleGateway` and `JdbcStockLedgerGateway` to perform non-locking pre-reads first, then lock distinct parent rows in strict canonical hierarchy order (`user_account ASC -> location ASC -> department ASC -> individual_asset ASC`, and `location ASC -> quantity_stock_bucket ASC -> quantity_stock_ledger` for stock), verify pre-read parent dependencies match locked rows, validate under row locks that acting users (`updatedByUserId` / `actingUserIds`) are `AccountStatus.ACTIVE` (`403 FORBIDDEN` if deactivated, distinct from `409 CONFLICT` on inactive target custodians), enforce `ACTIVE` target custodians (`409`), locations (`409`), and departments (`409`), and eliminate M01 account deactivation vs. M04 asset mutation deadlocks without touching M02's `location_hierarchy_lock`.
3. **P2 Pagination Offset Overflow Fixed:** Converted `offset = page * size` multiplication to `long offset = (long) page * (long) size` bound via `PreparedStatement.setLong(...)` across `IndividualAssetRepository.searchDtos(...)`, `QuantityStockRepository.searchBucketDtos(...)`, and `QuantityStockRepository.findLedgerByBucketId(...)`.
4. **Documentation Reconciled:** Updated all 7 M04/coordination design, plan, traceability, decision, and kickoff documents to distinguish historical coordination snapshots from completed M04 status, mark `docs/prompts/M04-implementation-kickoff.md` superseded, and align global lock ordering, active-actor checks, & SPI JavaDoc.
5. **Verified Passing (`116/116`):** `mvnw clean verify -Pintegration-tests` against MySQL `8.0.44` passed with **0 failures, 0 errors, 0 skipped**.

---

## 2. Implemented Modules & Files

### 2.1 Database Migration & Grants
- `iams-server/src/main/resources/db/migration/V7__inventory_state_and_stock_ledger.sql` (`individual_asset`, `quantity_stock_bucket`, `quantity_stock_ledger` with `CHECK` constraints, `uk_individual_asset_tag_canonical`, `department_scope_key` generated column, and `uk_qsb_identity`).
- `infrastructure/mysql/02-grant-runtime-privileges.sql` (`SELECT, INSERT, UPDATE` on `individual_asset` and `quantity_stock_bucket`; `SELECT, INSERT` only on `quantity_stock_ledger` in both `iams` and `iams_test`).
- `V1`–`V6` migrations verified untouched (`git diff 27160ce -- V1..V6` empty).

### 2.2 Shared Contracts (`iams-api-contracts`)
- **Enums (`et.edu.dbu.iams.contracts`):** `AllocationEligibility`, `AllocationState`, `AssetCondition`, `BorrowingEligibility`, `OperationalState`, `StockMovementType`, `VerificationState`.
- **DTOs & Payloads (`et.edu.dbu.iams.contracts`):** `DerivedAvailabilityDto`, `IndividualAssetDto`, `IndividualAssetListResponse`, `QuantityStockBucketDto`, `QuantityStockBucketListResponse`, `RecordStockReceiptRequest`, `RecordStockReceiptResponse`, `RegisterIndividualAssetItemRequest`, `RegisterIndividualAssetsRequest`, `RegisterIndividualAssetsResponse`, `StockLedgerEntryDto`, `StockLedgerListResponse`.
- **Unit Tests:** `M04ContractsSerializationTest`.

### 2.3 Server Persistence, Services, SPIs & Servlets (`iams-server`)
- **Domain & Persistence (`et.edu.dbu.iams.server.inventory`):** `AssetTagNormalizer`, `DerivedAvailabilityEvaluator`, `IndividualAssetRecord`, `IndividualAssetRepository`, `QuantityStockBucketRecord`, `StockLedgerEntryRecord`, `QuantityStockRepository`, `InventorySqlSupport`, `InventoryRegistrationService`, `InventoryQueryService`.
- **M01/M02/M03 Concrete SPI Implementations (`et.edu.dbu.iams.server.inventory`):** `JdbcActiveCustodyQuery`, `JdbcAssetTypeInventoryReferenceQuery`, `JdbcLocationInventoryReferenceQuery`.
- **M05–M10 SPI Boundaries (`et.edu.dbu.iams.server.integration` & `inventory`):** `InventoryAssetLifecycleGateway` / `JdbcInventoryAssetLifecycleGateway`, `StockLedgerGateway` / `JdbcStockLedgerGateway`.
- **Servlets & Wiring (`et.edu.dbu.iams.server.servlet.inventory` & `bootstrap`):** `InventoryAssetsServlet`, `StockBucketsServlet`, `StockReceiptsServlet`, `InventoryServletParams`, `ServerServices`, `iams-server/src/main/webapp/WEB-INF/web.xml`.
- **Server Tests:** `M04DomainLogicTest`, `M04WebContractTest`, `M04InventoryAndStockLedgerIT`.

### 2.4 Desktop Client (`iams-desktop`)
- `IamsHttpClient.java` (M04 HTTP/JSON registration, stock receipt, asset, stock-bucket, and ledger endpoints).
- `InventoryViewPane.java` & `MainShellController.java` (Individual Asset Register, Stock Buckets & Ledger viewer, Registration & Stock Receipt flows).
- `M04InventoryFlowTest.java`.

---

## 3. V7 Schema, Grants & M01/M02/M03 Integration Outcomes

- **V7 Tables (`V7__inventory_state_and_stock_ledger.sql`):**
  - `individual_asset`: enforces unique canonical tag (`uk_individual_asset_tag_canonical`), mandatory `asset_type_id`, `acquisition_line_id`, and `location_id` (`ON DELETE RESTRICT`), orthogonal dimensions (`operational_state`, `asset_condition`, `allocation_state`, `reviewer_hold_active`, `verification_state`), Central Pool vs allocated invariant (`chk_ind_asset_pool_consistency`), and terminal retirement invariant (`chk_ind_asset_retired_clean`). `DerivedAvailability` is never stored.
  - `quantity_stock_bucket`: `department_scope_key BIGINT GENERATED ALWAYS AS (COALESCE(responsible_department_id, 0)) STORED` with `UNIQUE KEY uk_qsb_identity (asset_type_id, location_id, department_scope_key)`, non-negative balance invariants (`on_hand_quantity >= 0`, `0 <= reserved_quantity <= on_hand_quantity`), and indexed `(location_id, on_hand_quantity)`.
  - `quantity_stock_ledger`: append-only movement log enforcing movement-specific `CHECK` constraints across all 7 `StockMovementType` values and `idx_qsl_bucket_occurred (bucket_id, occurred_at_utc, ledger_entry_id)`.
- **Least-Privilege Runtime Grants (`iams_runtime`):** `SELECT, INSERT, UPDATE` (no `DELETE`) on `individual_asset` and `quantity_stock_bucket`; `SELECT, INSERT` (no `UPDATE`, no `DELETE`) on `quantity_stock_ledger`.
- **M01 Integration (`OD-M04-13`):** Reuses `Permission.ASSET_CATALOGUE_MANAGE` for Central Pool intake and `Permission.ALLOCATION_READ` for reads; SQL collection scoping via `InventoryCollectionScope` isolates Central Pool rows (`responsible_department_id IS NULL`) from department-restricted callers. `JdbcActiveCustodyQuery` blocks custodian deactivation (`409`) when active non-retired custody exists.
- **M02 Integration (`OD-M04-08`, `V6`):** `JdbcLocationInventoryReferenceQuery` executes indexed `FOR UPDATE` current reads in `quantity_stock_bucket -> individual_asset` order inside `LocationService.archiveLocation`, detecting committed inventory even when the archive transaction held an earlier `REPEATABLE READ` snapshot while permitting archival when only `RETIRED` assets or zero-on-hand buckets exist.
- **M03 Integration (`OD-M04-10`):** `InventoryRegistrationService` owns the outer `TransactionManager` transaction, locks M03 provenance first via `AcquisitionRegistrationGateway.lockAndConsumeRegistrableQuantity`, enforces authoritative `inventoryMode` and provenance matching before M04 writes, invokes `appendRegistrationAudits` strictly after M04 writes and before M04 audit inserts, and wires `JdbcAssetTypeInventoryReferenceQuery` to protect `asset_type.inventory_mode`.

---

## 4. Locking, Transaction Behavior & Correction-Pass Fixes

### 4.1 Relative Global Lock Hierarchy
Each transaction preserves the top-down relative ordering of the lock classes it actually acquires (ascending ID sub-order within a class; unrelated earlier lock classes are not acquired, and M04 never acquires M02's `location_hierarchy_lock`):
1. `governance_lock` -> `user_account (ASC)` -> `asset_category` -> `asset_type` -> `acquisition_code_sequence` -> `acquisition` -> `acquisition_line` -> `acquisition_correction_note` -> `location_hierarchy_lock` *(M02 only)* -> `location (ASC)` -> `department (ASC)` -> `quantity_stock_bucket (ASC)` -> `individual_asset (ASC)` -> `quantity_stock_ledger (INSERT / FOR SHARE)` -> `audit_log (INSERT)`.

### 4.2 Correction-Pass Fixes & Regression Verification
1. **P1 Stale-Snapshot Stock Ledger Reconciliation (`QuantityStockRepository.verifyProjectionMatchesLedger`):**
   - **Root cause:** Non-locking `SELECT COALESCE(SUM(quantity_delta), 0), COALESCE(SUM(reserved_delta), 0) FROM quantity_stock_ledger WHERE bucket_id = ?` used a transaction's earlier `REPEATABLE READ` consistent snapshot (e.g., pinned earlier in M03 `findLineById`) even after locking the bucket row, risking false `409` projection-mismatch conflicts after another transaction committed to that bucket.
   - **Fix & MySQL 8.0 privilege analysis:** Under `iams_runtime`'s append-only `SELECT, INSERT` privilege on `quantity_stock_ledger`, MySQL 8.0 denies `SELECT ... FOR UPDATE` (which requires `UPDATE`/`DELETE`/`LOCK TABLES`), whereas `SELECT ... FOR SHARE` requires only `SELECT` and still performs an InnoDB **locking current read** observing all committed rows plus uncommitted writes of the current transaction. Inside `applyLockedBucketMovement`, the ledger row is inserted first (after `Math.addExact` and non-negative/unreserved bounds checks), followed immediately by `SELECT quantity_delta, reserved_delta FROM quantity_stock_ledger WHERE bucket_id = ? ORDER BY ledger_entry_id ASC FOR SHARE` accumulated with exact `Math.addExact(long, long)` (`BIGINT`) against `(newOnHand, newReserved)` before `UPDATE quantity_stock_bucket`. Inserting before `FOR SHARE` ensures no ledger `INSERT` holds a `FOR SHARE` gap lock, preventing cross-bucket tail/supremum gap-lock deadlocks while still rolling back atomically on any drift without silent repair.
   - **Regression Test (`M04InventoryAndStockLedgerIT` `@Order(9)`):** Deterministically pins Transaction B's `TRANSACTION_REPEATABLE_READ` snapshot with `CountDownLatch`, commits a concurrent `InventoryRegistrationService.recordStockReceipt` in Transaction A, confirms B's ordinary non-locking read still sees stale `4`, verifies B's locked `recordSingleBucketMovement` reconciles `4 + 6 = 10` without false conflict, applies `+3`, and asserts final bucket/ledger sums (`13`) across `3` rows.
2. **P1 Active-Location, Actor-Status & M01/M04 Parent-to-Child SPI Lock Ordering:**
   - **Root cause:** M01 `AccountLifecycleService.deactivateUser` locks `governance_lock -> user_account (FOR UPDATE) -> individual_asset (JdbcActiveCustodyQuery)`. M04 `JdbcInventoryAssetLifecycleGateway.updateAssetState` previously locked `location` and `individual_asset` before modifying FKs to `user_account` (`individual_custodian_user_id`, `updated_by_user_id`) and `department` (`responsible_department_id`), and even after adding user locking, did not verify under row locks that the acting user (`updatedByUserId` / `AssetLockRequest.actingUserIds`) remained `AccountStatus.ACTIVE`.
   - **Fix:** Added explicit `actingUserIds` to `InventoryAssetLifecycleGateway.AssetLockRequest` (distinguishing acting users from informational `userIds` and `targetCustodianUserIds` across `lockDependenciesAndAssetsForUpdate`, while keeping a 5-arg overload alongside `lockAssetsForUpdate` and `lockActiveLocationsAndAssetsForUpdate`), injected `UserAccountRepository` and `DepartmentRepository` into `JdbcInventoryAssetLifecycleGateway` (wired in `ServerServices`), added `IndividualAssetRepository.findLockHintsByAssetIds`, enforced canonical `user_account (user_id ASC) -> location (location_id ASC) -> department (department_id ASC) -> individual_asset (asset_id ASC)` locking using non-locking pre-reads first, validated under row locks that every acting user (`actingUserIds` / `updatedByUserId`) is `AccountStatus.ACTIVE` (`403 FORBIDDEN` if deactivated, prior to locking downstream tables), verified pre-read parent dependencies match locked rows (`409` on concurrent shift), and validated `AccountStatus.ACTIVE` (`409`) for assigned custodians plus `OrganizationStatus.ACTIVE` (`409`) for active/target locations and assigned departments.
   - **Regression Tests (`M04InventoryAndStockLedgerIT` `@Order(10)`, `@Order(12)`, & `@Order(13)`):**
     - `@Order(10)` verifies active-location SPI rejection (`409` + atomic rollback) on `InventoryAssetLifecycleGateway` and `StockLedgerGateway`, conserved active-to-active transfers, reversed location locking, and preserved M02 archive guard behavior.
     - `@Order(12)` verifies deterministic latch interleavings between real M01 `AccountLifecycleService.deactivateUser` and M04 `updateAssetState` / `lockDependenciesAndAssetsForUpdate` (in both arrival orders), 5 concurrent `CyclicBarrier(2)` M01-vs-M04 races proving mutual-exclusion serializability with zero deadlocks, rejection + atomic rollback on deactivated custodian and archived department assignments (`409`), and concurrent `CyclicBarrier(2)` reversed `user_id`, `location_id`, `department_id`, and `asset_id` locking.
     - `@Order(13)` verifies deterministic actor-status enforcement: (1) M01 deactivating a pre-authenticated actor before M04 acquires the actor lock (`403 FORBIDDEN`, asset unchanged), (2) M04 locking the active actor first and committing before M01 deactivation completes (`asset` updated, actor then deactivated), (3) direct `updateAssetState` with deactivated `updatedByUserId` (`403 FORBIDDEN` + rollback), and (4) `lockDependenciesAndAssetsForUpdate` with deactivated `actingUserIds` (`403 FORBIDDEN` before downstream location/department/asset locks).
3. **P2 Pagination Offset Overflow:**
   - **Fix:** Updated `IndividualAssetRepository.searchDtos`, `QuantityStockRepository.searchBucketDtos`, and `QuantityStockRepository.findLedgerByBucketId` to compute `long offset = (long) page * (long) size` and bind via `stmt.setLong(...)` (keeping `default 25`, `max 100`, deterministic ordering).
   - **Regression Test (`M04InventoryAndStockLedgerIT` `@Order(11)`):** Verifies `page=100000000&size=25` (exceeding 32-bit `Integer.MAX_VALUE`), `page=0`, page boundaries, empty results, `size=101` (`400`), and `page=-1` (`400`) across all three endpoints.

---

## 5. Verification Results (Latest Post-Fix Run)

### 5.1 Full Clean Suite (`mvnw clean verify -Pintegration-tests` vs. MySQL `8.0.44`)
- **Flyway Migration Check (`MigrationRunner`):** Validated and applied `V1`–`V7` cleanly in order on both `iams` (`now at version v7`) and `iams_test` (`now at version v7`).
- **`iams-api-contracts` (Surefire):** **13 run**, 0 failures, 0 errors, 0 skipped (`ApiContractsSerializationTest` 3, `M02ContractsSerializationTest` 4, `M03ContractsSerializationTest` 3, `M04ContractsSerializationTest` 3).
- **`iams-server` Unit (Surefire):** **42 run**, 0 failures, 0 errors, 0 skipped (`AuditEventTest` 5, `IdentityAndPasswordTest` 5, `AuthorizationServiceTest` 5, `M03ValidationTest` 3, `ServerConfigTest` 4, `M04DomainLogicTest` 2, `LocationHierarchyPolicyTest` 2, `BackendWebInfrastructureTest` 5, `M01WebContractTest` 3, `M03WebContractTest` 3, `M04WebContractTest` 2, `OrganizationWebContractTest` 3).
- **`iams-server` Integration (Failsafe / MySQL 8.0.44):** **47 run**, 0 failures, 0 errors, 0 skipped (`M01SecurityAndGovernanceIT` 9, `M02OrganizationAndLocationsIT` 9, `M03CatalogueAndAcquisitionsIT` 10, `M04InventoryAndStockLedgerIT` 12, `MySqlFoundationIT` 7).
- **`iams-desktop` (Surefire + JavaFX UI):** **14 run**, 0 failures, 0 errors, 0 skipped (`DesktopConfigTest` 3, `IamsHttpClientTest` 3, `AuthAndSessionFlowTest` 2, `DesktopShellSmokeTest` 2, `M02OrganizationFlowTest` 2, `M03CatalogueAndAcquisitionsFlowTest` 1, `M04InventoryFlowTest` 1), run with `-Djavafx.cachedir=target/openjfx-cache`.
- **Total:** **116 tests run, 0 failures, 0 errors, 0 skipped.**

### 5.2 Desktop Dependency Isolation
Command: `.\mvnw.cmd -pl iams-desktop -am dependency:tree "-Dincludes=com.mysql,com.zaxxer,org.flywaydb,jakarta.servlet"`  
Result: Exited `0` (`BUILD SUCCESS`) with zero matching artifacts in `iams-desktop`.

---

## 6. Known Limitations & Archive Packaging

- **Live Tomcat WAR Deployment:** The server suite ran all servlets/filters against real MySQL `8.0.44` via in-process `ServletTestHarness`, and desktop tests ran headless against local HTTP test servers; an interactive Tomcat 10.1 WAR deployment + live JavaFX client click-through was not part of the automated finalization run.
- **Full-Project Archive (`IAMS-M04-Full-Project.zip`):** Packaged cleanly after this report with forward-slash paths, `mvnw` set to Unix mode `100755` with LF line endings, excluding `.git`, `target`, IDE caches, `.env`, logs, and archives (while keeping `.env.example`, source, docs, wrapper, and migrations). Platform-specific ZIP integrity and Linux tool verification results are reported verbatim in the accompanying final delivery response.

---

**Final Status:** **M04 implemented, awaiting owner acceptance.**
