# IAMS — M02 Implementation Readiness & Verification Evidence Record

**Module:** `M02 — Organization & Physical Locations`  
**Release:** `1.0.0-SNAPSHOT` (`Release 1.0`)  
**Institution:** Debre Berhan University  
**Date:** 2026-12-09 (Correction Pass 1)  
**Readiness Status:** **Correction Pass 1 Complete — Ready for Independent Review** *(This document records implementation and verification evidence; formal acceptance authority rests solely with the project owner and independent reviewer.)*

---

## 1. Implementation & Correction Pass 1 Summary

M02 delivers:
- Canonical Flyway migration `V2__organization_and_locations.sql` (`department`, `location`, `location_hierarchy_lock`), leaving `V1` and `V3` unmodified.
- Presence-aware shared transport contracts in `iams-api-contracts` (`OrganizationStatus`, `LocationType`, `DepartmentDto`, `DepartmentListResponse`, `CreateDepartmentRequest`, `UpdateDepartmentRequest`, `ArchiveOrganizationRequest`, `LocationDto`, `LocationListResponse`, `CreateLocationRequest`, `UpdateLocationRequest`).
- Server-side domain, JDBC repositories, hierarchy validation/locking, authorization reuse (`ORG_POLICY_READ` / `ORG_POLICY_MANAGE`), `AuditCategory.BUSINESS` auditing, and Servlet 6 endpoints (`/api/v1/departments*`, `/api/v1/locations*`) wired into `ServerServices` and `web.xml`.
- Least-privilege runtime SQL grants updated in `infrastructure/mysql/02-grant-runtime-privileges.sql`.
- JavaFX desktop Organization views (`DepartmentsViewPane`, `LocationsViewPane`) integrated into `MainShellController` and `IamsHttpClient` with zero database dependencies.

Correction Pass 1 resolved the five independent-review findings:
1. **Filtered Location Parent Preservation (`LocationsViewPane`):** Separated the unfiltered parent-selection directory query from the filtered tree query using generation-guarded refreshes (`AtomicLong refreshGeneration`), prevented fallback to `(Root — No Parent)` when an existing parent cannot be resolved (disabling Save with an explicit error), and distinguished keeping the existing parent (omitted in PATCH) vs. selecting a new parent vs. explicitly choosing root (`parentLocationId: null`).
2. **No-Op Update Audit & Timestamp Accuracy (`LocationService`, `DepartmentService`):** Replaced `if (detailsChanged || !parentChanged)` with strict change detection so no-op updates skip SQL `UPDATE` (`updated_at_utc` preserved) and emit zero audit events, while details-only emits `LOCATION_UPDATED`, parent-only emits `LOCATION_PARENT_CHANGED`, and combined edits emit both.
3. **Presence-Aware PATCH Semantics (`UpdateLocationRequest`, `UpdateDepartmentRequest`, `LocationService`, `DepartmentService`, `LocationsViewPane`):** Added `@JsonAutoDetect` / `@JsonSetter` / `@JsonAnyGetter` presence tracking so omitted fields preserve state, explicit `parentLocationId: null` detaches to root when `LocationHierarchyPolicy` permits, and explicit `null` on required fields (`locationType`, `name`, `code`) is rejected with `400 VALIDATION_ERROR`.
4. **M00 `MySqlFoundationIT` Grants & Schema Cleanup (`02-grant-runtime-privileges.sql`, `MySqlFoundationIT`):** Added minimal `iams_test`-only `SELECT, INSERT` grants on `iams_test.it_tx_probe` (leaving production `iams` untouched) and updated `MySqlFoundationIT` setup and migration-recovery cleanup to drop all tables in the `*_test` catalog via `information_schema.TABLES` before running `MigrationRunner.migrate(...)`.
5. **Archive Hygiene (`IAMS-M02-Corrected-Project.zip`):** Removed stray `iams-desktop/iams-desktop/` directory artifacts, verified JavaFX test cache stays inside `target/`, and excluded all `target/`, `.git/`, `.env`, and nested `.zip` entries.

---

## 2. Verification Executed & Observed Results

### 2.1 Offline Multi-Module Unit, Contract & Desktop Test Suite
- **Command:** `.\mvnw.cmd -o test "-DargLine=-Djavafx.cachedir=target/jfx-cache" -B`
- **Result:** **Exit code `0` (`BUILD SUCCESS`) — 50 tests run, 0 failed, 0 errors, 0 skipped**:
  - `iams-api-contracts` (**7/7 passed**): `ApiContractsSerializationTest` (3/3), `M02ContractsSerializationTest` (4/4 — including omitted vs. explicit `null` PATCH roundtrips).
  - `iams-server` (**31/31 passed**): `AuditEventTest` (5/5), `IdentityAndPasswordTest` (5/5), `AuthorizationServiceTest` (4/4), `ServerConfigTest` (4/4), `LocationHierarchyPolicyTest` (2/2 — all 42 matrix cells), `BackendWebInfrastructureTest` (5/5), `M01WebContractTest` (3/3), `OrganizationWebContractTest` (3/3).
  - `iams-desktop` (**12/12 passed**): `DesktopConfigTest` (3/3), `IamsHttpClientTest` (3/3), `AuthAndSessionFlowTest` (2/2), `DesktopShellSmokeTest` (2/2), `M02OrganizationFlowTest` (2/2 — including all 7 filtered-parent, name-only PATCH, reparenting, explicit root detach, and parent-directory-failure cases).

### 2.2 Desktop Dependency Isolation Verification
- **Command:** `.\mvnw.cmd -o dependency:tree -pl iams-desktop -DoutputType=text -B`
- **Result:** **Exit code `0` (`BUILD SUCCESS`)**. Confirmed zero MySQL, JDBC, HikariCP, Flyway, Jakarta Servlet, or Bouncy Castle dependencies in `iams-desktop`.

### 2.3 Full Real MySQL 8.0.44 Migration & Integration Suite (`M00` + `M01` + `M02`)
- **Environment:** Ephemeral local MySQL Community Server `8.0.44` (`127.0.0.1:3307`, `--character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci --default-storage-engine=InnoDB --default-time-zone=+00:00 --log-bin-trust-function-creators=1`), initialized via `01-init-schemas-and-migrator.sql`, migrated with `MigrationRunner` (`V1 -> V2 -> V3`, `migrationsExecuted=3`, `targetSchemaVersion=3` on both `iams` and `iams_test`), and granted via `02-grant-runtime-privileges.sql`.
- **Command:** `.\mvnw.cmd -o verify -Pintegration-tests "-DargLine=-Djavafx.cachedir=target/jfx-cache" -B`
- **Result:** **Exit code `0` (`BUILD SUCCESS`) — 72 total tests run (50 unit/contract/desktop + 22 MySQL ITs), 72 passed, 0 failed, 0 errors, 0 skipped**:
  - `M01SecurityAndGovernanceIT`: **8 run, 0 failed, 0 skipped** (unmodified M01 suite).
  - `MySqlFoundationIT`: **7 run, 0 failed, 0 skipped** (M00 foundation, transactional commit/rollback on `it_tx_probe`, append-only audit triggers, and migration-history recovery all passing against `V1 -> V2 -> V3`).
  - `M02OrganizationAndLocationsIT`: **7 run, 0 failed, 0 skipped**:
    1. Production `V1 -> V2 -> V3` schema, InnoDB/utf8mb4, V3 department FKs, `location_hierarchy_lock`, and least-privilege `iams_runtime` rejection of `DELETE`.
    2. Department CRUD, search/status filtering, case-insensitive/post-archive duplicate `409` conflicts, `405` on `DELETE`, M01 `JdbcDepartmentDirectory` + `UserAccountService` integration, and `DEPARTMENT_*` audit persistence.
    3. All 6 `LocationType` values, permitted & prohibited hierarchy combinations, root-level uniqueness (`parent_scope_key = 0`), sibling uniqueness, cross-parent name reuse, optional `NULL` and parent-scoped `location_code` uniqueness, and query filters.
    4. Self-parenting (`409`), descendant/cycle prevention (`409`), incompatible type-change child conflict (`409`), reparenting (`LOCATION_PARENT_CHANGED`), non-cascading archive blocked by active descendants (`409`), and active child under archived parent (`409`).
    5. `ORG_POLICY_READ` vs `ORG_POLICY_MANAGE` enforcement (`403` + `AUTHORIZATION_DENIED`) and atomic transaction/audit rollback when `AuditWriter` fails.
    6. Concurrent hierarchy mutations (`createLocation` vs `archiveLocation`, and concurrent duplicate root creation) serialized safely under `location_hierarchy_lock FOR UPDATE`.
    7. Actual JSON `PATCH` requests (name-only, omitted `parentLocationId`, valid reparenting, explicit `parentLocationId: null` allowed/prohibited, invalid/matrix-violating parent IDs), no-op updates preserving `updated_at_utc` with zero audit rows, combined details+parent edits, failed update rollback, and department partial/no-op `PATCH`.

---

## 3. Verification Not Executed

- **Live Apache Tomcat 10.1 Container Deployment & Interactive Desktop Launch:** Not executed in this session (`CATALINA_HOME` not started). Servlet/filter chains were exercised via `ServletTestHarness` in unit and real MySQL 8.0.44 integration suites, and JavaFX UI controllers were verified via `M02OrganizationFlowTest`, `AuthAndSessionFlowTest`, and `DesktopShellSmokeTest`.

---

## 4. Known Limitations & Deferred Work

- **Location Custodian Assignment (Deferred):** Deferred to `V6__location_custodian_integration.sql` after `V4` (Asset Catalogue) and `V5` exist, because `V2` precedes `V3` (`user_account`).
- **Desktop Archive Confirmation Modal:** `AlertType.CONFIRMATION` modal interaction is wired to button handlers and verified by inspection; automated JavaFX tests invoke `archiveDepartmentAsync` / `archiveLocationAsync` directly to remain non-blocking.
- **Standalone `mvn` CLI:** System `mvn` lacked Plexus classworlds on PATH; all builds/tests ran via the repository Maven Wrapper (`.\mvnw.cmd`) using cached Maven `3.9.6`.
