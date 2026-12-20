# IAMS — M06 Implementation Kickoff Prompt *(PRE-IMPLEMENTATION PREPARATION — GATED)*
## Resource Provisioning & Fulfillment (`M06`)

> [!CAUTION]
> **NOT AUTHORIZATION TO IMPLEMENT M06 NOW.**  
> This document is a **proposed future kickoff prompt** only. Do **not** write Java code, tests, Flyway migrations, SQL grants, POM edits, or contract changes until **ALL** gates below are formally satisfied:
> 1. **Formal M05 Acceptance:** **SATISFIED** — M00–M05 form the formally accepted baseline (`V1`–`V8` preserved untouched; Flyway `outOfOrder = false`). Perform a fresh live-repository inspection and `git status` check before starting Slice 1.
> 2. **Owner Approval of M06 Design Package:** **PENDING** — All 7 proposed documents (`docs/m06-*.md` and this prompt) must be reviewed and approved by the project owner.
> 3. **Disposition of All 16 Open Decisions:** **PENDING** — Every decision `OD-M06-01` through `OD-M06-16` in [m06-open-decisions.md](../m06-open-decisions.md) must have an explicit owner disposition recorded.
> 4. **Plan-First Gate:** Inspect the live accepted repository before editing anything, submit a verified file-by-file plan covering Slice 1 first, and wait for explicit owner approval before writing code.

---

## 1. Authoritative Baseline & Required Source Documents

Once gates 1–4 above are satisfied, your baseline is **M00–M05 formally accepted** (`V1`–`V8` immutable; Flyway `outOfOrder = false`).

Read before planning or coding:
1. [IAMS-SRS-2026.pdf](../../IAMS-SRS-2026.pdf) — especially Sections 1.3 (Table 1.4), 2.2, 2.3 (Table 2.3), 3.1 (Table 3.2), 4.7 (`FR-PRV-01`–`09`), 5.1, 6.1 (Table 6.3), 7 (`NFR-INT`, `NFR-CON`, `NFR-SEC`, `NFR-REL`), 9 (Figs 3b, 4, 5a, 5b), and 10 (Scenarios E & F).
2. [m06-requirement-traceability.md](../m06-requirement-traceability.md)
3. [m06-design-specification.md](../m06-design-specification.md)
4. [m06-database-design.md](../m06-database-design.md)
5. [m06-api-contracts.md](../m06-api-contracts.md)
6. [m06-cross-module-integration.md](../m06-cross-module-integration.md)
7. [m06-open-decisions.md](../m06-open-decisions.md) *(with owner dispositions recorded!)*
8. Existing M00–M05 acceptance records and `docs/m05-implementation-report.md`.

---

## 2. Mandatory Process: Inspect → Plan → Approval → Implement → Review

Follow the exact disciplined slice process used for M00–M05:
1. **Inspect** the live repository (`git status`, `git log`, `V1`–`V8`, `02-grant-runtime-privileges.sql`, `ServerServices.java`, `AcquisitionService.java`, `AssetTypeService.java`, `InventoryAssetLifecycleGateway.java`, `StockLedgerGateway.java`, `UserAccountService.java`, `AccountLifecycleService.java`, `DepartmentService.java`, `Permission.java`, `RolePermissionCatalog.java`, `AppBootstrapListener.java`, `IamsHttpClient.java`).
2. **Plan** each slice file-by-file with exact lock orders, SQL changes, API contracts, and tests.
3. **Wait for explicit approval** before editing.
4. **Implement** one slice at a time with full verification evidence.
5. **Independent Review** after the final slice before requesting formal M06 acceptance.

---

## 3. Proposed Implementation Slice Sequence *(Subject to Owner Approval)*

| Slice | Title & Scope | Required Verification Evidence |
|---|---|---|
| **Slice 1** | **Cross-Module Prerequisites (Additive Only):** M01 `FOR SHARE` role/membership/scope helpers + `ProvisionDeactivationGuard` SPI hook (per `OD-M06-12`); M02 `DepartmentInventoryReferenceQuery` composition; M03 `AssetTypeService.createAssetTypeOnConnection` (`OD-M06-11`) + `AcquisitionService.createAcquisition` sequence `4 -> 5 -> 6 -> 15c -> 15d -> 7` (narrow insertion/FK exception per `OD-M06-13`); M04 additive `StockLedgerGateway` split-phase reservation/reserved-fulfillment + `InventoryAssetLifecycleGateway` `updatePreLockedAssetState` & system-actor release (`OD-M06-06`); M05 additive split-phase `ProvisionFulfillmentGateway` (`OD-M06-05`). *(Plus M01 permissions only if `OD-M06-08` Option B chosen.)* | Full reactor unit tests + existing M01–M05 MySQL 8.0 ITs pass with zero regressions! |
| **Slice 2** | **`V9` Schema, Runtime Grants, Repositories & Live SPIs:** Create `V9__resource_provisioning_and_fulfillment.sql` (`m06_code_sequence`, `provision_policy_override`, `provision_request`, `provision_request_line`, `provision_approval_history`, `provision_reservation`, `provision_reservation_item`, `provision_reservation_extension`, `provision_fulfillment`, composite ownership keys/FKs, pair-nullability & null-safe SoD CHECKs, `V3.system_policy` seeds, optional system-actor row per `OD-M06-06`, optional `provision_notification` per `OD-M06-16`, forward FK `fk_acq_line_prov_req_line`). Update `02-grant-runtime-privileges.sql` (`iams` & `iams_test`). Implement whitelisted M06 repositories + `JdbcProvisionRequestLineDirectory` + `JdbcM06DeactivationProvisionGuard` + `JdbcM06DepartmentInventoryReferenceQuery`. | MySQL 8.0 migration (`V1..V9`, `outOfOrder=false`), CHECK/UNIQUE/composite-FK tests, `iams_runtime` zero-DELETE & append-only grant verification ITs, M03 `ProvisionRequestLineDirectory` ITs. |
| **Slice 3** | **Shared API Contracts (`iams-api-contracts`):** Add M06 enums and immutable request/response DTOs matching owner-approved `m06-api-contracts.md` (`@JsonProperty("isExpired")`, presence-aware `UpdateProvisionRequest`, `expectedVersion`). | `M06ContractsSerializationTest` (round-trip, omitted vs explicit `null`, boolean fidelity). |
| **Slice 4** | **Business Services, Servlets & `ServerServices` Wiring:** Implement `ProvisionPolicyService`, `ProvisionRequestService`, `ProvisionProposalService`, `ProvisionReservationService`, `ProvisionFulfillmentService`, `ReservationExpiryService`, `ReservationExpiryScheduler` (wired in `AppBootstrapListener`), M06 servlets, `web.xml`, and `ServerServices.createDefault(...)`. | Unit/domain logic tests + `M06WebContractTest` (RBAC, SoD, validation, `405` on `DELETE`, JSON envelopes, zero stack traces). |
| **Slice 5** | **MySQL 8.0 Integration, Rollback & Deterministic Concurrency Suite:** End-to-end `M06ProvisioningAndFulfillmentIT` covering Scenarios E & F (Phase 1), 3-person SoD (account + person ID), pre-Stage-2 proposal gate (`CREATE_NEW_TYPE` atomic rollback, `MAP`, `CLARIFY`, `REJECT`), category overrides & extension caps, partial fulfillment + idempotent expiry (`3x` runs), post-approval cancel preserving deliveries, acquisition-line linking, forced `AuditWriter` rollback, and barrier-synchronized concurrency tests for all 9 races in `m06-design-specification.md §7`. | Full `mvnw clean verify -Pintegration-tests` against real MySQL 8.0+ (0 failures, 0 skipped). |
| **Slice 6** | **JavaFX Desktop Client & Final Verification:** Extend `IamsHttpClient`, add `ProvisionRequestsViewPane`, `ProvisionReservationsViewPane`, `ProvisionPoliciesViewPane` (Admin), wire `MainShellController` capability gating, reuse `DesktopErrorSupport`, enforce `mutationInFlight` + selection-generation tokens + `409` Conflict Refresh UX. Produce consolidated `docs/m06-implementation-report.md`. | `M06HttpClientTest`, headless JavaFX `M06WorkflowsFlowTest`, `dependency:tree` confirming zero DB/JDBC/Flyway/Servlet deps in `iams-desktop`, final clean reactor run (`-Pintegration-tests`). |

---

## 4. Strict Scope Boundaries & Prohibited Changes

- **NEVER** modify `V1`–`V8` migrations or enable Flyway `outOfOrder = true`.
- **NEVER** add unapproved dependencies (no Quartz, Spring, ORM, Lombok, etc. — use JDK 21 `ScheduledExecutorService` and plain JDBC).
- **NEVER** merge `FR-BRW` (Temporary Borrowing — future **M08**), the general `FR-NTF-01` notification subsystem (future **M07**; minimal M06-specific notification support is permitted only if formally approved under `OD-M06-16`), `FR-USR-04` (escalation queue), `FR-VER`/`FR-INC`/`FR-MNT` (**M09**), `FR-DSP` (**M10**), or `FR-RPT` into M06.
- **NEVER** silently promote Phase 2 (`FR-PRV-05`) or Optional Polish (`FR-PRV-09`) unless explicitly approved in `OD-M06-03` / `OD-M06-04`.
- **NEVER** write directly to M01–M05 tables from M06 repositories or bypass M04/M05 gateways.
- **NEVER** violate the canonical 18-level global lock hierarchy (`m06-database-design.md §5`).
- **NEVER** add JDBC, MySQL, HikariCP, Flyway, or Servlet dependencies to `iams-desktop`.
- **NEVER** falsify a human `user_id` for scheduled expiry audit attribution (`OD-M06-06`).
- **NEVER** grant `DELETE` privileges on M06 business tables or `UPDATE`/`DELETE` on append-only tables (`provision_approval_history`, `provision_reservation_extension`, `provision_fulfillment`, `quantity_stock_ledger`, `movement_and_custody_history`, `audit_log`).

---

## 5. Final Independent Review Gate

Before requesting formal M06 acceptance, an independent reviewer must verify:
1. All owner dispositions (`OD-M06-01`–`16`) match code, schema, grants, API contracts, and UI.
2. Zero lock-order inversions across M00–M06 (18-level hierarchy).
3. All 9 race conditions verified with deterministic barrier/latch MySQL 8.0 ITs.
4. Forced `AuditWriter` rollback verified atomically.
5. `iams_runtime` least-privilege grants verified against real MySQL (`iams` and `iams_test`).
6. Zero regressions across all existing M00–M05 tests.
7. Clean `iams-desktop` dependency tree and clean `git status`.
