# IAMS — M06 Design Specification
## Resource Provisioning & Fulfillment (`FR-PRV`)

> **DOCUMENT STATUS: PROPOSED — NOT OWNER-APPROVED**  
> This document is part of the M06 architecture discovery and proposed design package. It does **not** authorize implementation, schema migrations, contract edits, or modifications to accepted M00–M05 modules.

**Project:** Institutional Asset Management System (IAMS), Release 1.0 — Debre Berhan University  
**Proposed Module:** `M06 — Resource Provisioning & Fulfillment`  
**Proposed Package:** `et.edu.dbu.iams.server.provisioning` (and `et.edu.dbu.iams.server.servlet.provisioning`)  
**Proposed Migration Slot:** `V9__resource_provisioning_and_fulfillment.sql` *(sequential after M05 `V8`; `V1`–`V8` preserved untouched; Flyway `outOfOrder = false`)*  
**Authoritative Requirements Source:** [IAMS-SRS-2026.pdf](../IAMS-SRS-2026.pdf)  
**Companion Proposed Documents:** [m06-requirement-traceability.md](./m06-requirement-traceability.md), [m06-database-design.md](./m06-database-design.md), [m06-api-contracts.md](./m06-api-contracts.md), [m06-cross-module-integration.md](./m06-cross-module-integration.md), [m06-open-decisions.md](./m06-open-decisions.md), [M06-implementation-kickoff.md](./prompts/M06-implementation-kickoff.md)

---

## 1. Purpose, Scope, Non-Goals & Module Ownership

### 1.1 Purpose & Core Scope (Phase 1 `FR-PRV`)
M06 implements controlled, auditable **Resource Provisioning & Fulfillment (`FR-PRV-01`–`04`, `FR-PRV-06`–`08`)** for Debre Berhan University, replacing informal requests and preventing double commitments through:
1. Single-department multi-line provision requests (`CATALOGUE_TYPE` and `PROPOSED_TYPE` lines) with optional cross-request linking for multi-department initiatives.
2. Submission editing locks, `NEEDS_CLARIFICATION` return with mandatory reason and full Stage 1 approval restart, immutable `REJECTED` records with copy-to-new-`DRAFT`, and pre-approval cancellation.
3. Pre-Stage-2 proposed Asset Type review (`CREATE_NEW_TYPE`, `MAP_TO_EXISTING_TYPE`, `RETURN_FOR_CLARIFICATION`, `REJECT`) gated **before** Stage 2 feasibility approval or reservation.
4. Two-stage, three-person Separation of Duties (SoD) approval enforcing **three distinct `user_id` accounts AND three distinct canonical `institutional_person_id` values** across Requester, Stage 1 approver (`DEPARTMENT_SUPERVISOR`), and Stage 2 approver (`ASSET_MANAGER`).
5. Time-bounded Central Pool inventory reservations (individual assets and quantity-tracked stock) with Admin-configurable global defaults and per-category overrides, plus capped extensions with mandatory reasons.
6. Idempotent 15-minute scheduled reservation expiry releasing **exclusively** unfulfilled reserved quantities back to available inventory without cancelling approved requests or reversing delivered units.
7. Independent `Fulfillment State` and line-level quantity accounting (`Remaining = Approved - Fulfilled - Cancelled`), supporting staged fulfillment, partial delivery, and post-approval cancellation of unfulfilled quantities.
8. Live M03 `ProvisionRequestLineDirectory` implementation (`JdbcProvisionRequestLineDirectory`) validating `acquisition_line.originating_provision_request_line_id`.

### 1.2 Non-Goals & Exclusions
- **Phase 2 / Deferred:** `FR-PRV-05` explicit management prioritization (`OD-M06-03`), `FR-PRV-09` optional historical cost estimates (`OD-M06-04`), `FR-USR-04` Escalation & Reassignment Queue, `FR-NTF-01` in-app notifications, `FR-NTF-02` general scheduler framework, `FR-RPT-01`–`03` JasperReports/JFreeChart reporting.
- **Separate Module:** `FR-BRW-01`–`04` Temporary Borrowing is designated **M08** (Phase 2) per accepted M04 docs (`OD-M06-01`).
- **SRS v1.0 Exclusions (Table 1.3):** Multi-department joint approvals inside one request, procurement POs/vendors/payments, file uploads, SMTP email, CSV imports, financial accounting/depreciation.
- **Ownership Rule:** M06 never writes directly to M01, M02, M03, M04, or M05 tables and never duplicates `asset_type`, `individual_asset`, `quantity_stock_bucket`, `quantity_stock_ledger`, `bulk_allocation_batch`, `asset_transfer`, `movement_and_custody_history`, or `audit_log`.

---

## 2. Domain Model & Canonical Terminology

| Term | Exact Definition in M06 | Ownership |
|---|---|---|
| **Resource Provision Request (`PRV-YYYY-NNNN`)** | Multi-line request bound to exactly one active `primary_department_id` (no multi-dept joint approvals). Optionally references another request via `linked_parent_request_id` for multi-dept initiatives. | M06 |
| **Provision Request Line** | One requested resource line: either `CATALOGUE_TYPE` (referencing existing M03 `asset_type_id`) or `PROPOSED_TYPE` (free-text specification pending Asset Manager catalogue resolution). | M06 |
| **Approval Cycle (`approval_cycle`)** | Monotonic integer (`1, 2, ...`) incremented every time a request is resubmitted from `NEEDS_CLARIFICATION`. Scopes active approvals so prior-cycle approvals are preserved in history yet invalidated for current approval checks. | M06 |
| **Inventory Reservation (`RSV-YYYY-NNNN`)** | Time-bounded hold against Central Institutional Pool inventory (`responsible_department_id IS NULL`) linked to one approved `provision_request_line`, either `INDIVIDUAL_ASSETS` or `QUANTITY_STOCK`. | M06 (header/items/ext) + M04 (inventory state/ledger) |
| **Provision Fulfillment (`FUL-YYYY-NNNN`)** | Immutable record of a staged delivery against one approved `provision_request_line`, linked to M05 `bulk_allocation_batch_id` (and optionally a reservation if consuming reserved inventory). | M06 (accounting record) + M05 (allocation batch & movement history) |
| **Global vs. Category Reservation Policy** | Global defaults in `V3.system_policy` (7 calendar days, max 2 extensions, up to 7 days/ext) plus optional per-category overrides in `provision_policy_override`. | M01 (`system_policy`) + M06 (`provision_policy_override`) |
| **Central Institutional Pool** | Inventory where `responsible_department_id IS NULL` (SRS Table 1.5). M06 Phase 1 reserves and fulfills strictly from Central Pool (`OD-M06-05`). | M04 |

---

## 3. Actors, Roles, Permissions & Authorization Boundaries

### 3.1 Role Matrix (Grounded in `RolePermissionCatalog.java` & SRS Table 3.2)

M06 recommends reusing existing M01 permissions (`OD-M06-08` Option A; pending owner confirmation):

| Role | Existing M01 Permission(s) & Scope | Permitted M06 Actions | Explicitly Forbidden |
|---|---|---|---|
| **Requester** (`REQUESTER`) | `PROVISION_CREATE` (`OWN_DEPARTMENT`), `PROVISION_READ` (`OWN_DEPARTMENT`) | Create/edit/submit/resubmit `DRAFT`/`NEEDS_CLARIFICATION` requests in permanent dept(s); copy `REJECTED` to new `DRAFT`; cancel pre-approval (`OD-M06-09`) or unfulfilled post-approval quantities on own requests; read own/dept requests. | Stage 1/2 approvals, proposal resolution, reserving, extending, fulfilling, cross-dept reads (`403`). |
| **Department Supervisor** (`DEPARTMENT_SUPERVISOR`) | `PROVISION_STAGE1_APPROVE` (`OWN_DEPARTMENT`), `PROVISION_READ` (`OWN_DEPARTMENT`) | Read dept requests/reservations/fulfillments; execute Stage 1 (`APPROVE`, `REJECT`, `NEEDS_CLARIFICATION`) on dept requests where `person_id != requester_person_id`; *(if `OD-M06-09` Option A approved)* cancel pre-approval requests in `SUBMITTED`/`DEPARTMENT_REVIEW`/`NEEDS_CLARIFICATION`. | Stage 1 on own request (`403` SoD); Stage 2 approval; proposal resolution; reservation/fulfillment; other dept requests (`403`). |
| **Asset Manager** (`ASSET_MANAGER`) | `PROVISION_STAGE2_APPROVE` (`INVENTORY_SCOPE`), `PROVISION_READ` (`INVENTORY_SCOPE`), `ASSET_CATALOGUE_MANAGE` (`INVENTORY_SCOPE`), `ALLOCATION_MANAGE` (`INVENTORY_SCOPE`) | Read in-scope requests; resolve proposed Asset Types (`ASSET_CATALOGUE_MANAGE` on target category + `PROVISION_STAGE2_APPROVE`); Stage 2 (`APPROVE` whole/partial, `REJECT`, `NEEDS_CLARIFICATION`) enforcing 3-person SoD; reserve/extend/cancel reservations; fulfill approved lines; cancel pre-approval (`ASSET_REVIEW`) & post-approval unfulfilled (`OD-M06-09`). | Self-approving own request or Stage-1-approved request (`403` SoD); modifying Admin reservation policies (`403`); out-of-scope dept/category (`403`). |
| **Institutional Administrator** (`INSTITUTIONAL_ADMINISTRATOR`) | `PROVISION_READ` (`GLOBAL`), `ORG_POLICY_MANAGE` (`GLOBAL`) | Read all requests, reservations, extensions, fulfillments, and approval histories globally; configure global reservation policies and per-category overrides (`FR-PRV-06`, Table 6.3); *(if `OD-M06-14` approved)* trigger `expire-due`. | Creating requests (unless holding `REQUESTER`), Stage 1/2 operational approvals, reserving, fulfilling (`403`). |
| **Asset Custodian** (`ASSET_CUSTODIAN`) | `PROVISION_READ` (`OWN_DEPARTMENT`) | Read-only view of provision requests for permanently assigned department(s). | All mutations and approvals (`403`). |
| **Technician** / **Inspector** | *(None)* | No access to M06 endpoints. | All reads & writes (`403`). |

### 3.2 Authorization Enforcement Rules (`NFR-SEC-02`)
1. **Every Read, List, and Mutation:** Authorized server-side via `AuthorizationService` (never trusting client UI visibility). List queries apply SQL scope predicates (zero post-fetch filtering leakage; explicit out-of-scope query filters return `403` + `AUTHORIZATION_DENIED` audit).
2. **Restricted Asset Manager Scope:**
   - **Stage 2 / Request Read:** Request `primary_department_id` must be inside `departmentIds` (for `INSTITUTION_WIDE`, always allowed); any Central Pool inventory mutation (reserve / fulfill) enforces **dual-boundary** checks (`OD-M05-01`: source `categoryId` in `categoryIds` **AND** request `primary_department_id` in `departmentIds`).
   - **Proposed Type Resolution (`CREATE_NEW_TYPE` / `MAP_TO_EXISTING_TYPE`):** Must satisfy `ASSET_CATALOGUE_MANAGE` covering the target `categoryId` (`OD-M06-11`).
3. **Under-Lock Re-Verification:** Inside every mutation transaction, lock acting `user_account` at Level 2 `FOR UPDATE`, verify `account_status == ACTIVE` (`403` if deactivated), and re-read `user_role_assignment`, `user_department_membership`, and `asset_manager_scope*` via **`FOR SHARE`** current reads to defeat concurrent revocation races under InnoDB `REPEATABLE READ`.

---

## 4. Independent Lifecycles & State Machines

M06 preserves the SRS's **three independent lifecycles** (§2.3, Figures 5a & 5b) so approvals, reservations, and fulfillments never overwrite one another.

### 4.1 Approval State Machine (Per Request — SRS Figure 5a)

States: `DRAFT`, `SUBMITTED`, `DEPARTMENT_REVIEW`, `ASSET_REVIEW`, `NEEDS_CLARIFICATION`, `REJECTED`, `APPROVED`, `PARTIALLY_APPROVED`, `CANCELLED`.

```mermaid
stateDiagram-v2
    [*] --> DRAFT: Create Draft (Requester)
    DRAFT --> DEPARTMENT_REVIEW: Submit (logs SUBMITTED, OD-M06-02)
    DRAFT --> CANCELLED: Cancel (Requester)
    SUBMITTED --> DEPARTMENT_REVIEW: Route (if persisted, OD-M06-02)
    SUBMITTED --> CANCELLED: Cancel (OD-M06-09)
    DEPARTMENT_REVIEW --> ASSET_REVIEW: Stage 1 Approve (S1 != Req)
    DEPARTMENT_REVIEW --> NEEDS_CLARIFICATION: Stage 1 Clarify (reason req.)
    DEPARTMENT_REVIEW --> REJECTED: Stage 1 Reject (reason req.)
    DEPARTMENT_REVIEW --> CANCELLED: Cancel (OD-M06-09)
    NEEDS_CLARIFICATION --> DEPARTMENT_REVIEW: Resubmit (cycle+1, clears S1/S2)
    NEEDS_CLARIFICATION --> CANCELLED: Cancel (OD-M06-09)
    ASSET_REVIEW --> NEEDS_CLARIFICATION: Stage 2 or Proposal Clarify (reason req.)
    ASSET_REVIEW --> REJECTED: Stage 2 Reject (reason req.)
    ASSET_REVIEW --> APPROVED: Stage 2 Full Approve (no pending proposals, Req!=S1!=S2)
    ASSET_REVIEW --> PARTIALLY_APPROVED: Stage 2 Partial Approve (no pending proposals, Req!=S1!=S2)
    ASSET_REVIEW --> CANCELLED: Cancel (OD-M06-09)
    REJECTED --> [*]
    CANCELLED --> [*]
    APPROVED --> [*]
    PARTIALLY_APPROVED --> [*]
```

*Note:* Terminal `APPROVED` / `PARTIALLY_APPROVED` preserves the historical approval decision permanently; subsequent unfulfilled cancellation, reservation expiry, and delivery update **Reservation State** and **Fulfillment State** only!

### 4.2 Transition Guards Table (Approval State)

| Transition | Triggering Actor | Guard Conditions | Audit Action |
|---|---|---|---|
| `DRAFT -> DEPARTMENT_REVIEW` | Owning Requester | Active membership in `primary_department_id`; `>= 1` non-removed line; all `requested_quantity >= 1`; `CATALOGUE_TYPE` lines reference `ACTIVE` `asset_type`; `expectedVersion` matches. | `PROVISION_REQUEST_SUBMITTED` |
| `DRAFT` edit (`PATCH`) | Owning Requester | `approval_state IN ('DRAFT', 'NEEDS_CLARIFICATION')`; active dept membership; `expectedVersion` matches. | `PROVISION_REQUEST_UPDATED` |
| `NEEDS_CLARIFICATION -> DEPARTMENT_REVIEW` | Owning Requester | `>= 1` non-removed line; increments `approval_cycle = approval_cycle + 1`; clears current-cycle `stage1_approver_*` / `stage2_approver_*`; resets resolved-proposal flags **only** if edited line spec changed (`OD-M06-11`). | `PROVISION_REQUEST_RESUBMITTED` |
| `DEPARTMENT_REVIEW -> ASSET_REVIEW` | `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`) | `user_id != requester_user_id` AND canonical `person_id != requester_person_id` (`403`); active membership in `primary_department_id`; `expectedVersion` matches. | `PROVISION_STAGE1_APPROVED` |
| `DEPARTMENT_REVIEW -> NEEDS_CLARIFICATION` | `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`) | Non-blank `reason` (`400`); SoD check (`403`). | `PROVISION_STAGE1_CLARIFICATION_REQUESTED` |
| `DEPARTMENT_REVIEW -> REJECTED` | `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`) | Non-blank `reason` (`400`); SoD check (`403`). | `PROVISION_STAGE1_REJECTED` |
| `ASSET_REVIEW -> APPROVED` / `PARTIALLY_APPROVED` | `ASSET_MANAGER` (`INVENTORY_SCOPE`) | **Zero lines with `proposed_type_status = 'PENDING_REVIEW'` (`409`!)**; 3-person SoD (`user_id` and canonical `person_id` distinct from both Requester and Stage 1 approver, `403`); per-line `0 <= approved_qty <= requested_qty`; if sum(`approved_qty`) == 0, must use `REJECT` (`400`); `APPROVED` iff every active non-rejected line has `approved_qty == requested_qty` and no line was proposal-rejected, else `PARTIALLY_APPROVED`. | `PROVISION_STAGE2_APPROVED` / `PROVISION_STAGE2_PARTIALLY_APPROVED` |
| `ASSET_REVIEW -> NEEDS_CLARIFICATION` / `REJECTED` | `ASSET_MANAGER` (`INVENTORY_SCOPE`) | Non-blank `reason` (`400`); 3-person SoD (`403`). | `PROVISION_STAGE2_CLARIFICATION_REQUESTED` / `PROVISION_STAGE2_REJECTED` |
| `REJECTED` -> new `DRAFT` (`copy-draft`) | `REQUESTER` (`OWN_DEPARTMENT`) | Active membership in original `primary_department_id` (`403` otherwise); creates new request ID/code with `copied_from_request_id` set; resets quantities & cycle to `1`; original `REJECTED` row untouched. | `PROVISION_REQUEST_COPIED_FROM_REJECTED` |
| Pre-approval `-> CANCELLED` | Per `OD-M06-09` | Only from `{DRAFT, SUBMITTED, DEPARTMENT_REVIEW, ASSET_REVIEW, NEEDS_CLARIFICATION}`; mandatory reason for non-`DRAFT`. | `PROVISION_REQUEST_CANCELLED` |

### 4.3 Inventory Reservation State Machine (Per Reservation — SRS Figure 5b + `OD-M06-10`)

States: `ACTIVE`, `EXTENDED`, `PARTIALLY_FULFILLED`, `FULFILLED`, `EXPIRED`, `CANCELLED`.

- `[*] -> ACTIVE`: Asset Manager creates reservation (`expires_at_utc` computed from configured global/category policy in Institutional Timezone).
- `ACTIVE -> EXTENDED` / `EXTENDED -> EXTENDED`: Asset Manager extends (`extension_count < max_extensions`, extension days `<= max_extension_days`, mandatory reason). Extension and manual cancellation of `PARTIALLY_FULFILLED` reservations follow `OD-M06-10` (Option A keeps `state = PARTIALLY_FULFILLED` while incrementing `extension_count`, updating `expires_at_utc`, and appending `provision_reservation_extension`; manual cancel releases unfulfilled units only and transitions to `CANCELLED`).
- `ACTIVE` / `EXTENDED` -> `PARTIALLY_FULFILLED`: Partial fulfillment consumes `0 < qty < unfulfilled_reserved`.
- `ACTIVE` / `EXTENDED` / `PARTIALLY_FULFILLED` -> `FULFILLED`: Remaining reserved units all fulfilled (`fulfilled_quantity == reserved_quantity`).
- `ACTIVE` / `EXTENDED` / `PARTIALLY_FULFILLED` -> `EXPIRED`: Scheduled job when `expires_at_utc <= now`; releases **exclusively** `reserved_quantity - fulfilled_quantity - released_quantity` (`released_quantity` records exact released amount; idempotent!).
- `ACTIVE` / `EXTENDED` / `PARTIALLY_FULFILLED` -> `CANCELLED`: Manual Asset Manager release or automatic same-TX release during post-approval unfulfilled cancellation (`OD-M06-09`); releases **exclusively** unfulfilled units.

### 4.4 Fulfillment State Machine (Per Line and Derived Per Request)

States: `NOT_STARTED`, `PARTIALLY_FULFILLED`, `FULFILLED`, `PARTIALLY_CANCELLED`, `CANCELLED`.

Derived deterministically for each approved line (`approved > 0`) after every fulfillment or post-approval cancellation (and rolled up across active approved lines on the request):
- If `fulfilled == 0 && cancelled == 0` -> `NOT_STARTED`
- If `fulfilled > 0 && fulfilled < approved && cancelled == 0` -> `PARTIALLY_FULFILLED`
- If `fulfilled == approved && cancelled == 0` -> `FULFILLED`
- If `fulfilled > 0 && fulfilled + cancelled == approved` (with `cancelled > 0`) -> `PARTIALLY_CANCELLED`
- If `fulfilled == 0 && cancelled == approved` -> `CANCELLED`
- If `fulfilled > 0 && cancelled > 0 && fulfilled + cancelled < approved` -> `PARTIALLY_FULFILLED` *(partial delivery & partial cancel while remaining units are still open!)*

**Request-Level Fulfillment-State Rollup (Total, Deterministic Function):**
Evaluated exclusively over active (`is_removed = 0`) lines with `approved_quantity > 0`. Zero-approved lines (all lines prior to approval, proposal-rejected lines, or Stage-2 zero-approved lines) are excluded from the rollup set. Let `A = SUM(approved)`, `F = SUM(fulfilled)`, `C = SUM(cancelled)`, and `R = SUM(remaining) = A - F - C`:

| Condition on `(A, F, C, R)` | Resulting `fulfillment_state` |
|---|---|
| `A == 0` *(empty approved set)* OR `(F == 0 && C == 0)` | **`NOT_STARTED`** |
| `F == A && C == 0 && R == 0` | **`FULFILLED`** |
| `F == 0 && C == A && R == 0` | **`CANCELLED`** |
| `F > 0 && C > 0 && R == 0` | **`PARTIALLY_CANCELLED`** |
| `F > 0 && R > 0` *(whether `C == 0` or `C > 0`)* | **`PARTIALLY_FULFILLED`** |
| `F == 0 && C > 0 && R > 0` | **`PARTIALLY_CANCELLED`** |

These six cases partition the entire valid domain `0 <= F + C <= A`, `R = A - F - C >= 0` with zero overlap and zero gaps. Summary DTOs always expose `totalApprovedQuantity`, `totalReservedQuantity`, `totalFulfilledQuantity`, `totalCancelledQuantity`, and `totalRemainingQuantity` alongside `fulfillmentState` so no precision is lost.

---

## 5. Enforceable Domain Invariants (SRS vs. Contract vs. Recommendation vs. Owner Decision)

| # | Invariant | Mathematical / State Rule | Source Classification |
|---|---|---|---|
| 1 | Single primary department | `provision_request.primary_department_id` `NOT NULL`, immutable after creation; `linked_parent_request_id != request_id` | **SRS-Mandated** (`FR-PRV-01`) |
| 2 | Draft editing lock | Details/lines editable **only** when `approval_state IN ('DRAFT', 'NEEDS_CLARIFICATION')` | **SRS-Mandated** (`FR-PRV-02`) |
| 3 | Clarification reset | Resubmission increments `approval_cycle` and invalidates prior Stage 1 (and Stage 2 if any) approval | **SRS-Mandated** (`FR-PRV-02`) |
| 4 | Rejection immutability | `REJECTED` rows never transition or mutate; copy creates new `request_id` & `request_code` | **SRS-Mandated** (`FR-PRV-02`) |
| 5 | Pre-Stage-2 proposal gate | Stage 2 approval or reservation rejected (`409`) if any active line has `proposed_type_status = 'PENDING_REVIEW'` | **SRS-Mandated** (`FR-PRV-03`) |
| 6 | Three-person SoD | `requester_user_id != s1_user_id != s2_user_id` AND canonical `requester_person_id != s1_person_id != s2_person_id` | **SRS-Mandated** (`FR-PRV-04`) |
| 7 | Line quantity accounting | `remaining = approved - fulfilled - cancelled`; `0 <= fulfilled + cancelled <= approved <= requested`; `0 <= reserved <= remaining` | **SRS-Mandated** (`FR-PRV-08`) |
| 8 | Reservation conservation | Per reservation: `0 <= fulfilled + released <= reserved`; line `reserved_quantity == SUM(active unfulfilled reservation quantities)` | **SRS-Mandated** (`FR-PRV-06/07/08`) |
| 9 | Individual asset exclusivity | One Central Pool asset (`responsible_department_id IS NULL`) holds at most **1** active M06 reservation item (`active_asset_lock_key` unique) and zero open M05 transfers | **SRS-Mandated** (`NFR-INT-02`) + **Contract-Implied** (M04/M05) |
| 10 | Stock reservation bounds | `0 <= bucket.reserved_quantity <= bucket.on_hand_quantity`; ledger sum matches bucket projection (`FOR SHARE`) | **Contract-Implied** (M04 `V7`) |
| 11 | Policy-bounded extensions | `extension_count <= max_extensions`; each extension `1..max_extension_days` calendar days in Institutional Timezone; mandatory reason | **SRS-Mandated** (`FR-PRV-06`, Table 6.3) |
| 12 | Idempotent expiry release | Expiry releases `reserved - fulfilled - released` exactly once; never modifies `approval_state` or delivered allocations | **SRS-Mandated** (`FR-PRV-07`, `NFR-REL-01`) |
| 13 | Post-approval cancel preservation | Cancelling unfulfilled units preserves `approval_state` (`APPROVED`/`PARTIALLY_APPROVED`), delivered allocations, and releases excess active reservations atomically | **SRS-Mandated** (`FR-PRV-08`) + **Arch. Rec.** (`OD-M06-09`) |
| 14 | Optimistic concurrency | Every mutation on `provision_request` or `provision_reservation` requires `expectedVersion` checked in `WHERE ... AND version = ?` (`409` on mismatch) | **SRS-Mandated** (`NFR-CON-02`) + **Contract-Implied** (M05) |
| 15 | Fulfillment-mode match | `INDIVIDUALLY_TRACKED` lines reserve/fulfill individual assets only; `QUANTITY_TRACKED` lines reserve/fulfill stock buckets only; mandatory custodian enforced on fulfillment (`400`) | **Contract-Implied** (M03 `FR-CAT-02`, M05 `FR-ALL-06`) |
| 16 | System-actor audit integrity | Scheduled expiry never falsifies a human `user_id` as actor; `audit_log` records `actorType = 'SYSTEM'` | **Arch. Rec. / Owner Decision** (`OD-M06-06`) |
| 17 | Cancellation / Proposal Reject / Transfer Channel | Exact role matrix, multi-line proposal reject scope, Central Pool only vs transfer link | **Owner Decisions** (`OD-M06-05`, `09`, `10`, `11`) |

---

## 6. Proposed Service & Repository Architecture (`et.edu.dbu.iams.server.provisioning`)

| Component (Proposed) | Responsibility |
|---|---|
| `ProvisionPolicyService` | Read/update global defaults (`V3.system_policy`) and per-category overrides (`provision_policy_override`); resolve effective `(defaultDays, maxExtensions, maxExtensionDays)` for any `categoryId`; validate bounds (`1–30`, `0–5`, `1–30`). |
| `ProvisionRequestService` | `createDraft`, `updateDraft`, `submit`, `resubmit`, `decideStage1`, `decideStage2`, `returnForClarification`, `reject`, `copyFromRejected`, `cancelPreApproval`, `cancelUnfulfilledQuantities`, `listRequests`, `getRequestDetail`. |
| `ProvisionProposalService` | `resolveProposal` (`CREATE_NEW_TYPE` via M03 `createAssetTypeOnConnection`, `MAP_TO_EXISTING_TYPE`, `RETURN_FOR_CLARIFICATION`, `REJECT`). |
| `ProvisionReservationService` | `createIndividualReservation`, `createStockReservation`, `extendReservation`, `cancelReservation`, `listReservations`, `getReservationDetail`. Coordinates M04 gateways & Level 15 locks. |
| `ProvisionFulfillmentService` | `fulfillIndividualAssets`, `fulfillQuantityStock`. Supports fulfilling from active reservation OR direct unreserved Central Pool inventory (decrementing `remaining_quantity`, releasing reservation qty if linked, calling M05 `ProvisionFulfillmentGateway` & M04 gateways). |
| `ReservationExpiryService` | `expireDueReservations(int batchSize, String correlationId)` — selects due `reservation_id`s, executes each in its own atomic `TransactionManager` TX, idempotent, safe across concurrent workers. |
| `ReservationExpiryScheduler` | Minimal JDK 21 `ScheduledExecutorService` started/stopped in `AppBootstrapListener` (`OD-M06-14`); never lets exceptions terminate the scheduled executor. |
| `JdbcProvisionRequestLineDirectory` | Live M03 `ProvisionRequestLineDirectory` implementation replacing `FailClosedProvisionRequestLineDirectory` (`OD-M06-13`). |
| `JdbcM06DeactivationProvisionGuard` | Concrete M01 `ProvisionDeactivationGuard` blocking deactivation/membership removal of sole eligible supervisor (`OD-M06-12`). |
| `JdbcM06DepartmentInventoryReferenceQuery` | Composed with M05's `JdbcM05DepartmentInventoryReferenceQuery` for `DepartmentService.archiveDepartment` (`OD-M06-12`). |
| Repositories | `M06CodeSequenceRepository`, `ProvisionPolicyRepository`, `ProvisionRequestRepository` (whitelisted transition updates with `AND version = ?`), `ProvisionApprovalHistoryRepository` (append-only), `ProvisionReservationRepository`, `ProvisionFulfillmentRepository` (append-only). |

---

## 7. Concurrency, Race Analysis & Transaction Strategy (MySQL 8.0 InnoDB `REPEATABLE READ`)

All mutations use the **18-level global lock hierarchy** (`m06-cross-module-integration.md §2.2` & `m06-database-design.md §5`).

### 7.1 Reservation-Release & Fulfillment Workflow Lock-Order Matrix

Every workflow touching M04 Levels `12`/`13` acquires those locks **before** any M06 Level `15` lock. Where asset, bucket, or reservation IDs must be discovered first, the transaction performs a non-locking pre-read, acquires locks in strictly ascending order, and revalidates every pre-read assumption under lock (`409 CONFLICT` on drift).

| Workflow | Non-Locking Pre-Read | Exact Lock Sequence (Strict Ascending) | Under-Lock Revalidation & Release Semantics |
|---|---|---|---|
| **Reservation creation** | Read `request`, `line`, `asset_type` / `source_bucket` | `2 (actor) -> 3 (cat) -> 4 (type) -> 10 (loc) -> 11 (dept) -> 12 (bucket) OR 13 (asset ASC) -> 14 (open_asset_lock_key check) -> 15a (seq) -> 15b (policy FOR SHARE) -> 15c (req) -> 15d (line) -> 15e (insert res) -> 15f (insert items) -> 16 (ledger RESERVATION +Q) -> 18 (audit)` | Verify `APPROVED`/`PARTIALLY_APPROVED`, zero `PENDING_REVIEW` proposals, `remaining - reserved >= Q`, Central Pool, eligibility; `uk_prv_res_item_active_asset` guards individual exclusivity. |
| **Manual reservation cancel** | Read `reservation`, `request_id`, `line_id`, `source_bucket_id` / `asset_id`s | `2 (actor) -> 3 (cat) -> 4 (type) -> 10 (loc) -> 11 (dept) -> 12 (bucket) OR 13 (asset ASC) -> 15c (req) -> 15d (line) -> 15e (res) -> 15f (items ASC) -> 16 (ledger RESERVATION -U) -> 18 (audit)` | Re-verify `reservation.version == expectedVersion`, `state IN ('ACTIVE','EXTENDED','PARTIALLY_FULFILLED')`, and pre-read IDs; release unfulfilled `U = reserved - fulfilled - released` only; set `CANCELLED`, decrement `line.reserved_quantity` by `U`. |
| **Post-approval unfulfilled cancel** | Read `request`, target `line`s, ALL active `reservation`s + `source_bucket_id`s / `asset_id`s on those lines | `2 (actor) -> 3 (cats ASC) -> 4 (types ASC) -> 10 (locs ASC) -> 11 (depts ASC) -> 12 (buckets ASC) -> 13 (assets ASC) -> 15c (req) -> 15d (lines ASC) -> 15e (active res ASC) -> 15f (active items ASC) -> 16 (ledger RESERVATION -R_i) -> 18 (audit)` | Re-verify `request.version == expectedVersion` and no new active reservation was inserted (if drift detected -> `409`); increment `line.cancelled_quantity`; release excess active reservation units (`SUM(active) - newRemaining`) across oldest-expiring reservations first atomically inside the same TX. |
| **Scheduled expiry (`FR-PRV-07`)** | Candidate scan (`SELECT reservation_id ... WHERE state IN (...) AND expires_at_utc <= ? ORDER BY expires_at_utc ASC LIMIT ?`), then per-reservation pre-read of IDs **and** candidate notification `recipient_user_id`s (if `OD-M06-16` Option A) | Per reservation TX: `2 (system actor + candidate notification recipients ASC, kept distinct) -> 3 -> 4 -> 10 -> 11 -> 12/13 -> 15c -> 15d -> 15e -> 15f -> 15g (optional provision_notification) -> 16 (ledger RESERVATION -U) -> 18 (audit, strictly last)` | Re-verify `state IN ('ACTIVE','EXTENDED','PARTIALLY_FULFILLED') AND expires_at_utc <= now`; if already expired/fulfilled/extended -> **no-op skip**! Releases only `U`, preserves `approval_state` and delivered units. Notification recipients follow `§7.3`. |
| **Partial fulfillment** | Read `request`, `line`, optional `reservation` + `item`s / `source_bucket_id`, and candidate notification `recipient_user_id`s (if `OD-M06-16` Option A) | Full 7-phase split (`m06-cross-module-integration.md §4.5`): `2..13 -> 14 (M05 batch header) -> 15c..g (M06 fulfillment, accounting & optional provision_notification at 15g) -> pre-locked asset write (0 new locks) -> 16 (ledger) -> 17 (M05 history) -> 18 (audit, strictly last)` | Re-verify `request.version`, optional `reservation.version`, `remaining >= Q`, active custodian / mandatory custodian policy, and asset eligibility; flips fulfilled `provision_reservation_item` -> `FULFILLED` and clears `active_asset_lock_key`. |
| **Extension vs. expiry** | Read `reservation` (IDs only) | Extension TX: `2 (actor) -> 11 (dept) -> 15c (req FOR SHARE) -> 15e (res FOR UPDATE) -> 15g (insert extension) -> 18 (audit)`. Expiry TX acquires `15e (res FOR UPDATE)` too. | Both serialize on `provision_reservation` PK (`15e`)! Because extension never acquires `12`/`13` and expiry acquires `12`/`13` **before** `15e`, no cycle is possible. Extension checks `version` + `state` + `extension_count < max_extensions` (`409` if expired first). |

### 7.2 Detailed Race Analysis (MySQL 8.0 InnoDB `REPEATABLE READ`)
|---|---|---|---|---|---|
| 1 | **Two requests reserving the same individual asset** | `2 (users) -> 3 (cat) -> 4 (type) -> 10 (loc) -> 11 (dept) -> 13 (individual_asset ASC) -> 14 (open_asset_lock_key check) -> 15c..f (req, line, res, res_item)` | `individual_asset FOR UPDATE` + `provision_reservation_item` `uk_prv_res_item_active_asset` | Winner flips `UNALLOCATED -> RESERVED` & inserts `active_asset_lock_key`; loser sees `RESERVED` (or dup key) -> **`409 CONFLICT`** | Full TX rollback on loser; zero partial writes |
| 2 | **Two requests reserving same final stock balance** | `2 -> 3 -> 4 -> 10 -> 11 -> 12 (quantity_stock_bucket ASC) -> 15c..e -> 16 (ledger)` | `quantity_stock_bucket FOR UPDATE` + Phase 2 `SELECT ... FOR SHARE` ledger sum | `on_hand - reserved >= requestedQty`; winner increments `reserved_quantity`; loser sees insufficient unreserved -> **`409 CONFLICT`** | Full TX rollback on loser; bucket == ledger sum |
| 3 | **Stage 1/2 approval racing with cancel or clarify** | `2 (actor) -> 11 (dept) -> 15c (provision_request FOR UPDATE) -> 15d (lines ASC FOR UPDATE)` | `provision_request FOR UPDATE` + `provision_approval_history FOR SHARE` | `WHERE request_id = ? AND approval_state = ? AND version = ?`; loser gets **`409 CONFLICT`** (stale `expectedVersion` or wrong state) | Zero double transitions; `version` increments by 1 |
| 4 | **Reservation extension racing with expiry job** | `2 (actor / system) -> 3 -> 4 -> 10 -> 11 -> 12/13 -> 15c..f (res FOR UPDATE)` | `provision_reservation FOR UPDATE` | Both serialize on `provision_reservation`; if extension commits first, expiry re-reads `expires_at_utc > now` and **skips**; if expiry commits first, extension sees `state = 'EXPIRED'` or stale `version` -> **`409 CONFLICT`** | Expiry skips cleanly (0 updates); extension rolls back |
| 5 | **Expiry job running concurrently on 2+ workers** | Candidate query (plain `SELECT`, LIMIT `batchSize`) -> per-reservation TX locks `12/13 -> 15c..f` | `provision_reservation FOR UPDATE` + `item FOR UPDATE` | Second worker re-checks `state IN ('ACTIVE','EXTENDED','PARTIALLY_FULFILLED') AND expires_at_utc <= now` -> **no-op skip** | Strictly idempotent: 0 duplicate releases, 0 duplicate ledger/audit rows |
| 6 | **Partial fulfillment racing with expiry job** | `2 -> 3 -> 4 -> 10 -> 11 -> 12/13 -> 14 (M05 batch) -> 15c..g -> 16 (ledger) -> 17 (history) -> 18 (audit)` | `bucket/asset FOR UPDATE` + `reservation FOR UPDATE` + `item FOR UPDATE` | If fulfillment wins (2 of 5 delivered), expiry locks after and releases **only** remaining 3 unfulfilled units; if expiry wins, fulfillment sees `EXPIRED`/`UNALLOCATED` -> **`409 CONFLICT`** | Atomic per-reservation/fulfillment TX; never reverses delivered units |
| 7 | **Membership removal / deactivation during approval** | Approval: `2 (user_account FOR UPDATE) -> FOR SHARE (role, membership, scope) -> ... -> 15c`. M01 Deact: `1 (governance_lock) -> 2 (user_account FOR UPDATE) -> ... -> 15c` | `FOR SHARE` on M01 role/membership tables after Level 2 lock | Both lock `user_account` at Level 2! If deactivation wins, approval sees `DEACTIVATED` -> **`403`**; if approval wins, deactivation runs afterward and sees `ASSET_REVIEW` | Zero lock inversion (`1 -> 2 -> 15c` vs `2 -> 15c`) |
| 8 | **Proposed Asset Type resolution racing with Stage 2 approval** | `2 -> 3 (cat) -> 4 (type) -> 11 -> 15c (req FOR UPDATE) -> 15d (lines ASC FOR UPDATE)` | `provision_request_line FOR UPDATE` | Both serialize on `provision_request`; Stage 2 verifies zero active lines have `proposed_type_status = 'PENDING_REVIEW'` under lock -> **`409 CONFLICT`** | Atomic `asset_type` creation + line link rolls back cleanly on failure |
| 9 | **Acquisition registration referencing line while line changes state** | M03 `AcquisitionService` (**narrow insertion/FK exception**, NOT strictly monotonic): `4 (asset_type) -> 5 (acq_seq) -> 6 (INSERT new acquisition) -> 15c (req FOR SHARE) -> 15d (line FOR SHARE) -> 7 (INSERT new acquisition_line)` | `provision_request FOR SHARE` -> `provision_request_line FOR SHARE` (already held before Step 7 FK check) | Prevents line from cancelling/dropping to `remaining = 0` mid-TX until acquisition commits; M06 lock waits until M03 releases `FOR SHARE` | Safe per `m06-cross-module-integration.md §4.1`: Steps 6 & 7 insert uncommitted new rows never locked by M06; M06 never locks Levels `5–7` while holding `15c`/`15d` |

### 7.3 Notification Insertion Phase, Recipient Locking & Deterministic Eligibility Policy *(Conditional on `OD-M06-16` Option A)*

If minimal M06-local notifications (`provision_notification`) are formally approved under `OD-M06-16` Option A, the FK `fk_pn_recipient` (`recipient_user_id -> user_account.user_id`) causes InnoDB to acquire a shared (`S`) lock on `user_account` during `INSERT`. To eliminate any cycle with M01 account deactivation (`1 -> 2 -> 15c`) and preserve the canonical 18-level ordering, **every notification-producing workflow** follows this single uniform policy:

1. **Candidate Recipient Discovery (Before Level 2):** Perform a non-locking read to identify candidate human `recipient_user_id`s before acquiring any Level 2 lock (e.g., request's `requester_user_id`, active `DEPARTMENT_SUPERVISOR`s in `primary_department_id`, and reserving/in-scope `ASSET_MANAGER`). For scheduled expiry (`FR-PRV-07`), keep the non-login system actor strictly separate from human recipients.
2. **Ascending Level 2 Account Locking:** Merge all candidate `recipient_user_id`s into the transaction's single sorted ascending `user_account` lock set (`FOR UPDATE` for acting users, `FOR SHARE` for non-acting recipients). **Zero** new `user_account`, `user_role_assignment`, `user_department_membership`, or `asset_manager_scope*` locks may be acquired after entering Level 15.
3. **Under-Lock Eligibility Revalidation (`FOR SHARE` at Level 2):** While holding the Level 2 `user_account` lock, re-read `user_role_assignment`, `user_department_membership`, and `asset_manager_scope*` via `FOR SHARE` and apply one uniform eligibility check:
   - **All recipients:** `account_status == ACTIVE` (non-login system scheduler row is never eligible).
   - **Requester:** active `REQUESTER` role + active `user_department_membership` in `primary_department_id`.
   - **Department Supervisor:** active `DEPARTMENT_SUPERVISOR` role + active `user_department_membership` in `primary_department_id`.
   - **Asset Manager:** active `ASSET_MANAGER` role + `INVENTORY_SCOPE` covering `primary_department_id` (and target category for inventory events).
4. **Uniform Handling of Inactive / Ineligible Recipients:** Apply the same rule across every event type (no ad-hoc per-event overrides):
   - Any candidate failing step 3 is **omitted** from `provision_notification`; the underlying workflow or expiry transaction **never fails or rolls back** solely because a recipient became inactive or ineligible.
   - Skipped recipients are **simply omitted** (no separate skipped-notification table). Whether a `skippedNotificationRecipientCount` integer is recorded in the Level 18 `audit_log` summary is tracked for owner confirmation in `OD-M06-16`.
5. **Phase Ordering (Level 15g -> 16 -> 17 -> 18):**
   - Insert `provision_notification` rows **at Level 15g** inside the M06 accounting phase using `UNIQUE KEY uk_prv_ntf_event_recipient (idempotency_key, recipient_user_id)`.
   - Follow with Level 16 (`quantity_stock_ledger`), Level 17 (`movement_and_custody_history`), and Level 18 (`audit_log`, strictly the final database operation). Never insert notifications after `audit_log`.

> [!WARNING]
> **Missing-Row / Gap-Lock Note (InnoDB `REPEATABLE READ`):** Queries filtering non-unique indexes with `FOR UPDATE` (e.g., `SELECT ... FROM provision_reservation_item WHERE active_asset_lock_key IN (...)`) can hold gap locks. To keep contention minimal: (1) rely on the `UNIQUE KEY uk_prv_res_item_active_asset` constraint rather than broad range scans, (2) always sort multi-ID `IN (...)` lists ascending, and (3) execute the expiry scheduler's candidate discovery as a **non-locking** `SELECT reservation_id ... ORDER BY expires_at_utc ASC LIMIT ?`, locking each reservation individually by **primary key** (`reservation_id = ? FOR UPDATE`) in its own short transaction!

---

## 8. Audit Events & Failure Behavior

Every mutation appends immutable `AuditEvent` entries via `AuditWriter` strictly inside the outer `TransactionManager` transaction (Level 18). Forbidden secret keys are never included (`AuditEvent` enforces recursively). If `AuditWriter.append(...)` throws, the entire transaction rolls back cleanly (`NFR-CON-02`).

| Audit Category | Action Type(s) | Actor Type |
|---|---|---|
| `BUSINESS` | `PROVISION_POLICY_GLOBAL_UPDATED`, `PROVISION_POLICY_CATEGORY_UPDATED`, `PROVISION_REQUEST_DRAFT_CREATED`, `PROVISION_REQUEST_UPDATED`, `PROVISION_REQUEST_SUBMITTED`, `PROVISION_REQUEST_RESUBMITTED`, `PROVISION_REQUEST_COPIED_FROM_REJECTED`, `PROVISION_REQUEST_CANCELLED`, `PROVISION_STAGE1_APPROVED`, `PROVISION_STAGE1_CLARIFICATION_REQUESTED`, `PROVISION_STAGE1_REJECTED`, `PROVISION_PROPOSAL_RESOLVED`, `PROVISION_STAGE2_APPROVED`, `PROVISION_STAGE2_PARTIALLY_APPROVED`, `PROVISION_STAGE2_CLARIFICATION_REQUESTED`, `PROVISION_STAGE2_REJECTED`, `PROVISION_RESERVATION_CREATED`, `PROVISION_RESERVATION_EXTENDED`, `PROVISION_RESERVATION_CANCELLED`, `PROVISION_FULFILLMENT_RECORDED`, `PROVISION_UNFULFILLED_CANCELLED` | `USER` |
| `SYSTEM` | `PROVISION_RESERVATION_EXPIRED` | `SYSTEM` *(no fake human actor! `OD-M06-06`)* |
| `AUTHORIZATION_DENIAL` | `AUTHORIZATION_DENIED`, `AUTHENTICATION_DENIED` | `USER` / `ANONYMOUS` |

---

## 9. Desktop Client Workflows Overview (`iams-desktop`)

All views communicate solely via `IamsHttpClient.sendAsync()` + `Platform.runLater()` (zero DB/JDBC/Servlet dependencies), reuse `DesktopErrorSupport` (structured `400`/`401`/`403`/`404`/`409`/`5xx`, Conflict Refresh banner), use `mutationInFlight` double-submit guards, and use selection-generation tokens (matching M05 `TransfersViewPane`!).

Proposed Views (registered in `MainShellController` by capability hints):
1. **`ProvisionRequestsViewPane` (`NAV_PROVISION_REQUESTS_ID`):**
   - Role-scoped queue table (filters: status, fulfillment state, department, search, page/size).
   - **Draft Editor / Multi-Line Form:** Add/edit/remove lines (`CATALOGUE_TYPE` selector vs `PROPOSED_TYPE` free-text); Save Draft, Submit, Resubmit (after `NEEDS_CLARIFICATION`), Copy-to-New-Draft (for `REJECTED`), Cancel.
   - **Review & Approval Panel:** Stage 1 (`DEPARTMENT_SUPERVISOR`) Approve/Clarify/Reject; Proposed Type Resolution dialog (`ASSET_MANAGER`: Create New Type with full M03 fields / Map Existing / Clarify / Reject); Stage 2 (`ASSET_MANAGER`) per-line approved-quantity editor + Approve/Partial/Clarify/Reject; always sends server-supplied `version` as `expectedVersion`.
   - **Line Accounting & History Tab:** Displays `Requested`, `Approved`, `Reserved`, `Fulfilled`, `Cancelled`, `Remaining`, linked M03 acquisitions, approval history across `approval_cycle`s.
2. **`ProvisionReservationsViewPane` (`NAV_PROVISION_RESERVATIONS_ID`):**
   - Create individual-asset or quantity-stock reservation for an approved line (shows derived availability & effective policy default days).
   - Active/expiring reservations table (`expires_at_utc` rendered in Institutional Timezone, `extension_count / max_extensions`), Extend dialog (mandatory reason), Manual Cancel/Release dialog, and Fulfill action.
3. **Fulfillment Dialog (launched from Approved Line or Active Reservation):**
   - Separate tabs/modes for `INDIVIDUAL_ASSETS` (asset picker + target location + custodian if mandatory) vs `QUANTITY_STOCK` (source bucket + target location + qty), showing exact remaining/reserved bounds.
4. **`ProvisionPoliciesViewPane` (`NAV_PROVISION_POLICIES_ID`, Admin-only):**
   - Global defaults editor (`1–30` days, `0–5` extensions, `1–30` ext days) and per-category override table.

---

## 10. Non-Functional & Operational Considerations
- **Timezone Rule:** Persist all timestamps as UTC `DATETIME(6)`. Compute reservation/extension calendar-day expiries using `ServerConfig.institutionalTimezone()` (`Africa/Addis_Ababa` default), e.g., `ZonedDateTime.ofInstant(now, tz).plusDays(days).toInstant()`.
- **Performance (`NFR-PRF-01`):** Indexed queue columns (`department + approval_state`, `fulfillment_state`, `expires_at_utc`), server pagination (`DEFAULT=25`, `MAX=100`), batch DTO hydration (no N+1).
- **Restart Recovery (`NFR-REL-01`):** Zero in-memory workflow state; `ReservationExpiryScheduler` queries DB on startup/interval and recovers missed expiries idempotently.
- **Graceful Shutdown:** `AppBootstrapListener.contextDestroyed` calls `scheduler.shutdown()` + `awaitTermination` **before** closing HikariCP pool (`databaseManager.close()`).

---

## 11. Explicit Unresolved Design Questions

All unresolved decisions requiring owner disposition are tracked exclusively in [m06-open-decisions.md](./m06-open-decisions.md) (`OD-M06-01` through `OD-M06-16`). No open decision is silently resolved in this specification.
