# Notifications & Allocation Picker Fixes — Changelog & Remaining Work

**Date:** 2026-12-25  
**Scope:** Bug fixes and incremental notification coverage across M03, M05, M06, M09, M10, and `iams-desktop`.

---

## 1. Implemented in This Pass

### A. Empty Allocation Pickers & Availability Filter Bug (Fixed)
1. **Root cause #1 — HTTP 400 page-size overflow swallowed silently:**
   - Server enforces `InventoryQueryService.MAX_PAGE_SIZE = 100`.
   - `ReferenceDataStore.refreshAssetsAsync()` and `refreshStockBucketsAsync()` previously requested `size = 500`, and `AllocationsViewPane.refreshNameCachesAsync()` requested `size = 200`. Every call returned HTTP 400, which `.exceptionally(ex -> null)` silently hid, leaving **Allocate Individual Assets**, **Allocate Quantity Stock**, **Movements**, **Transfers**, **Fulfillment**, and **Operations** asset/bucket pickers empty.
   - **Fix:** Switched `ReferenceDataStore` to `size = 100` with automatic multi-page fetching (up to 5 pages / 500 items), and switched `AllocationsViewPane.refreshNameCachesAsync()` to `size = 100`.
2. **Root cause #2 — `.contains("AVAILABLE")` matched `UNAVAILABLE`:**
   - `AllocationEligibility` has values `AVAILABLE`, `TEMPORARILY_UNAVAILABLE`, and `UNAVAILABLE`.
   - Fixed substring checks to exact enum equality (`== AllocationEligibility.AVAILABLE`) in `AllocationsViewPane`, `InventoryViewPane`, and `ProvisionRequestsViewPane`, and tightened `UiSupport.toneForStatusName(...)` to match `AVAILABLE` / `AVAILABLE_*`.
   - Improved the empty-list hint in `Allocate Individual Assets…` to distinguish `"No Central Pool assets found"` from `"0 of N Central Pool asset(s) are currently available to allocate (check holds, maintenance, or reservations)"`.

3. **Root cause #3 — Silent failure swallowing:**
   - Added SLF4J `log.warn(...)` in `ReferenceDataStore.refreshAssetsAsync()` and `refreshStockBucketsAsync()` so HTTP errors are logged instead of silently returning empty lists.
4. **Domain-eligibility filtering audited across every asset/stock picker:**
   - **Allocate Individual Assets** (`AllocationsViewPane`): `responsibleDepartmentId == null && allocationEligibility == AVAILABLE`.
   - **Allocate Quantity Stock** (`AllocationsViewPane`): `responsibleDepartmentId == null && availableQuantity > 0`.
   - **New Transfer** (`TransfersViewPane`): `responsibleDepartmentId != null && operationalState == IN_SERVICE && !reviewerHoldActive && allocationState == ALLOCATED` (plus `selectFirst()` and empty-state hint).
   - **Provisioning Reserve** (`ProvisionRequestsViewPane`): Individual = Central Pool + matching `assetTypeId` + `allocationEligibility == AVAILABLE`; Stock = Central Pool + `availableQuantity > 0` + matching `assetTypeId`.
   - **Provisioning Fulfill** (`ProvisionRequestsViewPane`): Individual = Central Pool + `operationalState == IN_SERVICE` + `!reviewerHoldActive` + matching `assetTypeId` (allows selecting either unreserved or reserved pool items for the chosen reservation); Stock = Central Pool + `onHandQuantity > 0` + matching `assetTypeId`.
   - **Report Incident** (`OperationsViewPane`): `operationalState != RETIRED` (plus `selectFirst()` and hint).
   - **Create Maintenance Task** (`OperationsViewPane`): `operationalState == IN_SERVICE` (excludes retired and already under-maintenance assets; plus `selectFirst()` and hint).
   - **Propose Disposal** (`OperationsViewPane`): `operationalState == IN_SERVICE && !reviewerHoldActive && responsibleDepartmentId == null && individualCustodianUserId == null && allocationState == UNALLOCATED` (matching `OperationsService.verifyZeroActiveCommitmentsForDisposal` while still allowing `DAMAGED` / `UNUSABLE` pool items to be retired as `BEYOND_REPAIR`; backend also checks open transfers and reservation items on submit).

### B. Centralized Notification Coverage (All Lock-Order Safe)
Added reusable helper `NotificationRecipientSupport` (`et.edu.dbu.iams.server.integration`) to resolve active role/department recipients and lock `user_account` rows strictly in ascending order at **Level 2**, publishing alerts at **Level 17** strictly before **Level 20 (`audit_log`)**.

| Module | Event Type | Recipients | Idempotency Key |
|---|---|---|---|
| **M03 Cost Corrections** (`CorrectionAdjustmentService`) | `ACQUISITION_COST_CORRECTION_SUBMITTED` | Active `INSTITUTIONAL_ADMINISTRATOR` accounts excluding submitter (by `user_id` + canonical `institutional_person_id`) | `ACQ_COST_SUBMIT:{noteId}` |
| **M03 Cost Corrections** | `ACQUISITION_COST_CORRECTION_APPROVED` | Proposing Asset Manager | `ACQ_COST_APPROVE:{noteId}` |
| **M03 Cost Corrections** | `ACQUISITION_COST_CORRECTION_REJECTED` | Proposing Asset Manager | `ACQ_COST_REJECT:{noteId}` |
| **M05 Transfers** (`TransferWorkflowService`) | `ASSET_TRANSFER_REQUESTED` | Active `ASSET_MANAGER` + destination dept `DEPARTMENT_SUPERVISOR` (excluding requester) | `XFER_REQ:{transferId}` |
| **M05 Transfers** | `ASSET_TRANSFER_APPROVED` | Transfer requester (once all 3 parties approve) | `XFER_APP:{transferId}` |
| **M05 Transfers** | `ASSET_TRANSFER_REJECTED` | Transfer requester | `XFER_REJ:{transferId}` |
| **M06 Provisioning** (`ProvisionRequestService`) | Existing events | Copy updated from `"Stage 1"` / `"Stage 2"` to `"Supervisor Review"` / `"Asset Manager Review"` | Unchanged |
| **M09 Incidents** (`OperationsService`) | `INCIDENT_REPORTED` | Active `ASSET_MANAGER` + owning dept `DEPARTMENT_SUPERVISOR` (excluding reporter) | `INC_REPORT:{incidentId}` |
| **M09 Incidents** | `REVIEWER_HOLD_PLACED` / `REVIEWER_HOLD_RELEASED` | Incident reporter (when different from actor) | `INC_HOLD:{id}:{ver}` / `INC_RELEASE:{id}:{ver}` |
| **M09 Maintenance** (`OperationsService`) | `MAINTENANCE_TASK_ASSIGNED` | Assigned technician (when different from creator) | `MNT_ASSIGN:{taskId}` |
| **M10 Disposal** (`OperationsService`) | `DISPOSAL_PROPOSED` | SoD-eligible active `INSTITUTIONAL_ADMINISTRATOR` accounts | `DSP_PROPOSE:{disposalId}` |
| **M10 Disposal** | `DISPOSAL_APPROVED` / `DISPOSAL_REJECTED` / `DISPOSAL_COMPLETED` | Disposal proposer (when different from actor) | `DSP_{ACTION}:{id}:{ver}` |

Wired `sharedPublisher` (`JdbcNotificationPublisher`) into `CorrectionAdjustmentService`, `OperationsService`, and `TransferWorkflowService` in `ServerServices.java`.

### C. Desktop Notification UX Improvements
- **Sidebar unread badge** on **Notifications** (`1`–`99+`, hidden at `0`) synced on login, header **Refresh**, mark read / mark all read, and a 60-second background poll (stopped and cleared on logout).
- **Full message detail panel** below the inbox table so long messages never truncate.
- **`Open Related` shortcut** jumping directly to **Acquisitions** (`CORRECTION_NOTE`, `ACQUISITION`), **Provision Requests** (`PROVISION_REQUEST`), **Reservations** (`PROVISION_RESERVATION`), **Asset Transfers** (`ASSET_TRANSFER`), or **Incidents & Maintenance** (`INCIDENT_REPORT`, `MAINTENANCE_TASK`, `DISPOSAL_RECORD`) and marking the alert read.
- **Double-click** an unread row to mark it read.
- **Bold + soft blue tint** on unread rows; **local-timezone timestamps** (`yyyy-MM-dd HH:mm`).
- **Smart button states:** `Mark Selected Read` disabled for already-read rows; `Mark All Read` disabled when unread count is `0`.

---

## 2. What Has Yet to Be Done

### Notification & Workflow Follow-Ups
1. **Transfer lifecycle alerts beyond request/approve/reject:** `ASSET_TRANSFER_DISPATCHED`, `ASSET_TRANSFER_ACCEPTED`, `ASSET_TRANSFER_RETURNED`, `ASSET_TRANSFER_CANCELLED`, and permanent-conversion decisions do not yet emit notifications.
2. **Transfer `REQUESTED` recipients:** currently notifies `ASSET_MANAGER` + destination department `DEPARTMENT_SUPERVISOR`; optionally also notify the **source** department `DEPARTMENT_SUPERVISOR` if different from the requester.
3. **Maintenance follow-up alerts:** technician reassignment (`ASSIGN`), work started (`START`), and completion (`COMPLETE` → notify requester/incident reporter) are not yet published.
4. **Incident resolution/close alerts:** only `INCIDENT_REPORTED`, `REVIEWER_HOLD_PLACED`, and `REVIEWER_HOLD_RELEASED` notify right now (`RESOLVE`, `DISMISS`, `CLOSE` do not).
5. **Provisioning edge events:** `PROVISION_CANCELLED`, `RESERVATION_EXTENDED`, and `RESERVATION_CANCELLED` do not yet emit notifications.
6. **Deep-link record selection:** `Open Related` navigates to the right module tab, not yet auto-selecting the specific `entityId` row inside that tab.
7. **Server-side automated notification tests:** add focused MySQL integration tests verifying M03/M05/M09/M10 notification persistence, SoD recipient filtering, idempotency, and lock ordering under `iams_runtime`.

### Previously Deferred Release 1.1 Items (Unchanged)
- Physical Verification (`FR-VER-01..04`, target `V13__physical_verification.sql`).
- Temporary Borrowing (`FR-BRW-01..04`).
- Escalation / Reassignment Queue (`FR-USR-04`).
- Return Individual Asset to Central Pool (`FR-ALL-07`).
- CSV Bulk Import (`FR-ACQ-05`).
- Remaining Phase 5 desktop polish: Locations TreeView, Dashboard clickable pending-action cards, and Audit Log dropdown filters.
- Optional: server-persisted custom role presets (currently local `~/.iams/role-presets.json`).
