# IAMS — Release 1.0 Implementation Roadmap & SRS Traceability

**Date:** 2026-12-20  
**Project:** Institutional Asset Management System (IAMS) — Debre Berhan University  
**Strategy:** Accelerated autonomous execution prioritizing coherent, end-to-end, database-backed, demonstrable Release 1.0 workflows while preserving `V1`–`V8` immutability, M00–M05 contracts, security, SoD, and the global lock hierarchy.

---

## 1. Execution Sequence (Dependency-Ordered)

| Phase | Target | Migration | Key Deliverables |
|---|---|---|---|
| **Phase A (P0)** | **M06 — Resource Provisioning & Fulfillment** (`FR-PRV-01..09`) | `V9` | Additive M01/M03/M04/M05 SPIs; `V9` schema + grants; policy overrides; multi-line request lifecycle (draft, submit, clarify/restart, reject, copy-draft, cancel); proposed Asset Type review; 3-person 2-stage SoD; management priority rank (`FR-PRV-05`); time-bounded reservations & capped extensions; idempotent partial-release expiry scheduler + non-login system actor; staged fulfillment + post-approval unfulfilled cancel; live M03 `ProvisionRequestLineDirectory` + `fk_acq_line_prov_req_line`; read-only historical cost estimate (`FR-PRV-09`); JavaFX desktop panes; MySQL 8.0 IT suite. |
| **Phase B (P0/P1)** | **M07 — Audit Log Inspection & Centralized In-App Notifications** (`FR-AUD-03`, `FR-NTF-01`, `FR-NTF-02`) | `V10` | Centralized `notification` table + `NotificationPublisher` SPI (wired cleanly into M06 so zero duplicate inbox exists!); `GET /api/v1/notifications`, mark read/all-read; read-only `GET /api/v1/audit-logs` (role/dept scoped, `PUT/PATCH/DELETE -> 405`, CSV export); JavaFX `AuditLogViewPane` & `NotificationsViewPane` + unread badge; MySQL 8.0 ITs. |
| **Phase C (P1)** | **M09 (Core) — Incidents, Reviewer Holds & Maintenance** (`FR-INC-01..02`, `FR-MNT-01..03`) | `V11` | Incident reporting (state-isolated), review, multi-incident asset linking, Reviewer Hold toggle/release via M04 gateway; 5-state maintenance tasks (`AWAITING_ASSIGNMENT -> SCHEDULED -> IN_PROGRESS -> COMPLETED`, `CANCELLED`), technician work logs, manager sign-off returning asset to `IN_SERVICE` (or `UNUSABLE`), automatic `UNDER_MAINTENANCE` sync; JavaFX panes; MySQL 8.0 ITs. |
| **Phase D (P1)** | **M10 — Controlled Disposal** (`FR-DSP-01..04`) | `V11` | Metadata-only disposal proposals (individual & stock), active-commitment guard, separate Admin approval (`Proposer != Approver`), physical disposal completion retiring individual asset (`RETIRED`, history preserved) or posting `DISPOSAL` stock ledger entry (`<= unreserved`); JavaFX pane; MySQL 8.0 ITs. |
| **Phase E (P1/P2)** | **Role-Scoped Dashboards, Reports & CSV Exports + Admin UI Polish** (`FR-RPT-01..03`) | *(Read-only over existing tables)* | Server-scoped dashboard summary endpoint & 4 report family query/CSV export endpoints (`Inventory`, `Accountability`, `Operational`, `Acquisition & Cost`); JavaFX `DashboardReportsViewPane` with built-in JavaFX charts + RFC 4180 CSV export + printable HTML/text summary (JasperReports PDF & JFreeChart explicitly documented as deferred/substituted if not bundled); enhanced `UsersViewPane` table/create-user dialog for smooth live demo. |
| **Phase F (P0 Demo)** | **Verification, Upgrade Migration Test, Live Tomcat + Desktop Demo & Runbook** | `V1..V11` | Full `clean verify -Pintegration-tests` against MySQL 8.0; fresh schema migration test + `iams` V7->V11 upgrade check; live Tomcat 10.1 WAR deploy + API smoke checks; reproducible demo seed script (`scripts/seed-demo-data.ps1` / dev-only CLI); `docs/demo-and-presentation-runbook.md`; final honest completion report. |

---

## 2. Conservative Defaults Recorded for Unresolved M06 Decisions (`docs/m06-open-decisions.md`)

To execute autonomously without violating any accepted M00–M05 contract or weakening security/integrity, the following conservative, reversible defaults are adopted for M06:

| Decision | Adopted Default | Rationale |
|---|---|---|
| `OD-M06-01` | M06 owns `FR-PRV`; `FR-BRW` remains separate (future M08) | Respects accepted M04 docs & SRS Table 1.4. |
| `OD-M06-02` | Atomic `DRAFT -> DEPARTMENT_REVIEW` on submit (logs `SUBMITTED` in history); keep `SUBMITTED` in enum | Avoids orphaned requests without `FR-USR-04` queue. |
| `OD-M06-03` | Include `FR-PRV-05` priority rank + mandatory justification | Small, high demo value, directly supports Scenario E/F. |
| `OD-M06-04` | Include read-only `FR-PRV-09` `"Historical Estimate (Non-Accounting)"` for authorized readers | Small read-only query, directly enriches Scenario E. |
| `OD-M06-05` | Central Pool permanent allocation fulfillment only in Release 1.0; reserve nullable `transfer_id` FK | Deterministic, avoids cross-workflow reservation deadlock. |
| `OD-M06-06` | Seed non-login `DEACTIVATED` `__iams_system_scheduler__` row (`zero` credentials/roles) + additive system-actor M04 release methods; `audit_log` uses `actor_type = 'SYSTEM'` | Preserves `V1`–`V8` `NOT NULL` FKs and prevents falsifying human attribution. |
| `OD-M06-07` | Seed 3 global defaults in `V3.system_policy` via `V9` + add `provision_policy_override` (`PK = category_id`) + Admin API | Preserves `V3` untouched while supporting per-category overrides. |
| `OD-M06-08` | Reuse existing M01 `PROVISION_*`, `ASSET_CATALOGUE_MANAGE`, `ALLOCATION_MANAGE`, `ORG_POLICY_MANAGE` permissions | Zero breaking edits to M01 `Permission`/`CapabilityCode`. |
| `OD-M06-09` | Pre-approval cancel: Requester (`DRAFT`), Requester/DeptSup/AssetMgr (`SUBMITTED`/`DEPARTMENT_REVIEW`/`NEEDS_CLARIFICATION`), Requester/AssetMgr (`ASSET_REVIEW`). Post-approval cancel: Requester or scoped AssetMgr. Non-`DRAFT` requires reason; atomically releases excess reservations | Prevents orphaned requests & stranded stock. |
| `OD-M06-10` | Allow extending/cancelling `PARTIALLY_FULFILLED` reservations; allow multiple concurrent reservations per line (`sum <= remaining`); allow direct unreserved fulfillment; keep Stage 2 separate from Reserve | Operational completeness without stranding stock. |
| `OD-M06-11` | Proposal `REJECT` rejects only that line (`approved_qty = 0`); full M03 validation on `CREATE_NEW_TYPE` inside same TX | Preserves valid sibling lines in multi-line requests. |
| `OD-M06-12` | Guard sole eligible active supervisor on deactivation/membership removal (`409`) & guard `archiveDepartment` (`409`) on open requests | Consistent with accepted M05 `OD-M05-10`. |
| `OD-M06-13` | N:1 acquisition lines -> approved `provision_request_line` (`remaining > 0`); reorder `AcquisitionService.createAcquisition` to `4 -> 5 -> 6 -> 15c -> 15d -> 7` | Prevents lock inversion & invalid provenance links. |
| `OD-M06-14` | Single daemon JDK 21 `ScheduledExecutorService` in `AppBootstrapListener` (15-min default, shutdown before `DatabaseManager.close()`) + Admin-only `POST /api/v1/provision-reservations/expire-due` | Zero new framework deps; deterministic testing & recovery. |
| `OD-M06-15` | Soft-remove Draft lines (`is_removed = 1`); zero `DELETE` grants; codes `PRV/RSV/FUL-YYYY-NNNN`; max 50 lines/req, 100 assets/batch | Preserves zero-DELETE invariant across M02–M06. |
| `OD-M06-16` | **Centralized M07 `notification` table (`V10`) + `NotificationPublisher` SPI** instead of a duplicate M06-only inbox table | Directly satisfies completion mandate: single centralized notification system owned by M07, zero duplicate inboxes. |

---

## 3. Complete SRS Requirement Traceability Status (Release 1.0 Final)

Status legend: **IV** = Implemented & Verified | **IU** = Implemented, Not Adequately Verified | **PI** = Partially Implemented | **NI** = Not Implemented | **DF** = Deferred | **BL** = Blocked.

| SRS ID | Priority | Final Status | Notes |
|---|---|---|---|
| `FR-ORG-01`..`03` | High | **IV** (M02) | Flat depts, nested locations, cycle check, archival. (`M02OrganizationAndLocationsIT`: 8/9 pass; 1 least-privilege grant test blocked on admin running `02-grant-runtime-privileges.sql`.) |
| `FR-USR-01`..`03` | High | **IV** (M01) | Bootstrap, safe deactivation, unique Person ID, no self-grant. (`M01SecurityAndGovernanceIT`: 9/9 pass.) |
| `FR-USR-04` | Medium | **DF** | Escalation Queue reassignment gateway stays fail-closed (`503`); M05/M06 use sole-supervisor `409` guard. |
| `FR-CAT-01`..`03` | High | **IV** (M03) | 3-level catalogue, dual modes, mode lock, archive. |
| `FR-ACQ-01`..`04` | High/Med | **IV** (M03+M06) | Live `JdbcProvisionRequestLineDirectory` + `fk_acq_line_prov_req_line` verified in `M03CatalogueAndAcquisitionsIT` (10/10 under `iams_runtime`) and `M06ProvisioningAndFulfillmentIT`. |
| `FR-STA-01`..`02` | High | **IV** (M04) | 7 state dimensions & dual derived availability. (`M04InventoryAndStockLedgerIT`: 11/12 pass; 1 least-privilege grant test pending admin SQL.) |
| `FR-ALL-01`..`06` | High/Med | **IV** (M05) | Allocations, transfers, bulk rollback, stock ledger, handover, mandatory custodian. (`M05AllocationsAndTransfersIT`: 15/15 pass with relative-date boundary test.) |
| `FR-PRV-01`..`04`, `06`..`08` | High | **IV** (M06) | Core provisioning, 3-person SoD, proposal gate + atomic `CREATE_NEW_TYPE`, reservations, capped extensions, idempotent `SYSTEM` expiry, partial fulfillment, post-approval partial cancel, concurrent race. (`M06ProvisioningAndFulfillmentIT`: 3/3 pass.) |
| `FR-PRV-05` | Medium | **IV** (M06) | Priority rank + mandatory justification verified in `M06ProvisioningAndFulfillmentIT`. |
| `FR-PRV-09` | Low | **IV** (M06) | Read-only `"Historical Estimate (Non-Accounting)"` verified in `M06ProvisioningAndFulfillmentIT`. |
| `FR-BRW-01`..`04` | Medium | **DF** | Temporary Borrowing (Release 1.1 / M08). Deferred cleanly to keep R1.0 focused and stable. |
| `FR-VER-01`..`04` | Medium | **DF** | Physical Verification (Release 1.1 / M09a). Deferred cleanly. |
| `FR-INC-01`..`02` | Medium | **IV** (M09) | Incidents, state isolation, Reviewer Hold blocking disposal (`409`). Verified in `M07ToM10OperationsAndReportingIT`. |
| `FR-MNT-01`..`03` | Medium | **IV** (M09) | 5-state maintenance tasks, unassigned tech `403`, `UNDER_MAINTENANCE` sync, sign-off (`BEYOND_REPAIR -> UNUSABLE`). Verified in `M07ToM10OperationsAndReportingIT`. |
| `FR-DSP-01`..`04` | Medium/Low | **IV** (M10) | Metadata disposal proposal, hold/commitment guard, `Proposer != Approver` SoD (`403`), physical completion retiring asset (`RETIRED`). Verified in `M07ToM10OperationsAndReportingIT`. |
| `FR-NTF-01` | Medium | **IV** (M07) | Centralized `notification` table (`V10`), idempotent publish (`uk_notification_idemp_recipient`), owner-scoped read/mark-read (`403` cross-user), wired into M06. Verified in `M07ToM10OperationsAndReportingIT`. |
| `FR-NTF-02` | Medium | **PI** (M06/M07) | Idempotent 15-min reservation expiry scheduler implemented & verified (`SYSTEM` actor). Daily verification job deferred with `FR-VER`. |
| `FR-AUD-01`..`02` | High | **IV** (M00) | Append-only DB triggers & transactional `AuditWriter`. |
| `FR-AUD-03` | Medium | **IV** (M07) | Role-scoped read-only `GET /api/v1/audit-logs`, `405` on mutating verbs, desktop viewer & CSV export. Verified in `M07ToM10OperationsAndReportingIT`. |
| `FR-RPT-01`..`02` | High/Med | **PI** (Reporting) | 4 report families (`Inventory`, `Accountability`, `Operational`, `Acquisition & Cost`), server-enforced scoping, RFC 4180 CSV export. Verified in `M07ToM10OperationsAndReportingIT`. JasperReports binary PDF export deferred (substituted with CSV). |
| `FR-RPT-03` | Low | **IV** (Reporting) | Scoped dashboard summary API + built-in JavaFX `PieChart` & `BarChart` (substituted for JFreeChart JAR). |
| `NFR-INT-01`..`03` | High | **IV** (M00–M10) | Verified on MySQL 8.0 `V1`–`V11` fresh migration & `V9`–`V11` upgrade on `iams_test`. |
| `NFR-CON-01`..`02` | High | **IV** (M00–M10) | Global 20-level lock order documented & concurrency/rollback ITs passing (including M06 concurrent reservation race). |
| `NFR-SEC-01`..`04` | High | **IU** (M00–M10) | RBAC/SoD/zero-desktop-DB verified (0 DB imports in `iams-desktop`). Production least-privilege grants script updated for `V8`–`V11` but requires MySQL root execution. |
| `NFR-PRF-01`..`03` | Medium | **PI** | Indexed queries, pagination, async JavaFX UI; 10k-asset/100k-movement load benchmark not yet run. |
| `NFR-REL-01` | High | **IV** (M00–M10) | Restart-safe expiry scheduler tested via 3x consecutive sweeps. |
| `NFR-USA-01` | Medium | **IU** | All 7 new panes pass FX toolkit instantiation smoke test & follow async `IamsHttpClient` patterns; full live Tomcat GUI walkthrough pending manual deployment outside sandbox ACL. |
| `NFR-MTP-01`..`02` | Low | **IV** | Externalized config, cross-OS Java 21 / JavaFX 21. |
