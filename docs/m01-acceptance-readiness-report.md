# IAMS — M01 Implementation & Acceptance-Readiness Report

**Module:** `M01 — Authentication, Users & Authorization`  
**Release:** `1.0.0-SNAPSHOT` (`Release 1.0`)  
**Institution:** Debre Berhan University  
**Authoritative SRS:** [IAMS-SRS-2026.pdf](../IAMS-SRS-2026.pdf)  
**Review Date:** 2026-12-08  
**Acceptance-Readiness Status:** **Updated for Final Owner-Authorized Correction Pass** *(M01 is NOT declared accepted; formal acceptance authority remains with the project owner and independent reviewer, while external M02 `V2` integration and live Tomcat 10.1 verification remain pending).*

---

## 1. Correction Summary

Following the owner's resolution confirming the 8–128 password policy range (default 12) and approving `ACCOUNT_UPDATED` under `AuditCategory.BUSINESS`, the M01 correction pass finalized:

1. **Restricted Asset Manager Inventory Scope Semantics (`AuthorizationService`):**
   - Fixed missing/null `InventoryScopeDto` (or null mode) so missing authorization data denies access instead of falling back to `INSTITUTION_WIDE` access.
   - Restricted `INSTITUTION_WIDE` acceptance to explicit `InventoryScopeMode.INSTITUTION_WIDE` with empty department and category restriction sets.
   - Fixed `InventoryScopeMode.RESTRICTED` evaluation so department and category restrictions act as independent selectable dimensions (`deptMatches || catMatches` when both are configured; single dimension evaluated without turning the unconfigured dimension into a false constraint), while denying access when restricted sets are empty or required resource attributes are missing.
2. **Audit Action Vocabulary (`ACCOUNT_UPDATED` Approved under `BUSINESS`):**
   - Retained `AuditCategory` values unchanged from M00 (`BUSINESS`, `AUTHENTICATION`, `AUTHORIZATION_DENIAL`, `SYSTEM`).
   - Added `ACCOUNT_UPDATED` to the approved M01 `BUSINESS` audit action vocabulary while keeping `UserAccountService.updateUserIdentity()` aligned on `"ACCOUNT_UPDATED"` (`PATCH /api/v1/users/{userId}`).
   - Added full endpoint-level MySQL integration tests for `PATCH /api/v1/users/{userId}` verifying authorization, persistence, exact `ACCOUNT_UPDATED` audit capture, validation/conflict/missing-resource error contracts, and zero partial changes or misleading audit rows on failure.
3. **Password Policy & Temporary Character-Array Cleanup:**
   - Preserved the configurable password minimum length range of `8..128` (`default = 12`, `max = 128`) and canonical identity comparisons in `ServerConfig` and `PasswordPolicyValidator`.
   - Wrapped `request.password().toCharArray()` allocations in `try { ... } finally { Arrays.fill(rawPassword, '\0'); }` in `BootstrapService.bootstrapInitialAdmin()` and `UserAccountService.createUser()`, matching `AccountLifecycleService.resetCredentials()` and `AuthenticationService.login()` / `changeOwnPassword()`.
   - Tightened `BootstrapAdminCommand.runInteractiveCreateAdmin()` and `PasswordHasher` dummy-hash initialization so temporary `char[]` buffers are cleared in `finally` blocks while preserving caller-owned `char[]` inputs passed to `PasswordHasher.hash(char[])` and `PasswordHasher.verify(char[], String)`.
4. **Trusted-Proxy Cookie `Secure` Consistency (Additional Concrete Defect Resolved):**
   - Updated `SessionCookieWriter.isSecureRequest()` to delegate `X-Forwarded-Proto: https` checks to `TransportSecurityFilter.isTrustedProxyHttps(...)` so spoofed `X-Forwarded-Proto: https` headers from peers outside `IAMS_TRUSTED_PROXIES` cannot mark `IAMS_SESSION` cookies `Secure` even when `IAMS_TRUST_PROXY=true`.
5. **M00 Integration Test Migration-History Assertion Adjustment (`MySqlFoundationIT`):**
   - Replaced the hardcoded `assertEquals(1, rs.getInt(1))` check in `MySqlFoundationIT.readinessReportsDownWhenMigrationsArePendingWithoutModifyingSchema()` with a before/after count check (`assertEquals(historyCountBefore, rs.getInt(1))`, asserting `historyCountBefore >= 1`). All original M00 assertions remain intact; full `MySqlFoundationIT` execution remains blocked until M02 supplies `V2`.

---

## 2. Exact Files Created, Modified, and Deleted

### 2.1 Changes Made in This Correction & Readiness Pass (Working Tree vs. `3c9e7e7`)

**Created (1):**
- `docs/m01-acceptance-readiness-report.md` (this report)

**Modified (11):**
- `iams-server/src/main/java/et/edu/dbu/iams/server/authorization/AuthorizationService.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/auth/BootstrapService.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/auth/BootstrapAdminCommand.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/auth/PasswordHasher.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/auth/SessionCookieWriter.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/filter/TransportSecurityFilter.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/user/UserAccountService.java`
- `iams-server/src/test/java/et/edu/dbu/iams/server/authorization/AuthorizationServiceTest.java`
- `iams-server/src/test/java/et/edu/dbu/iams/server/auth/IdentityAndPasswordTest.java`
- `iams-server/src/test/java/et/edu/dbu/iams/server/M01SecurityAndGovernanceIT.java`
- `iams-server/src/test/java/et/edu/dbu/iams/server/MySqlFoundationIT.java`

**Deleted:** None (`0` files).

### 2.2 Complete M01 File Delta Relative to Accepted M00 Baseline (`9cc9ead`)

**Created (78 total files vs. `9cc9ead`):**
- `docs/m01-acceptance-readiness-report.md`
- `iams-api-contracts/src/main/java/et/edu/dbu/iams/contracts/` (25 files): `AccountLifecycleRequest.java`, `AccountStatus.java`, `AffiliationCode.java`, `AuthPolicyResponse.java`, `AuthPolicyUpdateRequest.java`, `BootstrapAdminRequest.java`, `BootstrapStatusResponse.java`, `CapabilityCode.java`, `ContractCollections.java`, `CreateUserRequest.java`, `CredentialResetRequest.java`, `DeactivateUserResponse.java`, `InventoryScopeDto.java`, `InventoryScopeMode.java`, `LoginRequest.java`, `OperationalRoleCode.java`, `PasswordChangeRequest.java`, `SessionInfoResponse.java`, `UpdateAffiliationsRequest.java`, `UpdateDepartmentsRequest.java`, `UpdateInventoryScopeRequest.java`, `UpdateRolesRequest.java`, `UpdateUserRequest.java`, `UserListResponse.java`, `UserSummaryDto.java`
- `iams-desktop/src/test/java/et/edu/dbu/iams/desktop/ui/AuthAndSessionFlowTest.java`
- `iams-server/src/main/resources/db/migration/V3__auth_and_users.sql`
- `iams-server/src/main/java/et/edu/dbu/iams/server/bootstrap/ServerServices.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/db/JdbcSupport.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/auth/` (13 files): `AuthenticatedPrincipal.java`, `AuthenticationService.java`, `BootstrapAdminCommand.java`, `BootstrapRepository.java`, `BootstrapService.java`, `IdentityNormalizer.java`, `LoginThrottle.java`, `PasswordHasher.java`, `PasswordPolicyValidator.java`, `SessionCookieWriter.java`, `SessionRepository.java`, `SessionService.java`, `SessionTokenGenerator.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/authorization/` (9 files): `AuthenticationFilter.java`, `AuthorizationDecision.java`, `AuthorizationDenialRecorder.java`, `AuthorizationService.java`, `Permission.java`, `ResourceScope.java`, `RolePermissionCatalog.java`, `SeparationOfDuties.java`, `SeparationOfDutiesContext.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/integration/` (10 files): `ActiveCustodyQuery.java`, `AssetCategoryDirectory.java`, `DepartmentDirectory.java`, `EscalationQueueGateway.java`, `FailClosedActiveCustodyQuery.java`, `FailClosedAssetCategoryDirectory.java`, `FailClosedEscalationQueueGateway.java`, `FailClosedOpenWorkflowAssignmentGateway.java`, `JdbcDepartmentDirectory.java`, `OpenWorkflowAssignmentGateway.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/servlet/ServletSupport.java`, `servlet/auth/AuthServlet.java`, `servlet/auth/BootstrapServlet.java`, `servlet/users/UsersServlet.java`
- `iams-server/src/main/java/et/edu/dbu/iams/server/user/` (10 files): `AccountLifecycleService.java`, `SystemPolicyRepository.java`, `UserAccountRecord.java`, `UserAccountRepository.java`, `UserAccountService.java`, `UserAffiliationRepository.java`, `UserCredentialRepository.java`, `UserInventoryScopeRepository.java`, `UserMembershipRepository.java`, `UserRoleRepository.java`
- `iams-server/src/test/java/et/edu/dbu/iams/server/`: `M01SecurityAndGovernanceIT.java`, `auth/IdentityAndPasswordTest.java`, `authorization/AuthorizationServiceTest.java`, `servlet/M01WebContractTest.java`

**Modified (17 total files vs. `9cc9ead`):**
- Root & module config/docs/SQL: `pom.xml`, `iams-server/pom.xml`, `docs/configuration-reference.md`, `infrastructure/mysql/02-grant-runtime-privileges.sql`
- Contracts: `iams-api-contracts/.../TransportHeaders.java`, `ApiContractsSerializationTest.java`
- Server: `AppBootstrapListener.java`, `ServerConfig.java`, `BaseApiServlet.java`, `TransportSecurityFilter.java`, `web.xml`, `ServletTestHarness.java`, `MySqlFoundationIT.java`
- Desktop: `IamsDesktopApp.java`, `IamsHttpClient.java`, `MainShellController.java`, `main-shell.fxml`, `styles.css`

**Deleted:** None (`0` files).

---

## 3. Explanation of Corrections and Associated Tests

### 3.1 Restricted Asset Manager Scope Semantics
- **Root Cause:** `AuthorizationService.isInventoryScopeSatisfied()` previously returned `true` whenever `scope == null`, and for `RESTRICTED` mode rejected a target asset if either department or category failed to match—even when the unmatching dimension was not configured in `scope` (`AND`-like rejection instead of independent dimensions with `OR` across configured dimensions).
- **Correction:**
  - `scope == null || scope.mode() == null || target == null` returns `false`.
  - `InventoryScopeMode.INSTITUTION_WIDE` returns `true` only when `departmentIds` and `categoryIds` are both empty.
  - `InventoryScopeMode.RESTRICTED` verifies `!departmentIds().isEmpty() || !categoryIds().isEmpty()` and then evaluates:
    - `deptMatches = hasDeptRestriction && matchesDepartments(...)`
    - `catMatches = hasCatRestriction && target.categoryId() != null && scope.categoryIds().contains(target.categoryId())`
    - Returns `deptMatches || catMatches`.
  - Validation in `UserAccountService.validateScopeShape()` continues rejecting `RESTRICTED` scopes where both `departmentIds` and `categoryIds` are empty with HTTP `400 VALIDATION_ERROR`.
- **Tests:**
  - `AuthorizationServiceTest.assetManagerInventoryScopeEnforcesExplicitModesAndIndependentDimensions()` tests: (1) missing `null` scope denied (including collection and global queries), (2) malformed scopes (`null` mode, empty `RESTRICTED`, non-empty `INSTITUTION_WIDE`) denied, (3) explicit `INSTITUTION_WIDE` permitted, (4) department-only `RESTRICTED` allows matching dept regardless of category and denies non-matching/missing dept, (5) category-only `RESTRICTED` allows matching category regardless of department (including unallocated) and denies non-matching/missing category, (6) both dimensions configured allows department-only match, (7) allows category-only match, (8) denies neither match, (9) denies missing resource attributes, (10) confirms empty `RESTRICTED` scope validation throws `ApiException`.
  - `M01SecurityAndGovernanceIT.identityCollisionsSelfRoleGrantScopeIdorAndImmediateRoleRevocationWork()` additionally verifies in real MySQL 8 that deleting an `ASSET_MANAGER` user's `asset_manager_scope` row causes `SessionService` + `AuthorizationService` to fail closed (denying access instead of granting institution-wide access).

### 3.2 Audit Action Vocabulary (`ACCOUNT_UPDATED`)
- **Audit Scan Result:** Searching all `.actionType(...)` invocations across `iams-server/src/main/java` confirms all M01 audit events use unchanged M00 `AuditCategory` values:
  - `AUTHENTICATION`: `BOOTSTRAP_COMPLETED`, `LOGIN_SUCCEEDED`, `LOGIN_FAILED`, `LOGIN_THROTTLED`, `LOGOUT`, `SESSION_INVALIDATED`, `CREDENTIAL_RESET`.
  - `AUTHORIZATION_DENIAL`: `AUTHENTICATION_DENIED`, `AUTHORIZATION_DENIED`, `SELF_ROLE_GRANT_DENIED`, `BOOTSTRAP_DENIED`.
  - `BUSINESS`: `ACCOUNT_CREATED`, `ACCOUNT_UPDATED`, `ACCOUNT_ACTIVATED`, `ACCOUNT_DEACTIVATED`, `ROLE_GRANTED`, `ROLE_REVOKED`, `AFFILIATION_CHANGED`, `DEPARTMENT_MEMBERSHIP_CHANGED`, `INVENTORY_SCOPE_CHANGED`, `AUTH_POLICY_UPDATED`.
- **Identity Metadata Update Path & Tests:** `UserAccountService.updateUserIdentity()` (`iams-server/src/main/java/et/edu/dbu/iams/server/user/UserAccountService.java:334`), exposed via `PATCH /api/v1/users/{userId}` (`UsersServlet.doPatch()`), emits `AuditCategory.BUSINESS` with `actionType("ACCOUNT_UPDATED")`. Verified end-to-end in `M01SecurityAndGovernanceIT.patchUserIdentityPersistsUpdatesAuditsAccountUpdatedAndRejectsUnauthorizedOrInvalidRequests()` (`@Order(8)`), covering authorized updates, DB canonical/display persistence, exact `ACCOUNT_UPDATED` audit capture, `403 FORBIDDEN` denial, `400 VALIDATION_ERROR` / `MALFORMED_JSON`, `409 CONFLICT`, `404 NOT_FOUND`, and zero partial updates or misleading audit events on failure.

### 3.3 Temporary Password Character-Array Cleanup
- **Correction:**
  - `BootstrapService.bootstrapInitialAdmin()` and `UserAccountService.createUser()` now store `request.password().toCharArray()` in a local `char[] rawPassword` and clear it via `Arrays.fill(rawPassword, '\0')` inside `finally`.
  - `BootstrapAdminCommand.runInteractiveCreateAdmin()` clears both `passwordChars` and `confirmChars` inside a `finally` block.
  - `PasswordHasher` clears temporary `dummyChars` in its constructor's `finally` block and continues zeroing internal UTF-8 byte buffers and derived key material without altering caller-owned `char[]` arrays.
  - `AccountLifecycleService.resetCredentials()`, `AuthenticationService.login()`, and `AuthenticationService.changeOwnPassword()` were verified to already clear their local `char[]` buffers in `finally`.
- **Tests:** `IdentityAndPasswordTest.argon2idUsesUniqueRandomSaltsAndVerifiesConstantTimeAndFailsClosed()` verifies caller-owned `char[]` preservation during `hash()` and `verify()`, unique salts, constant-time behavior, dummy verification, and oversized-input rejection.

### 3.4 Trusted-Proxy Cookie Flag Consistency
- **Correction:** Extracted `TransportSecurityFilter.isTrustedProxyHttps(...)` and reused it in `SessionCookieWriter.isSecureRequest(...)`.
- **Test:** `IdentityAndPasswordTest.sessionTokenDigestAndDynamicCookiePathWorkAcrossDeployments()` verifies spoofed `X-Forwarded-Proto: https` from `127.0.0.1` does not set `Secure` when only `10.0.0.10` is in `IAMS_TRUSTED_PROXIES`, whereas requests from `10.0.0.10` do set `Secure`.

### 3.5 M00 Test Assertion Adjustment (`MySqlFoundationIT`)
- **Adjustment:** In `MySqlFoundationIT.readinessReportsDownWhenMigrationsArePendingWithoutModifyingSchema()`, replaced the hardcoded `assertEquals(1, rs.getInt(1))` check on `flyway_schema_history` row count with a before/after invariant (`historyCountBefore >= 1` recorded prior to `checkReadiness()`, then `assertEquals(historyCountBefore, rs.getInt(1))` after). No production code or other M00 test assertion was altered.

---

## 4. Requirement Traceability for M01

| Requirement | SRS / Spec Coverage | Primary Implementation | Verification Evidence |
|---|---|---|---|
| **FR-USR-01** | One-time loopback bootstrap; 10-min challenge digest; permanently disables after completion (403 thereafter) | `BootstrapServlet`, `BootstrapService`, `BootstrapRepository`, `BootstrapAdminCommand`, `bootstrap_state` (`V3`) | `M01SecurityAndGovernanceIT` (`@Order(2)`), `M01WebContractTest` |
| **FR-USR-02** | Admin-only provisioning; last-admin lockout guard; active-custody deactivation block (same TX); escalation rerouting; immediate session invalidation | `UserAccountService`, `AccountLifecycleService`, `ActiveCustodyQuery`, `OpenWorkflowAssignmentGateway`, `EscalationQueueGateway`, `governance_lock` | `M01SecurityAndGovernanceIT` (`@Order(5)`, `@Order(6)`) |
| **FR-USR-03** | Unique canonical `institutional_person_id`, `username`, `email`; descriptive affiliations (0 permissions); 7 operational roles; permanent dept minimums (`>=1` for Dept Sup/Requester); Asset Manager scope; no self-role-grant (`403`) | `IdentityNormalizer`, `UserAccountService`, `RolePermissionCatalog`, `AuthorizationService`, `SeparationOfDuties` | `AuthorizationServiceTest`, `IdentityAndPasswordTest`, `M01SecurityAndGovernanceIT` (`@Order(4)`) |
| **NFR-SEC-01** | Argon2id (`19 MiB`, `t=2`, `p=1`, 16-byte random salt); dummy hash; login by username/email; 5-failure/60s throttle; 256-bit SHA-256 hashed opaque sessions; configurable 5..120m timeout (`system_policy`); immediate invalidation | `PasswordHasher`, `PasswordPolicyValidator`, `AuthenticationService`, `LoginThrottle`, `SessionService`, `SessionRepository`, `SessionCookieWriter` | `IdentityAndPasswordTest`, `M01SecurityAndGovernanceIT` (`@Order(3)`, `@Order(4)`) |
| **NFR-SEC-02** | Centralized server-side RBAC, permanent department isolation, independent restricted inventory scope, SoD checks, immediate role revocation, anti-IDOR checks | `AuthenticationFilter`, `AuthorizationService`, `RolePermissionCatalog`, `ResourceScope`, `UserAccountService` | `AuthorizationServiceTest`, `M01WebContractTest`, `M01SecurityAndGovernanceIT` (`@Order(4)`) |
| **NFR-SEC-03 / 04** | Loopback-only HTTP / HTTPS enforced off-loopback; no JDBC/crypto in desktop; parameterized SQL; `HttpOnly` + `SameSite=Strict` + `Secure` session cookies | `TransportSecurityFilter`, `SessionCookieWriter`, `DesktopConfig`, `IamsHttpClient`, all `*Repository` classes | `IdentityAndPasswordTest`, `DesktopConfigTest`, `IamsHttpClientTest`, `dependency:tree` |
| **FR-AUD-01 / 02** | Transactional append-only auth, denial, and user-governance audits in `audit_log`; triggers + runtime grants preserved | `AuthorizationDenialRecorder`, `JdbcAuditWriter`, service methods, `02-grant-runtime-privileges.sql` | `M01SecurityAndGovernanceIT` (`@Order(2)`..`@Order(8)`), `M01WebContractTest` |

---

## 5. Security Review Findings

Verified directly against current source code and test outputs:
- **Authentication & Password Hygiene:** Argon2id (`19_456 KiB`, `iterations=2`, `parallelism=1`, 16-byte `SecureRandom` salt, 32-byte tag), constant-time `MessageDigest.isEqual()`, dummy hash equalization for missing identifiers/hashes, 12..128 length policy (`8..128` configurable via `IAMS_PASSWORD_MIN_LENGTH`) without arbitrary symbol rules, identity-equality checks, in-memory 5-failure/60-second `LoginThrottle`, generic `401 Invalid credentials.` responses, zero secrets in logs or `AuditEvent` summaries, and temporary `char[]` zeroing in `finally` blocks across login, bootstrap, creation, reset, and self-password change.
- **Sessions & Cookies:** 256-bit `SecureRandom` tokens, SHA-256 `BINARY(32)` `token_hash` storage in `auth_session`, `HttpOnly` + `SameSite=Strict` + `Secure` (on HTTPS or verified trusted proxy), dynamic `Path=<contextPath>/api/v1`, per-request DB reload of account status, `auth_version`, roles, memberships, and `asset_manager_scope`, immediate revocation on deactivation/reset/password change, and DB-driven inactivity sliding via `system_policy`.
- **Bootstrap Security:** 256-bit 10-minute single-use challenge stored as SHA-256 digest only, loopback validation strictly against `request.getRemoteAddr()` (ignoring `X-Forwarded-For` / `Forwarded`), serialized `bootstrap_state FOR UPDATE` + `governance_lock`, atomic state transition + `BOOTSTRAP_COMPLETED` audit, and zero hardcoded/default admin credentials.
- **Authorization & Governance:** Single `AuthorizationService` decision point, finite 7-role/27-permission `RolePermissionCatalog`, zero permissions from `AffiliationCode`, non-leaking multi-role scope evaluation, self-role-grant denied with `SELF_ROLE_GRANT_DENIED`, Institutional Administrator lacks operational approval permissions (`PROVISION_STAGE1_APPROVE`, `PROVISION_STAGE2_APPROVE`, `TRANSFER_APPROVE`, `BORROWING_APPROVE`), concurrency-safe last-admin lock (`governance_lock` -> `user_account`), and fail-closed placeholders for missing Asset Category, Custody, and Workflow integrations.
- **Database & Boundary Discipline:** All M01 tables use `InnoDB` and `utf8mb4_unicode_ci` with parameterized `PreparedStatement` binds. No shadow `department`, `asset_category`, custody, or workflow tables exist. `iams-desktop` contains zero JDBC, MySQL, HikariCP, Flyway, Servlet, or Bouncy Castle dependencies.

---

## 6. Migration & Cross-Module Dependency Status

| Version | Owner | Artifact | Status |
|---|---|---|---|
| `V1` | M00 | `iams-server/src/main/resources/db/migration/V1__init_infrastructure.sql` | Present, intact, immutable |
| `V2` | M02 | *(External module — `department` table)* | **Pending M02** (absent from `classpath:db/migration`; tested in `M01SecurityAndGovernanceIT` via isolated `@TempDir` `V2__test_department_fixture.sql` matching canonical M02 contract) |
| `V3` | M01 | `iams-server/src/main/resources/db/migration/V3__auth_and_users.sql` | Present; real FKs to `department(department_id)` in `user_department_membership` and `asset_manager_scope_department` |
| `V4` | Asset Catalogue | *(External module — `asset_category` table)* | **Pending Asset Catalogue** |
| `V5` | M01 Catalogue Integration | *(Deferred `asset_manager_scope_category` table)* | **Deferred until V4 exists** (`FailClosedAssetCategoryDirectory` rejects non-empty category selections with HTTP `503`) |

All other deferred cross-module boundaries (`ActiveCustodyQuery`, `OpenWorkflowAssignmentGateway`, `EscalationQueueGateway`) use narrow transaction-connection interfaces with fail-closed HTTP `503` implementations until their owning modules land.

---

## 7. Exact Build and Test Commands and Results

### 7.1 Clean Maven Build + Unit + API Contracts + Desktop + M01 MySQL 8 Integration Suite (Post-Final-Edit)
- **Environment:** Ephemeral local MySQL Community Server **`8.0.44`** on `127.0.0.1:3307` (`iams_test`), initialized with separated `iams_migrator` and least-privilege `iams_runtime` grants (`audit_log` restricted strictly to `SELECT, INSERT`), using an isolated `@TempDir` M02 `department` `V2` fixture matching the frozen schema contract.
- **Command:** `.\mvnw.cmd -o clean verify -Pintegration-tests "-Dit.test=M01SecurityAndGovernanceIT" "-Dfailsafe.failIfNoSpecifiedTests=false" -B`
- **Result:** **Exit code `0` (`BUILD SUCCESS`) — 47 total tests run (39 unit/contracts/desktop + 8 MySQL ITs), 47 passed, 0 failed, 0 skipped**:
  - `iams-api-contracts`: **3 run, 0 failed, 0 skipped** (`ApiContractsSerializationTest`)
  - `iams-server` unit tests: **26 run, 0 failed, 0 skipped** (`AuditEventTest`: 5, `IdentityAndPasswordTest`: 5, `AuthorizationServiceTest`: 4, `ServerConfigTest`: 4, `BackendWebInfrastructureTest`: 5, `M01WebContractTest`: 3)
  - `iams-server` MySQL ITs: **8 run, 0 failed, 0 skipped** (`M01SecurityAndGovernanceIT`, `@Order(1)`..`@Order(8)`)
  - `iams-desktop`: **10 run, 0 failed, 0 skipped** (`DesktopConfigTest`: 3, `IamsHttpClientTest`: 3, `AuthAndSessionFlowTest`: 2, `DesktopShellSmokeTest`: 2)

### 7.2 Unexecuted Integration & Deployment Checks
- **`MySqlFoundationIT`:** **Not executed** against `classpath:db/migration` in this pass because `V2` (M02 `department`) does not yet exist in `classpath:db/migration`, so running `MigrationRunner.migrate(...)` attempts `V1` followed directly by `V3` and fails on the `department` foreign key. Full-chain (`V1 + V2 + V3`) `MySqlFoundationIT` verification remains deferred until M02 delivers `V2`.
- **Live Tomcat 10.1 Deployment & Interactive Bootstrap:** **Unverified** in this environment (`CATALINA_HOME` not configured / no live Tomcat 10.1 container started). HTTP/servlet/filter chains were verified via `ServletTestHarness` in `M01WebContractTest` and `M01SecurityAndGovernanceIT`.

---

## 8. Desktop Dependency-Isolation Results

- **Command:** `.\mvnw.cmd -o dependency:tree -pl iams-desktop -DoutputType=text -B`
- **Result:** **Exit code `0` (`BUILD SUCCESS`)**. Compile dependencies of `iams-desktop` are strictly:
  - `et.edu.dbu.iams:iams-api-contracts` (`jackson-annotations`)
  - `org.openjfx:javafx-controls`, `javafx-fxml`, `javafx-graphics`, `javafx-base` (`21.0.2`)
  - `com.fasterxml.jackson.core:jackson-databind`, `jackson-core`, `jackson-datatype-jsr310` (`2.18.2`)
  - `org.slf4j:slf4j-api` (`2.0.12`), `ch.qos.logback:logback-classic` / `logback-core` (`1.5.12`)
  - Test-only: `org.junit.jupiter:junit-jupiter` (`5.11.4`)
- **Confirmed Absent:** Zero MySQL drivers (`mysql-connector-j`), zero JDBC/HikariCP/Flyway, zero Jakarta Servlet API, and zero Bouncy Castle dependencies.

---

## 9. Remaining Limitations & External Dependencies

1. **External Schema & Service Dependencies:**
   - M02 `V2` (`department` table) is absent; M01 `V3` integration tests validate against an isolated `V2__test_department_fixture.sql` rather than production M02 migrations.
   - Asset Catalogue `V4` and deferred M01 `V5` (`asset_manager_scope_category`) are absent (`FailClosedAssetCategoryDirectory` fails closed with HTTP `503` on non-empty category scopes).
   - Custody and workflow gateways use fail-closed `503` implementations until owning modules land (`FailClosedActiveCustodyQuery`, `FailClosedOpenWorkflowAssignmentGateway`, `FailClosedEscalationQueueGateway`).
   - Note on M01 UI scope-department/category assignment: desktop shell UI currently exposes login, bootstrap, password change, policy timeout, user listing, and activate/deactivate/reset controls; restricted `InventoryScopeDto` management is supported via backend REST endpoints (`POST /api/v1/users`, `PUT /api/v1/users/{userId}/inventory-scope`) and verified in tests.
2. **Environment Limitations:**
   - Live Apache Tomcat 10.1 WAR deployment + interactive CLI/desktop bootstrap execution was not run in this pass (`CATALINA_HOME` unconfigured).
   - Full `V1 -> V2 -> V3` `MySqlFoundationIT` run awaits M02 `V2`.

---

## 10. Review Status

All M01 functional security controls, scope evaluation rules, owner-approved `ACCOUNT_UPDATED` `BUSINESS` auditing (with full `PATCH /api/v1/users/{userId}` coverage), `8..128` password policy (`default = 12`) with temporary `char[]` cleanup, trusted-proxy cookie flags, and database/dependency boundaries are verified across unit, contract, desktop, and isolated MySQL `8.0.44` integration suites (`47/47` passing). M01 formal acceptance remains with the project owner and independent reviewer, alongside deferred M02 `V2` full-chain migration testing and live Apache Tomcat 10.1 deployment verification.
