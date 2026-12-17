# IAMS — M04 Acceptance Record

**Module:** `M04 — Inventory State & Stock Ledger`  
**Formal Status:** **ACCEPTED**  
**Acceptance Date:** 2026-12-16  
**Baseline Release:** `1.0.0-SNAPSHOT` (Release 1.0 — M00–M04 Accepted Baseline)

---

## 1. Acceptance Decision

Following completion of the M04 Correction & Finalization Pass, final review, and verification (`116/116` tests passing against MySQL `8.0.44`), **M04 — Inventory State & Stock Ledger** is formally **ACCEPTED** by the project owner as part of the immutable Release 1.0 baseline (`M00`–`M04`).

All M04 migrations, domain invariants, SPI contracts, security isolation rules, and test suites below are frozen and preserved unmodified. Subsequent module work (`M05+`) must consume M04 strictly through its documented integration boundaries and follow independent design review and cross-module coordination gates.

---

## 2. Accepted M04 Baseline Scope

Preserved unmodified baseline artifacts (see [m04-implementation-report.md](./m04-implementation-report.md) for complete file inventory):

- **Database Migration & Grants:**
  - `iams-server/src/main/resources/db/migration/V7__inventory_state_and_stock_ledger.sql` (`individual_asset`, `quantity_stock_bucket` with `department_scope_key`, append-only `quantity_stock_ledger`); `V1`–`V6` unmodified; Flyway `outOfOrder = false`.
  - `infrastructure/mysql/02-grant-runtime-privileges.sql`: `SELECT, INSERT, UPDATE` (no `DELETE`) on `individual_asset` and `quantity_stock_bucket`; `SELECT, INSERT` only on `quantity_stock_ledger` across `iams` and `iams_test`.
- **Shared Contracts (`iams-api-contracts`):**
  - Enums: `AllocationEligibility`, `AllocationState`, `AssetCondition`, `BorrowingEligibility`, `OperationalState`, `StockMovementType`, `VerificationState`.
  - DTOs & Payloads: `DerivedAvailabilityDto`, `IndividualAssetDto`, `IndividualAssetListResponse`, `QuantityStockBucketDto`, `QuantityStockBucketListResponse`, `RecordStockReceiptRequest`, `RecordStockReceiptResponse`, `RegisterIndividualAssetItemRequest`, `RegisterIndividualAssetsRequest`, `RegisterIndividualAssetsResponse`, `StockLedgerEntryDto`, `StockLedgerListResponse`.
- **Server Implementation (`iams-server`):**
  - Core inventory persistence, validation, and services: `AssetTagNormalizer`, `DerivedAvailabilityEvaluator`, `IndividualAssetRecord`, `IndividualAssetRepository`, `QuantityStockBucketRecord`, `StockLedgerEntryRecord`, `QuantityStockRepository`, `InventorySqlSupport`, `InventoryRegistrationService`, `InventoryQueryService`.
  - Concrete M01–M03 SPI implementations: `JdbcActiveCustodyQuery`, `JdbcAssetTypeInventoryReferenceQuery`, `JdbcLocationInventoryReferenceQuery`.
  - M05–M10 integration SPIs: `InventoryAssetLifecycleGateway` / `JdbcInventoryAssetLifecycleGateway` (including `AssetLockRequest` with explicit `actingUserIds`, under-lock active-actor `403 FORBIDDEN` checks, and `user_account ASC -> location ASC -> department ASC -> individual_asset ASC` lock ordering), `StockLedgerGateway` / `JdbcStockLedgerGateway` (bucket `FOR UPDATE`, paired `ALLOCATION`/`TRANSFER`/`RETURN` conservation, and `SELECT ... FOR SHARE` `BIGINT` ledger reconciliation).
  - Servlets & routing: `InventoryAssetsServlet`, `StockBucketsServlet`, `StockReceiptsServlet`, `InventoryServletParams`, wired in `ServerServices` and `web.xml`.
- **Desktop Client (`iams-desktop`):**
  - `IamsHttpClient`, `MainShellController`, and `InventoryViewPane` communicating strictly over HTTP/JSON with zero JDBC, MySQL, HikariCP, Flyway, or Servlet dependencies.

---

## 3. Verified Baseline Evidence

Captured from full clean suite `.\mvnw.cmd clean verify -Pintegration-tests "-Djavafx.cachedir=target/openjfx-cache"` against local MySQL `8.0.44` (Oracle JDK `21.0.11`, Maven Wrapper `3.9.6`):
- **Flyway:** Validated and applied `V1`–`V7` (`now at version v7`, `outOfOrder = false`).
- **Total Tests:** **116 run, 0 failures, 0 errors, 0 skipped**:
  - `iams-api-contracts`: **13/13 passed**
  - `iams-server` Unit: **42/42 passed**
  - `iams-server` MySQL `8.0.44` Integration: **47/47 passed** (`M01SecurityAndGovernanceIT` 9, `M02OrganizationAndLocationsIT` 9, `M03CatalogueAndAcquisitionsIT` 10, `M04InventoryAndStockLedgerIT` 12, `MySqlFoundationIT` 7)
  - `iams-desktop`: **14/14 passed**
- **Desktop Dependency Isolation:** Verified `BUILD SUCCESS` with zero `com.mysql`, `com.zaxxer`, `org.flywaydb`, or `jakarta.servlet` artifacts in `iams-desktop`.
- **Accepted Baseline Limitation:** Live interactive Apache Tomcat 10.1 WAR deployment click-through and native Linux Maven verification were not part of the automated Windows verification run (server endpoints exercised via `ServletTestHarness` against MySQL `8.0.44`).
