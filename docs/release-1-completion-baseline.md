# IAMS — Release 1.0 Completion Baseline

**Date:** 2026-12-20  
**Project:** Institutional Asset Management System (IAMS) — Debre Berhan University  
**SRS Source:** [IAMS-SRS-2026.pdf](../IAMS-SRS-2026.pdf) (ISO/IEC/IEEE 29148:2018, 50 pages)  
**Purpose:** Grounded inventory of actual repository state, build/test status, database state, working entry points, and missing workflows prior to executing the Release 1.0 completion pass.

---

## 1. Repository & Maven Structure

Three-module Maven reactor (`et.edu.dbu.iams:iams-parent:1.0.0-SNAPSHOT`, Java 21 LTS):

| Module | Packaging | Verified Role & Isolation |
|---|---|---|
| `iams-api-contracts` | `jar` | Pure transport DTOs/enums (Jackson annotations only; zero JDBC, Servlet, or JavaFX deps). |
| `iams-server` | `war` | Jakarta Servlet 6.0 backend (`iams-server.war`) for Apache Tomcat 10.1; HikariCP, Flyway 10.20.1, BouncyCastle Argon2id, MySQL 8.0+ Connector/J, Jackson, SLF4J/Logback. |
| `iams-desktop` | `jar` | Standalone JavaFX 21 desktop client communicating strictly via `java.net.http.HttpClient.sendAsync()` HTTP/JSON. Zero DB drivers, credentials, or Flyway deps (enforced by test). |

---

## 2. Environment Observed

| Component | Observed Status |
|---|---|
| Java | JDK `21.0.11` LTS (`Oracle Corporation`) |
| Maven | `.\mvnw.cmd` — Apache Maven `3.9.6` (Note: global `mvn` fails with `ClassNotFoundException` in sandbox; wrapper works cleanly) |
| MySQL | MySQL Server `8.0.44` running on `127.0.0.1:3306` |
| Apache Tomcat | Installed at `C:\tomcat\apache-tomcat-10.1.62` |
| `iams_test` schema | Migrated cleanly through **V8** (`init infrastructure` … `allocations transfers and movements`) |
| `iams` schema | Migrated through **V7** (missing **V8** — must migrate sequentially forward without destructive changes) |
| Git branch | `main` at commit `36ac6ad` (`fix(m05): consolidated final correction pass...`). Modified: `IAMS-SRS-2026.pdf`; Untracked: proposed M06 docs (`docs/m06-*.md`, `docs/prompts/M06-implementation-kickoff.md`). |

---

## 3. Baseline Build & Test Status

**Unit Tests Executed (`.\mvnw.cmd test -Djavafx.cachedir=target/openjfx-cache`):** **93 passed, 0 failures, 0 errors, 0 skipped — `BUILD SUCCESS` (37.0s)**
- `iams-api-contracts`: **16** passed (`ApiContractsSerializationTest`, `M02`, `M03`, `M04`, `M05`).
- `iams-server` Surefire: **58** passed (audit, auth, authorization, M03 validation, config, M04 domain, M05 Slice 1/2/domain, org hierarchy, web contracts).
- `iams-desktop` Surefire + headless JavaFX 21: **19** passed (config, HTTP clients, auth/session flow, shell smoke, M02/M03/M04/M05 flows).

**Prior Recorded MySQL 8.0 ITs (per `docs/m05-implementation-report.md`):** **71 ITs** passed (total 164 across reactor). *Not yet re-run in this session; will run after implementing new slices.*

---

## 4. Existing Modules & Implementation Status (M00–M05 Baseline)

| Module | Migrations | Backend Status | Desktop UI Status | Notes / Gaps |
|---|---|---|---|---|
| **M00 — Foundations** | `V1` | Implemented & tested | `Foundation Status` view | `audit_log` append-only triggers (`BEFORE UPDATE`, `BEFORE DELETE`), `TransactionManager`, `JdbcAuditWriter`, `RequestCorrelationFilter`, `TransportSecurityFilter`, health endpoints `/api/v1/health/live` & `/ready`. |
| **M01 — Auth, Users, Roles & Authz** | `V3`, `V5` | Implemented & tested | `Sign In & Setup`, `My Session`, basic `Users & Governance` text-area pane | Bootstrap CLI + loopback endpoint, Argon2id, opaque sessions, idle timeout, deactivation guards, RBAC + SoD (`SeparationOfDuties`). **UI Gap:** `Users & Governance` lacks interactive Create User / Role / Dept / Scope forms (currently basic search/text-area + deactivate + policy timeout). **Backend Gap:** `OpenWorkflowAssignmentGateway` & `EscalationQueueGateway` are fail-closed (`503`). No general `system_policy` category override endpoint. |
| **M02 — Departments & Locations** | `V2`, `V6` | Implemented & tested | `DepartmentsViewPane`, `LocationsViewPane` | Flat departments, loop-free location tree (6 types), optional location custodian, archive guards. |
| **M03 — Asset Catalogue & Acquisition** | `V4`, `V5` | Implemented & tested | `CatalogueViewPane`, `AcquisitionsViewPane` | Categories, asset types with locked `inventory_mode`, multi-line acquisitions, partial deliveries, audited correction notes. **Integration Gap:** `ProvisionRequestLineDirectory` is `FailClosedProvisionRequestLineDirectory` (`503`). `acquisition_line.originating_provision_request_line_id` has no FK yet. |
| **M04 — Inventory & Stock Ledger** | `V7` | Implemented & tested | `InventoryViewPane` | `individual_asset` (7 dimensions, derived availability), `quantity_stock_bucket`, append-only `quantity_stock_ledger`, split-phase paired movement SPI. **Gap for M06/M09/M10:** Needs system-actor reservation release (`releaseReservedAssetBySystem`, `prepareReservationChange`), pre-locked asset write (`updatePreLockedAssetState`), reserved-stock fulfillment SPI, and maintenance/hold/retirement gateway methods. |
| **M05 — Allocations, Transfers & Movements** | `V8` | Implemented & tested | `AllocationsViewPane`, `MovementsViewPane`, `TransfersViewPane` | Bulk allocation batches (all-or-nothing), location-only moves, custodian changes, permanent/temporary transfers with 3-party SoD, two-step temp return, conversion to permanent, `movement_and_custody_history`. **Gap for M06:** Needs `ProvisionFulfillmentGateway` (split-phase batch header + history append for reserved Central Pool assets). |

---

## 5. Working Application Entry Points

- **Migrations:** `et.edu.dbu.iams.server.db.MigrationRunner migrate` (explicit CLI, never run by Tomcat startup).
- **Bootstrap Admin CLI:** `et.edu.dbu.iams.server.auth.BootstrapAdminCommand` (issues 10-min loopback challenge token).
- **Backend WAR:** `iams-server/target/iams-server.war` -> deploy to `C:\tomcat\apache-tomcat-10.1.62\webapps\`.
  - Health: `GET /iams-server/api/v1/health/live`, `GET /iams-server/api/v1/health/ready`
  - Auth: `/api/v1/bootstrap/*`, `/api/v1/auth/*`, `/api/v1/users/*`
  - Org: `/api/v1/departments/*`, `/api/v1/locations/*`
  - Catalogue/Acq: `/api/v1/catalogue/categories/*`, `/api/v1/catalogue/types/*`, `/api/v1/acquisitions/*`, `/api/v1/acquisition-corrections/*`
  - Inventory/Movement: `/api/v1/inventory/assets/*`, `/api/v1/inventory/stock-buckets/*`, `/api/v1/inventory/stock-receipts`, `/api/v1/inventory/allocations/*`, `/api/v1/inventory/stock-allocations`, `/api/v1/inventory/stock-transfers`, `/api/v1/inventory/stock-returns`, `/api/v1/inventory/movements`, `/api/v1/inventory/transfers/*`
- **Desktop Client:** `.\mvnw.cmd -pl iams-desktop javafx:run` (`et.edu.dbu.iams.desktop.IamsDesktopLauncher`).

---

## 6. Missing Modules & Integrations (Post-M05)

1. **M06 — Resource Provisioning & Fulfillment (`FR-PRV-01..09`):** Design documents exist as `PROPOSED — NOT OWNER-APPROVED`; **zero Java code, contracts, migration `V9`, or UI exist**.
2. **M07 — Audit Log Inspection, Notifications & Escalation (`FR-AUD-03`, `FR-NTF-01`, `FR-NTF-02`, `FR-USR-04`):** `audit_log` writes exist, but **no read-only audit log query endpoint or desktop UI** exists. No centralized in-app notification table, API, or UI exists. No escalation queue exists.
3. **M08 — Temporary Borrowing (`FR-BRW-01..04`):** Not implemented (Phase 2).
4. **M09 — Physical Verification, Incidents & Maintenance (`FR-VER-01..04`, `FR-INC-01..02`, `FR-MNT-01..03`):** Not implemented (Phase 2).
5. **M10 — Controlled Disposal (`FR-DSP-01..04`):** Not implemented (Phase 2).
6. **Reporting & Dashboards (`FR-RPT-01..03`):** Not implemented (note: JasperReports & JFreeChart are not yet in `pom.xml`).
7. **Demo Seed & Presentation Readiness:** No reproducible demo-data script/runbook exists yet for the academic presentation.

---

## 7. Concrete Correctness & Architectural Observations

1. **`V3.system_policy` PK Limitation:** `PRIMARY KEY (policy_key)` prevents storing multiple `CATEGORY` rows for the same `policy_key`. Per-category reservation overrides require a dedicated `provision_policy_override` table (preserving `V3` untouched).
2. **`AcquisitionService.createAcquisition` Lock Order:** Currently calls `provisionRequestLineDirectory.validateApprovedLine(...)` before acquiring `acquisition_code_sequence` (Level 5) and inserting `acquisition` (Level 6). Must reorder to `4 -> 5 -> 6 -> 15c -> 15d -> 7` when wiring live M06 `JdbcProvisionRequestLineDirectory`.
3. **System Actor Attribution (`FR-PRV-07`):** `V7.individual_asset.updated_by_user_id` and `V7.quantity_stock_ledger.acted_by_user_id` are `NOT NULL` FKs to `user_account(user_id)`. Automated expiry needs a non-login `DEACTIVATED` system service row (`__iams_system_scheduler__`, zero credentials/roles) used exclusively inside dedicated system-actor M04 gateway methods, with `audit_log` recording `actor_type = 'SYSTEM'`.
4. **Database `iams` Migration Lag:** `iams` is at V7 while `iams_test` is at V8. `02-grant-runtime-privileges.sql` must be re-applied cleanly after migrating `iams` and `iams_test` forward.
5. **Zero Existing M06–M10 Runtime Grants:** Least-privilege table grants must be extended in `infrastructure/mysql/02-grant-runtime-privileges.sql` for every new table created in `V9+`.
6. **Desktop `Users & Governance` UX:** Currently uses plain text area/ID input fields rather than a structured table and Create User / Assign Role / Dept / Scope form — upgrading this greatly improves live demo clarity.
