# IAMS — M00 Module Specification & Implementation Record

**Module:** `M00 — Project Foundation & Technical Infrastructure`  
**Status:** Accepted Baseline (`Release 1.0`)  
**Institution:** Debre Berhan University  
**Authoritative Requirements Source:** [IAMS-SRS-2026.pdf](../IAMS-SRS-2026.pdf)

---

## 1. Purpose and Scope

M00 establishes the technical, build, transport, persistence, logging, and desktop-shell foundation for the Institutional Asset Management System (IAMS). It implements the baseline platform constraints in [IAMS-SRS-2026.pdf](../IAMS-SRS-2026.pdf) (Sections 3.2, 5.1, 7.1–7.7, and 8.1.2) so subsequent functional modules (`M01+`) can build directly on verified client-server isolation, transactional JDBC persistence, append-only audit logging, and deterministic HTTP/JSON contracts.

### Explicit Responsibilities (In Scope for M00)
- Maven multi-module build (`iams-parent`, `iams-api-contracts`, `iams-server`, `iams-desktop`) targeting Java 21 LTS with Maven Wrapper (`mvnw` / `mvnw.cmd`).
- Shared immutable transport DTOs and canonical error envelope (`ApiErrorResponse`, `LiveHealthResponse`, `ReadyHealthResponse`).
- Jakarta Servlet 6.0 WAR (`iams-server.war`) packaged for Apache Tomcat 10.1 under `/api/v1`.
- Request correlation (`X-Request-ID` header + SLF4J MDC `requestId`), transport-security enforcement (HTTPS mandatory off-loopback), and deterministic JSON error mapping.
- Liveness (`GET /api/v1/health/live`) and read-only readiness (`GET /api/v1/health/ready`) endpoints.
- Externalized configuration (`ServerConfig`, `MigrationRunner`, `DesktopConfig`) with zero hardcoded database credentials.
- MySQL 8.0+ InnoDB connection pooling via HikariCP, explicit JDBC `TransactionManager`, and standalone Flyway `MigrationRunner` with separated migration vs. runtime accounts.
- Transactional append-only audit persistence (`AuditEvent`, `AuditWriter`, `JdbcAuditWriter`, `audit_log` table and `BEFORE UPDATE`/`BEFORE DELETE` triggers).
- JavaFX 21 desktop shell (`IamsDesktopApp`, `MainShellController`, `NavigationItem`) and non-blocking `java.net.http.HttpClient` (`IamsHttpClient`).

### Explicit Exclusions (Deferred to Later Modules)
M00 implements infrastructure only. The following capabilities belong to future modules (`M01+`) and are intentionally absent from M00:
- User accounts, authentication, password hashing, login UI, and server-side session management.
- Roles, permissions, RBAC filters, and separation-of-duties checks.
- Departments, physical locations, asset categories, asset types, individual assets, and quantity stock ledgers.
- Acquisitions, allocations, transfers, provisioning, reservations, borrowing, verification, incidents, maintenance, disposal, notifications, scheduled jobs, audit inspection endpoints, and PDF/CSV reports or dashboards.
- File uploads, document storage, and in-app database backup/restore UI.

---

## 2. Module Structure and Dependency Boundaries

Namespace: `et.edu.dbu.iams`

```text
iams-parent (pom)
├── iams-api-contracts (jar)
├── iams-server (war)  ──depends on──> iams-api-contracts
└── iams-desktop (jar) ──depends on──> iams-api-contracts
```

### Verified Boundary Rules
- **`iams-api-contracts`**: Contains only immutable Java records, enums, and header/error-code constants. Its compile classpath contains only `com.fasterxml.jackson.core:jackson-annotations` (`2.18.2`); it has no JDBC, Jakarta Servlet, JavaFX, or domain entity classes.
- **`iams-server`**: Packages as `iams-server.war` (`jakarta.servlet:jakarta.servlet-api:6.0.0` with `provided` scope). Owns all database drivers (`mysql-connector-j:8.0.33`), connection pooling (`HikariCP:5.1.0`), schema migrations (`flyway-core` / `flyway-mysql:10.20.1`), and JDBC SQL execution.
- **`iams-desktop`**: Packages as a standalone JavaFX 21 client (`javafx-controls`, `javafx-fxml:21.0.2`). Depends on `iams-api-contracts`, Jackson, and SLF4J/Logback. It has zero dependency on `iams-server`, JDBC, MySQL Connector/J, HikariCP, Flyway, or Jakarta Servlet.

---

## 3. Main Packages and Important Classes

### `iams-api-contracts` (`et.edu.dbu.iams.contracts`)
- `TransportHeaders`: `REQUEST_ID = "X-Request-ID"`, `CONTENT_TYPE_JSON = "application/json; charset=UTF-8"`.
- `ApiErrorCodes`: Canonical error codes (`VALIDATION_ERROR`, `MALFORMED_JSON`, `UNAUTHORIZED`, `FORBIDDEN`, `INSECURE_TRANSPORT`, `NOT_FOUND`, `METHOD_NOT_ALLOWED`, `CONFLICT`, `SERVICE_UNAVAILABLE`, `INTERNAL_SERVER_ERROR`).
- `ApiError`, `ApiErrorResponse`: Immutable records modeling `{"error":{"code","message","requestId","details"}}`.
- `HealthStatus`, `HealthCheckItem`, `LiveHealthResponse`, `ReadyHealthResponse`: Immutable records modeling liveness and readiness payloads.

### `iams-server` (`et.edu.dbu.iams.server`)
- `bootstrap.AppBootstrapListener`: `@WebListener` `ServletContextListener` that loads `ServerConfig`, initializes `DatabaseManager`, and cleanly closes the HikariCP pool, shuts down MySQL's `AbandonedConnectionCleanupThread`, and deregisters webapp-loaded JDBC drivers on shutdown.
- `config.ServerConfig`: Loads and validates externalized server, pool, timezone (`Africa/Addis_Ababa` default), and proxy configuration; masks secrets in `toString()`.
- `filter.RequestCorrelationFilter`: Generates a per-request UUID `requestId`, binds it to request attribute `iams.requestId`, SLF4J MDC (`requestId`), and `X-Request-ID` header, logs HTTP outcomes, translates uncaught exceptions to JSON, and clears MDC in `finally`.
- `filter.TransportSecurityFilter`: Permits plaintext HTTP only for loopback client+host (`127.0.0.1`, `localhost`, `::1`) or an explicitly configured trusted proxy (`IAMS_TRUST_PROXY=true` + `IAMS_TRUSTED_PROXIES` + `X-Forwarded-Proto: https`); rejects all other plaintext HTTP requests with `403 INSECURE_TRANSPORT`.
- `json.JsonCodec`: Centralized Jackson `ObjectMapper` (`JavaTimeModule`, ISO-8601 UTC dates, `FAIL_ON_UNKNOWN_PROPERTIES` enabled).
- `error.ApiException`, `error.HttpStatusMapper`, `error.ErrorResponseWriter`, `error.GlobalErrorServlet`: Deterministic JSON error mapping without stack traces or SQL text.
- `servlet.BaseApiServlet`, `servlet.ApiNotFoundServlet`: Base request/JSON helpers, `405 METHOD_NOT_ALLOWED` handling, and `/api/v1/*` fallback `404 NOT_FOUND` handler.
- `health.LiveHealthServlet`, `health.ReadyHealthServlet`: Expose `GET /api/v1/health/live` and `GET /api/v1/health/ready`.
- `db.DatabaseManager`, `db.DatabaseException`: HikariCP lifecycle management and read-only Flyway readiness verification.
- `db.TransactionManager`: Explicit JDBC transaction utility (`executeInTransaction`, `executeVoid`) managing `autoCommit`, commit, rollback, and connection closure.
- `db.MigrationRunner`: Standalone CLI runner (`migrate`, `validate`, `info`) operating on `classpath:db/migration` with separate `IAMS_MIGRATION_DB_*` credentials.
- `audit.AuditCategory`, `audit.AuditEvent`, `audit.AuditWriter`, `audit.AuditWriteException`, `audit.JdbcAuditWriter`: Immutable audit contract and transactional JDBC writer.

### `iams-desktop` (`et.edu.dbu.iams.desktop`)
- `IamsDesktopApp`, `IamsDesktopLauncher`: JavaFX `Application` bootstrap loading `main-shell.fxml` (`1280x720` minimum window) and triggering initial non-blocking health checks.
- `config.DesktopConfig`: Loads external backend URL and timeouts; enforces `https://` for all non-loopback hosts.
- `http.IamsHttpClient`, `http.ApiClientException`: Centralized `java.net.http.HttpClient` wrapper using `sendAsync()`, shared `CookieManager`, UTF-8 Jackson serialization, and structured error decoding.
- `ui.MainShellController`, `ui.NavigationItem`: Extensible sidebar navigation shell, connectivity badge, status bar with `ProgressIndicator`, and neutral M00 foundation view.

---

## 4. Configuration and Environment Variables

Resolution order across backend, migration CLI, and desktop client:
1. Environment variables (highest priority)
2. JVM system properties (`-D...`)
3. External `.properties` file (optional)
4. Non-secret built-in defaults (`Africa/Addis_Ababa`, timeouts, pool bounds, loopback dev URL)

Database passwords have no built-in defaults and are never committed to source control. See [Configuration Reference](./configuration-reference.md) for the complete key table and [.env.example](../.env.example) for the placeholder template.

---

## 5. Database Infrastructure and Migration Procedure

- **Engine & Charset:** MySQL 8.0+ using `InnoDB` and `utf8mb4` / `utf8mb4_unicode_ci`.
- **Credential Separation:**
  - `iams_migrator` holds DDL/trigger/DML privileges on `iams.*` and is used exclusively by `MigrationRunner`.
  - `iams_runtime` holds only `SELECT` on `iams.flyway_schema_history` and `SELECT, INSERT` on `iams.audit_log` (no `UPDATE`, `DELETE`, or DDL privileges).
- **Initial Migration ([V1__init_infrastructure.sql](../iams-server/src/main/resources/db/migration/V1__init_infrastructure.sql)):**
  - Creates `audit_log` with `BIGINT AUTO_INCREMENT` PK, `DATETIME(6)` UTC timestamp column (`occurred_at_utc`), nullable actor references (`acting_user_id`, `institutional_person_id`), `JSON` columns (`before_summary`, `after_summary`), `request_id`, and five query indexes.
  - Creates `trg_audit_log_prevent_update` and `trg_audit_log_prevent_delete` (`SIGNAL SQLSTATE '45000'`).
- **Execution Boundary:** Migrations never execute automatically on Tomcat startup or during `/health/ready`; operators invoke `MigrationRunner` explicitly before starting or updating the backend. See [Deployment Guide](./deployment-guide.md) and [Development Setup](./development-setup.md).

---

## 6. Transaction and Audit-Writing Contracts

- **Transaction Contract (`TransactionManager`):** Future domain services wrap multi-statement JDBC writes in `executeInTransaction` or `executeVoid`, which acquires a pooled connection, sets `autoCommit = false`, commits on success, rolls back on any `Throwable`, and closes the connection cleanly.
- **Audit Contract (`AuditWriter` & `JdbcAuditWriter`):**
  - `void append(Connection connection, AuditEvent event) throws AuditWriteException` uses the caller's active `Connection` exclusively without calling `commit()`, `rollback()`, or `close()`.
  - `AuditEvent` enforces required metadata, supports `BUSINESS`, `AUTHENTICATION`, `AUTHORIZATION_DENIAL`, and `SYSTEM` categories, deep-copies `beforeSummary` and `afterSummary` into unmodifiable `Map`/`List` graphs, rejects unsupported mutable types, and recursively blocks forbidden credential keys across maps, collections, and arrays.
  - `JdbcAuditWriter` stores `occurredAt` using a UTC `Calendar` and parameterized `PreparedStatement` binds.

---

## 7. HTTP Infrastructure and Error Contract

- **Base API Prefix:** `/api/v1` (configured in [web.xml](../iams-server/src/main/webapp/WEB-INF/web.xml)).
- **Filter Chain Order:** `RequestCorrelationFilter` (`/*`) -> `TransportSecurityFilter` (`/*`) -> Servlet (`LiveHealthServlet`, `ReadyHealthServlet`, `ApiNotFoundServlet`, or `GlobalErrorServlet`).
- **Endpoints Implemented in M00:**
  - `GET /api/v1/health/live` -> `200 OK` (`LiveHealthResponse`)
  - `GET /api/v1/health/ready` -> `200 OK` (`UP`) or `503 Service Unavailable` (`DOWN`) (`ReadyHealthResponse` checking DB connectivity + read-only Flyway `info()` / `validateWithResult()`).
- **Error Envelope (`ApiErrorResponse`):**
  ```json
  {
    "error": {
      "code": "VALIDATION_ERROR",
      "message": "The supplied request is invalid.",
      "requestId": "server-generated-uuid",
      "details": {}
    }
  }
  ```
- **Deterministic Status Codes:** `200`, `201`, `400`, `401`, `403`, `404`, `405`, `409`, `500` (with `503` for failed readiness probes). Stack traces, SQL diagnostics, and credentials are never returned to clients.

---

## 8. Desktop Communication Architecture

- `IamsHttpClient` wraps `java.net.http.HttpClient` with `sendAsync()`, `CookieManager` (`CookiePolicy.ACCEPT_ORIGINAL_SERVER`), configurable connect/request timeouts, and UTF-8 JSON payloads.
- `MainShellController` updates status labels, connectivity badges, and `ProgressIndicator` state exclusively via `Platform.runLater(...)`; no blocking `Future.get()` or `.join()` calls occur on the JavaFX Application Thread.
- Future modules add capabilities by registering `NavigationItem` entries into `MainShellController.registerNavigationItem(...)` without redesigning `main-shell.fxml`.

---

## 9. Security and Transport Constraints

- **Server-side:** `TransportSecurityFilter` rejects non-loopback plaintext HTTP with `403 INSECURE_TRANSPORT`. `X-Forwarded-Proto: https` is ignored unless `IAMS_TRUST_PROXY=true` and the immediate peer IP is in `IAMS_TRUSTED_PROXIES`.
- **Client-side:** `DesktopConfig` rejects non-loopback `http://` backend URLs at load time and uses the default JVM truststore without trust-all overrides.
- **Database TLS:** Local loopback examples document `useSSL=false` for local development only; remote database deployments must configure TLS (`sslMode=VERIFY_CA` / `VERIFY_IDENTITY`).
- **SQL & Secrets:** All SQL uses `PreparedStatement` parameters; `AuditEvent` blocks sensitive keys from summaries; `ServerConfig.toString()` masks passwords; Logback patterns bind `[req:%X{requestId:-SYSTEM}]` without logging credentials.

---

## 10. Build, Test, and Deployment Procedures

- **Standard build & unit/smoke suite:** `./mvnw clean verify` (`mvnw.cmd clean verify` on Windows).
- **MySQL 8.0+ integration suite:** `./mvnw clean verify -Pintegration-tests` (`mvnw.cmd clean verify -Pintegration-tests` on Windows) with `IAMS_IT_*` variables targeting an isolated `*_test` database.
- **Deployment & Operations:** Detailed steps for Docker Compose, local MySQL setup, explicit `MigrationRunner` execution, Tomcat 10.1 WAR deployment, TLS 1.2+ connector setup, and desktop execution are in [Development Setup](./development-setup.md) and [Deployment Guide](./deployment-guide.md).

---

## 11. Verified Acceptance Criteria

| Criterion | Status | Implementation Basis |
|---|---|---|
| M00-01: Java 21 Maven reactor builds | Verified | Root `pom.xml` (`maven.compiler.release=21`) + `mvnw.cmd clean verify` |
| M00-02: Module dependency boundaries | Verified | `iams-desktop` -> `iams-api-contracts` only (`dependency:tree`) |
| M00-03: Deployable backend WAR | Verified | `iams-server/target/iams-server.war` (`maven-war-plugin`) |
| M00-04: Tomcat 10.1 WAR deployment | Verified | Deployed and probed on Tomcat 10.1 (`http://127.0.0.1:8080/iams-server`) |
| M00-05: MySQL 8.0+ connection infrastructure | Verified | `DatabaseManager` (HikariCP + MySQL Connector/J) |
| M00-06: Versioned Flyway migrations | Verified | `V1__init_infrastructure.sql` + `MigrationRunner` |
| M00-07: Separated migration/runtime credentials | Verified | `iams_migrator` vs. `iams_runtime` grants & `MigrationRunner` config |
| M00-08: Health & readiness endpoints | Verified | `LiveHealthServlet`, `ReadyHealthServlet` (detects pending/failed/missing migrations) |
| M00-09: Structured API error contract | Verified | `ApiErrorResponse`, `ErrorResponseWriter`, `GlobalErrorServlet` |
| M00-10: Request ID propagation | Verified | `RequestCorrelationFilter` (`X-Request-ID`, MDC, error payloads) |
| M00-11: Non-loopback HTTP rejected | Verified | `TransportSecurityFilter` (`403 INSECURE_TRANSPORT`) & `DesktopConfig` |
| M00-12: JavaFX application launches | Verified | `IamsDesktopApp` + `DesktopShellSmokeTest` |
| M00-13: Desktop asynchronous communication | Verified | `IamsHttpClient` (`HttpClient.sendAsync()`) |
| M00-14: UI remains responsive under delay | Verified | `DesktopShellSmokeTest` gated-latency test |
| M00-15: External configuration | Verified | Env vars / `-D` props / `.properties` files tested in `ServerConfigTest` & `DesktopConfigTest` |
| M00-16: No DB driver/credentials in desktop | Verified | `iams-desktop/pom.xml` & `dependency:tree` |
| M00-17: Audit events persist | Verified | `JdbcAuditWriter` + `MySqlFoundationIT` |
| M00-18: Audit participates in caller transaction | Verified | `TransactionManager` + `MySqlFoundationIT` commit & rollback tests |
| M00-19: Audit `UPDATE`/`DELETE` rejected | Verified | `trg_audit_log_prevent_update`/`delete` + `iams_runtime` privilege checks |
| M00-20: Unit and integration tests pass | Verified | 31 tests executed and passed (`clean verify -Pintegration-tests`) |
| M00-21: Reproducible documentation | Verified | `README.md` + `docs/*.md` + `.env.example` + `infrastructure/` |
| M00-22: No excluded domain features | Verified | Infrastructure-only endpoints and schema |
