# IAMS — M04 Implementation Kickoff Prompt *(HISTORICAL / SUPERSEDED)*
## Inventory State & Stock Ledger (`M04`)

> [!IMPORTANT]
> **SUPERSEDED DOCUMENT — DO NOT USE AS NEXT ACTION.**  
> M04 (`V7`, individual assets, quantity stock receipts & ledger, scoped reads, M01/M02/M03 concrete SPIs, M05–M10 SPI gateways, JavaFX UI, and the Correction & Finalization Pass) is **already implemented and awaiting owner acceptance**. See [m04-implementation-report.md](../m04-implementation-report.md) for current implementation and verification status. The original kickoff prompt text is preserved verbatim below for historical reference only.

---

You are starting **M04: Inventory State & Stock Ledger** of the Institutional Asset Management System (IAMS), Release 1.0, for Debre Berhan University.

**CRITICAL GOVERNANCE RULES:**
1. **Start with repository inspection and a written implementation plan.** Do NOT modify production source code, SQL migrations, tests, or configuration until your plan has been reviewed and approved in this chat.
2. **Verify every claimed prerequisite directly in the repository before trusting this kickoff prompt.** If the repository differs materially from the stated baseline below, OR if any of the M01 / M02 (`V6`) / M03 coordination dependencies have not yet been accepted/committed or are missing/broken, **STOP immediately**, report the discrepancy/blocker, and do NOT write M04 code.

---

## 1. Authoritative Architecture & Module Boundaries

Preserve the accepted IAMS architecture:
- Java 21, Maven multi-module (`iams-api-contracts`, `iams-server`, `iams-desktop`)
- Apache Tomcat 10.1 / Jakarta Servlet 6 backend (`iams-server`)
- JavaFX 21 HTTP/JSON desktop client (`iams-desktop`) — **never** connects directly to MySQL (`dependency:tree` must remain free of `com.mysql`, `com.zaxxer`, `org.flywaydb`, `jakarta.servlet`)
- MySQL 8.0+ InnoDB (`utf8mb4`, `utf8mb4_unicode_ci`, UTC `DATETIME(6)`)
- HikariCP + JDBC (`TransactionManager` single-connection transactions, `AuditWriter.append` transactional `AuditCategory.BUSINESS` & `AUTHORIZATION_DENIAL`)
- Flyway migrations (`outOfOrder = false`, historical migrations immutable)

### Strict Module Ownership
- **M00:** Infrastructure, `DatabaseManager`, `TransactionManager`, `JdbcAuditWriter`, servlet error/header mapping. **Do not modify accepted M00 behavior.**
- **M01:** Auth, sessions, users, `Permission`, `RolePermissionCatalog`, `AuthorizationService`, `InventoryCollectionScope`, `AccountLifecycleService`. **Do not add new `Permission` entries or modify M01 unless explicitly authorized.**
- **M02:** Departments, physical locations, `location_hierarchy_lock`, `LocationInventoryReferenceQuery`, `V6` location custodians. **Do not put M02 archive logic into M04.**
- **M03:** Asset categories, asset types, acquisitions, acquisition lines, correction notes, `AcquisitionRegistrationGateway` split-phase consumption/auditing. **M04 must never directly mutate M03 acquisition tables or construct M03 audit events.**
- **M04 (Your Scope):** `V7` schema (`individual_asset`, `quantity_stock_bucket`, `quantity_stock_ledger`), initial registration from M03 acquisition lines (individual + quantity `RECEIPT`), computed `DerivedAvailability` (SRS Table 2.2), scoped inventory/stock/ledger read endpoints, concrete M01/M02/M03 SPI implementations (`JdbcActiveCustodyQuery`, `JdbcAssetTypeInventoryReferenceQuery`, `JdbcLocationInventoryReferenceQuery` or live-table verification of `DefaultLocationInventoryReferenceQuery`), and clean SPI boundaries (`InventoryAssetLifecycleGateway`, `StockLedgerGateway`) for M05–M10.
- **Explicit Scope Exclusions (DO NOT IMPLEMENT IN M04):** Allocations & bulk allocations (`M05`), transfers/moves/custodian changes (`M05`), provisioning/reservations (`M06`), temporary borrowing (`M08`), physical verification/discrepancies/incidents/Reviewer Holds/maintenance (`M09`), controlled disposal/`RETIRED` transitions (`M10`).

---

## 2. Expected Repository Baseline & Pre-M04 Coordination State

Inspect the actual files, `git status`, `git log`, and `docs/cross-module/m04-coordination-readiness-report.md` first. Expected baseline after M03 + Coordination Pass:
- Migrations `V1` through `V6__location_custodian_integration.sql` already exist and pass Flyway validation with `outOfOrder = false`:
  - `V1__init_infrastructure.sql` (M00)
  - `V2__organization_and_locations.sql` (M02)
  - `V3__auth_and_users.sql` (M01)
  - `V4__asset_catalogue_and_acquisitions.sql` (M03)
  - `V5__inventory_scope_category_integration.sql` (M01/M03)
  - `V6__location_custodian_integration.sql` (M02 deferred Location Custodian FK)
- **M01 (`OD-M04-13`):** `AuthorizationService` provides `authorizeCentralPoolIntake` (`Permission.ASSET_CATALOGUE_MANAGE`), `authorizeInventoryRead` (`Permission.ALLOCATION_READ`), and `authorizeInventoryCollectionQuery` returning `InventoryCollectionScope` (`appendSqlPredicate(...)` enforces SQL filtering so department-restricted Asset Managers can register category-authorized Central Pool items without gaining unrestricted Central Pool collection visibility). No `INVENTORY_REGISTER`/`INVENTORY_READ` permissions exist.
- **M02 Archive Guard:** `LocationInventoryReferenceQuery` exists; `LocationService.archiveLocation` calls it after locking `location_hierarchy_lock -> location (FOR UPDATE)`. `DefaultLocationInventoryReferenceQuery` currently implements pre-M04 fallback + indexed `FOR UPDATE` current reads in `quantity_stock_bucket -> individual_asset` order. Once `V7` introduces both tables, verify or replace with `JdbcLocationInventoryReferenceQuery` and run live-table `REPEATABLE READ` & archive tests.
- **M03 Split-Phase Gateway:** `AcquisitionRegistrationGateway` exposes `lockAndConsumeRegistrableQuantity(...)` (returns immutable `AcquisitionRegistrationConsumptionResult` with `PendingRegistrationAudit` descriptors without writing `audit_log`) and `appendRegistrationAudits(...)` (appends M03 audit events once on the exact same `Connection`, actor, and `requestId`).
- **M04 Design Package (`docs/m04-*.md`):** Read all five reconciled documents in full (`m04-design-specification.md`, `m04-database-design.md`, `m04-implementation-plan.md`, `m04-open-decisions.md`, `m04-requirement-traceability.md`). Note that the Coordination Pass left coordination changes implemented and tested (`96/96` against MySQL 8.0.44), awaiting owner review/acceptance; **confirm with the user/repo history that the coordination pass is accepted before starting implementation.**

---

## 3. Non-Negotiable M04 Design & Technical Requirements

Follow `docs/m04-design-specification.md` and `docs/m04-database-design.md` strictly:

1. **Database Schema & Grants (`V7__inventory_state_and_stock_ledger.sql` + `infrastructure/mysql/02-grant-runtime-privileges.sql`):**
   - `V6` must already be applied; `V7` follows `V6`; `flyway.outOfOrder` stays `false`; never alter `V1`–`V6`.
   - `individual_asset`: `asset_tag` (`1..64` regex `^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`), `asset_tag_canonical` (`trim().toUpperCase(Locale.ROOT)` + `UNIQUE KEY uk_individual_asset_tag_canonical`), optional `serial_number`, `asset_type_id`, mandatory `acquisition_line_id`, mandatory `location_id` (`idx_ind_asset_location (location_id, operational_state)`), nullable `responsible_department_id` (`NULL` = Central Pool), nullable `individual_custodian_user_id`, 6 stored state dimensions (`operational_state`, `asset_condition`, `allocation_state`, `reviewer_hold_active`, `reviewer_hold_reason`, `verification_state`, `last_verified_at_utc`, `retired_at_utc`), NEVER persisted `DerivedAvailability`.
   - Enforce exact invariants including `chk_ind_asset_pool_consistency`: `(allocation_state <> 'ALLOCATED' OR responsible_department_id IS NOT NULL) AND (allocation_state <> 'UNALLOCATED' OR responsible_department_id IS NULL)` (so `ALLOCATED` requires non-`NULL` dept, `UNALLOCATED` requires `NULL` dept, `RESERVED` allows either), plus `chk_ind_asset_retired_clean` (`RETIRED` => `UNALLOCATED`, `NULL` dept, `reviewer_hold_active = 0`, `NULL` custodian, non-`NULL` `retired_at_utc`).
   - `quantity_stock_bucket`: `(asset_type_id, location_id, department_scope_key)` where `department_scope_key BIGINT GENERATED ALWAYS AS (COALESCE(responsible_department_id, 0)) STORED` + `UNIQUE KEY uk_qsb_identity`; `idx_qsb_location (location_id, on_hand_quantity)`; `INT` `on_hand_quantity >= 0` & `reserved_quantity >= 0 AND reserved_quantity <= on_hand_quantity`, `Math.addExact` overflow safety (`0..2,147,483,647`), `verification_state` default `PENDING`.
   - `quantity_stock_ledger`: append-only ledger with movement-specific `CHECK`s across `RECEIPT`, `RESERVATION` (`quantity_delta = 0`, `reserved_delta <> 0`), `ALLOCATION`, `TRANSFER`, `RETURN`, `DISPOSAL`, `ADJUSTMENT`; index `(bucket_id, occurred_at_utc, ledger_entry_id)`. `StockLedgerGateway` enforces transactional cross-row invariants including paired two-entry `TRANSFER` conservation (`-N` source / `+N` destination sharing `reference_entity_id`, locked in `bucket_id ASC` order, forbidding single-bucket transfer).
   - `QuantityStockRepository` is the **exclusive writer** of `on_hand_quantity`/`reserved_quantity`, always under `bucket_id FOR UPDATE` paired atomically with `quantity_stock_ledger` `INSERT` and ledger-sum consistency check (`SUM(quantity_delta)`, `SUM(reserved_delta)`) failing closed without silent auto-repair.
   - Least-privilege grants for `iams_runtime` (in both `iams` and `iams_test`): `SELECT, INSERT, UPDATE` (NO `DELETE`) on `individual_asset` and `quantity_stock_bucket`; `SELECT, INSERT` (NO `UPDATE`, NO `DELETE`) on `quantity_stock_ledger`.

2. **Outer Transaction & Exact Canonical 15-Level Lock Hierarchy:**
   - M04 owns the single `TransactionManager` transaction (`autoCommit = false`).
   - Registration flow (`POST /api/v1/inventory/assets`, `POST /api/v1/inventory/stock-receipts`):
     1. Pre-check & `AuthorizationService.authorizeCentralPoolIntake(...)`.
     2. Collect all distinct `locationId`s in the request, sort `location_id ASC`, acquire `SELECT ... FROM location WHERE location_id = ? FOR UPDATE` in ascending order, validate `ACTIVE` (`409` if `ARCHIVED`, `404` if missing), **while preserving original request item order in responses**.
     3. Invoke M03 `AcquisitionRegistrationGateway.lockAndConsumeRegistrableQuantity(...)` on the same `Connection` (locks `asset_type -> acquisition -> acquisition_line`).
     4. Verify `acquisitionLineId` belongs to requested `acquisitionId`, `assetTypeId` matches locked provenance, authoritative `inventoryMode` from locked provenance matches endpoint (`INDIVIDUALLY_TRACKED` vs. `QUANTITY_TRACKED`), and re-verify caller category scope **before any M04 writes** (`409`/`403` rolls back cleanly).
     5. Insert `individual_asset` rows or lock/upsert `quantity_stock_bucket` (`bucket_id ASC FOR UPDATE`) + `INSERT INTO quantity_stock_ledger`.
     6. Invoke M03 `appendRegistrationAudits(...)` on the exact same `Connection`, actor, and `requestId`.
     7. Append M04 `AuditCategory.BUSINESS` events (`INDIVIDUAL_ASSET_REGISTERED`, `QUANTITY_STOCK_BUCKET_CREATED`, `QUANTITY_STOCK_RECEIPT_RECORDED`).
     8. Single commit (any exception, deadlock, timeout, duplicate tag, or audit failure rolls back M03 + M04 + audit rows atomically without blind sub-operation retries).
   - Enforce global lock order `governance_lock -> user_account (ASC) -> asset_category -> asset_type -> acquisition_code_sequence -> acquisition -> acquisition_line -> acquisition_correction_note -> location_hierarchy_lock -> location (ASC) -> department (ASC) -> quantity_stock_bucket (ASC) -> individual_asset (ASC) -> quantity_stock_ledger (INSERT) -> audit_log (INSERT)`.

3. **SPI Replacements & Query Contracts:**
   - Implement `JdbcActiveCustodyQuery` (`individual_custodian_user_id = ? AND operational_state <> 'RETIRED' ORDER BY asset_id ASC FOR UPDATE`), replacing `FailClosedActiveCustodyQuery`.
   - Implement `JdbcAssetTypeInventoryReferenceQuery` (checking `acquisition_line`, `individual_asset`, `quantity_stock_ledger`), replacing `DefaultAssetTypeInventoryReferenceQuery`.
   - Ensure `LocationInventoryReferenceQuery` uses indexed `FOR UPDATE` current reads against real `V7` tables (`quantity_stock_bucket` then `individual_asset`).
   - Implement scoped search/pagination endpoints (`default 25`, `max 100`, deterministic ledger ordering with `ledger_entry_id` tie-breaker) using `AuthorizationService.authorizeInventoryCollectionQuery` + `InventoryCollectionScope.appendSqlPredicate(...)`.

---

## 4. Phased Implementation Plan & Required Tests

Execute sequentially in verified vertical slices matching `docs/m04-implementation-plan.md`:
1. **Plan First (Gate):** Inspect repo, confirm coordination status, present concrete file-by-file plan, and **wait for user approval** before editing code.
2. **Slice 1 (`V7` & Grants):** `V7__inventory_state_and_stock_ledger.sql` + `02-grant-runtime-privileges.sql` + schema/constraint/privilege MySQL tests.
3. **Slice 2 (`iams-api-contracts`):** M04 enums, DTOs, requests/responses + Jackson unit tests.
4. **Slice 3 (Persistence & SPIs):** `AssetTagNormalizer`, `DerivedAvailabilityEvaluator`, repositories, `JdbcActiveCustodyQuery`, `JdbcAssetTypeInventoryReferenceQuery`, `LocationInventoryReferenceQuery`, `InventoryAssetLifecycleGateway`, `StockLedgerGateway` + unit & SPI ITs.
5. **Slice 4 (Registration, Receipt, Read Services & Servlets):** `InventoryRegistrationService`, `InventoryQueryService`, servlets, `ServerServices`/`web.xml` wiring + full MySQL 8.0+ IT suite covering:
   - Scenario B end-to-end (partial deliveries, dual-mode registration, `409` ceiling overrun);
   - Duplicate tag (`uk_individual_asset_tag_canonical`) atomic rollback of M03 `cumulative_registered_quantity`, `inventory_mode_locked`, and zero orphan M03/M04 audit rows;
   - Authoritative inventory-mode mismatch rollback (`409` before any M04 writes);
   - Provenance `acquisitionId`/`assetTypeId` mismatch (`409`);
   - M02 archive guard live-table `REPEATABLE READ` regression test (archive snapshot precedes committed M04 registration; `LocationService.archiveLocation` still detects via `FOR UPDATE` current read and returns `409`; zero-on-hand buckets and `RETIRED` assets allow archive);
   - Concurrent reversed-order multi-location batch test (`[L2, L1]` vs `[L1, L2]`, zero deadlocks, request item order preserved in response);
   - Concurrent final-unit acquisition ceiling race (`201` vs `409`);
   - Movement `CHECK` constraints, `TRANSFER` conservation & single-bucket rejection in `StockLedgerGateway`, `Math.addExact` overflow, reconciliation mismatch fail-closed, `DELETE`/`UPDATE` privilege denials;
   - M01 `OD-M04-13` authorization & SQL-level Central Pool isolation (`403` vs allowed scoped intake/reads);
   - Stable ledger pagination under identical `occurred_at_utc` timestamps;
   - Active custody deactivation block via `JdbcActiveCustodyQuery` (`409`) and `AssetType` mode-flip/delete block via `JdbcAssetTypeInventoryReferenceQuery` (`409`).
6. **Slice 5 (`iams-desktop`):** `IamsHttpClient`, `MainShellController`, `InventoryViewPane` + `dependency:tree` DB-isolation check + JavaFX UI flow tests.

---

## 5. Final Verification & Linux-Compatible Full-Project ZIP Requirements

Before concluding M04 implementation:
1. Run full clean verification against real MySQL 8.0+: `mvnw clean verify -Pintegration-tests` (0 failures, 0 errors, 0 skipped; report exact per-module & per-class test counts and commands).
2. Create a clean full-project source ZIP containing all modules, Maven wrapper (`mvnw` mode `100755`, LF line endings), docs, and migrations, strictly satisfying:
   - Forward-slash archive paths only (`/`), NO backslashes (`\`).
   - NO absolute paths or `../` traversal entries.
   - NO `.git`, `target`, build outputs, IDE caches, temporary files, local secrets, `.env` files, or machine-specific configs.
   - NO duplicate or malformed entries and NO missing required project files.
3. **Linux Compatibility Verification (Strict Honesty Rule):**
   - Where a Linux/POSIX environment is available, verify with `unzip -t <archive>`, `zipinfo -1 <archive>`, extract cleanly into a fresh temporary directory, check expected Maven modules/files exist (including `+x` on `mvnw`), and run `./mvnw` build/tests from the extracted directory.
   - **If Linux verification cannot be executed in your environment, DO NOT claim Linux compatibility based solely on creating the ZIP on Windows** — state explicitly what was verified on Windows and what Linux-side checks remain unrun.
4. Return an evidence-based M04 implementation report stating: exact inspected/modified/created files, observed verification outputs and exact test counts, schema/SPI/API/lock/audit compliance, and exact ZIP filename, byte size, entry count, and verification results.
