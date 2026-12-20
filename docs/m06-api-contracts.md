# IAMS — M06 Proposed API Contracts
## REST Endpoints, DTOs, Enums, Validation, Errors & Pagination (`iams-api-contracts`)

> **DOCUMENT STATUS: PROPOSED — NOT OWNER-APPROVED**  
> This is a **proposal only**. Do **not** create or modify Java classes in `iams-api-contracts` or servlets in `iams-server` until the M06 design and open decisions are owner-approved.

**Project:** Institutional Asset Management System (IAMS), Release 1.0 — Debre Berhan University  
**Proposed Module:** `M06 — Resource Provisioning & Fulfillment`  
**Base Paths:** `/api/v1/provision-requests`, `/api/v1/provision-reservations`, `/api/v1/provision-policies`  
**Package Convention:** `et.edu.dbu.iams.contracts` (pure DTOs/enums, Jackson annotations only, zero JDBC/Servlet/JavaFX deps)  
**Companion Docs:** [m06-design-specification.md](./m06-design-specification.md), [m06-database-design.md](./m06-database-design.md), [m06-open-decisions.md](./m06-open-decisions.md)

---

## 1. Conventions & Compatibility Rules

- **Transport & Auth:** All endpoints require an active opaque session cookie/header (`AuthenticationFilter` -> `401 UNAUTHORIZED` if missing/expired/deactivated) and HTTPS on non-loopback hosts (`403 INSECURE_TRANSPORT`).
- **Correlation:** Server echoes `X-Request-ID` header and embeds `requestId` in `ApiErrorResponse`.
- **Error Envelope:** Reuses existing `ApiErrorResponse` and `ApiErrorCodes` (`VALIDATION_ERROR`, `MALFORMED_JSON`, `UNAUTHORIZED`, `FORBIDDEN`, `NOT_FOUND`, `METHOD_NOT_ALLOWED`, `CONFLICT`, `SERVICE_UNAVAILABLE`, `INTERNAL_SERVER_ERROR`).
- **Timestamps:** ISO-8601 UTC (`Instant`, e.g., `2026-12-18T19:00:00Z`).
- **Expected-Version Concurrency:** Every mutation on a `provision_request` or `provision_reservation` requires `long expectedVersion` (`>= 0`). Mismatch returns **`409 CONFLICT`** with `details: { currentVersion: ..., expectedVersion: ... }` so `DesktopErrorSupport` surfaces the Conflict Refresh action.
- **Pagination:** Zero-based `page` (default `0`), `size` (default `25`, range `1..100`). List responses return `items`, `page`, `size`, `totalElements`, `totalPages`.
- **Unsupported Methods:** `DELETE` on all M06 endpoints returns **`405 METHOD_NOT_ALLOWED`**. `PUT`/`PATCH` on append-only subresources return **`405`**.

---

## 2. Proposed Enums (`et.edu.dbu.iams.contracts`)

| Enum | Values | Notes |
|---|---|---|
| `ProvisionApprovalState` | `DRAFT`, `SUBMITTED`, `DEPARTMENT_REVIEW`, `ASSET_REVIEW`, `NEEDS_CLARIFICATION`, `REJECTED`, `APPROVED`, `PARTIALLY_APPROVED`, `CANCELLED` | Mirrors `V9.provision_request.approval_state` & Fig. 5a |
| `ProvisionFulfillmentState` | `NOT_STARTED`, `PARTIALLY_FULFILLED`, `FULFILLED`, `PARTIALLY_CANCELLED`, `CANCELLED` | Request- and line-level fulfillment accounting (`FR-PRV-08`) |
| `ProvisionLineKind` | `CATALOGUE_TYPE`, `PROPOSED_TYPE` | Distinguishes existing M03 type vs proposed new type |
| `ProposedTypeStatus` | `NOT_APPLICABLE`, `PENDING_REVIEW`, `CREATED_NEW_TYPE`, `MAPPED_EXISTING_TYPE`, `RETURNED_FOR_CLARIFICATION`, `REJECTED` | Pre-Stage-2 gate (`FR-PRV-03`) |
| `ProposedTypeResolutionAction` | `CREATE_NEW_TYPE`, `MAP_TO_EXISTING_TYPE`, `RETURN_FOR_CLARIFICATION`, `REJECT` | Input enum for `resolve-proposal` |
| `ProvisionDecision` | `APPROVE`, `PARTIAL_APPROVE`, `NEEDS_CLARIFICATION`, `REJECT` | Input enum for Stage 1 / Stage 2 (`PARTIAL_APPROVE` Stage 2 only) |
| `ProvisionReservationKind` | `INDIVIDUAL_ASSETS`, `QUANTITY_STOCK` | Mirrors M05 `BulkBatchKind` separation (`OD-M05-13`) |
| `ProvisionReservationState` | `ACTIVE`, `EXTENDED`, `PARTIALLY_FULFILLED`, `FULFILLED`, `EXPIRED`, `CANCELLED` | Mirrors SRS Fig. 5b |
| `ProvisionReservationItemState` | `ACTIVE`, `FULFILLED`, `RELEASED_EXPIRED`, `RELEASED_CANCELLED` | Per-asset reservation item state |
| `ProvisionFulfillmentChannel` | `CENTRAL_POOL_ALLOCATION`, `INTERDEPARTMENTAL_TRANSFER` | Phase 1 uses `CENTRAL_POOL_ALLOCATION` only (`OD-M06-05`) |

---

## 3. Endpoint / Method / Authorization Matrix

### 3.1 Provision Requests (`/api/v1/provision-requests`)

| Method | Path | Permission / Role Rule | Request DTO | Success Status & Response DTO | Key Errors |
|---|---|---|---|---|---|
| `GET` | `/api/v1/provision-requests` | `PROVISION_READ` (SQL scoped; out-of-scope filter -> `403`) | Query params (§4) | `200` `ProvisionRequestListResponse` | `400`, `401`, `403` |
| `GET` | `/api/v1/provision-requests/{requestId}` | `PROVISION_READ` (dept / inventory / global) | — | `200` `ProvisionRequestDetailDto` | `401`, `403`, `404` |
| `POST` | `/api/v1/provision-requests` | `PROVISION_CREATE` (`OWN_DEPARTMENT`) | `CreateProvisionRequest` | `201` `ProvisionRequestDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `PATCH` | `/api/v1/provision-requests/{requestId}` | `PROVISION_CREATE` (owning Requester, `DRAFT`/`NEEDS_CLARIFICATION` only) | `UpdateProvisionRequest` | `200` `ProvisionRequestDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-requests/{requestId}/submit` | `PROVISION_CREATE` (owning Requester) | `VersionOnlyActionRequest` | `200` `ProvisionRequestDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-requests/{requestId}/resubmit` | `PROVISION_CREATE` (owning Requester, `NEEDS_CLARIFICATION`) | `ResubmitProvisionRequest` | `200` `ProvisionRequestDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-requests/{requestId}/stage1-decision` | `PROVISION_STAGE1_APPROVE` (`OWN_DEPARTMENT`, `!= requester`) | `Stage1DecisionRequest` | `200` `ProvisionRequestDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-requests/{requestId}/lines/{lineId}/resolve-proposal` | `PROVISION_STAGE2_APPROVE` + `ASSET_CATALOGUE_MANAGE` (on target cat; `OD-M06-11`) | `ResolveProposedTypeRequest` | `200` `ProvisionRequestDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-requests/{requestId}/stage2-decision` | `PROVISION_STAGE2_APPROVE` (`INVENTORY_SCOPE`, `!= requester`, `!= S1`) | `Stage2DecisionRequest` | `200` `ProvisionRequestDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-requests/{requestId}/copy-draft` | `PROVISION_CREATE` (`OWN_DEPARTMENT`, `REJECTED` only) | *(empty / optional body)* | `201` `ProvisionRequestDetailDto` | `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-requests/{requestId}/cancel` | Per `OD-M06-09` (pre-approval only) | `CancelProvisionRequest` | `200` `ProvisionRequestDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-requests/{requestId}/cancel-unfulfilled` | Owning Requester or scoped `ASSET_MANAGER` (`OD-M06-09`, post-approval) | `CancelUnfulfilledRequest` | `200` `ProvisionRequestDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-requests/{requestId}/lines/{lineId}/reservations` | `PROVISION_STAGE2_APPROVE` + `ALLOCATION_MANAGE` (dual-boundary) | `CreateProvisionReservationRequest` | `201` `ProvisionReservationDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-requests/{requestId}/lines/{lineId}/fulfillments` | `ALLOCATION_MANAGE` (dual-boundary) | `CreateProvisionFulfillmentRequest` | `201` `ProvisionFulfillmentResultDto` | `400`, `401`, `403`, `404`, `409` |
| *`POST`* | *`/api/v1/provision-requests/{requestId}/priority`* | *Deferred Phase 2 (`FR-PRV-05`, `OD-M06-03`)* | *`SetPriorityRequest`* | *Not exposed in Phase 1* | — |

### 3.2 Provision Reservations (`/api/v1/provision-reservations`)

| Method | Path | Permission / Role Rule | Request DTO | Success Status & Response DTO | Key Errors |
|---|---|---|---|---|---|
| `GET` | `/api/v1/provision-reservations` | `PROVISION_READ` (SQL scoped) | Query params (§4) | `200` `ProvisionReservationListResponse` | `400`, `401`, `403` |
| `GET` | `/api/v1/provision-reservations/{reservationId}` | `PROVISION_READ` | — | `200` `ProvisionReservationDetailDto` | `401`, `403`, `404` |
| `POST` | `/api/v1/provision-reservations/{reservationId}/extend` | `PROVISION_STAGE2_APPROVE` + `ALLOCATION_MANAGE` (dual-boundary) | `ExtendReservationRequest` | `200` `ProvisionReservationDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-reservations/{reservationId}/cancel` | `PROVISION_STAGE2_APPROVE` + `ALLOCATION_MANAGE` (dual-boundary) | `CancelReservationRequest` | `200` `ProvisionReservationDetailDto` | `400`, `401`, `403`, `404`, `409` |
| `POST` | `/api/v1/provision-reservations/expire-due` *(optional, `OD-M06-14`)* | `ORG_POLICY_MANAGE` (`INSTITUTIONAL_ADMINISTRATOR`) | *(optional batchSize)* | `200` `ExpireDueReservationsResponse` | `401`, `403` |

### 3.3 Reservation Policies (`/api/v1/provision-policies`, `OD-M06-07`)

| Method | Path | Permission / Role Rule | Request DTO | Success Status & Response DTO | Key Errors |
|---|---|---|---|---|---|
| `GET` | `/api/v1/provision-policies` | `ORG_POLICY_READ` (authenticated) | — | `200` `ProvisionPoliciesResponse` | `401`, `403` |
| `PUT` | `/api/v1/provision-policies/global` | `ORG_POLICY_MANAGE` (`INSTITUTIONAL_ADMINISTRATOR`) | `UpdateGlobalProvisionPolicyRequest` | `200` `GlobalProvisionPolicyDto` | `400`, `401`, `403` |
| `PUT` | `/api/v1/provision-policies/categories/{categoryId}` | `ORG_POLICY_MANAGE` (`INSTITUTIONAL_ADMINISTRATOR`) | `UpdateCategoryProvisionPolicyRequest` | `200` `CategoryProvisionPolicyDto` | `400`, `401`, `403`, `404` |

---

### 3.4 Provision Notifications (`/api/v1/provision-notifications`, *Conditional on `OD-M06-16` Option A*)

| Method | Path | Permission / Role Rule | Request DTO | Success Status & Response DTO | Key Errors |
|---|---|---|---|---|---|
| `GET` | `/api/v1/provision-notifications` | Authenticated user (own `recipient_user_id` only; `unreadOnly`, `page`, `size`) | — | `200` `ProvisionNotificationListResponse` | `401` |
| `POST` | `/api/v1/provision-notifications/{notificationId}/acknowledge` | Owning recipient only (`403` for other users) | — | `200` `ProvisionNotificationDto` | `401`, `403`, `404` |

*(Omitted entirely if owner selects `OD-M06-16` Option B.)*

---

## 4. Query Parameters & Filtering Rules

**`GET /api/v1/provision-requests`:**
- `departmentId` (`Long`, optional, `> 0`; out-of-scope -> `403`)
- `approvalState` (`ProvisionApprovalState`, optional)
- `fulfillmentState` (`ProvisionFulfillmentState`, optional)
- `pendingProposalOnly` (`boolean`, default `false`)
- `mineOnly` (`boolean`, default `false`)
- `q` (`String`, optional search on `request_code` / `title`, parameterized `LIKE`)
- `page` (`int`, default `0`, `>= 0`), `size` (`int`, default `25`, `1..100`)

**`GET /api/v1/provision-reservations`:**
- `requestId` (`Long`, optional)
- `lineId` (`Long`, optional)
- `departmentId` (`Long`, optional; out-of-scope -> `403`)
- `state` (`ProvisionReservationState`, optional)
- `expiringBefore` (`Instant`, optional ISO-8601 UTC)
- `page` (`int`, default `0`), `size` (`int`, default `25`, `1..100`)

---

## 5. Proposed DTO Inventory & Key Validation Rules

### 5.1 Request DTOs

| DTO Record | Required / Key Fields & Validation |
|---|---|
| `CreateProvisionRequest` | `primaryDepartmentId` (`> 0`), `title` (non-blank, `<= 200`), `justification` (non-blank, `<= 1000`), `linkedParentRequestId` (`Long`, optional `> 0`), `lines` (non-empty `List<ProvisionRequestLineInput>`, max 50 per `OD-M06-15`) |
| `ProvisionRequestLineInput` | `lineId` (optional for update), `lineKind` (`CATALOGUE_TYPE` \| `PROPOSED_TYPE`), `assetTypeId` (required iff `CATALOGUE_TYPE`), `proposedCategoryId` (optional), `proposedTypeName` (required iff `PROPOSED_TYPE`, `<= 150`), `proposedManufacturer`/`proposedModel` (`<= 120`), `proposedInventoryMode` (optional), `proposedSpecifications` (`<= 500`), `requestedQuantity` (`>= 1`), `lineNotes` (`<= 500`) |
| `UpdateProvisionRequest` | `expectedVersion` (`>= 0`), presence-aware `title`, `justification`, `linkedParentRequestId`, optional `lines` replacement (soft-removes omitted Draft lines per `OD-M06-15`) |
| `VersionOnlyActionRequest` | `expectedVersion` (`>= 0`) |
| `ResubmitProvisionRequest` | `expectedVersion` (`>= 0`), `note` (optional `<= 500`) |
| `Stage1DecisionRequest` | `expectedVersion` (`>= 0`), `decision` (`APPROVE` \| `NEEDS_CLARIFICATION` \| `REJECT`), `reason` (mandatory non-blank for `NEEDS_CLARIFICATION`/`REJECT`, `<= 500`) |
| `ResolveProposedTypeRequest` | `expectedVersion` (`>= 0`), `action` (`CREATE_NEW_TYPE` \| `MAP_TO_EXISTING_TYPE` \| `RETURN_FOR_CLARIFICATION` \| `REJECT`), `reason` (`<= 500`, mandatory for clarify/reject), `existingAssetTypeId` (required for `MAP_TO_EXISTING_TYPE`), `newAssetType` (`CreateAssetTypeRequest`, required for `CREATE_NEW_TYPE`) |
| `Stage2DecisionRequest` | `expectedVersion` (`>= 0`), `decision` (`APPROVE` \| `PARTIAL_APPROVE` \| `NEEDS_CLARIFICATION` \| `REJECT`), `reason` (mandatory for clarify/reject), `lineDecisions` (`List<Stage2LineDecision>`, each `lineId`, `approvedQuantity` `0 <= q <= requestedQuantity`) |
| `CancelProvisionRequest` | `expectedVersion` (`>= 0`), `reason` (mandatory non-blank for non-`DRAFT`, `<= 500`) |
| `CancelUnfulfilledRequest` | `expectedVersion` (`>= 0`), `reason` (mandatory non-blank, `<= 500`), `lineCancellations` (`List<LineCancellationInput>`: `lineId`, `cancelQuantity >= 1`, `<= remainingQuantity`) |
| `CreateProvisionReservationRequest` | `requestExpectedVersion` (`>= 0`), `reservationKind` (`INDIVIDUAL_ASSETS` \| `QUANTITY_STOCK`), `assetIds` (for individual: non-empty distinct `> 0`, max 100), `sourceBucketId` + `quantity >= 1` (for stock), `durationDays` (optional `1..30` per `OD-M06-07` sub-question) |
| `ExtendReservationRequest` | `expectedVersion` (`>= 0`), `additionalDays` (`1..maxExtensionDays`), `reason` (mandatory non-blank, `<= 500`) |
| `CancelReservationRequest` | `expectedVersion` (`>= 0`), `reason` (mandatory non-blank, `<= 500`) |
| `CreateProvisionFulfillmentRequest` | `requestExpectedVersion` (`>= 0`), `reservationId` (optional `Long`), `reservationExpectedVersion` (required iff `reservationId != null`), `fulfillmentKind` (`INDIVIDUAL_ASSETS` \| `QUANTITY_STOCK`), `targetLocationId` (`> 0`), `targetCustodianUserId` (optional; mandatory if `assetType.mandatoryCustodian`), `assetIds` (individual), `sourceBucketId` + `quantity` (stock), `batchCode` (optional uppercase `<= 64`), `notes` (`<= 500`) |
| `UpdateGlobalProvisionPolicyRequest` | `defaultReservationDays` (`1..30`), `maxReservationExtensions` (`0..5`), `maxExtensionDays` (`1..30`) |
| `UpdateCategoryProvisionPolicyRequest` | `defaultReservationDays` (`null` or `1..30`), `maxReservationExtensions` (`null` or `0..5`), `maxExtensionDays` (`null` or `1..30`) |

### 5.2 Response DTOs

- `ProvisionRequestSummaryDto`: `requestId`, `requestCode`, `primaryDepartmentId`, `primaryDepartmentName`, `title`, `approvalState`, `fulfillmentState`, `approvalCycle`, `requesterUserId`, `requesterDisplayName`, `hasPendingProposedTypes`, `totalRequestedQuantity`, `totalApprovedQuantity`, `totalReservedQuantity`, `totalFulfilledQuantity`, `totalCancelledQuantity`, `totalRemainingQuantity`, `version`, `submittedAtUtc`, `updatedAtUtc`.
- `ProvisionRequestDetailDto`: summary fields + `justification`, `linkedParentRequestId`, `copiedFromRequestId`, `stage1Approver*`, `stage2Approver*`, `clarificationReason`, `rejectionReason`, `cancellationReason`, `priorityRank`/`priorityJustification` (nullable Phase 2), `lines` (`List<ProvisionRequestLineDto>`), `approvalHistory` (`List<ProvisionApprovalHistoryDto>`), `reservations` (`List<ProvisionReservationSummaryDto>`), `fulfillments` (`List<ProvisionFulfillmentDto>`).
- `ProvisionRequestLineDto`: `provisionRequestLineId`, `lineNumber`, `lineKind`, `assetTypeId`, `assetTypeName`, `inventoryMode`, `mandatoryCustodian`, `categoryId`, `categoryName`, `proposed*`, `proposedTypeStatus`, `proposalResolved*`, `requestedQuantity`, `approvedQuantity`, `reservedQuantity`, `fulfilledQuantity`, `cancelledQuantity`, `remainingQuantity`, `lineFulfillmentState`, `lineNotes` *(optional nullable `historicalCostEstimate` only if `OD-M06-04` approved!)*.
- `ProvisionReservationSummaryDto` / `ProvisionReservationDetailDto`: `reservationId`, `reservationCode`, `requestId`, `requestCode`, `provisionRequestLineId`, `reservationKind`, `sourceBucketId`, `reservedQuantity`, `fulfilledQuantity`, `releasedQuantity`, `unfulfilledReservedQuantity`, `state`, `policyDurationDays`, `maxExtensionsSnapshot`, `maxExtensionDaysSnapshot`, `extensionCount`, `expiresAtUtc`, `isExpired` (`@JsonProperty("isExpired")` — server-computed!), `reservedByUserId`, `reservedAtUtc`, `closedAtUtc`, `closeReason`, `version`, plus `items` (`List<ProvisionReservationItemDto>`) and `extensions` (`List<ProvisionReservationExtensionDto>`).
- `ProvisionFulfillmentResultDto`: `fulfillment` (`ProvisionFulfillmentDto`), `bulkAllocationBatch` (`BulkAllocationBatchSummaryDto`), `updatedLine` (`ProvisionRequestLineDto`), `updatedRequestSummary` (`ProvisionRequestSummaryDto`).
- `ExpireDueReservationsResponse`: `scannedCount`, `expiredCount`, `skippedCount`, `failedCount`, `releasedUnitsTotal`.
- `ProvisionPoliciesResponse`: `global` (`GlobalProvisionPolicyDto`), `categoryOverrides` (`List<CategoryProvisionPolicyDto>`).
- `ProvisionNotificationDto` / `ProvisionNotificationListResponse` *(conditional on `OD-M06-16` Option A)*: `notificationId`, `eventType`, `requestId`, `reservationId`, `message`, `createdAtUtc`, `acknowledgedAtUtc`.

---

## 6. Deterministic HTTP Status & Error Code Mapping

| HTTP Status | `ApiErrorCodes` | Representative M06 Triggers |
|---|---|---|
| `200 OK` | — | Reads, updates, approvals, clarifications, rejections, extensions, cancellations, policy updates, `expire-due` |
| `201 Created` | — | New draft request, `copy-draft`, new reservation, new fulfillment |
| `400 Bad Request` | `VALIDATION_ERROR` / `MALFORMED_JSON` | Missing required reason, `approvedQty > requestedQty`, `durationDays` out of range, mandatory custodian missing on fulfillment, invalid line mix, `assetTypeId` mismatch |
| `401 Unauthorized` | `UNAUTHORIZED` | Missing/expired/invalidated session or deactivated account |
| `403 Forbidden` | `FORBIDDEN` | Cross-department IDOR, missing permission, **3-person SoD violation** (same user or same canonical person ID), restricted scope violation, deactivated acting user under lock |
| `404 Not Found` | `NOT_FOUND` | Unknown `requestId`, `lineId`, `reservationId`, `categoryId`, `assetTypeId` |
| `405 Method Not Allowed` | `METHOD_NOT_ALLOWED` | `DELETE` on any M06 resource; `PUT`/`PATCH` on append-only subresources |
| `409 Conflict` | `CONFLICT` | Editing non-draft request, Stage 2 or reserve with unresolved proposed type, stale `expectedVersion`, competing reservation on same asset/stock, 3rd extension beyond max, over-fulfillment, over-cancel, invalid state transition, archived dept/location/type, sole supervisor deactivation guard |
| `500 Internal Server Error` | `INTERNAL_SERVER_ERROR` | Unexpected runtime fault (no SQL text or stack traces leaked) |
| `503 Service Unavailable` | `SERVICE_UNAVAILABLE` | Pre-M06 `FailClosedProvisionRequestLineDirectory` when M06 not yet wired |

---

## 7. Desktop-Facing Data Requirements & Serialization Notes
- **Boolean JSON Fidelity:** Use `@JsonProperty("isExpired")` (matching M05 `@JsonProperty("isOverdue")` on `AssetTransferDto`).
- **Presence-Aware PATCH:** `UpdateProvisionRequest` uses `@JsonAutoDetect` / `@JsonSetter` / `@JsonAnyGetter` presence flags (matching M02 `UpdateLocationRequest` and M03 `UpdateAssetTypeRequest`) so omitted fields preserve values while explicit `linkedParentRequestId: null` clears the link.
- **No Client-Derived Authority:** `iams-desktop` displays server-computed `remainingQuantity`, `isExpired`, `lineFulfillmentState`, `approvalState`, and `version` verbatim — never recomputing authoritative expiry or SoD locally.
