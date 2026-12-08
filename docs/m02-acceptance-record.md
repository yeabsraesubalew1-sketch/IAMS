# IAMS — M02 Implementation Readiness & Verification Evidence Record

**Module:** `M02 — Organization & Physical Locations`  
**Release:** `1.0.0-SNAPSHOT` (`Release 1.0`)  
**Institution:** Debre Berhan University  
**Date:** 2026-12-08  
**Readiness Status:** **Implementation Complete — Ready for Independent Review** *(This document records implementation and verification evidence; formal acceptance authority rests solely with the project owner and independent reviewer.)*

---

## 1. Implementation Summary

M02 delivers:
- Canonical Flyway migration `V2__organization_and_locations.sql` (`department`, `location`, `location_hierarchy_lock`).
- Shared transport contracts in `iams-api-contracts` (`OrganizationStatus`, `LocationType`, `DepartmentDto`, `DepartmentListResponse`, `CreateDepartmentRequest`, `UpdateDepartmentRequest`, `ArchiveOrganizationRequest`, `LocationDto`, `LocationListResponse`, `CreateLocationRequest`, `UpdateLocationRequest`).
- Server-side domain, JDBC repositories, hierarchy validation/locking, authorization reuse (`ORG_POLICY_READ` / `ORG_POLICY_MANAGE`), `AuditCategory.BUSINESS` auditing, and Servlet 6 endpoints (`/api/v1/departments*`, `/api/v1/locations*`) wired into `ServerServices` and `web.xml`.
- Least-privilege runtime SQL grants updated in `infrastructure/mysql/02-grant-runtime-privileges.sql`.
- JavaFX desktop Organization views (`DepartmentsViewPane`, `LocationsViewPane`) integrated into `MainShellController` and `IamsHttpClient` with zero database dependencies.

---

## 2. Verification Executed & Observed Results

### 2.1 Offline Multi-Module Unit, Contract & Desktop Test Suite
- **Command:** `.\mvnw.cmd test "-DargLine=-Djavafx.cachedir=iams-desktop/target/jfx-cache"`
- **Result:** **Exit code `0` (`BUILD SUCCESS`) — 48 tests run, 0 failed, 0 errors, 0 skipped**:
  - `iams-api-contracts` (**6/6 passed**): `ApiContractsSerializationTest` (3/3), `M02ContractsSerializationTest` (3/3).
  - `iams-server` (**31/31 passed**): `AuditEventTest` (5/5), `IdentityAndPasswordTest` (5/5), `AuthorizationServiceTest` (4/4), `ServerConfigTest` (4/4), `BackendWebInfrastructureTest` (5/5), `M01WebContractTest` (3/3), `LocationHierarchyPolicyTest` (2/2 — all 42 matrix cells), `OrganizationWebContractTest` (3/3).
  - `iams-desktop` (**11/11 passed**): `DesktopConfigTest` (3/3), `IamsHttpClientTest` (3/3), `AuthAndSessionFlowTest` (2/2), `DesktopShellSmokeTest` (2/2), `M02OrganizationFlowTest` (1/1).

### 2.2 Desktop Dependency Isolation Verification
- **Command:** `.\mvnw.cmd -o dependency:tree -pl iams-desktop -DoutputType=text -B`
- **Result:** **Exit code `0` (`BUILD SUCCESS`)**. Confirmed zero MySQL, JDBC, HikariCP, Flyway, Jakarta Servlet, or Bouncy Castle dependencies in `iams-desktop`.

### 2.3 Real MySQL 8.0.44 Migration & Integration Suite (`M01` + `M02`)
- **Environment:** Ephemeral local MySQL Community Server `8.0.44` (`127.0.0.1:3307`, `--character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci --default-storage-engine=InnoDB --default-time-zone=+00:00 --log-bin-trust-function-creators=1`), initialized via `01-init-schemas-and-migrator.sql`, migrated with `MigrationRunner` (`V1 -> V2 -> V3`, `migrationsExecuted=3`, `targetSchemaVersion=3` on both `iams` and `iams_test`), and granted via `02-grant-runtime-privileges.sql`.
- **Command:** `.\mvnw.cmd -o verify -Pintegration-tests "-Dit.test=M02OrganizationAndLocationsIT,M01SecurityAndGovernanceIT" "-Dfailsafe.failIfNoSpecifiedTests=false" "-DargLine=-Djavafx.cachedir=iams-desktop/target/jfx-cache" -B`
- **Result:** **Exit code `0` (`BUILD SUCCESS`) — 62 total tests run (48 unit/contract/desktop + 14 MySQL ITs), 62 passed, 0 failed, 0 errors, 0 skipped**:
  - `M01SecurityAndGovernanceIT`: **8 run, 0 failed, 0 skipped** (unmodified M01 suite).
  - `M02OrganizationAndLocationsIT`: **6 run, 0 failed, 0 skipped**:
    1. Production `V1 -> V2 -> V3` schema, InnoDB/utf8mb4, V3 department FKs, `location_hierarchy_lock`, and least-privilege `iams_runtime` rejection of `DELETE`.
    2. Department CRUD, search/status filtering, case-insensitive/post-archive duplicate `409` conflicts, `405` on `DELETE`, M01 `JdbcDepartmentDirectory` + `UserAccountService` integration (archived department rejected on new assignments while historical membership preserved), and `DEPARTMENT_*` audit persistence.
    3. All 6 `LocationType` values, permitted & prohibited hierarchy combinations, root-level uniqueness (`parent_scope_key = 0`), sibling uniqueness, cross-parent name reuse, optional `NULL` and parent-scoped `location_code` uniqueness, and query filters.
    4. Self-parenting (`409`), descendant/cycle prevention (`409`), incompatible type-change child conflict (`409`), reparenting (`LOCATION_PARENT_CHANGED`), non-cascading archive blocked by active descendants (`409`), and active child under archived parent (`409`).
    5. `ORG_POLICY_READ` vs `ORG_POLICY_MANAGE` enforcement (`403` + `AUTHORIZATION_DENIED`) and atomic transaction/audit rollback when `AuditWriter` fails.
    6. Concurrent hierarchy mutations (`createLocation` vs `archiveLocation`, and concurrent duplicate root creation) serialized safely under `location_hierarchy_lock FOR UPDATE`.

---

## 3. Verification Not Executed or Failing Due to Pre-Existing Baseline Constraints

1. **`MySqlFoundationIT` (M00 Integration Test):**
   - Executed against MySQL 8.0.44; **7 run, 0 failures, 2 errors** (5 passed, 2 pre-existing M00 test limitations):
     - `transactionParticipationCommitsAndRollsBackAtomically`: failed with `INSERT command denied to user 'iams_runtime'@'localhost' for table 'it_tx_probe'` because M01's `02-grant-runtime-privileges.sql` does not grant privileges on `MySqlFoundationIT`'s temporary `it_tx_probe` table.
     - `readinessReportsDownForFailedAndMissingMigrationHistory`: failed at `MySqlFoundationIT.java:480` because its cleanup only drops `it_tx_probe` and `audit_log` before re-running `MigrationRunner.migrate(...)`, leaving `V2`/`V3` tables in `iams_test`. Per M02 kickoff rules, M00's `MySqlFoundationIT` was not modified.
2. **Live Apache Tomcat 10.1 Container Deployment & Interactive Desktop Launch:**
   - Not executed in this session (`CATALINA_HOME` not started). Servlet/filter chains were exercised via `ServletTestHarness` in unit and MySQL integration suites, and JavaFX UI controllers were verified via `M02OrganizationFlowTest`, `AuthAndSessionFlowTest`, and `DesktopShellSmokeTest`.

---

## 4. Known Limitations & Deferred Work

- **Location Custodian Assignment (Deferred):** Deferred to `V6__location_custodian_integration.sql` after `V4` (Asset Catalogue) and `V5` exist, because `V2` precedes `V3` (`user_account`).
- **Desktop Archive Confirmation Modal:** `AlertType.CONFIRMATION` modal interaction is wired to button handlers and verified visually by inspection; automated JavaFX tests invoke the underlying `archiveDepartmentAsync` / `archiveLocationAsync` flows directly to remain non-blocking.
- **Standalone `mvn` CLI:** System `mvn` lacked Plexus classworlds on PATH; all builds/tests ran via the repository Maven Wrapper (`.\mvnw.cmd`) using cached Maven `3.9.6`.
