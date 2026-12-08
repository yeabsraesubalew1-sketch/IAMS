# IAMS — M02 Database Design

**Migration Artifact:** `iams-server/src/main/resources/db/migration/V2__organization_and_locations.sql`  
**Database Engine:** MySQL 8.0+ (`InnoDB`, `utf8mb4`, `utf8mb4_unicode_ci`, UTC `DATETIME(6)`)

---

## 1. Schema Overview

`V2__organization_and_locations.sql` establishes three tables:
1. `department` — Canonical flat institutional department directory (preserving exact compatibility with M01's `V3__auth_and_users.sql` foreign keys and `JdbcDepartmentDirectory`).
2. `location` — Hierarchical physical locations with self-referencing parent FK and DB-enforced uniqueness.
3. `location_hierarchy_lock` — Singleton concurrency guard row (`singleton_id = 1`) for serializing hierarchy mutations.

`V1__init_infrastructure.sql` and `V3__auth_and_users.sql` remain unmodified.

---

## 2. Table Definitions

### 2.1 `department`
| Column | Type | Constraints / Notes |
|---|---|---|
| `department_id` | `BIGINT NOT NULL AUTO_INCREMENT` | Primary key; referenced by `V3` (`user_department_membership`, `asset_manager_scope_department`) |
| `department_code` | `VARCHAR(64) NOT NULL` | `UNIQUE KEY uk_department_code` (case-insensitive under `utf8mb4_unicode_ci`) |
| `department_name` | `VARCHAR(150) NOT NULL` | `UNIQUE KEY uk_department_name` (case-insensitive under `utf8mb4_unicode_ci`) |
| `active_status` | `VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'` | `CHECK (active_status IN ('ACTIVE', 'ARCHIVED'))`, indexed (`idx_department_status`) |
| `created_at_utc` | `DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)` | UTC creation timestamp |
| `updated_at_utc` | `DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)` | UTC last update timestamp |

### 2.2 `location`
| Column | Type | Constraints / Notes |
|---|---|---|
| `location_id` | `BIGINT NOT NULL AUTO_INCREMENT` | Primary key |
| `parent_location_id` | `BIGINT NULL` | Self-referencing FK `fk_location_parent` -> `location(location_id)`; `NULL` for root locations |
| `parent_scope_key` | `BIGINT GENERATED ALWAYS AS (COALESCE(parent_location_id, 0)) STORED` | Maps `NULL` parent to `0` for DB-enforced root & sibling uniqueness |
| `location_type` | `VARCHAR(32) NOT NULL` | `CHECK (location_type IN ('SITE', 'BUILDING', 'FLOOR', 'ROOM', 'STORAGE_AREA', 'OTHER'))` |
| `location_name` | `VARCHAR(150) NOT NULL` | Required; unique per `parent_scope_key` |
| `location_code` | `VARCHAR(64) NULL` | Optional; non-null codes unique per `parent_scope_key` |
| `description` | `VARCHAR(500) NULL` | Optional descriptive text (e.g., lab/workshop/outdoor area details) |
| `active_status` | `VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'` | `CHECK (active_status IN ('ACTIVE', 'ARCHIVED'))` |
| `created_at_utc` | `DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)` | UTC creation timestamp |
| `updated_at_utc` | `DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)` | UTC last update timestamp |

Indexes:
- `PRIMARY KEY (location_id)`
- `UNIQUE KEY uk_location_parent_scope_name (parent_scope_key, location_name)`
- `UNIQUE KEY uk_location_parent_scope_code (parent_scope_key, location_code)`
- `INDEX idx_location_parent (parent_location_id)`
- `INDEX idx_location_type_status (location_type, active_status)`
- `INDEX idx_location_status (active_status)`

### 2.3 `location_hierarchy_lock`
| Column | Type | Constraints / Notes |
|---|---|---|
| `singleton_id` | `TINYINT NOT NULL` | `PRIMARY KEY`, `CHECK (singleton_id = 1)` |
| `lock_version` | `BIGINT NOT NULL DEFAULT 0` | Seeded with `(1, 0)` |

---

## 3. Root-Level and Sibling Uniqueness Strategy

In MySQL, `NULL` values are treated as distinct in composite unique indexes (`UNIQUE (parent_location_id, location_name)` would permit duplicate root names such as two `"Main Campus"` rows when `parent_location_id IS NULL`).

To enforce uniqueness at the database level for **both** root and non-root locations:
- `location` defines a stored generated column:
  `parent_scope_key BIGINT GENERATED ALWAYS AS (COALESCE(parent_location_id, 0)) STORED`
- Because `location_id` is `AUTO_INCREMENT` (`>= 1`), `0` never collides with any persisted `location_id`.
- `UNIQUE KEY uk_location_parent_scope_name (parent_scope_key, location_name)` guarantees:
  - No two root locations (`parent_scope_key = 0`) can share the same name (even across different root types).
  - No two sibling locations under the same parent (`parent_scope_key = parent_location_id`) can share the same name.
  - Locations under different parents (e.g., `Room 101` in `Building A` and `Room 101` in `Building B`) can share the same name.

### Location Code Uniqueness Rule
- `location_code` is **optional** (`NULL` permitted; blank inputs normalized to `NULL`).
- `UNIQUE KEY uk_location_parent_scope_code (parent_scope_key, location_code)` enforces uniqueness among **non-null** codes within the same parent scope (including `parent_scope_key = 0` for root locations), while:
  - Allowing unlimited omitted (`NULL`) `location_code` rows under the same or different parents.
  - Allowing reusable local codes (such as `F1`, `101`, `STOR-1`) across different buildings or sites without imposing an overly restrictive global uniqueness rule.

---

## 4. Hierarchy Locking Strategy

Concurrent hierarchy mutations can otherwise create cycles (`A -> B` and `B -> A` under `REPEATABLE READ`) or active children under archived parents (concurrent `createLocation` under `P` and `archiveLocation(P)`).

All hierarchy mutations (`createLocation`, `updateLocation`, `archiveLocation`) follow a strict locking protocol inside `TransactionManager`:
1. Acquire `SELECT lock_version FROM location_hierarchy_lock WHERE singleton_id = 1 FOR UPDATE`.
2. Acquire `FOR UPDATE` row locks on the target and proposed parent rows.
3. Perform all state, type-matrix, descendant/cycle, and active-descendant validations under the lock.
4. Execute `INSERT` / `UPDATE` and append the `AuditEvent` on the same `Connection`.
5. Commit atomically.

---

## 5. Runtime Least-Privilege Grants (`02-grant-runtime-privileges.sql`)

`iams_runtime` receives:
- `SELECT, INSERT, UPDATE` on `department` and `location` (**no `DELETE` privilege**, enforcing archive-only lifecycle at the DB privilege layer as well as the API layer).
- `SELECT, UPDATE` on `location_hierarchy_lock`.

---

## 6. Deferred Schema Integration

Location custodian foreign-key integration is deferred out of `V2` because `user_account` is created in `V3__auth_and_users.sql`. Follow-up migration `V6__location_custodian_integration.sql` will be designed after `V4` and `V5`.
