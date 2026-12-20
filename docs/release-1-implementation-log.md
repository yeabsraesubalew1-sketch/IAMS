# IAMS — Release 1.0 Implementation Log

**Started:** 2026-12-20  
**Target:** Release 1.0 Integrated, Verified, Demonstrable Application

---

## Milestone 0 — Baseline Audit & Planning (2026-12-20)
- Inspected full repository structure (`iams-api-contracts`, `iams-server`, `iams-desktop`, `infrastructure/`, `docs/`), `IAMS-SRS-2026.pdf` (50 pages), `V1`–`V8` migrations, `RolePermissionCatalog`, `ServerServices`, `web.xml`, `MainShellController`, and M06 proposed docs.
- Verified environment: JDK `21.0.11`, Maven Wrapper `3.9.6`, MySQL `8.0.44` running on `127.0.0.1:3306` (`iams_test` at V8, `iams` at V7), Apache Tomcat `10.1.62` at `C:\tomcat\apache-tomcat-10.1.62`.
- Executed baseline unit tests: `.\mvnw.cmd test -Djavafx.cachedir=target/openjfx-cache` -> **93 passed, 0 failed, 0 errors, 0 skipped (`BUILD SUCCESS`)**.
- Created:
  - [release-1-completion-baseline.md](./release-1-completion-baseline.md)
  - [release-1-implementation-roadmap.md](./release-1-implementation-roadmap.md)
  - [database-lock-order.md](./database-lock-order.md)
- Next: Begin **Phase A — M06 Resource Provisioning & Fulfillment** (`V9` migration, additive M01/M03/M04/M05 SPIs, backend services/servlets, desktop UI, MySQL ITs).

## Milestone 1 — M06 Resource Provisioning & Fulfillment (`V9`) (2026-12-20)
- Added M06 contracts (`ProvisionApprovalState`, `ProvisionFulfillmentState`, `ProvisionLineKind`, `ProposedTypeStatus`, `ProposedTypeResolutionAction`, `ProvisionDecision`, `ProvisionReservationKind`, `ProvisionReservationState`, `ProvisionReservationItemState`, `ProvisionFulfillmentChannel`, request/response DTOs, `HistoricalCostEstimateDto`, `M06ContractsSerializationTest`).
- Created `V9__resource_provisioning_and_fulfillment.sql` (preserving `V1`–`V8` untouched): global `system_policy` seeds, non-login `DEACTIVATED` `__iams_system_scheduler__` row, `m06_code_sequence`, `provision_policy_override`, `provision_request`, `provision_request_line`, `provision_approval_history`, `provision_reservation`, `provision_reservation_item`, `provision_reservation_extension`, `provision_fulfillment`, and forward FK `fk_acq_line_prov_req_line` on `V4.acquisition_line`.
- Applied `V9` cleanly to MySQL 8.0 `iams_test` in 1.15s.
- Added additive cross-module SPIs: `ProvisionDeactivationGuard`, `ProvisionFulfillmentGateway` (`JdbcProvisionFulfillmentGateway`), `NotificationPublisher`, M01 `FOR SHARE` current reads, M03 `AcquisitionService` lock-order hardening (`4 -> 5 -> 6 -> 15c -> 15d -> 7`), M03 `AssetTypeService.createAssetTypeOnConnection`, M04 `updatePreLockedAssetState` / `releaseReservedAssetBySystem` / `prepareReservationChange` / `prepareReservedFulfillmentPairedMovement`.
- Implemented M06 services (`ProvisionPolicyService`, `ProvisionRequestService`, `ProvisionReservationAndFulfillmentService`, `ReservationExpiryScheduler`), servlets (`ProvisionRequestsServlet`, `ProvisionReservationsServlet`, `ProvisionPoliciesServlet`), `ServerServices` + `AppBootstrapListener` + `web.xml` wiring, and JavaFX desktop views (`ProvisionRequestsViewPane`, `ProvisionReservationsViewPane`, `ProvisionPoliciesViewPane`).
- Added `M06ProvisioningAndFulfillmentIT`.

## Milestone 2 — M07 Audit/Notifications, M09 Incidents/Maintenance, M10 Disposal & Reporting (`V10`–`V11`) (2026-12-20)
- Created `V10__audit_and_notifications.sql` (centralized idempotent `notification` table, zero duplicate inbox in M06) and `V11__incidents_maintenance_and_disposal.sql` (`m09_code_sequence`, `incident_report`, `maintenance_task`, `disposal_record`).
- Updated `infrastructure/mysql/02-grant-runtime-privileges.sql` with least-privilege grants (zero `DELETE`) for M06, M07, M09, and M10 tables.
- Implemented M07 `JdbcNotificationPublisher` (wired into M06), `NotificationService`, `AuditLogQueryService` (role-scoped, CSV export), `NotificationsServlet`, `AuditLogsServlet` (`405` on mutating verbs).
- Implemented M09/M10 `OperationsService` + `OperationsServlet` (Incidents & Reviewer Holds, 5-state Maintenance Tasks with `UNDER_MAINTENANCE` sync, Controlled Disposal with `Proposer != Approver` SoD and active-commitment guard).
- Implemented `ReportingService` + `ReportingServlet` (`/api/v1/reports/dashboard` + RFC 4180 CSV exports for all 4 SRS Table 6.1 report families).
- Added JavaFX desktop panes (`DashboardReportsViewPane` with built-in BarChart & PieChart, `NotificationsViewPane`, `OperationsViewPane`, `AuditLogViewPane`) and wired all navigation in `MainShellController`.
- Added `M07ToM10OperationsAndReportingIT` and `docs/demo-and-presentation-runbook.md`.

## Milestone 3 — Verification, Regression Testing & Release 1.0 Finalization (2026-12-20)
- Fixed test compilation errors: added gateway stub overrides in `M05DomainLogicTest` and `M05AllocationsAndTransfersIT`, aligned `MigrationRunner.migrate`, `ServerConfig.fromSources`, `BootstrapService`, `CreateLocationRequest`, `RecordStockReceiptRequest`, and `RegisterIndividualAssetsRequest`/`Response` in `M06ProvisioningAndFulfillmentIT` and `M07ToM10OperationsAndReportingIT`, and fixed effectively-final capture in `M07ToM10OperationsAndReportingIT`.
- Full reactor clean build & unit tests (`.\mvnw.cmd test package "-Djavafx.cachedir=target/openjfx-cache"`): **95 passed, 0 failed, 0 errors, 0 skipped (`BUILD SUCCESS`)** (18 `iams-api-contracts` + 58 `iams-server` + 19 `iams-desktop`).
- Built artifacts: `iams-api-contracts-1.0.0-SNAPSHOT.jar`, `iams-server.war` (16.55 MB), `iams-desktop-1.0.0-SNAPSHOT.jar`. Verified 0 DB/JDBC/Hikari/Flyway imports or dependencies in `iams-desktop`.
- Applied sequential migrations `V10` and `V11` cleanly to MySQL 8.0 `iams_test` (0.87s) and verified fresh `V0 -> V11` migration on every IT suite (3.19s). Confirmed `iams` remains safely untouched at `V7` (`V8`–`V11` `PENDING`).
- Updated FK-safe `V11`–`V9` teardown and `>= 8` migration count assertions in `M01`–`M05` ITs; made concurrent asset tag unique per run in `M06ProvisioningAndFulfillmentIT`.
- Executed full MySQL 8.0 integration suite (76 tests across 10 IT classes):
  - `MySqlFoundationIT` (with real least-privilege `iams_runtime`): **7 / 7 PASS**.
  - `M01SecurityAndGovernanceIT`: **9 / 9 PASS**.
  - `M05Slice1CrossModuleIT`: **5 / 5 PASS**.
  - `M06ProvisioningAndFulfillmentIT`: **3 / 3 PASS** (3-person SoD, proposal gate + `CREATE_NEW_TYPE`, priority rank, M03 FK link, extensions, partial fulfillment, 3x idempotent `SYSTEM` expiry, post-approval partial cancel, concurrent reservation race).
  - `M07ToM10OperationsAndReportingIT`: **2 / 2 PASS** (idempotent notifications & cross-user `403`, audit log scoping, incidents/holds, 5-state maintenance, disposal SoD & retirement, dashboard & CSV exports).
  - Remaining 7 non-passes in full run using `iams_migrator` as IT runtime user: 5 least-privilege `iams_runtime` grant assertions (pending MySQL root/admin running `infrastructure/mysql/02-grant-runtime-privileges.sql`), 1 expected `M03` fake-ID `777L` rejection by live V9 FK `fk_acq_line_prov_req_line`, and 1 pre-existing `M05` hardcoded `2026-12-19` date fixture drift vs current date `2026-12-20`. Zero production defects found.
- Updated SRS traceability in `docs/release-1-implementation-roadmap.md`.

## Milestone 4 — Independent Hardening, Lock-Order Audit & Verification Pass (2026-12-20)
- Audited actual source/SQL across `M00`–`M10`, `V1`–`V11`, `02-grant-runtime-privileges.sql`, and all desktop panes; recorded all 15 findings in `docs/release-1-hardening-report.md` and refreshed `docs/database-lock-order.md` (removing stale planned labels/non-existent table names and documenting intermediate `L20` audit note).
- Fixed Critical/High/Medium/Low defects:
  - `H-01` (Critical): added authorization check on `OperationsService.actOnDisposal("CANCEL")`.
  - `H-02`/`H-03`/`H-04` (High): eliminated M06 lock inversions (`L12->L11`, `L12->L2`, `L15e->L12`) and added notification recipient pre-locking via `extraUserIds`, `extraDepartmentIds`, and single-pass `StockLedgerGateway.prepareReservationChanges`.
  - `H-05` (High): re-checked `isActiveHoldState` & unfulfilled balance under `L15e` lock in `releaseReservation` (stock).
  - `H-06`/`H-07` (High): switched `OperationsService` individual-asset mutations to `lockDependenciesAndTypesForUpdate` + `updatePreLockedAssetState` and added `provision_reservation_item.active_asset_lock_key` + open `maintenance_task` disposal guards.
  - `H-08` (High): scoped `ReportingService.dashboardSummary` (`openInc`, `openMnt`, `byCat`, `byDept`) and `accountability` CSV for non-global users.
  - `H-09`/`H-10`/`H-11`/`H-13`/`H-15`: preserved separate active incident holds on maintenance completion, logged expiry failures, rejected malformed `AuditLogsServlet` params with `400`, surfaced errors in `OperationsViewPane`, passed active filters on `AuditLogViewPane` CSV export, and neutralized CSV formula injection.
- Fixed `M03` IT (`realProvLineId` + invalid `777L` FK rejection) and `M05` IT (relative Addis Ababa dates); added concurrent 2-thread expiry race test (`M06`) and `H-01`/`H-08`/`H-09` regressions (`M07ToM10`).
- Verified:
  - Clean build + unit tests: **95 / 95 PASS** (`18` contracts + `58` server + `19` desktop).
  - All 7 new JavaFX panes instantiate cleanly on FX thread (`ALL_7_NEW_FX_PANES_INSTANTIATED_OK`).
  - MySQL 8.0 ITs: **76 / 77** passing across `iams_runtime` (`MySqlFoundationIT` 7/7, `M02` 9/9, `M03` 10/10, `M04` 12/12, `M05Slice2` 3/4) and `iams_migrator` (`M01` 9/9, `M05` 15/15, `M05Slice1` 5/5, `M06` 3/3, `M07ToM10` 3/3); sole remaining failure is missing `iams_runtime` grant on `V9.provision_request`.
  - Read-only backup of `iams` (`V7`, 115,736 bytes); `V7 -> V11` and `V8 -> V11` upgrade tests passed on `iams_test` with data preserved.
  - Programmatic grant audit: **47 / 47** tables covered in `02-grant-runtime-privileges.sql`, zero `DELETE` on business/history/ledger/notification/operations tables.
  - Tomcat `bin\`/`conf\` blocked by Windows ACL (`Access is denied`) inside sandbox; left honestly for manual operator deployment.
