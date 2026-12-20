# IAMS — M06 Open Decisions Requiring Owner Approval
## Resource Provisioning & Fulfillment (`OD-M06-01` – `OD-M06-16`)

> **DOCUMENT STATUS: PROPOSED — NOT OWNER-APPROVED**  
> None of the decisions below are settled or authorized. Recommendations are non-binding analysis for owner review. Do **not** implement M06 or alter M00–M05 code/migrations until the owner records explicit dispositions.

**Project:** Institutional Asset Management System (IAMS), Release 1.0 — Debre Berhan University  
**Proposed Module:** `M06 — Resource Provisioning & Fulfillment`  
**Note on Repo Typo:** `docs/m05-implementation-report.md` line 36 contains a stray label `OD-M06-06 / OD-M05-06` referring to M05 location-only moves; that has no connection to `OD-M06-06` below.

---

## 1. Separation: Derived Requirements vs. Genuine Owner Decisions

### 1.1 Already Fixed by SRS / Accepted M00–M05 Contracts (Not Reopened Here)

The following items are **already mandated** and do **not** require new owner decisions:
- Single primary requesting department per provision request (`FR-PRV-01`, SRS Table 1.3).
- Draft editing lock on submission, `Needs Clarification` mandatory reason + Stage 1 restart/approval invalidation, immutable `Rejected` with copy-to-new-`Draft` (`FR-PRV-02`).
- Pre-Stage-2 resolution of proposed Asset Types before Stage 2 approval or reservation (`FR-PRV-03`).
- Three-person two-stage approval enforcing distinct `user_id` AND distinct canonical `institutional_person_id` (`FR-PRV-04`, `SeparationOfDuties`).
- Independent `Approval State`, `Reservation State`, and `Fulfillment State` (`FR-PRV-08`, SRS §2.3).
- Line-level quantity accounting: `Remaining = Approved - Fulfilled - Cancelled`, `0 <= Fulfilled + Cancelled <= Approved <= Requested`, `0 <= Reserved <= Remaining` (`FR-PRV-08`).
- Default reservation duration = 7 calendar days (range 1–30), default max extensions = 2 (range 0–5), up to 7 days each, evaluated in configured Institutional IANA Timezone (`Africa/Addis_Ababa` default), UTC `DATETIME(6)` storage (`FR-PRV-06`, Table 6.3, `ServerConfig.institutionalTimezone`).
- Idempotent partial-release reservation expiry leaving delivered allocations and `Approval State` untouched (`FR-PRV-07`, `NFR-REL-01`).
- Three-module Maven isolation (`iams-desktop` has zero DB/JDBC/Servlet/Flyway deps), `TransactionManager` atomicity, append-only `AuditWriter` on the same transaction connection, `V1`–`V8` immutability (`outOfOrder = false`), `ApiErrorResponse` JSON contract.
- M06 owns zero direct writes to M03/M04/M05 tables; `individual_asset.allocation_state = 'RESERVED'` with `responsible_department_id IS NULL` (Central Pool) vs M05 `responsible_department_id IS NOT NULL` (departmental temporary transfer).

### 1.2 Summary Index of Genuine Owner Decisions (`16 Decisions`)

| ID | Topic | Consequence Level | Dependencies |
|---|---|---|---|
| [`OD-M06-01`](#od-m06-01) | M06 boundary & SRS Phase 1 vs Phase 2 / FR-BRW exclusion | **High** | None |
| [`OD-M06-02`](#od-m06-02) | `SUBMITTED` state persistence vs immediate `DEPARTMENT_REVIEW` | Medium | `OD-M06-12` |
| [`OD-M06-03`](#od-m06-03) | `FR-PRV-05` explicit management prioritization (Phase 2) | Medium | `OD-M06-01` |
| [`OD-M06-04`](#od-m06-04) | `FR-PRV-09` historical cost estimates (Optional Polish) | Low | `OD-M06-01` |
| [`OD-M06-05`](#od-m06-05) | Fulfillment channels (Central Pool only vs M05 transfer link) | **High** | `OD-M06-10` |
| [`OD-M06-06`](#od-m06-06) | Expiry job system-actor attribution vs `NOT NULL` FKs in V7/V8 & archived-location release | **Critical** | `OD-M06-14` |
| [`OD-M06-07`](#od-m06-07) | Policy storage (`V3.system_policy` PK limit), overrides & Admin UI | **High** | `OD-M06-08` |
| [`OD-M06-08`](#od-m06-08) | Reuse existing M01 `PROVISION_*` permissions vs additive permissions | **High** | `OD-M06-09` |
| [`OD-M06-09`](#od-m06-09) | Pre-approval & post-approval cancellation authority matrix & reasons | **High** | `OD-M06-08` |
| [`OD-M06-10`](#od-m06-10) | Reservation lifecycle ambiguities (`PartiallyFulfilled`, multi-res, direct fulfillment, auto-reserve) | **High** | `OD-M06-05` |
| [`OD-M06-11`](#od-m06-11) | Proposed Asset Type resolution semantics & restricted-scope Asset Manager | **High** | `OD-M06-08` |
| [`OD-M06-12`](#od-m06-12) | Deactivation, membership removal & department archival guards for M06 | **High** | `OD-M06-02` |
| [`OD-M06-13`](#od-m06-13) | Acquisition-line linking rules (`ProvisionRequestLineDirectory` & M03 lock order) | Medium | None |
| [`OD-M06-14`](#od-m06-14) | Scheduled expiry job runtime, multi-instance locking & manual trigger | **High** | `OD-M06-06` |
| [`OD-M06-15`](#od-m06-15) | Draft line removal strategy, code format & batch/request size limits | Low | None |
| [`OD-M06-16`](#od-m06-16) | Persisted in-app notifications for Scenarios E & F vs `FR-NTF-01` Phase 2 deferral | **High** | `OD-M06-01`, `OD-M06-14` |

---

## 2. Detailed Decision Records

### <a id="od-m06-01"></a>`OD-M06-01` — M06 Module Scope & Phase Boundary (FR-PRV vs FR-BRW)
- **Exact Question:** Confirm that M06 covers **Phase 1 `FR-PRV` (`01`–`04`, `06`–`08`)** only, keeps **`FR-BRW` (`01`–`04`)** completely separate in future **M08**, and excludes `FR-NTF`, `FR-USR-04`, `FR-VER`, `FR-INC`, `FR-MNT`, `FR-DSP`, and `FR-RPT`.
- **Why It Matters:** Prevents scope bloat, matches accepted M04 module numbering (`m04-design-specification.md` line 24), and respects SRS Table 1.4.
- **SRS & Code Context:** Table 1.4 places `FR-PRV (01-04, 06-08)` in Phase 1; `FR-PRV-05` & `FR-BRW` in Phase 2; `FR-PRV-09` in Optional Polish. `RolePermissionCatalog` already separates `PROVISION_*` and `BORROWING_*`.
- **Options:**
  - **A (Recommended):** M06 = Phase 1 `FR-PRV-01..04, 06..08` + M03 `ProvisionRequestLineDirectory` + forward FK. Defer `FR-PRV-05`, `FR-PRV-09`, and all `FR-BRW` (M08).
  - **B:** Include `FR-PRV-05` (and/or `FR-PRV-09`) inside M06 while still excluding `FR-BRW` (M08).
  - **C:** Merge `FR-BRW` into M06.
- **Pros / Cons:** Option A minimizes migration/review blast radius and aligns with M04 accepted docs; Option B satisfies Scenario E Step 5 in one pass at moderate cost; Option C violates phase boundaries and mixes unrelated approval scopes (dept-based 2-stage vs asset-ownership-scoped single-stage) and return-inspection workflows.
- **Consequences:** Schema (`V9`), API surface, desktop panes, and future M08 boundary.
- **Dependencies:** Controls `OD-M06-03`, `OD-M06-04`.

---

### <a id="od-m06-02"></a>`OD-M06-02` — `SUBMITTED` State Persistence vs. Immediate `DEPARTMENT_REVIEW`
- **Exact Question:** On `POST /api/v1/provision-requests/{id}/submit`, should the request transition atomically from `DRAFT` directly to `DEPARTMENT_REVIEW` (recording `SUBMITTED` in `provision_approval_history`), or persist `SUBMITTED` as a resting state awaiting an explicit routing step?
- **Why It Matters:** SRS Figure 5a draws `Draft -> Submitted -> DepartmentReview`. Without an implemented Escalation Queue (`FR-USR-04`), a resting `SUBMITTED` state has no automated actor to move it forward.
- **Options:**
  - **A (Recommended):** Atomic `DRAFT -> DEPARTMENT_REVIEW` in `submit` (and `NEEDS_CLARIFICATION -> DEPARTMENT_REVIEW` on resubmit), appending a `SUBMITTED` / `RESUBMITTED` history event plus `DEPARTMENT_REVIEW` entry. Keep `SUBMITTED` in the `approval_state` enum/CHECK constraint for future Escalation Queue routing compatibility.
  - **B:** Persist `SUBMITTED` when a department has zero eligible active supervisors; otherwise transition directly to `DEPARTMENT_REVIEW`.
  - **C:** Always persist `SUBMITTED` and expose a separate manual routing endpoint.
- **Pros / Cons:** A avoids stuck requests and extra clicks; B naturally supports future `FR-USR-04` Escalation Queue when no supervisor exists (without blocking submit!); C adds unnecessary friction.
- **Consequences:** `submit` state guard, supervisor lookup, future Escalation Queue hook.
- **Dependencies:** Related to `OD-M06-12`.

---

### <a id="od-m06-03"></a>`OD-M06-03` — Explicit Management Prioritization (`FR-PRV-05`, Phase 2)
- **Exact Question:** Should `FR-PRV-05` (priority rank + mandatory justification on competing Stage-1-approved requests) be deferred completely, have nullable columns reserved in `V9` without endpoints/UI, or be implemented inside M06?
- **Why It Matters:** SRS Table 1.4 marks `FR-PRV-05` Phase 2, while Scenario E Step 5 and Scenario F describe it alongside Stage 2 review.
- **Options:**
  - **A (Recommended):** Reserve nullable columns (`priority_rank`, `priority_justification`, `prioritized_by_user_id`, `prioritized_at_utc`) in `V9.provision_request` (no active endpoint/UI in Phase 1).
  - **B:** Omit columns from `V9` entirely and add via `V10+` later.
  - **C:** Implement `FR-PRV-05` endpoints & UI in M06 Phase 1.
- **Pros / Cons:** A avoids an extra `ALTER TABLE` later while keeping Phase 1 strictly faithful to Table 1.4; B is purest minimalism; C satisfies Scenario F end-to-end immediately but adds Phase 2 scope.
- **Consequences:** `V9` DDL, API contract (`POST .../priority`), queue sorting, desktop UI.
- **Dependencies:** `OD-M06-01`.

---

### <a id="od-m06-04"></a>`OD-M06-04` — Historical Cost Estimates Display (`FR-PRV-09`, Optional Polish)
- **Exact Question:** Should `FR-PRV-09` (read-only `"Historical Estimate (Non-Accounting)"` sourced from M03 `acquisition_line`) be deferred from M06 or included as an optional read-only projection?
- **Why It Matters:** `FR-PRV-09` is Low Priority / `"should"`. If included, cost-visibility rules for `REQUESTER` vs `ASSET_MANAGER` / `ADMIN` must be clear (SRS Table 6.1 restricts *Acquisition & Cost Reports* to Admin & Asset Manager, whereas Scenario E Step 1 shows estimates to Person 1!).
- **Options:**
  - **A (Recommended):** Defer `FR-PRV-09` from M06 Phase 1 core; implement later as a read-only projection using M03 `acquisition_line.effective_unit_cost`, `effective_currency`, `acquisition.effective_acquisition_date`, and `acquisition_code`.
  - **B:** Include read-only estimate on request detail/API in M06, visible to all roles authorized to read the request (explicitly labelled `"Historical Estimate (Non-Accounting)"`).
  - **C:** Include read-only estimate visible only to `ASSET_MANAGER`, `DEPARTMENT_SUPERVISOR`, and `INSTITUTIONAL_ADMINISTRATOR` (masked for `REQUESTER`).
- **Pros / Cons:** A keeps Phase 1 lean; B matches Scenario E Step 1 verbatim; C is more conservative with unit-cost confidentiality.
- **Consequences:** API DTO fields, M03 read query, desktop request form.
- **Dependencies:** `OD-M06-01`.

---

### <a id="od-m06-05"></a>`OD-M06-05` — Fulfillment Channels: Central Pool Only vs. Interdepartmental Transfer
- **Exact Question:** In M06 Phase 1, should fulfillment execute **exclusively via Central Pool permanent allocation** (individual assets & quantity stock), or also support initiating/linking **M05 interdepartmental transfers**?
- **Why It Matters:** SRS Glossary Table 1.5 mentions "via stock, transfer, or new acquisition", whereas Scenarios E/F focus on Central Pool reservation + allocation. Transfer fulfillment introduces multi-party async approvals/dispatch/acceptance before `fulfilled_quantity` increments, plus question of whether an in-flight transfer counts as `reserved_quantity`.
- **Options:**
  - **A (Recommended):** Phase 1 fulfills via **Central Pool permanent allocation only** (atomic M04/M05 integration). Reserve nullable `transfer_id` FK and `fulfillment_channel` enum value `INTERDEPARTMENTAL_TRANSFER` in `V9.provision_fulfillment` for future extension.
  - **B:** Support both Central Pool allocation and linking/completing M05 `asset_transfer` in Phase 1.
- **Pros / Cons:** A keeps Phase 1 deterministic and avoids cross-workflow reservation/cancellation coupling; B delivers full Table 1.5 wording immediately at substantially higher concurrency and state-machine complexity.
- **Consequences:** `provision_fulfillment` schema, fulfillment service, reservation accounting, desktop fulfillment UI.
- **Dependencies:** `OD-M06-10`.

---

### <a id="od-m06-06"></a>`OD-M06-06` — Scheduled Expiry Job System-Actor Attribution (`NOT NULL` FKs in V7/V8) & Archived-Location Release
- **Exact Question:**
  1. How should the unauthenticated 15-minute reservation expiry job (`FR-PRV-07`) satisfy the **`NOT NULL` foreign keys** to `user_account(user_id)` on `V7.individual_asset.updated_by_user_id` and `V7.quantity_stock_ledger.acted_by_user_id` (+ `acted_by_person_id NOT NULL`), given that `JdbcInventoryAssetLifecycleGateway` rejects `DEACTIVATED` actors with `403 FORBIDDEN`?
  2. If a physical `location` holding an M06-reserved stock bucket or individual asset were archived (blocked today by `JdbcLocationInventoryReferenceQuery`, yet checked defensively by M04), should system expiry release bypass the archived-location restriction so reserved units are never permanently stranded?
- **Why It Matters:** **Critical blocker.** The codebase has zero system-actor support in M04 gateways right now. `StockLedgerGateway.SingleBucketMovementCommand` rejects `null` `AuthenticatedPrincipal`, and `audit_log` alone allows nullable `acting_user_id`.
- **Options:**
  - **A (Recommended):** Add an **additive M04 gateway overload** for system-initiated reservation release (`releaseReservedAssetBySystem(...)` and `prepareSystemReservationRelease(...)` / `recordPreparedReservationChange(...)`) paired with a dedicated **non-login service row** in `user_account` (`institutional_person_id = 'SYSTEM-SCHEDULER'`, `username = '__iams_system_scheduler__'`, zero credentials in `user_credential`, zero roles, `account_status = 'DEACTIVATED'` so login and human-role checks stay completely blocked). Exempt this system row from the `DEACTIVATED` check strictly inside the dedicated system-actor gateway method, and allow negative-delta expiry release even if a location is archived (since releasing a hold reduces commitment without receiving or adding stock).
  - **B:** Alter `V7.individual_asset.updated_by_user_id` and `V7.quantity_stock_ledger.acted_by_user_id` (+ `acted_by_person_id`) to nullable with a CHECK requiring either a human FK or `actor_type = 'SYSTEM'`.
  - **C:** Attribute expiry release to the original reserving Asset Manager's `user_id`.
- **Pros / Cons:** **Option A** keeps `V1`–`V8` untouched, keeps `account_status = 'DEACTIVATED'` (zero login risk, zero fake human roles), preserves `NOT NULL` FKs, and records `actorType = 'SYSTEM'` in `audit_log`. Option B requires altering accepted M04 `V7` tables. **Option C is strongly rejected** because it falsifies audit history by attributing an automated job to a human actor.
- **Consequences:** M04 gateway additive extension, `V9` seed row (if Option A; M01 `UserAccountService.listUsers`, `activateUser`, and `updateRoles` must filter out or block edits to `__iams_system_scheduler__`), `audit_log`, `quantity_stock_ledger`.
- **Dependencies:** `OD-M06-14`.

---

### <a id="od-m06-07"></a>`OD-M06-07` — Policy Storage (`V3.system_policy` PK Limitation), Override Rules & Admin Config Surface
- **Exact Question:** How should M06 store and administer global reservation defaults and per-category overrides (`FR-PRV-06`, Table 6.3), given that `V3.system_policy` has `PRIMARY KEY (policy_key)` (cannot hold multiple `CATEGORY` rows per key) and `iams_runtime` holds `SELECT, UPDATE` only (no `INSERT`)?
- **Why It Matters:** Without a design fix, category-level reservation duration overrides are **impossible** in `V3.system_policy` as currently keyed. Also, M01 exposes no general `system_policy` Admin REST endpoint today.
- **Options:**
  - **A (Recommended):** Keep `V3` untouched; seed 3 global rows in `V3.system_policy` via `V9` migration (`PROVISION_DEFAULT_RESERVATION_DAYS = 7`, `PROVISION_MAX_RESERVATION_EXTENSIONS = 2`, `PROVISION_MAX_EXTENSION_DAYS = 7`), AND create a dedicated M06 table `provision_policy_override` (`PRIMARY KEY (category_id)`) for per-category overrides (grants: `SELECT, INSERT, UPDATE`). Expose Admin-only `GET/PUT /api/v1/provision-policies*` (`ORG_POLICY_MANAGE`).
  - **B:** Alter `V3.system_policy` PK to composite `(policy_key, scope_type, scope_scope_key)` and grant `INSERT` on `system_policy`.
  - **C:** Encode category ID into `policy_key` string (e.g., `PROVISION_RESERVATION_DAYS_CAT_5`).
- **Pros / Cons:** A preserves M01 `V3` and `SystemPolicyRepository` untouched with clean FK integrity to `asset_category`; B alters accepted M01 schema; C is an unnormalized antipattern lacking FK integrity.
- **Sub-question for Owner:** Should an Asset Manager be allowed to **override** the default reservation duration downward/upward (within 1–30 days) on an individual reservation with a mandatory reason, or strictly use the configured policy default? *(Recommended: allow downward shorter duration freely; upward beyond policy requires explicit policy update by Admin.)*
- **Consequences:** `V9` schema, grants, Admin policy API & desktop controls, `ProvisionReservationService`.
- **Dependencies:** `OD-M06-08`.

---

### <a id="od-m06-08"></a>`OD-M06-08` — Permission Granularity: Reuse Existing M01 `PROVISION_*` vs. Additive Permissions
- **Exact Question:** Should M06 reuse existing M01 permissions (`PROVISION_CREATE`, `PROVISION_STAGE1_APPROVE`, `PROVISION_STAGE2_APPROVE`, `PROVISION_READ`, `ASSET_CATALOGUE_MANAGE`, `ALLOCATION_MANAGE`, `ORG_POLICY_MANAGE`), or add fine-grained M01 permissions (e.g., `PROVISION_RESERVE_MANAGE`, `PROVISION_FULFILL`, `PROVISION_CANCEL`, `PROVISION_PROPOSAL_RESOLVE`)?
- **Why It Matters:** `RolePermissionCatalog.java` already defines the 4 `PROVISION_*` permissions matching SRS Table 3.2. Adding new `CapabilityCode` values touches accepted M01 contracts (`iams-api-contracts`) and `RolePermissionCatalog`.
- **Options:**
  - **A (Recommended):** **Reuse existing M01 permissions** (`PROVISION_CREATE`, `PROVISION_STAGE1_APPROVE`, `PROVISION_STAGE2_APPROVE`, `PROVISION_READ`, `ASSET_CATALOGUE_MANAGE` for proposal `CREATE_NEW_TYPE`, `ALLOCATION_MANAGE` for fulfillment, `ORG_POLICY_MANAGE` for reservation policy) — zero M01 enum edits! Apply action-specific ownership/state/scope checks inside `ProvisionRequestService` / `ProvisionReservationService` / `ProvisionFulfillmentService`.
  - **B:** Add dedicated `PROVISION_RESERVE_MANAGE`, `PROVISION_FULFILL`, and/or `PROVISION_CANCEL` permissions to M01 `Permission`/`CapabilityCode`/`RolePermissionCatalog` (following M05's precedent of additive permissions).
- **Pros / Cons:** A minimizes M01 changes and matches Table 3.2 strictly; B gives cleaner UI capability flags (desktop can gate Reserve/Fulfill buttons independently from Stage 2 Approve) and prevents a user with `PROVISION_STAGE2_APPROVE` from reserving in a category outside `ALLOCATION_MANAGE`. In current `RolePermissionCatalog`, `ASSET_MANAGER` holds both permissions with `INVENTORY_SCOPE`, so A and B grant the same role set unless roles evolve.
- **Consequences:** M01 `Permission`/`CapabilityCode`/`RolePermissionCatalog`, `AuthorizationService`, desktop capability hints.
- **Dependencies:** `OD-M06-09`.

---

### <a id="od-m06-09"></a>`OD-M06-09` — Cancellation Authority Matrix & Mandatory Reason Rules
- **Exact Question:** Which roles may cancel a Provision Request (a) pre-approval (`DRAFT`, `SUBMITTED`, `DEPARTMENT_REVIEW`, `ASSET_REVIEW`, `NEEDS_CLARIFICATION`), and (b) post-approval unfulfilled quantities (`APPROVED`, `PARTIALLY_APPROVED`)? Should a cancellation reason always be mandatory? What happens to active reservations on post-approval cancel?
- **Why It Matters:** SRS Figure 5a allows Requester in all pre-approval states + Mgr in `DepartmentReview`/`AssetReview`, whereas `FR-PRV-08` allows Requester or Asset Manager post-approval. Also, an original Requester who has left the department (or been deactivated) may need a Dept Supervisor or Asset Manager to cancel.
- **Options:**
  - **A (Recommended):**
    - `DRAFT`: Owning Requester only (while active member of `primary_department_id`).
    - `SUBMITTED` / `DEPARTMENT_REVIEW` / `NEEDS_CLARIFICATION`: Owning Requester OR owning `DEPARTMENT_SUPERVISOR` OR scoped `ASSET_MANAGER`.
    - `ASSET_REVIEW`: Owning Requester OR scoped `ASSET_MANAGER`.
    - Post-approval unfulfilled cancel: Owning Requester OR scoped `ASSET_MANAGER`.
    - Mandatory non-empty `reason` (max 500 chars) on all non-`DRAFT` cancellations (optional on `DRAFT`).
    - **Atomic reservation release:** Cancelling unfulfilled quantities to `Remaining < activeReserved` automatically releases the excess active reservation units inside the **same transaction** so reserved inventory is never stranded (keeping `approval_state = APPROVED/PARTIALLY_APPROVED`!).
  - **B:** Strictly match Figure 5a / `FR-PRV-08` literally (bar `DEPARTMENT_SUPERVISOR` from pre-approval cancel).
- **Pros / Cons:** A prevents orphaned requests if a Requester is deactivated and guarantees `0 <= Reserved <= Remaining` atomically; B matches diagram labels more literally.
- **Consequences:** Authorization rules, `cancelPreApproval`, `cancelUnfulfilledQuantities`, reservation release coupling.
- **Dependencies:** `OD-M06-08`.

---

### <a id="od-m06-10"></a>`OD-M06-10` — Reservation Lifecycle Edge Cases (`PartiallyFulfilled`, Multi-Reservation, Direct Fulfillment, Auto-Reserve)
- **Exact Question:**
  1. Can a **`PARTIALLY_FULFILLED`** reservation be **extended** (within max extensions) or **manually cancelled** (releasing only unfulfilled units)? *(SRS Figure 5b omits both arrows.)*
  2. Can a single approved line hold **multiple concurrent reservations** (e.g., 2 from Bucket A + 3 from Bucket B, sum <= `remaining`) and sequential reservations after expiry or release?
  3. Is **direct fulfillment without a prior reservation** permitted for approved lines against unreserved Central Pool inventory?
  4. Should Stage 2 approval be **strictly separate** from reservation creation, or offer an optional atomic `approveAndReserve` convenience?
- **Why It Matters:** Directly controls `provision_reservation` transition table, DB state constraints, fulfillment payload rules, and quantity reconciliation.
- **Options:**
  - **A (Recommended):**
    1. Allow extending a `PARTIALLY_FULFILLED` reservation (subject to `extension_count < max_extensions`, mandatory reason, keeping `state = PARTIALLY_FULFILLED` while updating `expires_at_utc`, incrementing `extension_count`, and appending `provision_reservation_extension`) and allow manual cancel releasing unfulfilled units only (`-> CANCELLED`).
    2. **Allow multiple concurrent and sequential reservations per line**, strictly bounded by `SUM(active unfulfilled reserved quantity) = line.reserved_quantity <= line.remaining_quantity`.
    3. **Allow direct fulfillment without a prior reservation** against eligible unreserved Central Pool inventory (`reservationId = null`), enabling simple immediate pickups without creating throwaway reservation rows.
    4. **Keep Stage 2 approval and reservation as separate endpoints** (clear audit separation, avoids partial failures during bulk approvals, matches Scenario F where the Asset Manager approves and compares before reserving).
  - **B:** Strictly forbid extending or cancelling `PARTIALLY_FULFILLED` (must wait for expiry or fulfill), allow max 1 active reservation per line, and require a reservation before every fulfillment.
- **Pros / Cons:** Option A handles multi-bucket stock warehouses, immediate pickups, and realistic partial pickup extensions; Option B matches Figure 5b arrows literally but strands operational inventory if a pickup date shifts after partial pickup.
- **Consequences:** Reservation state machine, `extension_count` tracking, `provision_reservation` CHECKs, fulfillment service validation, UI flows.
- **Dependencies:** `OD-M06-05`.

---

### <a id="od-m06-11"></a>`OD-M06-11` — Proposed Asset Type Resolution Semantics & Scope
- **Exact Question:**
  1. In a multi-line request containing 1 catalogue line + 1 proposed Asset Type line, if the Asset Manager chooses **`REJECT`** on the proposed type line, does that (a) reject the **entire request** (`approval_state = REJECTED`, immutable, copy-to-new-Draft), or (b) reject **only that line** (setting `proposed_type_status = REJECTED`, `approved_quantity = 0`) so the other valid line can proceed to Stage 2?
  2. Which `INVENTORY_SCOPE` boundary governs resolving a proposed type (creating a new `AssetType` or mapping to an existing `AssetType`)?
  3. On `CREATE_NEW_TYPE`, must the Asset Manager supply complete catalogue fields (category, name, manufacturer/model, `inventoryMode`, `borrowEligible`, `mandatoryCustodian`) while reusing M03 validation/uniqueness rules?
- **Why It Matters:** SRS Figure 3b shows `"End: Proposal Rejected"` without clarifying single-line vs multi-line impact. Also M03 `AssetTypeService.createAssetType` requires `ASSET_CATALOGUE_MANAGE` covering the target `categoryId` (`403` for restricted managers outside that category).
- **Options:**
  - **A (Recommended):**
    1. Rejecting a proposed line marks that line `proposed_type_status = REJECTED` (with `approved_quantity = 0`, mandatory reason) and allows the Asset Manager to decide in Stage 2 whether to partially approve the remaining lines (`PARTIALLY_APPROVED`) — **or** reject the whole request explicitly! *(Alternative B: always reject entire request per literal Figure 3b.)*
    2. Require `ASSET_CATALOGUE_MANAGE` covering the target `categoryId` for `CREATE_NEW_TYPE` and `MAP_TO_EXISTING_TYPE` (consistent with M03), and `PROVISION_STAGE2_APPROVE` covering `primary_department_id` (and category).
    3. Require full validated M03 `AssetType` attributes on `CREATE_NEW_TYPE` inside the same transaction so `asset_type` creation and `provision_request_line` linking are strictly atomic!
- **Pros / Cons:** A(1) prevents wasting Stage 1 work on 5 valid lines because 1 proposed item was declined; A(2)–(3) guarantee zero M03 catalogue rule bypass.
- **Consequences:** `ProvisionProposalService`, M03 TX-helper extraction, Stage 2 gate check, UI resolution dialog.
- **Dependencies:** `OD-M06-08`.

---

### <a id="od-m06-12"></a>`OD-M06-12` — Account Deactivation, Membership Removal & Department Archival Guards for M06
- **Exact Question:**
  1. When a **`DEPARTMENT_SUPERVISOR`** is deactivated or loses membership in `dept D` while `DEPARTMENT_REVIEW` requests exist for `dept D` and they are the **sole eligible active SoD-valid supervisor**, should M01 block with **`409 CONFLICT`** (matching M05 `OD-M05-10` Category C!) or allow deactivation and rely on future Escalation Queue (`FR-USR-04`)?
  2. When a **`REQUESTER`** loses membership in `primary_department_id` while they have open requests, should they retain read/cancel on their own requests or lose access immediately?
  3. Should **`DepartmentService.archiveDepartment`** block (`409 CONFLICT`) when open unfulfilled provision requests exist for that department?
- **Why It Matters:** Directly affects M01 `AccountLifecycleService` / `UserAccountService` and M02 `DepartmentService` hooks, plus M05 consistency.
- **Options:**
  - **A (Recommended — consistent with M05 `OD-M05-10`):**
    1. Block (`409`) sole remaining eligible active supervisor (checking SoD against `requester_person_id`!) from deactivation or membership removal when `DEPARTMENT_REVIEW` requests exist in `dept D` (never blocking when another eligible active supervisor exists — Category B). Revisit routing to Escalation Queue once `FR-USR-04` module lands.
    2. Deactivated/removed `REQUESTER` loses `OWN_DEPARTMENT` access immediately (`NFR-SEC-02`); dept supervisor or Asset Manager handles cancellation of orphaned requests (`OD-M06-09`).
    3. Extend `DepartmentInventoryReferenceQuery` check to block `archiveDepartment` (`409`) while any `provision_request` for `dept D` is in `{SUBMITTED, DEPARTMENT_REVIEW, ASSET_REVIEW, NEEDS_CLARIFICATION}` OR (`{APPROVED, PARTIALLY_APPROVED}` with `remaining_quantity > 0` or `reserved_quantity > 0`).
  - **B:** Allow deactivation/archival without blocking M06 requests.
- **Pros / Cons:** A prevents stranded requests and matches M05's accepted Category B/C pattern; B risks permanently unapprovable or unfulfillable requests on archived departments.
- **Consequences:** Additive M01/M02 SPI guard hooks + Level 15 locking inside `deactivateUser`, `replaceDepartments`, `archiveDepartment`.
- **Dependencies:** `OD-M06-02`, `OD-M06-09`.

---

### <a id="od-m06-13"></a>`OD-M06-13` — Acquisition Line Linking Rules & M03 Lock-Order Hardening
- **Exact Question:**
  1. May multiple `acquisition_line` records link to the same `originating_provision_request_line_id` (e.g., split procurement across vendors/batches)?
  2. Which `provision_request` / `provision_request_line` states permit linking an acquisition line: strictly `APPROVED` / `PARTIALLY_APPROVED` with `approved_quantity > 0` and `remaining_quantity > 0`, or also lines where `remaining_quantity == 0`?
  3. Approve executing `provisionRequestLineDirectory.validateApprovedLine(...)` inside `AcquisitionService.createAcquisition` at **`4 -> 5 -> 6 (INSERT new acquisition) -> 15c (FOR SHARE) -> 15d (FOR SHARE) -> 7 (INSERT new acquisition_line)`** as a narrowly justified insertion/FK exception to the ordinary ascending lock hierarchy (see `m06-cross-module-integration.md §4.1`)?
- **Why It Matters:** Directly defines `JdbcProvisionRequestLineDirectory` (replacing M03's `FailClosedProvisionRequestLineDirectory`), `V9`'s forward FK `fk_acq_line_prov_req_line`, and M03 lock-order safety.
- **Options:**
  - **A (Recommended):**
    1. Allow N:1 (multiple `acquisition_line` rows -> 1 `provision_request_line`, non-unique FK index `idx_acq_line_prov_req_line` already exists in `V4`).
    2. Require `provision_request.approval_state IN ('APPROVED', 'PARTIALLY_APPROVED')`, `line.approved_quantity > 0`, `line.asset_type_id == acquisitionLine.assetTypeId`, and `line.remaining_quantity > 0` (rejecting already-fully-fulfilled/cancelled lines with `409 CONFLICT` — or allow linking fulfilled lines strictly if owner wants post-hoc procurement capture).
    3. **Yes** — move `validateApprovedLine(...)` after `nextAcquisitionCode(...)` inside `AcquisitionService.createAcquisition` (5-line ordering adjustment, zero behavioral change for null provision line IDs!).
- **Pros / Cons:** A satisfies `FR-ACQ-01`, prevents linking acquisitions to unapproved/mismatched/cancelled lines, and eliminates a real Level `15d -> 5` lock-order inversion.
- **Consequences:** `JdbcProvisionRequestLineDirectory`, `AcquisitionService` (minimal 5-line reorder), `V9` `ALTER TABLE acquisition_line ADD CONSTRAINT fk_acq_line_prov_req_line`.
- **Dependencies:** None.

---

### <a id="od-m06-14"></a>`OD-M06-14` — Scheduled Expiry Job Runtime, Multi-Instance Safety & Manual Trigger
- **Exact Question:**
  1. How should the 15-minute reservation expiry job (`FR-PRV-07`, `Table 6.3`) be hosted and coordinated?
  2. Should a manual trigger endpoint (e.g., `POST /api/v1/provision-reservations/expire-due`, Admin-only) be exposed for operational recovery and deterministic testing?
  3. Confirm externalized configuration keys (`IAMS_PROVISION_EXPIRY_ENABLED`, `IAMS_PROVISION_EXPIRY_INTERVAL_MINUTES` default `15`, `IAMS_PROVISION_EXPIRY_BATCH_SIZE` default `100`).
- **Why It Matters:** `AppBootstrapListener` has no scheduler today. `pom.xml` has no Quartz/Spring dependency (nor should it!).
- **Options:**
  - **A (Recommended):** Single-daemon JDK 21 `ScheduledExecutorService` started/stopped cleanly in `AppBootstrapListener` (`contextInitialized` / `contextDestroyed` — shut down BEFORE `databaseManager.close()`!), running every 15 minutes (configurable), processing each due reservation in its **own** transaction with `FOR UPDATE` + state/expiry re-check so even concurrent multi-node Tomcat instances are 100% safe and idempotent (zero duplicate releases!). Optional MySQL `GET_LOCK` unnecessary when per-row transactional guards are idempotent, though harmless if desired later.
  - **B:** Add an explicit `m06_job_lease` table for multi-node leader election (extra complexity for single-server LAN v1.0).
- **Manual trigger:** Recommended to expose `ReservationExpiryService.expireDueReservations(...)` directly for ITs and optionally expose an Admin-only `POST /api/v1/provision-reservations/expire-due` endpoint (never unauthenticated!).
- **Consequences:** `AppBootstrapListener`, `ServerConfig`, `ReservationExpiryScheduler`, `NFR-REL-01` & IT verification.
- **Dependencies:** `OD-M06-06`.

---

### <a id="od-m06-15"></a>`OD-M06-15` — Draft Line Removal Strategy, Code Format & Request Limits
- **Exact Question:**
  1. How should removing a line while a request is still in `DRAFT` be persisted: physical `DELETE` (narrow `DELETE` grant on `provision_request_line` only, enforcing `DRAFT` in service) or soft-removal (`is_removed = 1`)?
  2. Confirm code formats (`PRV-YYYY-NNNN`, `RSV-YYYY-NNNN`, `FUL-YYYY-NNNN`) matching M03 (`ACQ-YYYY-NNNN`) and M05 (`BAT-YYYY-NNNN`, `TRF-YYYY-NNNN`).
  3. Confirm sanity caps (max 50 lines per request, max 100 individual assets per single reservation/fulfillment batch — matching M04/M05 `MAX_INDIVIDUAL_BATCH_SIZE`).
- **Why It Matters:** Runtime SQL grants (`02-grant-runtime-privileges.sql`) are strictly least-privilege (`zero DELETE` on all M04/M05 business tables).
- **Options:**
  - **A (Recommended):** Soft-removal (`is_removed TINYINT(1) DEFAULT 0`) on `provision_request_line` — keeps **zero `DELETE` grants** across ALL M06 tables! (Only Draft lines can be marked removed; excluded from active list/counts/rollups.)
  - **B:** Grant `DELETE` strictly on `provision_request_line` and allow physical deletion only when parent `approval_state = 'DRAFT'`.
- **Pros / Cons:** A preserves the zero-DELETE invariant uniformly across M02–M06 and ensures no FK ever breaks; B produces slightly cleaner row tables for heavily edited Drafts.
- **Consequences:** `V9` `provision_request_line`, `02-grant-runtime-privileges.sql`, `updateDraft`.
- **Dependencies:** None.

---

### <a id="od-m06-16"></a>`OD-M06-16` — Persisted In-App Notifications for Scenarios E & F vs. `FR-NTF-01` Phase 2 Deferral
- **Exact Question:** How should M06 handle the explicit persisted in-app notification outcomes stated in **SRS Scenario E** (*"Observable Outcomes: ... with persisted in-app notifications"*) and **Scenario F** (*"within 15 minutes ... releases only the unfulfilled reserved quantity ... and persists an in-app notification"* / *"zero duplicate releases or notifications"*), given that **SRS Table 1.4** classifies **`FR-NTF-01`** as **Phase 2**?
- **Why It Matters:** Deferring `FR-NTF-01` silently leaves Scenario E and Scenario F acceptance checks unmet in Phase 1. Conversely, building a full cross-module notification subsystem inside M06 exceeds M06's ownership boundary. The owner has expressed a preference for minimal M06-specific notification support while M07 owns the general notification subsystem; **formal owner approval of this decision record remains pending**.
- **SRS & Code Context:** No `notification` table or `NotificationPublisher` SPI exists in M00–M05 (`V1`–`V8`). `audit_log` stores immutable events but is not an inbox/read-status notification store (`FR-NTF-01` requires per-recipient unread/acknowledged persistence and desktop display).
- **Options:**
  - **A (Recommended):** Add a **minimal, M06-scoped persisted notification table** (`provision_notification` in `V9`, with `UNIQUE KEY uk_prv_ntf_event_recipient (idempotency_key, recipient_user_id)` so repeated/concurrent expiry runs produce **zero duplicate notifications**) plus narrow read/acknowledge endpoints (`GET /api/v1/provision-notifications`, `POST /api/v1/provision-notifications/{id}/acknowledge`) and a badge/list inside `ProvisionRequestsViewPane`. Emitted atomically in the same transaction at **Level 15g** — strictly before Level 16 (`quantity_stock_ledger`), Level 17 (`movement_and_custody_history`), and Level 18 (`audit_log`, always last). Clearly documented as M06-local until a future shared M07 notification module supersedes or aggregates it.
    - **Sub-policy requiring owner confirmation (Recipient Eligibility):** Proposed uniform rule (`m06-design-specification.md §7.3`): discover candidate recipients before Level 2, lock ascending at Level 2 (`FOR SHARE` for non-acting recipients; expiry's system actor kept separate), revalidate active status + active required role/membership/scope via `FOR SHARE` at Level 2 (zero lower-level locks after Level 15), and **simply omit** inactive/ineligible requesters, supervisors, or Asset Managers across all event types without failing the workflow transaction. Confirm: (i) whether inactive/ineligible recipients are simply omitted as proposed or recorded via `skippedNotificationRecipientCount` in the Level 18 `audit_log` summary, and (ii) whether a requester who lost `primary_department_id` membership should still receive outcome notifications on their own historical request (alternative: keep historical requester eligible while `ACTIVE`).
  - **B:** Defer all persisted in-app notifications to future M07 (`FR-NTF-01`), formally marking the Scenario E and Scenario F in-app notification observable outcomes as **deferred from Phase 1** while recording durable `audit_log` events in Phase 1.
  - **C:** Introduce a minimal cross-module `notification` table and `NotificationPublisher` SPI now as a lightweight shared prerequisite (reused later by M07, M08, M09, and M10).
- **Pros / Cons:**
  - **Option A** satisfies Scenarios E and F end-to-end with zero duplicate expiry alerts and strict transaction atomicity, without dragging M08/M09/M10 notification requirements into M06. Small cost: temporary M06-local table later migrated/federated when M07 arrives.
  - **Option B** keeps `V9` smallest and respects Table 1.4 literally, but leaves Scenario E/F notification outcomes unmet during Phase 1 evaluation.
  - **Option C** avoids a future migration, but expands M06 scope into shared cross-module infrastructure outside `FR-PRV`.
- **Consequences:** `V9` schema (`provision_notification` + grants if A), same-transaction atomicity with workflow transitions and expiry (`FR-PRV-07`), idempotency key design (`EXPIRY:<reservation_id>:<recipient_user_id>`), API endpoints, and desktop inbox/badge.
- **Dependencies:** `OD-M06-01`, `OD-M06-14`.
