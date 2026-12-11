# IAMS — M03 Implementation Readiness & Verification Evidence Record

**Module:** `M03 — Asset Catalogue & Acquisition Management`  
**Release:** `1.0.0-SNAPSHOT` (`Release 1.0`)  
**Institution:** Debre Berhan University  
**Date:** 2026-12-09  
**Readiness Status:** **Implementation Complete — Ready for Independent Review** *(This document records implementation and verification evidence; formal acceptance authority rests solely with the project owner and independent reviewer.)*

---

## 1. Implementation Summary (`OD-M03-01`–`OD-M03-07`)

M03 delivers all 7 ordered vertical slices against the accepted M00–M02 baseline (`V1`–`V3` unmodified, `V6` reserved):

1. **Migrations & Least-Privilege Grants (`OD-M03-01`):**
   - `iams-server/src/main/resources/db/migration/V4__asset_catalogue_and_acquisitions.sql` (`asset_category`, `asset_type`, `acquisition_code_sequence`, `acquisition`, `acquisition_line`, `acquisition_delivery`, `acquisition_correction_note`).
   - `iams-server/src/main/resources/db/migration/V5__inventory_scope_category_integration.sql` (`asset_manager_scope_category`).
   - `infrastructure/mysql/02-grant-runtime-privileges.sql`: `SELECT, INSERT, UPDATE` on M03 mutable tables, `SELECT, INSERT` only on `acquisition_delivery`, and `SELECT, INSERT, DELETE` on `asset_manager_scope_category` for `iams_runtime`.
2. **Shared Contracts (`iams-api-contracts`):**
   - Enums: `InventoryMode`, `AcquisitionType`, `CorrectionType`, `CorrectionStatus`.
   - Catalogue DTOs/requests (`AssetCategoryDto`, `AssetCategoryListResponse`, `CreateAssetCategoryRequest`, presence-aware `UpdateAssetCategoryRequest`, `AssetTypeDto`, `AssetTypeListResponse`, `CreateAssetTypeRequest`, presence-aware `UpdateAssetTypeRequest`).
   - Acquisition/delivery/correction DTOs/requests (`AcquisitionSummaryDto`, `AcquisitionSummaryListResponse`, `AcquisitionDetailDto`, `AcquisitionLineDto`, `AcquisitionDeliveryDto`, `CreateAcquisitionRequest`, `CreateAcquisitionLineRequest`, presence-aware protected-field `PatchAcquisitionRequest` and `PatchAcquisitionLineRequest`, `RecordDeliveryRequest`, `CorrectionNoteDto`, `CorrectionNoteListResponse`, `CreateDateCorrectionRequest`, `CreateLineCorrectionRequest`, `ApproveCorrectionRequest`, `RejectCorrectionRequest`).
3. **Asset Catalogue & M01 V5 Category-Scope Integration (`OD-M03-02`, `OD-M03-03`, `OD-M03-04`, `OD-M03-06`):**
   - `JdbcAssetCategoryDirectory` + `UserInventoryScopeRepository` (`asset_manager_scope_category` persistence).
   - `AssetCategoryService`, `AssetTypeService`, `CategoriesServlet` (`/api/v1/catalogue/categories*`), `AssetTypesServlet` (`/api/v1/catalogue/types*`).
   - Top-level category creation restricted to `INSTITUTION_WIDE` (`403` for `RESTRICTED`), optional `manufacturer`/`model` (`NULL` with `""`-coalesced uniqueness), `QUANTITY_TRACKED` policy enforcement (`400` + `chk_asset_type_quantity_flags`), and permanent `inventoryModeLocked` checking via `AssetTypeInventoryReferenceQuery`.
4. **Multi-Line Acquisitions, Partial Deliveries & M03/M04 Gateway (`OD-M03-05`, `OD-M03-06`, `FR-ACQ-01`–`FR-ACQ-03`):**
   - `AcquisitionService`, `AcquisitionRepository`, `AcquisitionsServlet` (`/api/v1/acquisitions*`).
   - Atomic `ACQ-<YYYY>-<NNNN>` generation via row-locked `acquisition_code_sequence` or validated manual uppercase codes (`409` on duplicate).
   - `FailClosedProvisionRequestLineDirectory` (`503 SERVICE_UNAVAILABLE` pre-M06) via `ProvisionRequestLineDirectory` SPI.
   - `JdbcAcquisitionRegistrationGateway` implementing `AcquisitionRegistrationGateway` inside M04's `TransactionManager` transaction (`1. asset_type -> 2. acquisition -> 3. acquisition_line`), locking `inventory_mode_locked = 1`, enforcing `cumulative_registered_quantity <= cumulative_received_quantity`, and auditing M03 provenance without evaluating M04 RBAC.
5. **Correction Workflows & Direct `PATCH` Protection (`OD-M03-07`, `FR-ACQ-04`):**
   - `CorrectionAdjustmentService`, `CorrectionNoteRepository`, `AcquisitionCorrectionsServlet` (`/api/v1/acquisition-corrections*`).
   - Direct `PATCH` on protected fields returns deterministic `409 CONFLICT` (`notes`/`lineNotes` remain mutable).
   - `COST_CORRECTION` requires `INSTITUTIONAL_ADMINISTRATOR` (`ACQUISITION_COST_CORRECTION_APPROVE` + SoD `!= Submitter`) and enforces single pending note per line + stale-baseline guard (`409`).
   - `RECEIVED_QUANTITY_CORRECTION` (`newReceived >= registered`) and `DATE_CORRECTION` apply atomically as audited `ASSET_MANAGER` operations while preserving `original_*` and `acquisition_delivery` dates.
6. **Desktop Client Integration (`iams-desktop`):**
   - `IamsHttpClient`, `MainShellController` (`NAV_CATALOGUE_ID`, `NAV_ACQUISITIONS_ID`), `CatalogueViewPane`, and `AcquisitionsViewPane` over async HTTP/JSON with zero DB/JDBC/Servlet dependencies.

---

## 2. Verification Executed & Observed Results

### 2.0 Correction Passes History
- **Implementation Lock Correction (Pass 1):** Audited all `SELECT ... FOR UPDATE` queries in M03 repositories (`AssetTypeRepository`, `AcquisitionRepository`, `CorrectionNoteRepository`), eliminated unintended joined-row locks by separating base-table `FOR UPDATE` locks from non-locking projection lookups, reconciled `AcquisitionService` and `CorrectionAdjustmentService` with the canonical lock hierarchy, and added `@Order(8)` barrier-synchronized concurrency tests. Verified in **Previous Verification Run** (`90/90` tests passed).
- **Final Verification Correction (Pass 2):** Aligned `docs/m03-design-specification.md` Sections 3.3 and 4.2 per-operation lock sequences with the implementation, renamed `@Order(8)` explicitly as a barrier-synchronized concurrency test, and added `@Order(9) controlledLockStageInterleavingPreventsDeadlockAndCategoryScopeBypass` using explicit InnoDB row locks and `FOR UPDATE NOWAIT` probes.

### 2.1 Previous Verification Run (Post Implementation Lock Correction — `90/90`)
- **Command:** `.\mvnw.cmd clean verify -Pintegration-tests` against MySQL `8.0.44` (`127.0.0.1:3307`)
- **Previous Result:** **Exit code `0` (`BUILD SUCCESS`) — 90 total tests run (60 unit/contract/desktop + 30 MySQL ITs), 90 passed, 0 failed, 0 errors, 0 skipped** (`M03CatalogueAndAcquisitionsIT` had 8/8 tests).

### 2.2 Current Verification Run (Post Final Verification Correction — `91/91`)
- **Environment:** Ephemeral local MySQL Community Server `8.0.44` (`127.0.0.1:3307`, `--character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci --default-storage-engine=InnoDB --default-time-zone=+00:00 --log-bin-trust-function-creators=1`), initialized via `01-init-schemas-and-migrator.sql`, migrated with `MigrationRunner` (`V1 -> V2 -> V3 -> V4 -> V5`, `migrationsExecuted=5`, `targetSchemaVersion=5` on both `iams` and `iams_test`), and granted via `02-grant-runtime-privileges.sql`.
- **Command:** `.\mvnw.cmd clean verify -Pintegration-tests`
- **Result:** **Exit code `0` (`BUILD SUCCESS`) — 91 total tests run (60 unit/contract/desktop + 31 MySQL ITs), 91 passed, 0 failed, 0 errors, 0 skipped**:
  - `iams-api-contracts` (**10/10 passed**): `ApiContractsSerializationTest` (3/3), `M02ContractsSerializationTest` (4/4), `M03ContractsSerializationTest` (3/3).
  - `iams-server` unit tests (**37/37 passed**): `AuditEventTest` (5/5), `IdentityAndPasswordTest` (5/5), `AuthorizationServiceTest` (4/4), `M03ValidationTest` (3/3), `ServerConfigTest` (4/4), `LocationHierarchyPolicyTest` (2/2), `BackendWebInfrastructureTest` (5/5), `M01WebContractTest` (3/3), `M03WebContractTest` (3/3), `OrganizationWebContractTest` (3/3).
  - `iams-server` MySQL 8.0.44 integration tests (**31/31 passed**):
    - `M01SecurityAndGovernanceIT` (**8/8 passed**)
    - `M02OrganizationAndLocationsIT` (**7/7 passed**)
    - `M03CatalogueAndAcquisitionsIT` (**9/9 passed** — migration `V1..V5` & `V6` absence, least-privilege `DELETE`/`UPDATE` blocks, `OD-M03-02`/`03`/`05`/`06`/`07`, M01 `V5` category-scope regression, 8-thread concurrent `ACQ-2026-NNNN` generation, manual collision `409`, multi-line rollback, `OPENING_INVENTORY` & delivery-date rules, `503` fail-closed + stub M06 provision link, `AcquisitionRegistrationGateway` ceiling concurrency & M04 rollback atomicity, concurrent mode-flip vs. registration race, concurrent cost-approval + delivery + registration deadlock freedom, `PATCH` `409`, Admin SoD `403`, duplicate pending & stale baseline `409`, `@Order(8)` barrier-synchronized 4-way/3-way/2-way concurrency, and `@Order(9)` controlled InnoDB lock-stage interleaving with `FOR UPDATE NOWAIT` verification across gateway vs. asset-type mode flip vs. delivery, category move vs. restricted delivery `409`, and cancel vs. approve)
    - `MySqlFoundationIT` (**7/7 passed**)
  - `iams-desktop` (**13/13 passed**): `DesktopConfigTest` (3/3), `IamsHttpClientTest` (3/3), `AuthAndSessionFlowTest` (2/2), `DesktopShellSmokeTest` (2/2), `M02OrganizationFlowTest` (2/2), `M03CatalogueAndAcquisitionsFlowTest` (1/1).

### 2.3 Desktop Dependency Isolation Verification
- **Command:** `./mvnw.cmd -pl iams-desktop dependency:tree "-Dincludes=com.mysql,com.zaxxer,org.flywaydb,jakarta.servlet"`
- **Result:** **Exit code `0` (`BUILD SUCCESS`)** — zero MySQL, HikariCP, Flyway, or Jakarta Servlet dependencies in `iams-desktop`.

---

## 3. Verification Not Executed

- **Live Apache Tomcat 10.1 Container Deployment:** Not started in this session (`CATALINA_HOME` not launched); Servlet/filter/auth chains were exercised through `ServletTestHarness` against real MySQL 8.0.44 in integration tests and JavaFX views were exercised in headless UI tests against a local `HttpServer`.
