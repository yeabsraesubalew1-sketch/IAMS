# IAMS — M02 Implementation Specification

**Module:** `M02 — Organization & Physical Locations`  
**Project:** Institutional Asset Management System (IAMS)  
**Institution:** Debre Berhan University  
**Release:** `1.0.0-SNAPSHOT` (`Release 1.0`)

---

## 1. Scope and Module Ownership

M02 owns:
- Institutional **department** domain and lifecycle management (flat structure; no subdepartments).
- Institutional **physical location** domain, hierarchy browser support, and structural integrity rules.
- Canonical `V2__organization_and_locations.sql` database schema (`department`, `location`, `location_hierarchy_lock`).

M02 reuses M01's identity, authentication, authorization, and M00's transaction/audit infrastructure without duplication:
- **Authentication & Principal:** `AuthenticationFilter`, `AuthenticatedPrincipal`
- **Authorization:** `AuthorizationService`, `Permission.ORG_POLICY_READ`, `Permission.ORG_POLICY_MANAGE`, `RolePermissionCatalog`
- **Transactions & Auditing:** `TransactionManager`, `AuditWriter`, `JdbcAuditWriter`, `AuditCategory.BUSINESS`
- **Cross-Module Integration:** M01's `DepartmentDirectory` / `JdbcDepartmentDirectory` reads M02's canonical `department` table directly on the caller's JDBC transaction connection.

---

## 2. Department Functionality

Departments are strictly flat (`code`, `name`, `status` in `{ACTIVE, ARCHIVED}`):
- **Create** (`POST /api/v1/departments`): Validates required non-blank `code` (max 64 chars, no whitespace) and `name` (max 150 chars); persists with status `ACTIVE`; enforces case-insensitive uniqueness on both `department_code` and `department_name`; emits `DEPARTMENT_CREATED`.
- **Retrieve by ID** (`GET /api/v1/departments/{departmentId}`): Returns `DepartmentDto` (`200 OK`) or `404 NOT_FOUND`.
- **List & Filter** (`GET /api/v1/departments`): Supports optional `?q=` substring search (escaped `LIKE` across code and name) and `?status=ACTIVE|ARCHIVED`.
- **Update** (`PATCH /api/v1/departments/{departmentId}`): Uses presence-aware PATCH semantics (`UpdateDepartmentRequest`) so omitted fields preserve existing values while explicit `null` or blank values fail validation (`400 VALIDATION_ERROR`). Locks row `FOR UPDATE`; rejects updates on `ARCHIVED` departments (`409 CONFLICT`); if neither `code` nor `name` changes (no-op), skips the SQL `UPDATE` (`updated_at_utc` unchanged) and emits no audit event; otherwise updates `code`/`name` and emits `DEPARTMENT_UPDATED` with `beforeSummary` and `afterSummary`.
- **Archive** (`POST /api/v1/departments/{departmentId}/archive`): Accepts optional `ArchiveOrganizationRequest(reason)`; locks row `FOR UPDATE`; rejects already archived departments (`409 CONFLICT`); sets `active_status = 'ARCHIVED'` without deleting the row; retains unique reservation of `code` and `name`; emits `DEPARTMENT_ARCHIVED`.
- **No Deletion:** Hard deletion is prohibited (`DELETE` returns `405 METHOD_NOT_ALLOWED`).
- **Central Institutional Pool:** Represented by a `NULL` department association in downstream modules.
- **M01 Compatibility:** `JdbcDepartmentDirectory.findMissingOrInactiveDepartments` enforces `active_status = 'ACTIVE'`, preventing archived departments from being used for new user assignments or restricted inventory scopes while preserving historical `user_department_membership` and `asset_manager_scope_department` rows.

---

## 3. Physical Location Functionality

### 3.1 Frozen Location Types
`LocationType` contains exactly six values:
- `SITE`
- `BUILDING`
- `FLOOR`
- `ROOM`
- `STORAGE_AREA`
- `OTHER` (used for laboratories, workshops, outdoor areas, and specialty spaces via `location_name` and `description`)

### 3.2 Hierarchy Compatibility Matrix (`LocationHierarchyPolicy`)

| Child Type | Permitted Parent Types | Root (`parentLocationId = null`) Permitted? |
|---|---|---|
| `SITE` | None | Yes |
| `BUILDING` | `SITE` | Yes |
| `FLOOR` | `BUILDING` only | No |
| `ROOM` | `FLOOR`, `BUILDING` | No |
| `STORAGE_AREA` | `SITE`, `BUILDING`, `FLOOR` | Yes |
| `OTHER` | `SITE`, `BUILDING`, `FLOOR`, `ROOM` | Yes |

### 3.3 Hierarchy Integrity, Presence-Aware PATCH Semantics & Concurrency Locking
All location mutations (`createLocation`, `updateLocation`, `archiveLocation`) execute inside `TransactionManager.executeInTransaction(...)` in this order:
1. Acquire `SELECT lock_version FROM location_hierarchy_lock WHERE singleton_id = 1 FOR UPDATE`.
2. Acquire `FOR UPDATE` row locks on the target location (if updating/archiving) and proposed parent location (if non-null).
3. For `PATCH /api/v1/locations/{id}`, resolve presence-aware `UpdateLocationRequest` fields:
   - Omitted fields (`is*Present() == false`) preserve existing values (`parentLocationId`, `locationType`, `name`, `code`, `description`).
   - Explicit `parentLocationId: null` detaches to root if permitted by `LocationHierarchyPolicy` (otherwise `400 VALIDATION_ERROR`).
   - Explicit `locationType: null` or `name: null` fails validation (`400 VALIDATION_ERROR`).
   - Explicit `code: null` or `description: null` clears optional fields to `NULL`.
4. Validate existence (`404`), non-archived parent/target state (`409`), self-parenting (`409`), descendant/cycle check by walking ancestors (`409`), parent-child type compatibility (`400`), child compatibility if `locationType` changed (`409`), and active descendant check on archive (`409`, via recursive CTE without cascading).
5. On `PATCH`, if neither `parentLocationId` nor any detail field (`locationType`, `name`, `code`, `description`) changed (no-op), skip the SQL `UPDATE` (`updated_at_utc` unchanged) and emit zero audit events.
6. Otherwise execute parameterized SQL `INSERT` / `UPDATE`, and append the exact applicable `AuditEvent`(s) (`LOCATION_CREATED`, `LOCATION_UPDATED` if details changed, `LOCATION_PARENT_CHANGED` if `parentLocationId` changed, `LOCATION_ARCHIVED`) on the same `Connection`.
7. Commit atomically (or roll back everything on any exception).

---

## 4. API Routes & HTTP Error Mapping

| Method & Path | Permission | Success | Error Conditions |
|---|---|---|---|
| `GET /api/v1/departments` | `ORG_POLICY_READ` | `200 OK` (`DepartmentListResponse`) | `400` invalid status filter, `401`, `403` |
| `GET /api/v1/departments/{id}` | `ORG_POLICY_READ` | `200 OK` (`DepartmentDto`) | `400` invalid ID, `401`, `403`, `404` missing |
| `POST /api/v1/departments` | `ORG_POLICY_MANAGE` | `201 Created` (`DepartmentDto`) | `400` invalid/malformed, `401`, `403`, `409` duplicate code/name |
| `PATCH /api/v1/departments/{id}` | `ORG_POLICY_MANAGE` | `200 OK` (`DepartmentDto`) | `400`, `401`, `403`, `404`, `409` duplicate or archived |
| `POST /api/v1/departments/{id}/archive` | `ORG_POLICY_MANAGE` | `200 OK` (`DepartmentDto`) | `400`, `401`, `403`, `404`, `409` already archived |
| `GET /api/v1/locations` | `ORG_POLICY_READ` | `200 OK` (`LocationListResponse`) | `400` invalid filter/conflict filters, `401`, `403` |
| `GET /api/v1/locations/{id}` | `ORG_POLICY_READ` | `200 OK` (`LocationDto`) | `400`, `401`, `403`, `404` missing |
| `POST /api/v1/locations` | `ORG_POLICY_MANAGE` | `201 Created` (`LocationDto`) | `400` invalid/incompatible parent, `401`, `403`, `404` missing parent, `409` duplicate or archived parent |
| `PATCH /api/v1/locations/{id}` | `ORG_POLICY_MANAGE` | `200 OK` (`LocationDto`) | `400` invalid/incompatible parent, `401`, `403`, `404`, `409` cycle/self-parent/archived/child-type conflict/duplicate |
| `POST /api/v1/locations/{id}/archive` | `ORG_POLICY_MANAGE` | `200 OK` (`LocationDto`) | `400`, `401`, `403`, `404`, `409` already archived or active descendants exist |

Unsupported methods (`PUT`, `DELETE`, etc.) on known paths return `405 METHOD_NOT_ALLOWED`. Unknown subpaths return `404 NOT_FOUND`.

---

## 5. Authorization & Audit Integration

- **Authorization:**
  - Read operations require `Permission.ORG_POLICY_READ` (held globally by all 7 operational roles in `RolePermissionCatalog`).
  - Mutation operations require `Permission.ORG_POLICY_MANAGE` (held globally only by `INSTITUTIONAL_ADMINISTRATOR`).
  - Unauthenticated calls audit `AUTHENTICATION_DENIED` (`401`); unauthorized calls audit `AUTHORIZATION_DENIED` (`403`).
- **Auditing:**
  - All mutations emit `AuditCategory.BUSINESS` records via `AuditWriter.append(connection, event)` inside the active transaction:
    - `DEPARTMENT_CREATED`, `DEPARTMENT_UPDATED`, `DEPARTMENT_ARCHIVED` (`targetEntityType = "DEPARTMENT"`)
    - `LOCATION_CREATED`, `LOCATION_UPDATED`, `LOCATION_PARENT_CHANGED`, `LOCATION_ARCHIVED` (`targetEntityType = "LOCATION"`)
  - Records capture actor user ID, institutional person ID, server-generated `requestId`, target entity ID, and `beforeSummary`/`afterSummary`.

---

## 6. Desktop Integration

`iams-desktop` extends `MainShellController` with two Organization navigation items (shown when `ORG_POLICY_READ` or `ORG_POLICY_MANAGE` capability is present; management controls enabled only as a UI hint when `ORG_POLICY_MANAGE` is present):
- **`DepartmentsViewPane` (`org-departments`):** Search, status filter (`ALL`/`ACTIVE`/`ARCHIVED`), table view, create/edit form, confirmation-gated archive action, and error/request-ID feedback display.
- **`LocationsViewPane` (`org-locations`):** Filters (search, `LocationType`, `OrganizationStatus`, `Root Only`), hierarchical `TreeView<LocationDto>`, selected node details panel (`hierarchyPath`, parent, active/total child counts, timestamps), create/edit/reparent form with parent selector populated from a separate unfiltered location directory (with generation-guarded refreshes so filtered views never hide or silently detach existing parents, blocking save with a clear error if the parent directory fails to load), presence-aware PATCH requests (omitting unchanged `parentLocationId` vs explicitly sending `null` on detach), confirmation-gated archive action, and error/request-ID feedback display.
- All communication uses `IamsHttpClient` asynchronous HTTP/JSON calls (`java.net.http.HttpClient`). `iams-desktop` has zero JDBC, MySQL, HikariCP, Flyway, or Servlet dependencies.

---

## 7. Deferred Location Custodian Integration

Optional location custodian assignment for rooms and storage locations is **explicitly deferred** out of M02 because `V2__organization_and_locations.sql` precedes M01's `V3__auth_and_users.sql` (`user_account`) in the accepted Flyway sequence. No unvalidated user ID column or premature foreign key was added. The intended follow-up migration is reserved as:
- `V6__location_custodian_integration.sql` (to be designed after `V4` and `V5` exist, keeping location-level accountability separate from individual asset custody).
