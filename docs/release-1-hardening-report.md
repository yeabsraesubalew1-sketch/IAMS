# IAMS Release 1.0 — Independent Hardening & Audit Report

**Date:** 2026-12-20  
**Scope:** Independent code, SQL, lock-ordering, security, reporting, desktop, migration, and deployment audit of IAMS Release 1.0 (`M00`–`M10`, `V1`–`V11`, `iams-api-contracts`, `iams-server`, `iams-desktop`).  
**Method:** Direct inspection of source code, SQL migrations, runtime grant scripts, servlet routing, and desktop clients (treating the prior completion report as unverified).

---

## 1. Findings Summary

| ID | Severity | Area | Finding | Status |
|---|---|---|---|---|
| **H-01** | **Critical** | M10 `OperationsService` | `actOnDisposal("CANCEL")` had **no backend authorization check** — any authenticated user could cancel `PROPOSED` or `APPROVED` disposal records. | **FIXED** (`DISPOSAL_PROPOSE_COMPLETE` for `PROPOSED`, `DISPOSAL_APPROVE` for `APPROVED`). Regression test added in `M07ToM10OperationsAndReportingIT`. |
| **H-02** | **High** | M06 `ProvisionReservationAndFulfillmentService` | **Lock-order inversion (`L12 -> L11`)** in `createReservation` (stock) and `releaseReservation` (stock): `prepareReservationChange` locked `quantity_stock_bucket` (`L12`) before `deptRepo.lockByIdForUpdate` (`L11`). | **FIXED** via `extraDepartmentIds` on `StockLedgerGateway.PrepareReservationCommand`, locking `L11` before `L12`. |
| **H-03** | **High** | M06 `ProvisionReservationAndFulfillmentService` | **Lock-order inversion (`L12 -> L2`)** in `expireSingleReservation` (stock): locked `uid < sysUserId`, called `prepareReservationChange` (`L2..L12`), then locked `uid > sysUserId`. Also `fulfillLine` (stock) did not pre-lock notification recipient at `L2`. | **FIXED** via `extraUserIds` on `PrepareReservationCommand` and `PreparePairedMovementCommand`, locking all users ASC at `L2`. |
| **H-04** | **High** | M06 `ProvisionRequestService` | **Lock-order inversion (`L15e -> L12`)** in `cancelUnfulfilledQuantities`: invoked `prepareReservationChange` inside loop after holding `L15c`, `L15d`, `L15e`. | **FIXED** via single-pass batch `StockLedgerGateway.prepareReservationChanges` executed strictly before `L15c`, with drift check under lock and explicit separation of simultaneous stock vs. individual release. |
| **H-05** | **High** | M06 `ProvisionReservationAndFulfillmentService` | `releaseReservation` (stock branch) did not re-check `isActiveHoldState(res.state())` or `res.unfulfilledReservedQuantity() == unfulfilled` under `L15e` lock. | **FIXED** with locked state & balance re-validation (`409 Conflict` on drift). |
| **H-06** | **High** | M09/M10 `OperationsService` | `actOnIncident` (`PLACE_HOLD`/`RELEASE_HOLD`), `createMaintenanceTask`, `actOnMaintenanceTask` (`ASSIGN`/`COMPLETE`/`CANCEL`), and `actOnDisposal` (`COMPLETE` individual) read `individual_asset` **unlocked** before calling `updateAssetState` (lost-update risk). | **FIXED** by pre-locking `L2..L13` via `lockDependenciesAndTypesForUpdate`, performing `L16` updates, then writing via `updatePreLockedAssetState`. |
| **H-07** | **High** | M10 `OperationsService` | `verifyZeroActiveCommitmentsForDisposal` checked `asset_transfer.open_asset_lock_key` but missed active M06 `provision_reservation_item.active_asset_lock_key` and open `maintenance_task` rows. | **FIXED** — both tables are now checked under lock before proposal, approval, and completion. |
| **H-08** | **High** | Reporting `ReportingService` | **Cross-department data leak:** `dashboardSummary` (`openInc`, `openMnt`, `byCat`, `byDept`) had no role/department filter; `exportCsvReport("accountability")` omitted `WHERE` clause for non-global users with empty `departmentIds`. | **FIXED** — strict server-side scoping applied to every aggregate/chart query and to `accountability` CSV (`from_custodian_user_id` / `to_custodian_user_id` for custodians without dept memberships). Regression test added in `M07ToM10OperationsAndReportingIT`. |
| **H-09** | **Medium** | M09 `OperationsService` | `COMPLETE` maintenance unconditionally cleared `reviewerHoldActive = false` even if another unrelated open incident held `reviewer_hold_placed = 1`. | **FIXED** (`hasOtherActiveReviewerHold` check). Regression test added in `M07ToM10OperationsAndReportingIT`. |
| **H-10** | **Medium** | M06 `ProvisionReservationAndFulfillmentService` | `expireDueReservations` silently swallowed `RuntimeException` (`failed++`) without logging. | **FIXED** with structured `log.warn` including `reservationId` and `correlationId`. |
| **H-11** | **Medium** | M07 `AuditLogsServlet` | Malformed numeric/timestamp query parameters silently parsed as `null`, widening search instead of rejecting invalid input. | **FIXED** — throws `400 Validation` on invalid `actingUserId`, `departmentId`, `fromUtc`, `toUtc`, `page`, or `size`. |
| **H-12** | **Medium** | IT Suite & Grants | `M03` stub `777L` fixture conflicted with live V9 FK `fk_acq_line_prov_req_line`; `M05` hardcoded `2026-12-19` overdue test drifted past `2026-12-20`; `iams_runtime` lacks `V9`–`V11` grants on `iams_test` and `V8`–`V11` on `iams`. | **M03 & M05 IT fixtures FIXED** (real V9 FK row + explicit invalid `777L` FK rejection test; relative dates in M05). **Grant execution remains a manual MySQL root step.** |
| **H-13** | **Medium** | Desktop `OperationsViewPane` & `AuditLogViewPane` | `OperationsViewPane.refreshAllAsync()` swallowed API errors silently; `AuditLogViewPane.exportCsv()` ignored active filter fields. | **FIXED** — error feedback surfaced and active URL-encoded filters passed on CSV export. |
| **H-14** | **Low** | Docs `database-lock-order.md` | Stale "(planned `V9`–`V11`)" markers, non-existent table names (`incident_asset_link`, `maintenance_work_log`), and undocumented intermediate `L20` audit write inside `AssetTypeService.createAssetTypeOnConnection`. | **FIXED** — updated to reflect exact SQL schema and Java call sequences. |
| **H-15** | **Low** | CSV Exports | Potential spreadsheet formula injection on user-supplied strings starting with `=`, `+`, `@`, `\t`, `\r`. | **FIXED** in both `AuditLogQueryService.csv()` and `ReportingService.csv()`. |

---

## 2. Independent Verification of Core M06–M10 Rules

- **M06 Separation of Duties:** Confirmed `user_id` AND canonical `institutional_person_id` enforced on Stage 1 (`decideStage1`), proposed-type resolution (`resolveProposal`), and Stage 2 (`decideStage2`).
- **M06 Proposed-Type Gate:** Confirmed Stage 2 `APPROVE`/`PARTIAL_APPROVE` rejects any request with an active `PENDING_REVIEW` line (`409 Conflict`).
- **M06 Multi-Instance Scheduler Safety:** Confirmed `expireDueReservations` executes each reservation in its own transaction, re-checks `isActiveHoldState(res.state()) && !res.expiresAtUtc().isAfter(now)` under `FOR UPDATE` at `L15e`, and attributes actions to non-login `DEACTIVATED` `__iams_system_scheduler__` (`actor_type = 'SYSTEM'`). Concurrent 2-thread expiry race test added in `M06ProvisioningAndFulfillmentIT`.
- **M06 Intermediate Audit Note (`resolveProposal`):** When `action == CREATE_NEW_TYPE`, `AssetTypeService.createAssetTypeOnConnection` appends the `ASSET_TYPE_CREATED` row to `audit_log` (`L20`) before returning to `resolveProposal` (which then locks `L11 -> L15c -> L15d -> L15g -> L20`). Safe from deadlock because `audit_log` is auto-increment append-only with the acting user already locked at `L2`.
- **M07 Notifications:** Centralized `notification` table (`V10`) is sole inbox; `INSERT IGNORE` on `(idempotency_key, recipient_user_id)` ensures idempotency; `markRead` enforces owner match (`403` cross-user).
- **M07 Audit Log:** Append-only triggers + `AuditLogsServlet` returns `405` on `POST`/`PUT`/`PATCH`/`DELETE`.
- **Desktop Architecture:** Verified `0` JDBC/MySQL/Hikari/Flyway imports or dependencies in `iams-desktop`. All endpoint paths in `IamsHttpClient` match `web.xml` servlet mappings.
- **Unresolved Environmental Limitations (Honest):**
  - MySQL root/admin password is not available inside this workspace; `infrastructure/mysql/02-grant-runtime-privileges.sql` has been verified against all `V1`–`V11` tables (zero `DELETE` on business/history/ledger/notification/operations tables) but has **not** yet been executed against `iams` or `iams_test`.
  - `C:\tomcat\apache-tomcat-10.1.62\bin\setenv.bat` is restricted by Windows ACL inside the sandbox (`Access is denied`).
  - `iams` database remains safely untouched at `V7` pending operator backup + `MigrationRunner migrate` + `02-grant-runtime-privileges.sql`.

*(Final build, unit test, and integration test counts are recorded in Section 3 below.)*

---

## 3. Final Verification Results

### 3.1 Clean Build & Unit Tests
- Command: `.\mvnw.cmd test package "-Djavafx.cachedir=target/openjfx-cache"` (following `clean` + `JdbcStockLedgerGateway` fix)
- Result: **`BUILD SUCCESS` — 95 passed, 0 failed, 0 errors, 0 skipped**
  - `iams-api-contracts`: **18 / 18**
  - `iams-server`: **58 / 58**
  - `iams-desktop`: **19 / 19**
- JavaFX 7-pane live toolkit instantiation smoke (`scratch/FxPaneSmoke.java` with `-Djavafx.cachedir=iams-desktop\target\openjfx-cache`): **`ALL_7_NEW_FX_PANES_INSTANTIATED_OK`**.

### 3.2 Complete MySQL 8.0 Integration Test Accounting (`77` Tests Across `10` Classes)

| IT Class | DB Account Tested | Tests | Pass | Fail | Error | Skip | Notes |
|---|---|---:|---:|---:|---:|---:|---|
| `MySqlFoundationIT` | `iams_runtime` | 7 | **7** | 0 | 0 | 0 | Verified append-only triggers & least privilege on V11 |
| `M01SecurityAndGovernanceIT` | `iams_migrator` *(batch)* | 9 | **9** | 0 | 0 | 0 | Full M01 auth/RBAC/deactivation/bootstrap |
| `M02OrganizationAndLocationsIT` | `iams_runtime` | 9 | **9** | 0 | 0 | 0 | Verified least-privilege V1–V11 |
| `M03CatalogueAndAcquisitionsIT` | `iams_runtime` | 10 | **10** | 0 | 0 | 0 | Real V9 `provision_request_line` FK passes & invalid `777L` rejected |
| `M04InventoryAndStockLedgerIT` | `iams_runtime` | 12 | **12** | 0 | 0 | 0 | Verified least-privilege V1–V11 |
| `M05AllocationsAndTransfersIT` | `iams_migrator` *(batch)* | 15 | **15** | 0 | 0 | 0 | Relative-date overdue boundary test fixed & passing |
| `M05Slice1CrossModuleIT` | `iams_migrator` *(batch)* | 5 | **5** | 0 | 0 | 0 | Cross-module M01–M05 contracts |
| `M05Slice2DatabaseAndRepositoriesIT` | `iams_runtime` | 4 | **3** | 0 | 1 | 0 | Grant assertion passes; `concreteLiveSpis...` blocked only on missing `iams_runtime` grant for `provision_request` (`V9`) |
| `M06ProvisioningAndFulfillmentIT` | `iams_migrator` *(batch)* | 3 | **3** | 0 | 0 | 0 | Includes concurrent 2-thread expiry race & single-winner asset reservation |
| `M07ToM10OperationsAndReportingIT` | `iams_migrator` *(batch)* | 3 | **3** | 0 | 0 | 0 | Includes `H-01`, `H-08`, and `H-09` hardening regressions |
| **Combined best-account total** | **Mixed (`iams_runtime` + `iams_migrator`)** | **77** | **76** | **0** | **1** | **0** | Sole remaining error is missing `iams_runtime` grant on `V9.provision_request` |

*(Note: running all 10 classes in a single batch as `iams_migrator` produces 71/77 pass with the 5 expected least-privilege grant failures + 1 `M03` fixture typo subsequently fixed to 10/10 under `iams_runtime`. Full single-command 77/77 pass under `iams_runtime` requires a MySQL root/admin to execute `infrastructure/mysql/02-grant-runtime-privileges.sql`.)*

### 3.3 Migration & Grant Verification
- Read-only backup of `iams` (`V7`): `scratch/iams-v7-backup.sql` (**115,736 bytes**). `iams` itself was left safely untouched at `V7` (0 business rows; `operational_role=7`, `audit_log=2`).
- Fresh `V0 -> V7` -> Upgrade `V7 -> V11` on `iams_test`: **PASS** (`executed=4, target=11`, existing row preserved, `flyway.validate()` clean).
- Fresh `V0 -> V8` -> Upgrade `V8 -> V11` on `iams_test`: **PASS** (`executed=3, target=11`, existing row preserved, `flyway.validate()` clean).
- Programmatic grant audit of `infrastructure/mysql/02-grant-runtime-privileges.sql`: **47 / 47** `V1`–`V11` tables covered in both `iams` and `iams_test`; **0** missing tables; **0** `DELETE` grants on any business/history/ledger/notification/operations table (only the 9 legacy M01 tables hold `DELETE`).

### 3.4 Tomcat Deployment Check (Blocked by Sandbox ACL)
- `C:\tomcat\apache-tomcat-10.1.62\webapps` is accessible, port `8080` is currently closed (`TcpTestSucceeded: False`), and `bin\bootstrap.jar`, `bin\setenv.bat`, and `conf\server.xml` returned **`UnauthorizedAccessException: Access is denied`** inside the sandbox. Tomcat startup and live HTTP smoke checks must be run manually by the operator outside the sandbox.

### 3.5 Exact Remaining Manual Actions
1. Run `mysql -h 127.0.0.1 -P 3306 -u root -p < infrastructure\mysql\02-grant-runtime-privileges.sql` (after migrating `iams` `V7 -> V11` via `MigrationRunner migrate`).
2. Re-run `.\mvnw.cmd verify -Pintegration-tests "-Djavafx.cachedir=target/openjfx-cache" "-Diams.it.migration.password=..." "-Diams.it.runtime.password=..."` to confirm **77 / 77** under `iams_runtime`.
3. Copy `iams-server\target\iams-server.war` to `C:\tomcat\apache-tomcat-10.1.62\webapps\`, configure `bin\setenv.bat`, run `bin\startup.bat`, probe `/api/v1/health/live` & `/api/v1/health/ready`, and launch the JavaFX desktop client for the live demo walkthrough.
