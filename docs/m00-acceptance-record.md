# IAMS — M00 Acceptance Record

**Module:** `M00 — Project Foundation & Technical Infrastructure`  
**Formal Status:** **ACCEPTED**  
**Acceptance Date:** 2026-12-06  
**Baseline Release:** `1.0.0-SNAPSHOT` (Release 1.0 Foundation)

---

## 1. Acceptance Decision

Following independent source review and resolution of the two blocking review findings, **M00 — Project Foundation & Technical Infrastructure** is formally **ACCEPTED** as the foundational baseline for IAMS Release 1.0.

All architectural boundaries, module separations, security constraints, database migration rules, and audit-writing contracts established in M00 are frozen as the foundation for `M01` and subsequent modules. Later modules (`M01+`) are not covered by this acceptance record and remain subject to their own implementation and review gates.

---

## 2. Accepted Implementation Baseline

The accepted M00 baseline comprises:
- **Multi-module Maven build (`pom.xml`, `mvnw`, `mvnw.cmd`)**: Java 21 LTS compiler configuration, centralized dependency/plugin management, and `-Pintegration-tests` Failsafe profile.
- **`iams-api-contracts`**: Immutable transport DTOs (`ApiError`, `ApiErrorResponse`, `ApiErrorCodes`, `LiveHealthResponse`, `ReadyHealthResponse`, `HealthCheckItem`, `HealthStatus`, `TransportHeaders`).
- **`iams-server`**: Jakarta Servlet 6.0 WAR (`iams-server.war`) with `AppBootstrapListener`, `ServerConfig`, `RequestCorrelationFilter`, `TransportSecurityFilter`, `JsonCodec`, `ErrorResponseWriter`, `GlobalErrorServlet`, `BaseApiServlet`, `ApiNotFoundServlet`, `LiveHealthServlet`, `ReadyHealthServlet`, `DatabaseManager`, `TransactionManager`, `MigrationRunner`, `AuditEvent`, `AuditWriter`, `JdbcAuditWriter`, `V1__init_infrastructure.sql`, `web.xml`, and `logback.xml`.
- **`iams-desktop`**: JavaFX 21 application shell (`IamsDesktopApp`, `IamsDesktopLauncher`, `DesktopConfig`, `IamsHttpClient`, `ApiClientException`, `MainShellController`, `NavigationItem`, `main-shell.fxml`, `styles.css`).
- **Infrastructure templates & documentation**: `.env.example`, `infrastructure/docker-compose.yml`, `infrastructure/mysql/01-init-schemas-and-migrator.sql`, `infrastructure/mysql/02-grant-runtime-privileges.sql`, `infrastructure/tomcat/*`, `README.md`, and `docs/*`.

---

## 3. Resolved Review Findings

1. **`AuditEvent` deep immutability and recursive sensitive-key inspection (Resolved):**
   - `AuditEvent` now recursively deep-copies `beforeSummary` and `afterSummary` maps, collections, and arrays into unmodifiable `Map`/`List` structures without mutating caller objects.
   - Map keys must be non-null strings; leaf values are restricted to `null` or immutable JSON-compatible scalars; nested maps, collections, and arrays are recursively inspected for forbidden sensitive keys (case-, underscore-, and hyphen-insensitive).
   - Verified by new unit tests in `AuditEventTest`.

2. **Read-only Flyway readiness verification for pending migrations (Resolved):**
   - `DatabaseManager.checkMigrationState()` now uses read-only Flyway inspection (`flyway.info()` and `flyway.validateWithResult()`) instead of querying only `flyway_schema_history` counts.
   - Readiness reports `DOWN` (HTTP `503`) when migrations are pending, failed, missing, or invalid, without executing migrations or granting schema-altering privileges to `iams_runtime`, and without exposing migration versions, SQL, or credentials in the response.
   - Verified by new isolated `iams_test` integration tests in `MySqlFoundationIT`.

3. **Supporting cleanup (Resolved):**
   - Removed generated `logs/` directories from the workspace and added `iams-server/src/test/resources/logback-test.xml` so test runs keep logs out of the source tree.
   - Added `MYSQL_ROOT_PASSWORD` to `.env.example` and aligned Docker Compose documentation (`--env-file .env`).
   - Documented that `useSSL=false` in local examples applies strictly to local loopback development and remote database connections require configured TLS.

---

## 4. Verification Evidence Reported for the Accepted Baseline

- **Unit and desktop smoke suite (`mvnw.cmd -o clean verify -B`):**
  - `iams-api-contracts`: 2 run, 2 passed, 0 failed, 0 skipped (`ApiContractsSerializationTest`)
  - `iams-server` unit tests: 14 run, 14 passed, 0 failed, 0 skipped (`AuditEventTest`: 5, `ServerConfigTest`: 4, `BackendWebInfrastructureTest`: 5)
  - `iams-desktop` unit/smoke tests: 8 run, 8 passed, 0 failed, 0 skipped (`DesktopConfigTest`: 3, `IamsHttpClientTest`: 3, `DesktopShellSmokeTest`: 2)
  - Subtotal: **24 passed, 0 failed, 0 skipped**
- **Full integration profile (`mvnw.cmd -o clean verify -Pintegration-tests -B`):**
  - Executed all 24 unit/smoke tests above plus `MySqlFoundationIT` (7 run, 7 passed, 0 failed, 0 skipped) against MySQL `8.0.44` (`iams_test`): **31 tests total passed, 0 failed, 0 skipped**.
- **Dependency boundary check (`mvnw.cmd -o dependency:tree -DoutputType=text -B`):**
  - Confirmed `iams-desktop` has zero JDBC, MySQL, HikariCP, Flyway, or Servlet dependencies.
- **Tomcat 10.1 WAR deployment & desktop connectivity:**
  - `iams-server.war` deployed on Apache Tomcat 10.1 over loopback HTTP (`127.0.0.1:8080/iams-server`).
  - `GET /api/v1/health/live` returned `HTTP 200` (`UP`); `GET /api/v1/health/ready` returned `HTTP 200` (`UP` for `database` and `migrations`); `GET /api/v1/unknown-route` returned `HTTP 404`; `POST /api/v1/health/live` returned `HTTP 405`; non-loopback `Host` header over HTTP returned `HTTP 403` (`INSECURE_TRANSPORT`).
  - JavaFX desktop client (`LiveDesktopVerify`) connected asynchronously to Tomcat 10.1 over loopback HTTP and reported `Connected (Ready)`.
- **MySQL runtime privileges:**
  - Verified `iams_runtime` holds `SELECT, INSERT` on `iams.audit_log` and `SELECT` on `iams.flyway_schema_history` with zero `UPDATE`, `DELETE`, or DDL privileges.

---

## 5. Known Limitations and Unverified Areas

The following limitations are preserved as part of the M00 acceptance record:

1. **Test count & scope:** The reported Maven unit/smoke and MySQL integration runs passed, with **31 tests** in the integration profile (`24` unit/smoke + `7` MySQL integration tests).
2. **Loopback HTTP Tomcat verification:** Tomcat 10.1 deployment and desktop connectivity were verified successful over **loopback HTTP** (`127.0.0.1:8080`).
3. **Production HTTPS keystore not provisioned:** Production HTTPS deployment using a provisioned **PKCS12 keystore** (Tomcat TLS connector on port `8443` or reverse-proxy TLS termination) was **not** independently demonstrated in the local verification run; configuration templates and guidance are provided in `infrastructure/tomcat/server-https-snippet.xml` and [Deployment Guide](./deployment-guide.md).
4. **Local Windows MySQL vs. Docker Compose:** Integration tests used the local Windows **MySQL 8.0.44** instance rather than the `infrastructure/docker-compose.yml` container setup.
5. **Review archive VCS status:** The source archive's Git commit/push status was not established during the independent review (local repository commit and remote push to GitHub are completed separately at M00 closeout).
