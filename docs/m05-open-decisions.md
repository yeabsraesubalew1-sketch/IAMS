# IAMS — M05 Decision Record
## Settled Architectural, Policy, Authorization & Cross-Module Decisions (`OD-M05-01` – `OD-M05-13`)

**Project:** Institutional Asset Management System (IAMS), Release 1.0  
**Institution:** Debre Berhan University  
**Module:** `M05 — Allocations, Transfers & Inventory Movements`  
**Phase Status:** **Owner Dispositions Recorded (`OD-M05-01`–`OD-M05-13` & `OD-M05-P01` `APPROVED`; `OD-M05-P02` `DEFERRED`) — Design Package Awaiting Independent Design Review**  
**Implementation Status:** **Not Implemented** *(M04 is formally **ACCEPTED** per [m04-acceptance-record.md](./m04-acceptance-record.md); M05 implementation remains blocked pending independent M05 design review approval and cross-module coordination prerequisites).*  
**Authoritative Requirements Source:** [IAMS-SRS-2026.pdf](../IAMS-SRS-2026.pdf)

---

## Decision Registry (`All 13 Settled by Owner`)

| Decision ID | Topic | Status | Settled Policy / Contract | Cross-Module Impact |
|---|---|---|---|---|
| [`OD-M05-01`](#od-m05-01) | Asset Manager `INVENTORY_SCOPE` dual-boundary semantics | **DECIDED** | Dual-boundary check: source Central Pool constrained by `categoryIds`; destination department constrained by `departmentIds`; ops touching both satisfy both | M01 `AuthorizationService` (additive helper) + M05 |
| [`OD-M05-02`](#od-m05-02) | Permission separation across moves, custody, locations & transfers | **DECIDED** | Separate `ASSET_MOVEMENT_MANAGE` & `INDIVIDUAL_CUSTODY_MANAGE`; do not overload `LOCATION_CUSTODIAN_CHANGE` | M01 `Permission`, `CapabilityCode`, `RolePermissionCatalog` (additive prerequisite) |
| [`OD-M05-03`](#od-m05-03) | Transfer initiation & strict requester/approver Separation of Duties | **DECIDED** | Scoped Asset Mgr, Sending Dept Supervisor, or Sending Dept Asset Custodian may initiate; requester barred from all approval roles | M01 `SeparationOfDuties` + M05 |
| [`OD-M05-04`](#od-m05-04) | Three distinct initial transfer approvals (Permanent & Temporary parity) | **DECIDED** | Sending Dept Supervisor + Receiving Dept Supervisor + Scoped Asset Manager in any order; distinct eligible users; zero bypass | M05 `asset_transfer_approval` |
| [`OD-M05-05`](#od-m05-05) | Individual custodian eligibility, membership/role/deactivation & dispatch mandatory-custodian guards | **DECIDED** | `ACTIVE` + `ASSET_CUSTODIAN` + dept membership; mandatory custodian validated at `REQUESTED`, `DISPATCHED`, & `accept`; M01 `replaceDepartments`, `revokeRole`/`replaceRoles`, & `deactivateUser` block `409` on `DISPATCHED` destination custodian | M01 `DepartmentCustodyReferenceQuery` & `DispatchedTransferCustodyQuery` + M03/M04 Type Lock |
| [`OD-M05-06`](#od-m05-06) | Location-only movement execution model | **DECIDED** | Direct single-transaction execution by authorized actor; zero Location Custodian acknowledgement; preserves dept & custodian | M04 `InventoryAssetLifecycleGateway` + `StockLedgerGateway` + M05 |
| [`OD-M05-07`](#od-m05-07) | Temporary transfer ownership, `RESERVED` state & two-step return | **DECIDED** | Permanent `responsible_department_id` stays source dept; asset `RESERVED` until return closure/conversion; dynamic overdue; `RETURNED` -> `COMPLETED`; damaged triggers reviewer hold | M04 `DerivedAvailabilityEvaluator` + M05 |
| [`OD-M05-08`](#od-m05-08) | Quantity-stock interdepartmental movements vs. transfer workflow | **DECIDED** | Separate direct paired stock operations via M04 Stock Gateway; no `asset_transfer` records or 3-party workflows for stock | M04 `StockLedgerGateway` proposed split-phase extension + M05 |
| [`OD-M05-09`](#od-m05-09) | General stock adjustment & discrepancy endpoint exposure | **DECIDED** | Deferred to **M09**; M05 exposes no general `ADJUSTMENT` endpoint | Deferred to M09 (preserves M04 gateway support) |
| [`OD-M05-10`](#od-m05-10) | Department archival & supervisor deactivation guards | **DECIDED** | Guard `archiveDepartment` (`409` on active assets/stock/open M05 workflows); supervisor deactivation with open M05 approval duties blocked (`409 CONFLICT`) | M02 `DepartmentInventoryReferenceQuery` + M01 `AccountLifecycleService` / M05 `OpenWorkflowAssignmentGateway` prerequisite |
| [`OD-M05-11`](#od-m05-11) | Cancellation cutoff & temporary-to-permanent conversion | **DECIDED** | Cancel permitted strictly before `DISPATCHED`; `ACTIVE` temp conversion requires fresh 3-party SoD sign-off while preserving original mode & expected return date | M05 `asset_transfer` + `asset_transfer_approval` |
| [`OD-M05-12`](#od-m05-12) | Duplicate-submission protection vs. idempotency guarantees | **DECIDED** | Optional unique `batchCode` returns `409 CONFLICT` on duplicate only — **not** response-replay idempotency and does not cover non-batch endpoints | M05 `bulk_allocation_batch` + API docs |
| [`OD-M05-13`](#od-m05-13) | Individual-asset vs. quantity-stock bulk allocation separation | **DECIDED** | Strictly separate endpoints, payloads, workflows, and batches (`INDIVIDUAL_ASSETS` vs `QUANTITY_STOCK`); never mixed | M05 API contracts & services |

---

## Settled Decision Details

### <a id="od-m05-01"></a>`OD-M05-01`: Asset Manager `INVENTORY_SCOPE` Dual-Boundary Semantics
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:** Enforce a **dual-boundary scope rule** across M05 allocations, transfers, location moves, and quantity-stock operations:
  1. Central Pool source inventory (`responsible_department_id IS NULL`) is constrained strictly by the Asset Manager's authorized **asset-category scope** (`INSTITUTION_WIDE` or `categoryIds` contains `assetType.categoryId()`).
  2. Any departmental target/destination (`destinationDepartmentId`) must be within the Asset Manager's authorized **department scope** (`INSTITUTION_WIDE` or `departmentIds` contains `targetDepartmentId`).
  3. Any operation bridging a source and a destination (e.g., Central Pool allocation into Dept D, or interdepartmental transfer Dept S -> Dept D) **must satisfy both boundaries** (`source` authorized AND `destination` authorized).
  4. Holding category scope never grants unrestricted visibility into Central Pool collection reads (preserving `OD-M04-13` / `InventoryCollectionScope`), and holding department-only scope (`categoryIds` empty) never grants permission to withdraw arbitrary Central Pool inventory (`403 FORBIDDEN`).
- **Architectural Consequence:** M01's existing `AuthorizationService.isInventoryScopeSatisfied` evaluates `deptMatches || catMatches`. M05 requires an additive M01 `AuthorizationService` scope helper (e.g., `authorizeDualBoundaryInventoryMutation(...)` alongside `authorizeCentralPoolIntake(...)`) documented as an **M01 coordination prerequisite**; M01's existing method for M01–M04 callers remains untouched.

---

### <a id="od-m05-02"></a>`OD-M05-02`: Explicit Permission Separation Across Location Custody, Asset Movement, Individual Custody & Transfers
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:** Do **not** overload `LOCATION_CUSTODIAN_CHANGE` to authorize individual-asset movements or individual custody changes. Keep all four authorization concepts strictly separate:
  1. **Physical Location Custodian Administration:** Existing `Permission.LOCATION_CUSTODIAN_CHANGE` (`ASSET_MANAGER` `INVENTORY_SCOPE`, `DEPARTMENT_SUPERVISOR` `OWN_DEPARTMENT`) — remains dedicated to M02 physical spaces (`LocationService.assignLocationCustodian`).
  2. **Individual Asset Location-Only Movement:** **Proposed additive M01 permission `ASSET_MOVEMENT_MANAGE`** (`[PROPOSED EXTENSION - EXISTING MODULE]`, with matching `CapabilityCode.ASSET_MOVEMENT_MANAGE`), granted to `ASSET_MANAGER` (`INVENTORY_SCOPE`) and `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`). Supervisors remain blocked (`403`) from moving Central Pool (`NULL` department) inventory. Intra-department quantity-stock bucket location moves use existing `ALLOCATION_MANAGE` (`ASSET_MANAGER`, `[EXISTING - VERIFIED BASELINE]`), preserving bucket management under `ALLOCATION_MANAGE`.
  3. **Individual Asset Custodian Assignment / Replacement / Removal:** **Proposed additive M01 permission `INDIVIDUAL_CUSTODY_MANAGE`** (`[PROPOSED EXTENSION - EXISTING MODULE]`, with matching `CapabilityCode.INDIVIDUAL_CUSTODY_MANAGE`), granted to `ASSET_MANAGER` (`INVENTORY_SCOPE`) and `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`).
  4. **Central Pool Allocations & Transfer Workflow Authority:** Existing `ALLOCATION_MANAGE` (`ASSET_MANAGER`), `ALLOCATION_READ`, `TRANSFER_APPROVE` (`ASSET_MANAGER`, `DEPARTMENT_SUPERVISOR`), `TRANSFER_HANDOVER` (`ASSET_CUSTODIAN`) (`[EXISTING - VERIFIED BASELINE]`), plus **proposed additive M01 permission `TRANSFER_REQUEST`** (`[PROPOSED EXTENSION - EXISTING MODULE]`, with matching `CapabilityCode.TRANSFER_REQUEST`) granted to `ASSET_MANAGER` (`INVENTORY_SCOPE`), `DEPARTMENT_SUPERVISOR` (`OWN_DEPARTMENT`), and `ASSET_CUSTODIAN` (`OWN_DEPARTMENT`) for transfer initiation under `OD-M05-03`.
- **Architectural Consequence:** Because `Permission`, `CapabilityCode`, and `RolePermissionCatalog` are owned by accepted M01, adding `ASSET_MOVEMENT_MANAGE`, `INDIVIDUAL_CUSTODY_MANAGE`, and `TRANSFER_REQUEST` (plus `AuthorizationService` M05 scope support) is formally registered as an **additive M01 authorization-catalogue coordination prerequisite** (`[PROPOSED EXTENSION - EXISTING MODULE]`) — not implemented in this design pass and never modifying existing M01–M04 permission semantics.

---

### <a id="od-m05-03"></a>`OD-M05-03`: Interdepartmental Transfer Initiation & Strict Requester/Approver Separation of Duties
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:**
  1. An interdepartmental transfer (`REQUESTED`) may be initiated by an appropriately scoped:
     - **Asset Manager** (satisfying dual-boundary scope across source department/category and destination department per `OD-M05-01`),
     - **Sending Department Supervisor** (active membership in `sourceDepartmentId`), or
     - **Sending Department Asset Custodian** (holding `ASSET_CUSTODIAN` role + active `user_department_membership` in `sourceDepartmentId`, and active custody of the asset when custody is assigned).
  2. **Strict Separation of Duties:** The requester (`requested_by_user_id` & canonical `requested_by_person_id`) is **barred from approving their own transfer in every approval role** (`SENDING_DEPARTMENT`, `RECEIVING_DEPARTMENT`, `ASSET_MANAGER`) across both initial transfer approval (`INITIAL_TRANSFER`) and conversion approval (`PERMANENT_CONVERSION`).
  3. Server records `requested_by_user_id` and `requested_by_person_id` immutably on `asset_transfer` and enforces `SeparationOfDuties` server-side before inserting any approval row (`403 FORBIDDEN`).
- **Architectural Consequence:** If a department has only one active supervisor and that supervisor chooses to initiate a transfer, they cannot also cast the `SENDING_DEPARTMENT` approval (requiring either a Custodian/Asset Manager to initiate, or a second eligible supervisor in the sending department); zero self-approval bypass is permitted.

---

### <a id="od-m05-04"></a>`OD-M05-04`: Initial Transfer Approvals (Three-Party Sign-Off for Both Permanent & Temporary)
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:**
  1. Initial transfer approval (`REQUESTED -> APPROVED`) requires **all three distinct approvals** for **both `PERMANENT` and `TEMPORARY`** transfers:
     - **Sending Department Supervisor** (`SENDING_DEPARTMENT` slot, `TRANSFER_APPROVE` + `sourceDepartmentId` membership),
     - **Receiving Department Supervisor** (`RECEIVING_DEPARTMENT` slot, `TRANSFER_APPROVE` + `destinationDepartmentId` membership), and
     - **Scoped Asset Manager** (`ASSET_MANAGER` slot, `TRANSFER_APPROVE` + dual-boundary `INVENTORY_SCOPE` per `OD-M05-01`).
  2. Approvals may arrive in **any order**, but all three must be `APPROVE` before `asset_transfer.status` transitions to `APPROVED` (and before dispatch is allowed). Any `REJECT` immediately terminates the request (`REJECTED`).
  3. All three approvals must come from **distinct eligible `ACTIVE` users** and distinct canonical institutional person IDs (`uk_ata_phase_person` + `SeparationOfDuties`), and none may be the requester.
  4. **Zero missing-supervisor bypass or implicit approval:** If either department lacks an eligible active supervisor distinct from the requester and other approvers, the transfer cannot complete initial approval and fails with **`409 CONFLICT`** when attempting to transition or check readiness until M01 provisions/assigns an eligible supervisor.
- **Architectural Consequence:** Unifies `PERMANENT` and `TEMPORARY` approval workflows into one auditable, SoD-strict `asset_transfer_approval` model with DB unique guards (`uk_ata_phase_party`, `uk_ata_phase_person`).

---

### <a id="od-m05-05"></a>`OD-M05-05`: Individual Custodian Eligibility & M01 Membership-Removal Coordination
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:**
  1. Every assigned `individual_custodian_user_id` must satisfy **all three** invariants at assignment/transfer-dispatch/transfer-acceptance time under `user_account` row locks:
     - `user_account.account_status == ACTIVE`,
     - active `OperationalRoleCode.ASSET_CUSTODIAN` in `user_role_assignment`, and
     - active `user_department_membership` in `responsible_department_id` (permanent custody / allocations / custodian changes) **or** `destination_department_id` (temporary transfer possession).
  2. When `asset_type.mandatory_custodian == 1`, an `ALLOCATED` or `RESERVED` asset must **always** have an eligible custodian during normal assignment, allocation, and handover workflows: omitting custodian on Central Pool allocation or transfer acceptance fails (`400 VALIDATION_ERROR`), and `PUT .../custodian` **cannot clear** an assigned custodian to `NULL` while allocated (`409 CONFLICT`; replacement with another eligible custodian is allowed). **Temporary-Return Exception (Owner-Decided):** Upon physical return (`ACTIVE -> RETURNED`), if automatic restoration validation against `asset_transfer.source_custodian_user_id` fails (or `source_custodian_user_id` was `NULL`), `individual_asset.individual_custodian_user_id` is set to `NULL` so physical return and subsequent `RETURNED -> COMPLETED` closure never deadlock; the owning department subsequently assigns an eligible replacement custodian via `PUT .../custodian` (`NULL -> eligibleUserId`).
  3. **M01/M04/M05 Membership-Removal Protection Prerequisite (`DepartmentCustodyReferenceQuery`):** M01 `AccountLifecycleService.deactivateUser` (line 143) and `UserAccountService.revokeRole` (line 776) check user-wide `ActiveCustodyQuery` only when removing `ASSET_CUSTODIAN` or deactivating, while `UserAccountService.replaceDepartments` currently removes department memberships **without** checking active custody. Under `OD-M05-05`, M01 must integrate a department-scoped `DepartmentCustodyReferenceQuery` SPI (owned by M01, implemented by M04+M05) inside `UserAccountService.replaceDepartments` under `governance_lock -> user_account (FOR UPDATE) -> individual_asset (ASC) -> asset_transfer (ASC)`, enforcing state-accurate rules:
     - **Current Asset Custody (`individual_asset`):** Blocks (`409 CONFLICT`) removing `responsible_department_id` while `individual_custodian_user_id = userId` and `operational_state <> 'RETIRED'`. This automatically protects permanent custody, pre-acceptance transfers (`REQUESTED`, `APPROVED`, `DISPATCHED`), **and** successfully restored source custody (`RETURNED`, `COMPLETED`).
     - **No Blocking from Immutable `source_custodian_user_id` Snapshots:** `DepartmentCustodyReferenceQuery` never blocks source-department membership removal based on historical `asset_transfer.source_custodian_user_id`. During `ACTIVE` temporary possession (when `individual_custodian_user_id` is Dept B's custodian) or after failed restoration (`individual_custodian_user_id = NULL`), the former source custodian's Dept A membership can be removed freely while preserving `source_custodian_user_id` immutably.
     - **Receiving-Custodian Workflow Responsibility (`asset_transfer`):** Blocks (`409 CONFLICT`) removing `destination_department_id` ONLY when `destination_custodian_user_id = userId` and `status IN ('DISPATCHED', 'ACTIVE')` (covering active temporary possession under `source_department_id` ownership and irreversible in-transit handover), and never blocks during `REQUESTED`, `APPROVED`, `RETURNED` (physical return has already released receiving custody), or terminal states.
  4. **M01/M05 Dispatched Destination-Custodian Deactivation & `ASSET_CUSTODIAN` Role-Revocation Guard (Option A & P1-A — Owner-Approved Guard Parity):** Both `AccountLifecycleService.deactivateUser` **and** `UserAccountService.enforceLastAdminAndCustodyRemovalGuards` (shared by `revokeRole` and `replaceRoles`, invoked strictly when removing `OperationalRoleCode.ASSET_CUSTODIAN`) must reject with **`409 CONFLICT`** (`{"transferCodes": [...]}`) when the target user is the designated `destination_custodian_user_id` of any M05 transfer in `status = 'DISPATCHED'` (via additive M01-owned `[PROPOSED EXTENSION - EXISTING MODULE]` SPI `DispatchedTransferCustodyQuery` implemented by M05 `JdbcDispatchedTransferCustodyQuery` at Level 14 `ORDER BY transfer_id ASC FOR UPDATE`, preserving M04's `ActiveCustodyQuery` and unrelated role-revocation/deactivation cases unchanged). Entry into `DISPATCHED` (`POST .../dispatch`, `APPROVED -> DISPATCHED`) locks `asset_category [3] -> asset_type [4]` and `destination_custodian_user_id` (`user_account ASC FOR UPDATE` [Level 2]) via `lockDependenciesAndTypesForUpdate`, revalidating `mandatory_custodian` (blocking `NULL` destination custodian with `409` before entering `DISPATCHED`) and verifying `ACTIVE` + `ASSET_CUSTODIAN` + `destination_department_id` membership inside the dispatch transaction (`REQUESTED` creation rejects missing mandatory custodian with `400 VALIDATION_ERROR`). Protection from `DispatchedTransferCustodyQuery` ends strictly when the transfer leaves `DISPATCHED`: at `POST .../accept`, M05 atomically establishes `individual_asset.individual_custodian_user_id = destination_custodian_user_id` through M04 `InventoryAssetLifecycleGateway.updateAssetState(...)`, handing off `409` protection seamlessly to M04 `ActiveCustodyQuery` (`Level 13`) as authoritative policy without any unprotected window. **No automatic reassignment or acceptance-time custodian replacement is permitted.** *(Post-`DISPATCHED` M03 `mandatory_custodian: false -> true` hardening is governed by approved [OD-M05-P01](#od-m05-p01).)*
- **Architectural Consequence:** Locking `user_account (Level 2)` first in both M01 lifecycle operations (`deactivateUser` / `replaceDepartments`) and M05 custodian/acceptance/return operations deterministically serializes membership removal and account deactivation against transfer acceptance and return restoration with zero lock inversion (`1 -> 2 -> 13 -> 14` vs. `2 -> 3/4 -> 10 -> 11 -> 13 -> 14`).

---

### <a id="od-m05-06"></a>`OD-M05-06`: Location-Only Movement Execution Model
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:** Location-only moves execute **directly and atomically in a single transaction** by an authorized actor (`ASSET_MOVEMENT_MANAGE` for individual assets / `ALLOCATION_MANAGE` for stock buckets). No destination Location Custodian acknowledgement step is required. Location moves strictly preserve `responsible_department_id` and `individual_custodian_user_id`, validate `ACTIVE` locations, and reject assets with `RETIRED` state, active `reviewer_hold_active`, or any open `asset_transfer`.
- **Architectural Consequence:** Keeps intra-department physical moves fast and distinct from interdepartmental transfers while maintaining full `movement_and_custody_history` (`LOCATION_MOVE`) and `audit_log` provenance.

---

### <a id="od-m05-07"></a>`OD-M05-07`: Temporary Transfer Ownership, `RESERVED` Allocation State & Two-Step Return
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:**
  1. **Ownership & State-by-State Temporary Custody:** Throughout a `TEMPORARY` transfer (`REQUESTED` -> `APPROVED` -> `DISPATCHED` -> `ACTIVE` -> `RETURNED`), **`individual_asset.responsible_department_id` stays the permanent owning (source) department**, and `asset_transfer.source_custodian_user_id` holds an **immutable snapshot** of the asset's source custodian captured at `REQUESTED` (preserving provenance in all outcomes). Across workflow states, `individual_asset.individual_custodian_user_id` holds:
     - `REQUESTED`, `APPROVED`, `DISPATCHED` (and `REJECTED` / `CANCELLED`): remains `source_custodian_user_id` (`responsible_department_id` = Dept A).
     - `ACTIVE`: updates to `destination_custodian_user_id` (`location_id` = `destination_location_id`, temporary possession in Dept B; `source_custodian_user_id` is no longer current custodian and is not blocked by Dept A snapshot references). *(If converted to permanent while `ACTIVE`, custody stays `destination_custodian_user_id` in Dept B and `source_custodian_user_id` is never restored.)*
     - `RETURNED`: upon physical return, receiving custodian (`destination_custodian_user_id`) is released and M05 validates `source_custodian_user_id` under `user_account (Level 2)` locks (requiring `AccountStatus.ACTIVE`, active `ASSET_CUSTODIAN` role, and active membership in `responsible_department_id`). If non-null and eligible, custody restores atomically to **`source_custodian_user_id`**; otherwise (no original custodian, or any check fails), custody sets atomically to **`NULL`**.
     - `COMPLETED` (after `RETURNED -> COMPLETED` closure): retains the post-return `individual_custodian_user_id` (`source_custodian_user_id` if restored, or `NULL` if cleared — allowing Dept A to subsequently assign an eligible custodian via `PUT .../custodian`).
  2. While any transfer is open (`REQUESTED`..`RETURNED`), `individual_asset.allocation_state` is held as **`RESERVED`** (permitted by M04 `V7` `chk_ind_asset_pool_consistency`), guaranteeing `DerivedAvailabilityEvaluator` reports unavailable for competing allocations, borrowing, or concurrent transfers.
  3. **Dynamic Overdue Calculation:** `isOverdue` is derived dynamically at query time (`status == ACTIVE && expectedReturnDate.isBefore(LocalDate.now(institutionalClock))` in `ServerConfig.institutionalTimezone()`); no separate persisted mutable `overdue` boolean column exists.
  4. **Mandatory Two-Step Return (`ACTIVE -> RETURNED -> COMPLETED`):**
     - Step 1 — Physical Return (`ACTIVE -> RETURNED`): Asset has physically arrived back at `return_location_id` (an `ACTIVE` owning-department location) with mandatory `return_condition` (`AssetCondition`) and `return_notes` recorded; if `return_condition IN (DAMAGED, UNUSABLE)`, **`reviewer_hold_active` is activated (`true`)** with `reviewer_hold_reason` preserved in history/asset state. Atomically in this same transaction, receiving custody ends and M05 attempts source-custodian restoration (restoring `source_custodian_user_id` or setting `NULL` + emitting `ASSET_CUSTODIAN_RESTORATION_FAILED` when ineligible, alongside `ASSET_TRANSFER_RETURN_RECEIVED`). `allocation_state` stays `RESERVED`.
     - Step 2 — Inspection & Workflow Completion (`RETURNED -> COMPLETED`): Semantically distinct owning-department administrative closure verifying inspection completion, transitioning `asset_transfer.status = COMPLETED`, releasing `allocation_state` back to `ALLOCATED` (leaving `reviewer_hold_active = true` intact if damaged/unusable and keeping the Step 1 post-return `individual_custodian_user_id`), and preserving complete `movement_and_custody_history` (`TRANSFER_RETURN_CLOSED`) and `audit_log` (`ASSET_TRANSFER_RETURN_CLOSED`).
- **Architectural Consequence:** Cleanly separates permanent ownership, temporary custody, physical return arrival, custodian restoration/fallback clearing, and post-inspection workflow completion without mutating M04's `V7` schema or stranding returned assets when a former custodian is no longer eligible.

---

### <a id="od-m05-08"></a>`OD-M05-08`: Quantity-Stock Interdepartmental Movements via Direct Paired Ledger Operations
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:** Quantity-tracked (`QUANTITY_TRACKED`) interdepartmental allocations, transfers, returns, and intra-department location moves execute as **direct atomic paired ledger operations** through M04's `StockLedgerGateway` (proposed split-phase extension in spec §2.1 & §5). Quantity stock never creates `asset_transfer` workflow rows and never inherits the three-party individual-asset approval state machine.
- **Architectural Consequence:** Dedicated stock movement endpoints (`/api/v1/inventory/stock-allocations`, `/stock-transfers`, `/stock-returns`, `/stock-buckets/{bucketId}/location-move`) enforce dual-boundary `OD-M05-01` scope, active locations/departments, `-N`/`+N` conservation, bucket-level locking, and `audit_log` provenance without forcing fungible bulk quantities into temporary loan/condition-inspection workflows.

---

### <a id="od-m05-09"></a>`OD-M05-09`: General Stock Adjustment Endpoint Deferred to M09
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:** M05 implements only `ALLOCATION`, `TRANSFER`, and `RETURN` quantity-stock movements required for M05 allocation/transfer workflows. M05 **does not** expose `POST /api/v1/inventory/stock-adjustments` or any general `StockMovementType.ADJUSTMENT` API; discrepancy-linked adjustments remain deferred to **M09**.
- **Architectural Consequence:** M04's existing `JdbcStockLedgerGateway` retains its internal `ADJUSTMENT` implementation for M09 while M05 keeps its HTTP surface focused on verified M05 workflows.

---

### <a id="od-m05-10"></a>`OD-M05-10`: Department Archival Protection & Supervisor Deactivation `409` Blocking
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:**
  1. **M02 Department Archival Guard (`DepartmentInventoryReferenceQuery` Prerequisite):** Define M02-owned `DepartmentInventoryReferenceQuery` invoked inside `DepartmentService.archiveDepartment` after locking `department (FOR UPDATE)` (Level 11), locking and checking in canonical order: `quantity_stock_bucket` (`responsible_department_id = ? AND on_hand_quantity > 0`, Level 12) -> `individual_asset` (`responsible_department_id = ? AND operational_state <> 'RETIRED'`, Level 13) -> `asset_transfer` (`(source_department_id = ? OR destination_department_id = ?) AND status IN ('REQUESTED','APPROVED','DISPATCHED','ACTIVE','RETURNED')`, Level 14). Returns **`409 CONFLICT`** if any reference exists (note: M02's existing `LocationInventoryReferenceQuery` checks locations only and does not protect departments).
  2. **M01 `DEPARTMENT_SUPERVISOR` Deactivation Blocking (`409 CONFLICT` — P2 Precision Scope):** Supervisor deactivation blocking preserves `OD-M05-10`'s exact intent without blocking every supervisor in a multi-supervisor department:
     - **A. Individual Responsibility (User-Specific):** Any unresolved M05 approval, handover, or workflow step explicitly assigned to the target supervisor's specific `user_id` blocks deactivation with **`409 CONFLICT`**. *(Under the `V8` schema, supervisor initial/conversion approvals and `RETURNED -> COMPLETED` closures are department-party-scoped rather than user-ID assigned, so `V8` triggers Category A only if a user-specific assignment is ever present; per deferred [OD-M05-P02](#od-m05-p02), M05 defines no reassignment endpoint or engine.)*
     - **B. Department-Level Responsibility (Non-Sole Eligible Supervisor — Allowed):** An open transfer awaiting department action (`INITIAL_TRANSFER` or `PERMANENT_CONVERSION` supervisor approval, or `RETURNED -> COMPLETED` closure) where **at least one other active eligible `DEPARTMENT_SUPERVISOR`** (active account, active `DEPARTMENT_SUPERVISOR` role, active department membership, and not excluded by `OD-M05-03` SoD) remains in that department **does NOT block** deactivation.
     - **C. Sole Eligible Supervisor (`409 CONFLICT`):** If deactivating the target supervisor would leave any affected department with **zero remaining active eligible `DEPARTMENT_SUPERVISOR`s** for an open transfer awaiting that department's approval (`REQUESTED` / `conversion_status = PENDING`) or `RETURNED -> COMPLETED` closure (including cases where another department supervisor exists but is ineligible due to `requested_by_person_id` / `conversion_requested_by_person_id` SoD), M01 deactivation **must block with `409 CONFLICT`** (never silently complete, never silently reassign approvals, and never rely on `FailClosedEscalationQueueGateway`'s `503` placeholder).
- **Architectural Consequence:** Requires explicit M01 coordination extensions (`[PROPOSED EXTENSION - EXISTING MODULE]`): (1) `DispatchedTransferCustodyQuery` in `AccountLifecycleService.deactivateUser` and `UserAccountService.enforceLastAdminAndCustodyRemovalGuards` (`revokeRole` / `replaceRoles` for `ASSET_CUSTODIAN` only), returning **`409 CONFLICT`** on `DISPATCHED` transfers; and (2) `OpenWorkflowAssignmentGateway.findAndLockBlockingSupervisorAssignments(Connection, long userId)` in `AccountLifecycleService.deactivateUser` implementing exact Category A + Category C predicates under `governance_lock (1) -> user_account (2) -> individual_asset (13) -> asset_transfer ASC (14)` and returning **`409 CONFLICT`**, while keeping `TECHNICIAN` (M07) and `INSPECTOR` (M09) on `EscalationQueueGateway` (`503 SERVICE_UNAVAILABLE`) and leaving unrelated M01 cases unchanged. Supervisors clear Category A/C blocks before deactivation by deciding pending approvals, closing `RETURNED` transfers, or provisioning another eligible active `DEPARTMENT_SUPERVISOR`.

---

### <a id="od-m05-11"></a>`OD-M05-11`: Transfer Cancellation Cutoff & Temporary-to-Permanent Conversion Rules
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:**
  1. **No Cancellation After Dispatch:** Transfer cancellation (`-> CANCELLED`) with mandatory audited `reason` is permitted **only before dispatch** (`status IN ('REQUESTED', 'APPROVED')`). Once `status` reaches `DISPATCHED`, `ACTIVE`, `RETURNED`, or any terminal state, cancellation returns **`409 CONFLICT`** — the asset must proceed through acceptance/return/completion workflows.
  2. **Temporary-to-Permanent Conversion (`FR-ALL-02`):** Conversion is permitted **only** while `status == 'ACTIVE' && transfer_mode == 'TEMPORARY'` (rejected `409` once `RETURNED` or in any terminal state). Initiating conversion (`conversion_status = PENDING`) requires a **fresh three-party approval** in `asset_transfer_approval` (`approval_phase = 'PERMANENT_CONVERSION'`) from distinct eligible users holding Sending Dept Supervisor, Receiving Dept Supervisor, and scoped Asset Manager roles, with requester-vs-approver SoD enforced against `conversion_requested_by_user_id` (`uk_ata_phase_person` + `SeparationOfDuties`).
  3. **Immutable Historical Provenance:** Completing conversion transitions `transfer_mode` -> `PERMANENT`, `conversion_status` -> `APPROVED`, `status` -> `COMPLETED`, updates `individual_asset.responsible_department_id` -> `destination_department_id` (`allocationState = ALLOCATED`), and **preserves `original_transfer_mode = 'TEMPORARY'` and `expected_return_date` intact** without erasing temporary transfer history.
- **Architectural Consequence:** Prevents post-dispatch inventory loss in transit and keeps permanent conversion completely auditable.

---

### <a id="od-m05-12"></a>`OD-M05-12`: Duplicate-Submission Protection (`batchCode`) vs. Idempotency Limitations
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:** `AllocateIndividualAssetsRequest` and `AllocateStockRequest` may include an optional client-supplied `batchCode` backed by `UNIQUE KEY uk_bulk_alloc_batch_code` on `bulk_allocation_batch`. However, this provides **duplicate-submission conflict protection only (`409 CONFLICT`) — NOT full idempotency**:
  - Submitting a repeated `batchCode` returns **`409 CONFLICT`**, **not** a replay of the original `201 Created` response.
  - Operations without a `batchCode` (and all non-batch endpoints: `stock-transfers`, `stock-returns`, `stock-buckets/{id}/location-move`, asset `location-move`, `PUT .../custodian`, and transfer state transitions) have **zero** batch-code protection. Single-asset state/workflow operations rely on state preconditions (`UNALLOCATED`, `version`, `uk_asset_transfer_open_asset`), while fungible quantity-stock moves remain vulnerable to duplicate execution on post-commit client retries.
- **Architectural Consequence:** All M05 specs and contracts document this explicit limitation. Full `Idempotency-Key` response-replay infrastructure remains out of M05 scope unless later approved as a cross-cutting M00 transport standard.

---

### <a id="od-m05-13"></a>`OD-M05-13`: Strict Separation of Individual-Asset & Quantity-Stock Bulk Allocation Batches
- **Status:** **DECIDED** *(Owner-Approved Position — Fixed Baseline for M05 Design)*
- **Settled Decision:** Do **not** mix `INDIVIDUALLY_TRACKED` assets and `QUANTITY_TRACKED` stock inside a single bulk allocation batch or single HTTP request/transaction. M05 defines distinct endpoints (`POST /api/v1/inventory/allocations` with `batch_kind = 'INDIVIDUAL_ASSETS'`, and `POST /api/v1/inventory/stock-allocations` with `batch_kind = 'QUANTITY_STOCK'`), distinct DTOs, distinct validation pipelines, and distinct transaction lock paths.
- **Architectural Consequence:** Eliminates cross-gateway coupling between `quantity_stock_bucket` (Level 12) and `individual_asset` (Level 13), avoids bloated mixed-error payloads, and allows `bulk_allocation_batch_item` and `quantity_stock_ledger.bulk_allocation_batch_id` to remain clean, normalized, and orthogonal.

---

## Supplemental Decision Dispositions (`OD-M05-P01` Approved, `OD-M05-P02` Deferred)

### <a id="od-m05-p01"></a>`OD-M05-P01`: Additive M03 `MandatoryCustodianChangeGuardQuery` Extension for `AssetTypeService.updateAssetType` (`P1-B`)
- **Status:** **`DECIDED — APPROVED`** *(Owner-Approved Additive Coordination Extension; Not Implemented in Current Accepted M03 Baseline)*
- **Settled Decision:** Approve the additive `[PROPOSED EXTENSION - EXISTING MODULE]` M03-owned SPI `MandatoryCustodianChangeGuardQuery` invoked inside `AssetTypeService.updateAssetType` **strictly** when changing `mandatory_custodian` from `false` to `true` (`!existing.mandatoryCustodian() && targetCustodian`), leaving all unrelated asset-type updates and existing M03 behavior untouched.
- **Exact Guard Requirements:**
  1. Preserves M03's existing `TransactionManager` outer `Connection` and lock hierarchy (`asset_category ASC [3] -> asset_type [4, FOR UPDATE]`), then acquires ordered locking current reads (never stale `REPEATABLE READ` snapshots):
     - **Level 13 (`individual_asset` ASC `FOR UPDATE`):** locks non-retired assets of `asset_type_id = ?` and blocks if any has `allocation_state IN ('ALLOCATED', 'RESERVED') AND individual_custodian_user_id IS NULL`.
     - **Level 14 (`asset_transfer` ASC `FOR UPDATE`):** checks open transfers (`status IN ('REQUESTED', 'APPROVED', 'DISPATCHED', 'ACTIVE', 'RETURNED')`) on those assets and blocks if any has `destination_custodian_user_id IS NULL`.
  2. Rejects the `false -> true` transition with HTTP **`409 CONFLICT`** whenever either guard finds blocking inventory or open transfers.
- **Architectural Consequence:** Locking `3 -> 4 -> 13 -> 14` in M03 matches M05 `REQUESTED`, `dispatch`, and `accept` (`2 -> 3 -> 4 -> 10 -> 11 -> 13 -> 14`) with zero lock inversion, preventing a `NULL`-custodian optional transfer from getting stranded after `DISPATCHED`. Accepted M03 source code is not modified in this documentation pass.

### <a id="od-m05-p02"></a>`OD-M05-P02`: Individual Supervisor-Step Reassignment Policy (`P2`)
- **Status:** **`DEFERRED — NOT REQUIRED FOR CURRENT V8 SCOPE`**
- **Disposition:** Because M05 `V8` uses department-party-scoped supervisor approvals and return closures (`asset_transfer_approval` & `close-return`) and introduces no individually assigned supervisor step table or workflow, explicit supervisor-step reassignment endpoints, permissions, audit actions, and generic reassignment engines are **not required and excluded from M05**. Retain `OD-M05-10`'s Category A/B/C blocking semantics (`409` on Category A/C, allowed on Category B). If any future module or revision introduces individually assigned supervisor steps, reassignment policy requires a separate owner decision before implementation.
