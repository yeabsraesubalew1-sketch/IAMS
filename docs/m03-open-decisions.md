# IAMS — M03 Decision Register
## Frozen Project-Owner Approvals and Technical Resolution Summary

**Project:** Institutional Asset Management System (IAMS)  
**Module:** `M03 — Asset Catalogue & Acquisition Management`  
**Status:** All Seven Owner Decisions (`OD-M03-01`–`OD-M03-07`) **FROZEN (Approved)**; Zero Unresolved Blocking Decisions Remain

---

## 1. Frozen Project-Owner Decisions (`OD-M03-01`–`OD-M03-07`)

All seven consequential design questions have been reviewed and formally approved by the project owner. They are binding across [m03-design-specification.md](./m03-design-specification.md), [m03-database-design.md](./m03-database-design.md), [m03-requirement-traceability.md](./m03-requirement-traceability.md), and [m03-implementation-plan.md](./m03-implementation-plan.md):

| ID | Decision Topic | Binding Approved Resolution |
|---|---|---|
| **OD-M03-01** | `V4` vs. `V5` Migration Split | **`V4__asset_catalogue_and_acquisitions.sql`** owns all M03 tables (`asset_category`, `asset_type`, `acquisition_code_sequence`, `acquisition`, `acquisition_line`, `acquisition_delivery`, `acquisition_correction_note`). **`V5__inventory_scope_category_integration.sql`** owns M01's `asset_manager_scope_category` join table. `V1`–`V3` remain unmodified and **`V6` remains reserved** for M02's `V6__location_custodian_integration.sql`. |
| **OD-M03-02** | `AssetType.manufacturer` & `model` | Both `manufacturer` and `model` are **optional/nullable** across DB (`NULL`), API, and desktop UI, avoiding fabricated strings for generic bulk items while enforcing composite identity uniqueness via `""`-coalesced canonical columns. |
| **OD-M03-03** | `QUANTITY_TRACKED` Policy Flags | A `QUANTITY_TRACKED` `AssetType` **cannot** enable `borrowEligible` or `mandatoryCustodian`. Enforced server-side (`400 VALIDATION_ERROR`) and at database level (`chk_asset_type_quantity_flags`). |
| **OD-M03-04** | Inventory Mode Immutability Trigger | `inventory_mode_locked` flips permanently to `1` **only when actual M04 inventory registration occurs** (never on acquisition creation or delivery), never unlocks if assets are later archived/retired, and excludes Release 1.0 mode conversion. Supported by `AssetTypeInventoryReferenceQuery` SPI. |
| **OD-M03-05** | Acquisition Code Generation | System-generated `ACQ-<YYYY>-<NNNN>` (via row-locked `acquisition_code_sequence`) is default when omitted; validated manually supplied uppercase codes are permitted; global canonical uniqueness enforced atomically in DB without check-then-insert races (`409 CONFLICT` on collision). |
| **OD-M03-06** | Scoped Category Creation & Pre-M06 Provision Line Links | Creating top-level `AssetCategory` requires `INSTITUTION_WIDE` scope (`RESTRICTED` Asset Managers receive `403`). Optional `originatingProvisionRequestLineId` stores a nullable indexed column with zero M06 placeholder tables/FKs and fails closed (`503 SERVICE_UNAVAILABLE`) via `ProvisionRequestLineDirectory` until M06 exists. |
| **OD-M03-07** | Correction Approval Scope (Strict SRS) | `INSTITUTIONAL_ADMINISTRATOR` approval (`ACQUISITION_COST_CORRECTION_APPROVE` + SoD `!= Submitter`) is required **only for `COST_CORRECTION`** (unit cost and/or currency). `RECEIVED_QUANTITY_CORRECTION` (enforcing `newReceived >= registered`) and `DATE_CORRECTION` are audited `ASSET_MANAGER` operations applied atomically on submission without Admin approval. |

---

## 2. Technical Review Resolutions Embedded in the Final Design

The following technical findings from M03 Design Correction Pass 1 required no additional owner policy choice beyond the established M00–M02 architecture and SRS, and are resolved deterministically across all M03 design documents:

1. **Deterministic Global Lock Hierarchy:** Unified to `asset_category -> asset_type -> acquisition_code_sequence -> acquisition -> acquisition_line -> acquisition_correction_note -> [M04 future inventory] -> audit_log` (ordered by PK `ASC` within multi-row batches). Cost-correction approval, rejection, and cancellation pre-resolve parent keys and lock `acquisition -> acquisition_line -> acquisition_correction_note` top-down, eliminating lock-order inversion.
2. **Delivery-Date Technical Rule (SRS Interpretation):** `acquisitionDate` and `deliveryDate` are calendar-only `DATE` fields validated against `Clock` + `ServerConfig.institutionalTimezone()` (`date <= institutionalToday` and `>= 1970-01-01`). `deliveryDate < effectiveAcquisitionDate` is permitted to support historical `OPENING_INVENTORY` and early consignments, existing `acquisition_delivery` dates are unaffected by `DATE_CORRECTION`, and `acquisition_delivery` rows remain insert-only (`iams_runtime` holds `SELECT, INSERT` only).
3. **Original vs. Effective Immutability & Direct `PATCH` `409` Handling:** Committed `original_*` and `expected_quantity` columns have zero repository `UPDATE` SQL; `PatchAcquisitionRequest` / `PatchAcquisitionLineRequest` explicitly declare immutable fields with presence tracking so direct client overwrite attempts return deterministic **`409 CONFLICT`** (`FR-ACQ-04`) instead of a generic JSON parsing `400`.
4. **M03 / M04 Authorization & Provenance Ownership:** M04 exclusively owns M04 authorization and global tag uniqueness (`individual_asset.asset_tag_canonical`). M03's server-internal `AcquisitionRegistrationGateway` receives already-authenticated `AuthenticatedPrincipal` + `requestId` context inside M04's `TransactionManager` connection solely to validate provenance, lock & enforce the received ceiling, lock `inventoryMode`, and write M03 business audit events.
5. **Single Pending Cost Correction & Stale Baseline Protection:** At most one `PENDING_APPROVAL` `COST_CORRECTION` per `acquisition_line` is allowed (`409 CONFLICT` on duplicate concurrent submission), and approval verifies `line.effective_unit_cost` / `effective_currency` still match `note.before_*` (`409 CONFLICT` if stale).

---

## 3. Remaining Open Decisions Requiring Owner Input

**None.** No implementation-blocking ambiguity or unapproved architectural question remains. Implementation may begin at **Slice 1** upon formal project-owner sign-off of this corrected M03 design package.

