# IAMS — M03 Implementation Plan
## Ordered Vertical Slices, File Inventory, Concurrency Tests, and Migration Sequence

**Project:** Institutional Asset Management System (IAMS)  
**Module:** `M03 — Asset Catalogue & Acquisition Management`  
**Prerequisite Baseline:** Accepted M00 & M01 + Corrected M02 Baseline (`V1`–`V3` unmodified)  
**Execution Status:** Approved & Implemented (Slices 1–7 Executed; Implementation Lock Correction + Final Verification Correction Complete)

---

## 1. Execution Sequence Overview

Implementation proceeds in **7 ordered vertical slices**, adhering strictly to frozen decisions `OD-M03-01`–`OD-M03-07`, the **Global Lock Hierarchy**, **Delivery-Date Semantics**, **Immutability Enforcement**, and **M03/M04 Authorization Split**:

1. **Slice 1 — Database Migrations (`V4` & `V5`) and Runtime Least-Privilege Grants**
2. **Slice 2 — Shared Contracts (`iams-api-contracts`)**
3. **Slice 3 — Asset Catalogue Backend, M01 Category-Scope Integration (`V5`) & Catalogue API**
4. **Slice 4 — Multi-Line Acquisitions, Partial Deliveries, M03/M04 Provenance Gateway & Acquisitions API**
5. **Slice 5 — Correction Adjustment Notes, Institutional Admin Cost Approval + SoD & Direct `PATCH` Guard**
6. **Slice 6 — Desktop Client Integration (`iams-desktop`: `IamsHttpClient`, `CatalogueViewPane`, `AcquisitionsViewPane`)**
7. **Slice 7 — End-to-End Verification, MySQL Concurrency/Lock-Order/Privilege Integration Suite & Readiness Records**

---

## 2. Detailed Slice Breakdown

### Slice 1: Database Schema (`V4` & `V5`) and Runtime Grants
- **Create:**
  - `iams-server/src/main/resources/db/migration/V4__asset_catalogue_and_acquisitions.sql`
    (`asset_category`, `asset_type`, `acquisition_code_sequence`, `acquisition`, `acquisition_line`, `acquisition_delivery`, `acquisition_correction_note`)
  - `iams-server/src/main/resources/db/migration/V5__inventory_scope_category_integration.sql`
    (`asset_manager_scope_category`)
- **Modify:**
  - `infrastructure/mysql/02-grant-runtime-privileges.sql`: grant `SELECT, INSERT, UPDATE` on M03 mutable tables; `SELECT, INSERT` **only** on `acquisition_delivery`; `SELECT, INSERT, DELETE` on `asset_manager_scope_category` for `iams_runtime` in `iams` and `iams_test`.
- **Unmodified:** `V1`, `V2`, `V3`, and reserved slot `V6`.
- **Verification:** Flyway `V1 -> V2 -> V3 -> V4 -> V5` migration test on MySQL 8.0+; verify CHECK constraints (`chk_asset_type_quantity_flags`, `chk_acq_line_registered_ceiling`, `chk_acq_corr_target`, `chk_acq_corr_admin_rule`) and runtime privilege blocks (`DELETE` fails on all M03 tables; `UPDATE` fails on `acquisition_delivery`).

### Slice 2: Shared API Contracts (`iams-api-contracts`)
- **Create (`et.edu.dbu.iams.contracts`):**
  - Enums: `InventoryMode`, `AcquisitionType`, `CorrectionType`, `CorrectionStatus`
  - Catalogue contracts: `AssetCategoryDto`, `AssetCategoryListResponse`, `CreateAssetCategoryRequest`, `UpdateAssetCategoryRequest` (presence-aware), `AssetTypeDto`, `AssetTypeListResponse`, `CreateAssetTypeRequest`, `UpdateAssetTypeRequest` (presence-aware, optional `manufacturer`/`model`)
  - Acquisition & delivery contracts: `AcquisitionSummaryDto`, `AcquisitionSummaryListResponse`, `AcquisitionDetailDto`, `AcquisitionLineDto`, `AcquisitionDeliveryDto`, `CreateAcquisitionRequest`, `CreateAcquisitionLineRequest`, `PatchAcquisitionRequest` & `PatchAcquisitionLineRequest` (explicitly modeling both mutable `notes`/`lineNotes` and protected immutable fields so direct edit attempts map cleanly to `409` despite `FAIL_ON_UNKNOWN_PROPERTIES`), `RecordDeliveryRequest`
  - Correction contracts: `CorrectionNoteDto`, `CorrectionNoteListResponse`, `CreateDateCorrectionRequest`, `CreateLineCorrectionRequest`, `ApproveCorrectionRequest`, `RejectCorrectionRequest`
- **Verification:** Jackson unit tests verifying omitted vs. explicit `null` presence semantics, `BigDecimal`/`LocalDate`/`Instant` JSON round-trips, and zero non-contract dependencies.

### Slice 3: Asset Catalogue Backend, M01 Category-Scope Integration (`V5`) & Catalogue API
- **Create (`et.edu.dbu.iams.server`):**
  - `integration/AssetTypeInventoryReferenceQuery.java` + `DefaultAssetTypeInventoryReferenceQuery.java`
  - `integration/JdbcAssetCategoryDirectory.java` (implements M01 `AssetCategoryDirectory`)
  - `catalogue/CatalogueNormalizer.java` (canonicalizes names/codes and optional `manufacturer`/`model` -> `""`)
  - `catalogue/AssetCategoryRecord.java`, `AssetCategoryRepository.java`, `AssetCategoryService.java`
  - `catalogue/AssetTypeRecord.java`, `AssetTypeRepository.java`, `AssetTypeService.java`
  - `servlet/catalogue/CategoriesServlet.java`, `AssetTypesServlet.java`
- **Modify:**
  - `user/UserInventoryScopeRepository.java`: implement batch read and upsert/delete on `asset_manager_scope_category` alongside `asset_manager_scope_department`.
  - `bootstrap/ServerServices.java`: wire `JdbcAssetCategoryDirectory`, `AssetTypeInventoryReferenceQuery`, `AssetCategoryService`, `AssetTypeService`.
  - `web.xml`: register `CategoriesServlet` (`/api/v1/catalogue/categories*`) and `AssetTypesServlet` (`/api/v1/catalogue/types*`).
- **Verification:**
  - Top-level `POST /catalogue/categories` requires `INSTITUTION_WIDE` (`RESTRICTED` returns `403`, `OD-M03-06`).
  - `QUANTITY_TRACKED` rejects `borrowEligible=true` or `mandatoryCustodian=true` (`400`, `OD-M03-03`).
  - Optional `manufacturer`/`model` nullability & duplicate canonical checks (`409`, `OD-M03-02`).
  - `inventoryMode` remains updatable when `inventoryModeLocked == false` (even with acquisition lines/deliveries, `OD-M03-04`), returns `409` once locked or `hasInventoryHistory == true`, and no-op `PATCH` emits zero audit events.
  - Lock hierarchy (`category -> type`) obeyed on category move/archive.
  - M01 category-scope regression: Admin assigns `RESTRICTED` `categoryIds`; Asset Manager can manage in-scope types/categories (`200`/`201`) and gets `403` out of scope.

### Slice 4: Acquisitions, Partial Deliveries, M03/M04 Registration Gateway & Acquisitions API
- **Create (`et.edu.dbu.iams.server`):**
  - `integration/ProvisionRequestLineDirectory.java`, `ProvisionRequestLineSummary.java`, `FailClosedProvisionRequestLineDirectory.java` (`503` pre-M06 per `OD-M03-06`)
  - `integration/AcquisitionRegistrationGateway.java`, `AcquisitionLineProvenance.java`
  - `acquisition/AcquisitionRecord.java`, `AcquisitionLineRecord.java`, `AcquisitionDeliveryRecord.java`
  - `acquisition/AcquisitionRepository.java` (contains zero `UPDATE` statements on immutable Tier 1 columns or `acquisition_delivery`)
  - `acquisition/JdbcAcquisitionRegistrationGateway.java` (trusted server-internal SPI: validates provenance/ceiling/mode & audits M03 events **without** evaluating M04 permissions)
  - `acquisition/AcquisitionService.java` (uses `Clock` + `ServerConfig.institutionalTimezone()` for authoritative dates)
  - `servlet/acquisition/AcquisitionsServlet.java`
- **Modify:** `ServerServices.java`, `web.xml`.
- **Verification:**
  - Default atomic `ACQ-YYYY-NNNN` generation & optional manual uppercase code (`409` on duplicate, `OD-M03-05`).
  - Multi-line rollback on failure in line 2; `OPENING_INVENTORY` single-step and multi-delivery creation.
  - Delivery-date checks: `deliveryDate > institutionalToday` -> `400`; `deliveryDate < effectiveAcquisitionDate` succeeds for Opening Inventory and early deliveries; delivery dates stay unchanged after `DATE_CORRECTION`.
  - M03/M04 `AcquisitionRegistrationGateway` tests: locks `1. asset_type -> 2. acquisition -> 3. acquisition_line`, sets `inventory_mode_locked = 1` on first call, enforces `registered + delta <= received` (`409`), leaves locked after subsequent simulated retirement, rolls back completely on simulated M04 duplicate-tag `SQLException`, and rejects non-existent/invalid `ProvisionRequestLine` (`503` fail-closed vs. `400`/`409` with stub M06).

### Slice 5: Correction Adjustment Notes, Admin Cost Approval + SoD & Direct `PATCH` Protection
- **Create (`et.edu.dbu.iams.server`):**
  - `acquisition/CorrectionNoteRecord.java`, `CorrectionNoteRepository.java`, `CorrectionAdjustmentService.java`
  - `servlet/acquisition/AcquisitionCorrectionsServlet.java`
- **Modify:** `AcquisitionsServlet.java` (`PATCH` protected-field `409` handling & `POST .../corrections`), `ServerServices.java`, `web.xml`.
- **Verification:**
  - Direct `PATCH` sending any immutable field (`unitCost`, `currency`, `acquisitionDate`, `expectedQuantity`, `cumulativeReceivedQuantity`, `acquisitionType`, `sourceDetails`, `acquisitionCode`) returns **`409 CONFLICT`** (`notes`/`lineNotes` succeed cleanly).
  - `COST_CORRECTION`: submission creates `PENDING_APPROVAL` without modifying `effective_unit_cost`/`effective_currency`; duplicate pending cost correction on same line returns `409`; Admin approve enforces `ACQUISITION_COST_CORRECTION_APPROVE` (`403` for Asset Manager) + SoD (`403` for self-approval by user ID or canonical Person ID); approval locks `acquisition -> acquisition_line -> acquisition_correction_note`, checks baseline match (`409` if stale), applies atomically, preserves `original_*`, and audits; rejection and cancellation keep line values unchanged.
  - `RECEIVED_QUANTITY_CORRECTION` & `DATE_CORRECTION`: executed and applied immediately by authorized `ASSET_MANAGER` without Admin approval (`OD-M03-07`); quantity correction `< cumulativeRegisteredQuantity` returns `409`; original values and delivery history remain untouched.

### Slice 6: Desktop Client Integration (`iams-desktop`)
- **Modify:** `IamsHttpClient.java`, `MainShellController.java`.
- **Create (`et.edu.dbu.iams.desktop.ui`):** `CatalogueViewPane.java`, `AcquisitionsViewPane.java`.
- **Verification:**
  - `dependency:tree` proves zero MySQL/JDBC/Servlet dependencies in `iams-desktop`.
  - Headless JavaFX smoke tests verifying capability-gated controls, `QUANTITY_TRACKED` UI flag disabling, `inventoryModeLocked` badge, Opening Inventory & partial delivery forms, date-only validation, Correction Note modals, Admin Cost Approval queue, and structured domain error display without UI thread blocking.

### Slice 7: Full Verification, MySQL Concurrency IT & Acceptance Readiness
- **Create:** `iams-server/src/test/java/et/edu/dbu/iams/server/M03CatalogueAndAcquisitionsIT.java`.
- **Run full suite:** `mvnw clean verify -Pintegration-tests` against MySQL 8.0+ covering `MySqlFoundationIT`, `M01SecurityAndGovernanceIT`, `M02OrganizationAndLocationsIT`, and `M03CatalogueAndAcquisitionsIT`.

---

## 3. Required Concurrency & Integration Test Scenarios (`M03CatalogueAndAcquisitionsIT`)

All scenarios below run against real MySQL 8.0+ InnoDB using `TransactionManager`, `iams_runtime`, and `iams_migrator`:

1. **Migration Sequence & Runtime Privileges:** `V1 -> V2 -> V3 -> V4 -> V5` executes cleanly (`V6` absent); `DELETE` by `iams_runtime` fails on all M03 tables; `UPDATE` by `iams_runtime` fails on `acquisition_delivery`.
2. **Concurrent Acquisition Code Generation (`OD-M03-05`):** 8 concurrent threads call `createAcquisition` with blank `acquisitionCode` simultaneously; verify all 8 commit distinct `ACQ-YYYY-NNNN` codes with zero gaps/deadlocks/failures.
3. **Concurrent Manual Code Collision (`OD-M03-05`):** 2 concurrent threads submit identical manual `acquisitionCode`; verify exactly 1 commits (`201`) and 1 fails atomically (`409 CONFLICT`) via unique-index conflict mapping.
4. **Concurrent Final-Unit Registration Ceiling (`FR-ACQ-03`):** Line has `cumulative_received_quantity = 20, cumulative_registered_quantity = 19`. Two concurrent threads invoke `AcquisitionRegistrationGateway` for `delta = 1` (plus an overlapping 3rd thread for `delta = 2`); verify **at most 1** commits (`registered = 20`, `inventory_mode_locked = 1`), competing threads get `409 CONFLICT`, and zero deadlocks occur.
5. **Concurrent Cost Correction Submission vs. Approval vs. Delivery (`Correction 1 & 2`):** Barrier-synchronized threads simultaneously execute `approveCostCorrection` on Note A, `recordDelivery`, and `AcquisitionRegistrationGateway` on the same `acquisition_line` to verify the global lock hierarchy prevents InnoDB deadlocks (`SQLState 40001` = 0 occurrences). Additionally, `@Order(8)` exercises 4-way/3-way/2-way barrier concurrency across gateway, delivery, line/header notes, asset-type PATCH, date correction, and approve-vs-cancel, while `@Order(9)` uses controlled InnoDB row-lock holding and `FOR UPDATE NOWAIT` probes to verify deterministic lock-stage interleaving (gateway vs. asset-type mode flip vs. delivery, category move vs. restricted delivery `409`, and cancel vs. approve).
6. **Concurrent `inventoryMode` Flip vs. First Registration (`OD-M03-04`):** Barrier-synchronized `AssetTypeService.updateAssetType(mode)` and `AcquisitionRegistrationGateway` against the same unlocked `AssetType`: verify serializability — if registration wins first, mode update gets `409 CONFLICT`; if mode update wins first, registration sees the updated mode cleanly.
7. **Concurrent Correction Stale-Baseline & Duplicate-Pending Guard:** Submitting a second `PENDING_APPROVAL` cost correction on the same line returns `409 CONFLICT`; simulating a stale `before_*` baseline fails approval with `409 CONFLICT` leaving `effective_*` unchanged.
8. **Transaction & Audit Rollback Atomicity:** Induce a simulated M04 duplicate-tag failure after `AcquisitionRegistrationGateway` inside `TransactionManager`; verify `cumulative_registered_quantity`, `asset_type.inventory_mode_locked`, and `audit_log` remain completely unchanged.
9. **M01 `V5` Category-Scope Regression:** Create category-restricted Asset Manager via M01 endpoints; verify cross-category create/delivery/correction returns `403 FORBIDDEN` with `AUTHORIZATION_DENIAL` audit log.
