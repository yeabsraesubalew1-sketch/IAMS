# IAMS — M04 Implementation Plan
## Ordered Vertical Slices, Planned File Ownership, and Verification Strategy

**Module:** `M04 — Inventory State & Stock Ledger`  
**Phase:** Implemented + Correction & Finalization Pass Complete (**M04 Implemented, Awaiting Owner Acceptance**)  
**Baseline:** M00–M03 accepted/coordinated + `V7__inventory_state_and_stock_ledger.sql` (`V1`–`V7` active, `outOfOrder = false`)  
**Status Details:** All 5 M04 vertical slices and the M04 Correction & Finalization Pass (P1 `REPEATABLE READ` ledger reconciliation current-read fix, P1 active-location SPI invariant across `InventoryAssetLifecycleGateway` and `StockLedgerGateway`, P2 `long` pagination offset fix, and documentation reconciliation) are complete. See [m04-implementation-report.md](./m04-implementation-report.md).

---

## 1. Completed Vertical Slices & Finalization Pass

### Slice 1 — Prerequisites, Database Migration (`V7`) & Least-Privilege Grants *(Completed)*
- **Cross-Module Prerequisites (Implemented & Test-Verified):**
  1. **M02 `V6` Migration:** `V6__location_custodian_integration.sql` implemented and verified (`MySqlFoundationIT`, `M02OrganizationAndLocationsIT` `@Order(9)`); Flyway `outOfOrder` remains `false` (`OD-M04-09`).
  2. **M02 Archive Guard Coordination:** `LocationInventoryReferenceQuery` and `DefaultLocationInventoryReferenceQuery` integrated into `LocationService.archiveLocation` (`M02OrganizationAndLocationsIT` `@Order(8)`).
  3. **M03 Split-Phase Audit Coordination:** `AcquisitionRegistrationGateway` / `JdbcAcquisitionRegistrationGateway` split into `lockAndConsumeRegistrableQuantity` + `appendRegistrationAudits` (`M03CatalogueAndAcquisitionsIT` `@Order(10)`).
  4. **M01 Central Pool / Permission Coordination (`OD-M04-13`):** `AuthorizationService.authorizeCentralPoolIntake` / `authorizeInventoryRead` / `authorizeInventoryCollectionQuery` and `InventoryCollectionScope` implemented reusing `ASSET_CATALOGUE_MANAGE` and `ALLOCATION_READ` (`AuthorizationServiceTest`, `M01SecurityAndGovernanceIT` `@Order(9)`).
- **Create:** `iams-server/src/main/resources/db/migration/V7__inventory_state_and_stock_ledger.sql` (`individual_asset`, `quantity_stock_bucket`, `quantity_stock_ledger` with `chk_ind_asset_pool_consistency`, `chk_ind_asset_retired_clean`, movement-specific `CHECK` constraints, and `uk_individual_asset_tag_canonical`).
- **Modify:** `infrastructure/mysql/02-grant-runtime-privileges.sql` (`SELECT, INSERT, UPDATE` on `individual_asset` and `quantity_stock_bucket`; `SELECT, INSERT` only on `quantity_stock_ledger` for `iams_runtime` in `iams` and `iams_test`).
- **Verification:** Flyway `V1 -> ... -> V6 -> V7` check + MySQL IT verifying `CHECK` constraints (including `ALLOCATED` with `NULL` dept rejection, `UNALLOCATED` with non-`NULL` dept rejection, `RESERVED` with either, `RETIRED` invariants, and movement-type `CHECK`s) and `DELETE`/`UPDATE` privilege denials.

### Slice 2 — Shared Contracts (`iams-api-contracts`) *(Completed)*
- **Create (`et.edu.dbu.iams.contracts`):**
  - Enums: `OperationalState`, `AssetCondition`, `AllocationState`, `VerificationState`, `StockMovementType`, `AllocationEligibility`, `BorrowingEligibility`
  - DTOs & Requests: `DerivedAvailabilityDto`, `IndividualAssetDto`, `IndividualAssetListResponse`, `RegisterIndividualAssetItemRequest`, `RegisterIndividualAssetsRequest` (with `acquisitionId`, `acquisitionLineId`, `assetTypeId`, `items[]`), `RegisterIndividualAssetsResponse`, `QuantityStockBucketDto`, `QuantityStockBucketListResponse`, `StockLedgerEntryDto`, `StockLedgerListResponse`, `RecordStockReceiptRequest` (with `acquisitionId`, `acquisitionLineId`, `assetTypeId`, `locationId`, `quantityDelta`), `RecordStockReceiptResponse`
- **Verification:** Jackson unit tests verifying validation/presence semantics and zero non-contract dependencies.

### Slice 3 — Persistence, Canonical Tagging, Derived Availability & Cross-Module SPIs (`iams-server`) *(Completed + Hardened in Correction Pass)*
- **Create (`et.edu.dbu.iams.server.inventory`):**
  - `AssetTagNormalizer.java` (`^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`, trim + `toUpperCase(Locale.ROOT)`)
  - `IndividualAssetRecord.java`, `IndividualAssetRepository.java`
  - `QuantityStockBucketRecord.java`, `StockLedgerEntryRecord.java`, `QuantityStockRepository.java` (exclusive owner of bucket projection updates with `Math.addExact`, bucket `FOR UPDATE` locking, `SELECT ... FOR SHARE` ledger-to-projection reconciliation check, and stable `occurred_at_utc, ledger_entry_id` pagination)
  - `DerivedAvailabilityEvaluator.java` (SRS Table 2.2)
- **Create / Implement SPIs (`et.edu.dbu.iams.server.integration` & `inventory`):**
  - `JdbcActiveCustodyQuery.java` (`ORDER BY asset_id ASC FOR UPDATE`, replaces `FailClosedActiveCustodyQuery`)
  - `JdbcAssetTypeInventoryReferenceQuery.java` (checks `acquisition_line`, `individual_asset`, `quantity_stock_ledger`, replaces `DefaultAssetTypeInventoryReferenceQuery`)
  - `InventoryAssetLifecycleGateway.java` & `StockLedgerGateway.java` (internal transactional SPIs for M05–M10 enforcing all state/movement/paired-transfer conservation invariants in `bucket_id ASC` order)
  - `JdbcLocationInventoryReferenceQuery.java` (implements M02's `LocationInventoryReferenceQuery` using indexed `FOR UPDATE` current reads in canonical order: `quantity_stock_bucket (location_id = ? AND on_hand_quantity > 0)` then `individual_asset (location_id = ? AND operational_state <> 'RETIRED')`)
- **Verification:** Unit tests for `AssetTagNormalizer`, `DerivedAvailabilityEvaluator`, numeric overflow (`Math.addExact`), and MySQL ITs for `JdbcActiveCustodyQuery` and `JdbcAssetTypeInventoryReferenceQuery`.

### Slice 4 — Registration, Stock Receipt, Scoped Query Services & Servlets *(Completed + Hardened in Correction Pass)*
- **Create (`et.edu.dbu.iams.server.inventory`):**
  - `InventoryRegistrationService.java`: outer `TransactionManager` boundary; validates `acquisitionId`/`assetTypeId` match and authoritative `inventoryMode` (`INDIVIDUALLY_TRACKED` vs. `QUANTITY_TRACKED`) from locked M03 `AcquisitionLineProvenance` (failing before M04 writes on mismatch); collects distinct `locationId`s, sorts `location_id ASC`, locks/validates all `location` rows `FOR UPDATE` before any M04 writes; preserves original request-item ordering in responses; invokes M03 `appendRegistrationAudits(...)` strictly after M04 writes and before M04 `AuditEvent`s.
  - `InventoryQueryService.java`: SQL-level scope enforcement (`GLOBAL`, `INVENTORY_SCOPE`, `OWN_DEPARTMENT`, `ASSIGNED_USER`), explicit `403` on out-of-scope filters, paginated assets/buckets/ledger (`default 25`, `max 100`, `ledger_entry_id` tie-breaker).
- **Create (`et.edu.dbu.iams.server.servlet.inventory`):**
  - `InventoryAssetsServlet.java` (`/api/v1/inventory/assets*`)
  - `StockBucketsServlet.java` (`/api/v1/inventory/stock-buckets*`)
  - `StockReceiptsServlet.java` (`/api/v1/inventory/stock-receipts`)
- **Modify:** `ServerServices.java`, `web.xml` (reusing coordinated M01 `AuthorizationService` & `InventoryCollectionScope` methods; zero new `Permission` constants needed).
- **Verification:** Web contract tests + real MySQL 8.0+ ITs covering:
  1. Scenario B end-to-end;
  2. Duplicate-tag atomic rollback of M03 `cumulative_registered_quantity` & `inventory_mode_locked` + zero orphan M03/M04 audit rows;
  3. Authoritative inventory-mode mismatch rollback (`409` before any M04 writes, regardless of client-supplied fields);
  4. M02 archive `REPEATABLE READ` snapshot regression test: archive transaction establishes an earlier consistent-read snapshot, concurrent M04 registration commits against that location, and `LocationService.archiveLocation` still detects the committed inventory via `FOR UPDATE` current read and returns `409`;
  5. Concurrent multi-location batch registration test with two batches using deliberately reversed location ordering (`[L2, L1]` vs. `[L1, L2]`), verifying zero deadlocks and preserved response item order;
  6. Concurrent final-unit ceiling race, provenance mismatch (`409`), paired `TRANSFER` conservation & single-bucket rejection in `StockLedgerGateway`, scope isolation (`403` including department-restricted Central Pool collection isolation), and ledger pagination stability under equal timestamps.

### Slice 5 — Desktop Client Integration (`iams-desktop`) *(Completed)*
- **Modified:** `IamsHttpClient.java`, `MainShellController.java`.
- **Create (`et.edu.dbu.iams.desktop.ui`):** `InventoryViewPane.java` (searchable Individual Asset Register, Stock Buckets & Ledger viewer, Registration & Stock Receipt dialogs).
- **Verification:** `dependency:tree` confirming zero DB/JDBC/Servlet dependencies in `iams-desktop`; headless JavaFX UI flow tests (`M04InventoryFlowTest`).

### Correction & Finalization Pass *(Completed — Awaiting Owner Acceptance)*
1. **P1 Ledger Reconciliation:** Replaced non-locking `SUM(...)` in `QuantityStockRepository.verifyProjectionMatchesLedger` with `SELECT ... FROM quantity_stock_ledger WHERE bucket_id = ? ORDER BY ledger_entry_id ASC FOR SHARE` (permitted under `SELECT, INSERT` least-privilege grants, executed after ledger `INSERT` before bucket `UPDATE`) + `Math.addExact`, eliminating `REPEATABLE READ` stale-snapshot false positives and cross-bucket gap-lock deadlocks while preserving bucket-first locking and `BIGINT` exact summation.
2. **P1 Active-Location, Actor-Status & M01/M04 Parent-to-Child SPI Lock Ordering:** Updated `InventoryAssetLifecycleGateway` (adding `lockDependenciesAndAssetsForUpdate` + `AssetLockRequest` with explicit `actingUserIds` while preserving `lockAssetsForUpdate` and `lockActiveLocationsAndAssetsForUpdate`) / `JdbcInventoryAssetLifecycleGateway` and `JdbcStockLedgerGateway` so `updateAssetState` and pre-lock methods execute non-locking pre-reads first, then lock distinct parent rows in strict canonical order (`user_account ASC -> location ASC -> department ASC -> individual_asset ASC`, and `location ASC -> bucket ASC -> ledger` for stock), validate under row locks that acting users (`updatedByUserId` / `actingUserIds`) are `ACTIVE` (`403 FORBIDDEN` if deactivated), verify pre-read parent dependencies against locked assets, validate `ACTIVE` custodians (`409`), locations (`409`), and departments (`409`), and prevent M01 deactivation vs. M04 mutation deadlocks.
3. **P2 Pagination Offset Overflow:** Switched offset calculation in `IndividualAssetRepository.searchDtos`, `QuantityStockRepository.searchBucketDtos`, and `QuantityStockRepository.findLedgerByBucketId` to `long offset = (long) page * (long) size` bound via `PreparedStatement.setLong(...)`.
4. **Documentation Reconciliation & Packaging:** Reconciled M04/coordination docs, authored [m04-implementation-report.md](./m04-implementation-report.md), re-ran `mvnw clean verify -Pintegration-tests` against MySQL 8.0.44, and verified the updated clean archive. **M04 is implemented, awaiting owner acceptance.**
