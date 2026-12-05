# Architecture Overview (M00 Foundation)

## 1. Three-Module Maven Organization

```text
iams-parent (pom aggregator & dependency/plugin management)
├── iams-api-contracts (jar)  <- Pure transport DTOs and error contracts
├── iams-server (war)         <- Jakarta Servlet 6.0 backend on Tomcat 10.1
│     └── depends on iams-api-contracts
└── iams-desktop (jar)        <- JavaFX 21 client
      └── depends on iams-api-contracts ONLY (no dependency on iams-server)
```

### Dependency Boundaries
- **`iams-api-contracts`** depends only on `com.fasterxml.jackson.core:jackson-annotations` in compile scope and has zero compile-time dependencies on JDBC, Jakarta Servlet, JavaFX, or domain entities.
- **`iams-desktop`** contains no MySQL driver, HikariCP, Flyway, Servlet API, or database credentials. It communicates with `iams-server` exclusively via HTTP/JSON (`java.net.http.HttpClient`).
- **`iams-server`** owns all database connectivity, transaction boundaries, Flyway migrations, and audit persistence.

---

## 2. Client / Server Separation & Transport Security

- **Desktop validation (`DesktopConfig`)**: Permits `http://` only for loopback hosts (`localhost`, `127.0.0.1`, `::1`). Any non-loopback `http://` URL throws an `IllegalArgumentException` at load time; `https://` is mandatory for remote hosts, using the standard JVM truststore (no trust-all overrides).
- **Server enforcement (`TransportSecurityFilter`)**: Rejects non-loopback plaintext HTTP requests with HTTP `403` (`INSECURE_TRANSPORT`). `X-Forwarded-Proto: https` is honored only when `IAMS_TRUST_PROXY=true` and `remoteAddr` matches `IAMS_TRUSTED_PROXIES`.

---

## 3. Backend Request Flow

Declared in `iams-server/src/main/webapp/WEB-INF/web.xml`:

1. **`RequestCorrelationFilter` (`/*`)**:
   - Generates a server-side UUID `requestId`.
   - Stores `requestId` in request attribute `iams.requestId`, SLF4J MDC (`requestId`), and HTTP response header `X-Request-ID`.
   - Logs request method, URI, HTTP status, and duration in `finally`, then clears MDC.
   - Catches unhandled `ApiException` or `Throwable` and delegates to `ErrorResponseWriter` without leaking stack traces or SQL text.
2. **`TransportSecurityFilter` (`/*`)**:
   - Validates HTTPS or loopback origin; rejects non-loopback HTTP with `403 INSECURE_TRANSPORT`.
3. **Servlets**:
   - `LiveHealthServlet` (`GET /api/v1/health/live`) -> returns `200 OK` (`LiveHealthResponse`).
   - `ReadyHealthServlet` (`GET /api/v1/health/ready`) -> probes MySQL (`SELECT 1`) and performs read-only Flyway inspection (`flyway.info()` and `flyway.validateWithResult()`) to detect pending, failed, missing, or invalid migrations; returns `200 OK` (`UP`) or `503 Service Unavailable` (`DOWN`) (`ReadyHealthResponse`).
   - `ApiNotFoundServlet` (`/api/v1/*`) -> returns `404 NOT_FOUND` JSON envelope for unmatched `/api/v1` endpoints.
   - `GlobalErrorServlet` (`/internal/error`) -> handles container-dispatched `404`, `405`, `500`, and `Throwable` errors as JSON envelopes.
   - Unsupported methods on API servlets return `405 METHOD_NOT_ALLOWED` via `BaseApiServlet`.

---

## 4. API Error Contract

All error responses serialize `ApiErrorResponse`:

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

Status codes follow SRS Section 5.1 (`200`, `201`, `400`, `401`, `403`, `404`, `405`, `409`, `500`), with `503` used for failed readiness probes on `/api/v1/health/ready`.

---

## 5. Database Access & Transaction Infrastructure

- **`AppBootstrapListener`**: Loads `ServerConfig` and initializes `DatabaseManager` (HikariCP) on startup; closes the pool, shuts down MySQL's `AbandonedConnectionCleanupThread`, and deregisters the webapp's JDBC driver on shutdown.
- **`DatabaseManager`**: Configures HikariCP with UTF-8 (`utf8mb4`), UTC connection timezone, and parameterized `SELECT 1` validation, and performs read-only Flyway migration-state verification (`info()` and `validateWithResult()` without executing migrations). Startup failures are logged safely without exposing credentials and surface as `DOWN` in `/api/v1/health/ready`.
- **`TransactionManager`**: Explicit JDBC transaction wrapper (`executeInTransaction` / `executeVoid`) that disables `autoCommit`, commits on normal completion, rolls back on any `Throwable`, restores `autoCommit`, and closes the `Connection` in `finally`.
- **`MigrationRunner`**: Standalone CLI utility executing Flyway migrations from `classpath:db/migration` with dedicated `IAMS_MIGRATION_DB_*` credentials, separated from runtime `IAMS_DB_*` credentials.

---

## 6. Audit-Writing Contract

- **`AuditEvent`**: Immutable Java record validating UTC timestamp (`Instant`), actor type, `AuditCategory` (`BUSINESS`, `AUTHENTICATION`, `AUTHORIZATION_DENIAL`, `SYSTEM`), action, target entity, `requestId`, and nullable `actingUserId` / `institutionalPersonId`. Performs deep defensive copying of `beforeSummary` / `afterSummary` into unmodifiable `Map`/`List` structures, restricts map keys to strings and leaf values to `null` or immutable JSON-compatible scalars, and recursively inspects maps, collections, and arrays (normalizing case, `_`, and `-`) to reject forbidden secret keys (`password`, `passwordhash`, `secret`, `sessionid`, `sessiontoken`, `token`, `credential`, `credentials`).
- **`AuditWriter` / `JdbcAuditWriter`**:
  - `void append(Connection connection, AuditEvent event) throws AuditWriteException;`
  - Uses the caller-supplied `Connection` exclusively (never commits, rolls back, or closes it), ensuring audit entries commit or roll back atomically with the surrounding business transaction.
  - Persists UTC timestamps (`DATETIME(6)`) using a UTC `Calendar` and serializes summaries to MySQL `JSON` columns.
- **Append-only enforcement (`V1__init_infrastructure.sql`)**:
  - `audit_log` uses `InnoDB` and `utf8mb4_unicode_ci`.
  - Triggers `trg_audit_log_prevent_update` and `trg_audit_log_prevent_delete` raise `SQLSTATE '45000'` on any `UPDATE` or `DELETE`.
  - The runtime DB user (`iams_runtime`) holds only `SELECT, INSERT` on `audit_log` (no `UPDATE`, `DELETE`, or DDL privileges).

---

## 7. Desktop Architecture

- **`IamsDesktopApp` / `IamsDesktopLauncher`**: Initializes `DesktopConfig`, `IamsHttpClient`, and `main-shell.fxml` (minimum window `1280x720`).
- **`MainShellController`**: Hosts an extensible `ObservableList<NavigationItem>` sidebar, a central `StackPane` content area, a connectivity badge, a status bar with `ProgressIndicator`, and a neutral M00 foundation view.
- **`IamsHttpClient`**: Uses `java.net.http.HttpClient.sendAsync()` with a shared `CookieManager`, UTF-8 Jackson serialization, configurable timeouts, and `Platform.runLater()` UI updates so the JavaFX Application Thread never blocks on network I/O.
