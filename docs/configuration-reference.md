# Configuration Reference

Configuration values can be supplied via **environment variables** (highest priority), **JVM system properties** (`-D...`), or an **external `.properties` file** (lowest override priority before built-in non-secret defaults). Database passwords have **no defaults** and are never stored in source code.

---

## 1. Backend Runtime Configuration (`ServerConfig`)

Config file resolution order: `IAMS_SERVER_CONFIG` (env) -> `iams.server.config` (JVM property) -> `./iams-server.properties` (working directory, if present).

| Env Variable | JVM / File Property | Mandatory | Default | Description |
|---|---|---|---|---|
| `IAMS_SERVER_CONFIG` | `iams.server.config` | No | `./iams-server.properties` (if present) | Path to external server `.properties` file. |
| `IAMS_DB_URL` | `iams.db.url` | Yes (for `UP` readiness) | `null` | JDBC URL for the MySQL 8.0+ runtime database. |
| `IAMS_DB_USER` | `iams.db.user` | Yes (for `UP` readiness) | `null` | Least-privilege runtime DB username (`iams_runtime`). |
| `IAMS_DB_PASSWORD` | `iams.db.password` | Yes (for `UP` readiness) | `null` | Runtime DB password. |
| `IAMS_DB_POOL_MAX_SIZE` | `iams.db.pool.maxSize` | No | `10` | Maximum HikariCP pool size (`>= 1`). |
| `IAMS_DB_POOL_MIN_IDLE` | `iams.db.pool.minIdle` | No | `2` | Minimum idle connections (`0 <= minIdle <= maxPoolSize`). |
| `IAMS_DB_CONN_TIMEOUT_MS` | `iams.db.pool.connectionTimeoutMs` | No | `5000` | HikariCP connection acquisition timeout in ms (`>= 250`). |
| `IAMS_DB_IDLE_TIMEOUT_MS` | `iams.db.pool.idleTimeoutMs` | No | `600000` | HikariCP idle connection timeout in ms (`>= 0`). |
| `IAMS_DB_MAX_LIFETIME_MS` | `iams.db.pool.maxLifetimeMs` | No | `1800000` | HikariCP maximum connection lifetime in ms (`>= 0`). |
| `IAMS_TIMEZONE` | `iams.timezone` | No | `Africa/Addis_Ababa` | Valid IANA timezone ID for institutional calendar rules. |
| `IAMS_TRUST_PROXY` | `iams.transport.trustProxy` | No | `false` | Enables honoring `X-Forwarded-Proto: https` from `IAMS_TRUSTED_PROXIES`. |
| `IAMS_TRUSTED_PROXIES` | `iams.transport.trustedProxies` | No | `""` | Comma-separated IP addresses of trusted reverse proxies. |
| `IAMS_SERVICE_NAME` | `iams.service.name` | No | `iams-server` | Service name reported in `/health/live` and `/health/ready`. |
| `IAMS_APP_VERSION` | `iams.app.version` | No | `1.0.0-M00` | Version string reported in `/health/live` and `/health/ready`. |
| `IAMS_PASSWORD_MIN_LENGTH` | `iams.password.minLength` | No | `12` | Minimum password length policy (`8..128`). |

---

## 2. Backend Migration Configuration (`MigrationRunner`)

Config file resolution order: `IAMS_MIGRATION_CONFIG` / `iams.migration.config` -> `IAMS_SERVER_CONFIG` / `iams.server.config` -> `./iams-migration.properties` (if present).

| Env Variable | JVM / File Property | Mandatory | Default | Description |
|---|---|---|---|---|
| `IAMS_MIGRATION_CONFIG` | `iams.migration.config` | No | `./iams-migration.properties` | Path to external migration `.properties` file. |
| `IAMS_MIGRATION_DB_URL` | `iams.migration.db.url` | Yes | `null` | JDBC URL used by Flyway `MigrationRunner`. |
| `IAMS_MIGRATION_DB_USER` | `iams.migration.db.user` | Yes | `null` | Privileged migration DB username (`iams_migrator`). |
| `IAMS_MIGRATION_DB_PASSWORD` | `iams.migration.db.password` | Yes | `null` | Migration DB password. |

---

## 3. Logging Configuration (`logback.xml`)

| Variable / Property | Default | Description |
|---|---|---|
| `IAMS_LOG_DIR` | `${catalina.base:-.}/logs` | Output directory for rolling `iams-server.log` files. |
| `IAMS_LOG_LEVEL` | `INFO` | Log level for `et.edu.dbu.iams` loggers. |
| `IAMS_ROOT_LOG_LEVEL` | `INFO` | Root logger threshold for server and desktop Logback configs. |

---

## 4. Desktop Client Configuration (`DesktopConfig`)

Config file resolution order: `IAMS_DESKTOP_CONFIG` -> `iams.desktop.config` -> `./iams-desktop.properties` -> `~/.iams/desktop.properties`.

| Env Variable | JVM / File Property | Mandatory | Default | Description |
|---|---|---|---|---|
| `IAMS_DESKTOP_CONFIG` | `iams.desktop.config` | No | `./iams-desktop.properties` or `~/.iams/desktop.properties` | Path to external desktop `.properties` file. |
| `IAMS_BACKEND_URL` | `iams.backend.url` | No | `http://127.0.0.1:8080/iams-server` | Backend base URL. `http://` is rejected unless host is loopback (`localhost`, `127.0.0.1`, `::1`); `https://` is mandatory otherwise. |
| `IAMS_CLIENT_CONNECT_TIMEOUT_MS` | `iams.client.connectTimeoutMs` | No | `5000` | HTTP connection timeout in milliseconds (`> 0`). |
| `IAMS_CLIENT_TIMEOUT_MS` | `iams.client.requestTimeoutMs` | No | `10000` | Per-request HTTP timeout in milliseconds (`> 0`). |

---

## 5. Integration Test Configuration (`-Pintegration-tests`)

| Env Variable | JVM Property | Default | Description |
|---|---|---|---|
| `IAMS_IT_DB_URL` | `iams.it.db.url` | `jdbc:mysql://127.0.0.1:3306/iams_test?...` | Dedicated MySQL test schema URL (must end with `_test`). |
| `IAMS_IT_MIGRATION_USER` | `iams.it.migration.user` | `iams_migrator` | Migration user used by `MySqlFoundationIT` to reset & migrate `iams_test`. |
| `IAMS_IT_MIGRATION_PASSWORD` | `iams.it.migration.password` | *(required)* | Migration user password for integration tests. |
| `IAMS_IT_RUNTIME_USER` | `iams.it.runtime.user` | `iams_runtime` | Runtime user verified by `MySqlFoundationIT`. |
| `IAMS_IT_RUNTIME_PASSWORD` | `iams.it.runtime.password` | *(required)* | Runtime user password for integration tests. |
