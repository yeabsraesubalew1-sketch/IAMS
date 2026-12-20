# IAMS — Global Database Lock Hierarchy

**Date:** 2026-12-20 *(Independently audited & updated during Release 1.0 Hardening Pass)*  
**Scope:** Authoritative lock ordering grounded in actual SQL & Java implementations across M00–M10 (`V1`–`V11`).

**Engine:** MySQL 8.0+ InnoDB, default `REPEATABLE READ`.

---

## 1. Golden Rules

1. **Strict Top-Down Acquisition:** Every transaction acquires only the subset of lock classes it touches, strictly in ascending level order (`L1 < L2 < ... < L20`). Never acquire a lower-numbered lock after holding a higher-numbered lock.
2. **Deterministic Same-Class Ordering:** Always lock multiple rows of the same class in ascending primary-key order (`ORDER BY <pk> ASC FOR UPDATE` or sorted distinct Java `TreeSet`).
3. **InnoDB Implicit Locks Count:** `INSERT` / `UPDATE` acquires exclusive (`X`) locks on modified rows and shared (`S`) locks on parent rows referenced by foreign keys (`ON DELETE RESTRICT`). Parent FK targets must already be locked at their canonical level before child writes occur.
4. **Current Reads After Level 2:** Under `REPEATABLE READ`, plain `SELECT` reads an MVCC snapshot. After acquiring `user_account FOR UPDATE` at Level 2, re-read roles, department memberships, and inventory scopes via `FOR SHARE` to defeat concurrent revocation races.
5. **Same-Connection Audit Last (with Documented Intermediate Note):** `audit_log` (`INSERT`) is strictly the final DB write in single-service transactions. See §3.7 for the narrow `resolveProposal(CREATE_NEW_TYPE)` intermediate append-only audit note.

---

## 2. Canonical Global Lock Hierarchy (M00–M10, `V1`–`V11`)

| Level | Actual Table(s) | Owner | Typical Lock Mode & Ordering | Audited Source Grounding |
|---:|---|---|---|---|
| **1** | `governance_lock` | M01 | `SELECT ... WHERE singleton_id = 1 FOR UPDATE` | `AccountLifecycleService`, `UserAccountService` |
| **2** | `user_account` (+ `FOR SHARE` reads on `user_role_assignment`, `user_department_membership`, `asset_manager_scope*`) | M01 | `user_id ASC FOR UPDATE` (acting users merged with `extraUserIds` notification recipients) | `JdbcInventoryAssetLifecycleGateway`, `JdbcStockLedgerGateway`, `ProvisionRequestService`, `AccountLifecycleService` |
| **3** | `asset_category` | M03 | `category_id ASC FOR UPDATE` | `AssetCategoryService`, `JdbcInventoryAssetLifecycleGateway`, `JdbcStockLedgerGateway` |
| **4** | `asset_type` | M03 | `asset_type_id ASC FOR UPDATE` | `AssetTypeService`, `AcquisitionService`, `JdbcInventoryAssetLifecycleGateway`, `JdbcStockLedgerGateway` |
| **5** | `acquisition_code_sequence` | M03 | `sequence_year FOR UPDATE` | `AcquisitionRepository.nextAcquisitionCode` |
| **6** | `acquisition` | M03 | `acquisition_id ASC FOR UPDATE` (or `INSERT` new row) | `AcquisitionService`, `CorrectionAdjustmentService` |
| **7** | `acquisition_line` | M03 | `acquisition_line_id ASC FOR UPDATE` (or `INSERT` new row) | `AcquisitionService`, `JdbcAcquisitionRegistrationGateway` |
| **8** | `acquisition_correction_note` | M03 | `correction_note_id ASC FOR UPDATE` | `CorrectionAdjustmentService` |
| **9** | `location_hierarchy_lock` | M02 | `singleton_id = 1 FOR UPDATE` (M02 hierarchy edits only) | `LocationService` |
| **10** | `location` | M02 | `location_id ASC FOR UPDATE` | `LocationService`, `JdbcInventoryAssetLifecycleGateway`, `JdbcStockLedgerGateway` |
| **11** | `department` | M02 | `department_id ASC FOR UPDATE` (merged with `extraDepartmentIds`) | `DepartmentService`, `JdbcInventoryAssetLifecycleGateway`, `JdbcStockLedgerGateway` |
| **12** | `quantity_stock_bucket` | M04 | `bucket_id ASC FOR UPDATE` | `JdbcStockLedgerGateway.preparePairedMovement`, `prepareReservationChange`, `prepareReservationChanges` |
| **13** | `individual_asset` | M04 | `asset_id ASC FOR UPDATE` | `IndividualAssetRepository`, `JdbcInventoryAssetLifecycleGateway` |
| **14** | `m05_code_sequence`, `bulk_allocation_batch`, `bulk_allocation_batch_item`, `asset_transfer` (+ `asset_transfer_approval FOR SHARE`) | M05 | `sequence_kind/year FOR UPDATE`; `transfer_id ASC FOR UPDATE`; `approval_id ASC FOR SHARE` | `AllocationService`, `TransferWorkflowService`, `JdbcM05DeactivationTransferGuard` |
| **15a** | `m06_code_sequence` | M06 | `(sequence_kind, sequence_year) FOR UPDATE` | `M06CodeSequenceRepository` (`V9`) |
| **15b** | `provision_policy_override` | M06 | `category_id FOR SHARE` (or `FOR UPDATE` on Admin edit) | `ProvisionPolicyService` (`V9`) |
| **15c** | `provision_request` | M06 | `request_id ASC FOR UPDATE` / `FOR SHARE` | `ProvisionRequestService`, `JdbcM06DeactivationProvisionGuard` (`V9`) |
| **15d** | `provision_request_line` | M06 | `provision_request_line_id ASC FOR UPDATE` / `FOR SHARE` | `ProvisionRequestService`, `JdbcProvisionRequestLineDirectory` (`V9`) |
| **15e** | `provision_reservation` | M06 | `reservation_id ASC FOR UPDATE` | `ProvisionReservationAndFulfillmentService` (`V9`) |
| **15f** | `provision_reservation_item` | M06 | `reservation_item_id ASC FOR UPDATE` | `ProvisionReservationAndFulfillmentService` (`V9`) |
| **15g** | `provision_approval_history`, `provision_reservation_extension`, `provision_fulfillment` | M06 | `INSERT` (append-only) / `FOR SHARE` | M06 services (`V9`) |
| **16** | `m09_code_sequence`, `incident_report`, `maintenance_task`, `disposal_record` | M09/M10 | `id ASC FOR UPDATE` / `INSERT` / optimistic `version` update | `OperationsService` (`V11`) |
| **17** | `notification` (centralized M07) | M07 | `INSERT IGNORE` (unique `(idempotency_key, recipient_user_id)` + pre-locked `recipient_user_id` at Level 2) / `UPDATE acknowledged_at_utc` | `JdbcNotificationPublisher`, `NotificationService` (`V10`) |
| **18** | `quantity_stock_ledger` | M04 | `INSERT` + `FOR SHARE` sum reconciliation | `JdbcStockLedgerGateway.recordPreparedPairedMovement`, `recordPreparedReservationChange`, `recordPreparedReservedFulfillment` |
| **19** | `movement_and_custody_history` | M05 | `INSERT` (append-only) | `AllocationService`, `InventoryMovementService`, `TransferWorkflowService`, `JdbcProvisionFulfillmentGateway` |
| **20** | `audit_log` | M00 | `INSERT` (append-only; **final DB write**) | `JdbcAuditWriter` |

---

## 3. Independently Audited Exceptions & Subtle Cases

### 3.1 M03 `AcquisitionService.createAcquisition` (Verified Safe Insertion/FK Exception)
- **Observed call sequence:** `asset_type (L4 FOR UPDATE) -> acquisition_code_sequence (L5 FOR UPDATE) -> INSERT acquisition (L6, brand-new row) -> JdbcProvisionRequestLineDirectory.validateApprovedLine: provision_request (L15c FOR SHARE) -> provision_request_line (L15d FOR SHARE) -> INSERT acquisition_line (L7, checks fk_acq_line_prov_req_line)`.
- **Deadlock proof:** Competing M06 writers lock `15c -> 15d` and never lock existing `L5`, `L6`, or `L7` rows. Because `L6` and `L7` are uncommitted newly inserted rows, no competing transaction holds locks on them. `L15c` precedes `L15d` before `L7`'s FK shared-lock check.
- **Prohibited pattern:** Locking any *existing* `acquisition` (`6`) or `acquisition_line` (`7`) while holding `15c`/`15d` is forbidden.

### 3.2 Split-Phase Writes for M04 `individual_asset` and `quantity_stock_bucket`
- M05, M06, and M09/M10 lock `L2..L12` (stock) or `L2..L13` (assets) **before** creating/mutating `L14`/`L15`/`L16` rows.
- Subsequent asset updates call `updatePreLockedAssetState` (zero new `SELECT ... FOR UPDATE` calls). Stock ledger inserts run at `L18`.

### 3.3 Notification FK (`notification.recipient_user_id -> user_account`)
- Inserting a `notification` row acquires an implicit InnoDB `S` lock on `user_account`.
- **Verified fix (H-03):** `ProvisionReservationAndFulfillmentService` passes all human `notifyRecipients` into `StockLedgerGateway` (`extraUserIds`) or `InventoryAssetLifecycleGateway` (`userIds`), locking all user rows strictly ascending at `L2`. Zero new `user_account` locks are acquired at `L17`.

### 3.4 M01 Deactivation / Membership Removal Under `governance_lock` (Level 1)
- `AccountLifecycleService.deactivateUser` and `UserAccountService.replaceDepartments` acquire: `governance_lock (L1) -> user_account (L2) -> M04 custody check (L13) -> M05 transfer guard (L14) -> M06 provision guard (L15c)`.
- Alternative-supervisor existence checks in `JdbcM06DeactivationProvisionGuard` execute as plain reads under `L1`, matching M05's accepted pattern (zero late `L2` locks).

### 3.5 M06 Reservation Create, Cancel, Extend, Expire, Fulfill & Post-Approval Cancel
- **Stock Create/Cancel (fixed H-02):** `extraDepartmentIds` ensures `L11 (department)` locks strictly **before** `L12 (quantity_stock_bucket)` inside `prepareReservationChange`.
- **Stock Expiry (fixed H-03):** `notifyRecipients` passed in `extraUserIds` ensures all `L2` locks (`sysUserId` + recipients) execute strictly ascending in one pass before `L3..L12 -> L15d -> L15e -> L17 -> L18 -> L20`.
- **Post-Approval Cancel (fixed H-04):** Single-pass `prepareReservationChanges` executes ALL `L2..L12` locks across target stock buckets **before** `L15c -> L15d -> L15e -> L15f -> L18 -> L20`. Simultaneous cancellation of stock + individual reservations in one request is rejected (`400`) to preserve strict single-pass ordering.
- **Extension vs. Expiry:** Extension locks `L2 -> L11 -> L15c (FOR SHARE) -> L15e (FOR UPDATE) -> L15g -> L20` (never locks `L12`/`L13`). Both serialize cleanly on `L15e`. Expiry re-checks `isActiveHoldState(res.state()) && !res.expiresAtUtc().isAfter(now)` under lock, making concurrent multi-instance sweeps idempotent.

### 3.6 M09 Maintenance / Incidents & M10 Controlled Disposal (Fixed H-06, H-07)
- Individual-asset mutations (`PLACE_HOLD`, `RELEASE_HOLD`, `createMaintenanceTask`, `ASSIGN`, `COMPLETE`, `CANCEL`, disposal `COMPLETE`) acquire `L2..L13` via `lockDependenciesAndTypesForUpdate`, verify `asset_transfer.open_asset_lock_key`, `provision_reservation_item.active_asset_lock_key`, and open `maintenance_task` rows (disposal), mutate `L16`, update the asset via `updatePreLockedAssetState` (zero new locks), and append `L20`.
- Stock disposal completion (`OperationsService.actOnDisposal("COMPLETE")`) executes optimistic `disposal_record` update (`L16`) before `stockGateway.recordSingleBucketMovement` (`L12 -> L18`) so duplicate completion is rejected before touching stock. No M04 stock workflow locks `disposal_record`, so no cycle exists (`disposal_record` is never locked during `preparePairedMovement` or `recordSingleBucketMovement`).

### 3.7 Intermediate Append-Only Audit Note (`resolveProposal(CREATE_NEW_TYPE)`)
- When `ProvisionRequestService.resolveProposal` handles `CREATE_NEW_TYPE`, `AssetTypeService.createAssetTypeOnConnection` appends an `ASSET_TYPE_CREATED` row to `audit_log` (`L20`) before returning to `resolveProposal`, which then proceeds `L11 -> L15c -> L15d -> L15g -> L20 (PROVISION_PROPOSAL_RESOLVED)`.
- Deadlock safety: `audit_log` is auto-increment append-only with the acting user already locked at `L2`; no downstream transaction ever locks existing `audit_log` rows.
