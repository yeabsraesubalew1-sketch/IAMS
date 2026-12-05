# Institutional Asset Management System (IAMS)

**Institution:** Debre Berhan University  
**Release:** 1.0 (`M00 — Project Foundation & Technical Infrastructure`)  
**Specification:** [IAMS-SRS-2026.pdf](./IAMS-SRS-2026.pdf)

IAMS is a client-server platform for auditable management of institutional physical assets. M00 establishes the technical foundation: a Maven multi-module Java 21 architecture, Jakarta Servlet 6.0 backend packaged as a WAR for Apache Tomcat 10.1, MySQL 8.0+ InnoDB persistence with HikariCP and Flyway migrations, append-only transactional audit logging, and an asynchronous JavaFX 21 desktop shell.

---

## Technology Stack

| Layer | Technology |
|---|---|
| Language | Java 21 LTS |
| Desktop UI | JavaFX 21 (`21.0.2`) |
| Backend Runtime | Apache Tomcat 10.1 (`10.1.62`) |
| Backend Web API | Jakarta Servlet 6.0 |
| Database | MySQL 8.0+ (`InnoDB`, `utf8mb4`) |
| JDBC Pooling | HikariCP `5.1.0` |
| Migrations | Flyway `10.20.1` (`flyway-core`, `flyway-mysql`) |
| JSON | Jackson `2.18.2` |
| Logging | SLF4J `2.0.12` + Logback `1.5.12` |
| Testing | JUnit 5 `5.11.4` |
| Build | Apache Maven `3.9.6` + Maven Wrapper (`3.3.4`) |

---

## Maven Modules

- **`iams-api-contracts`**: Pure transport-level DTOs (`ApiError`, `ApiErrorResponse`, `ApiErrorCodes`, `LiveHealthResponse`, `ReadyHealthResponse`, `HealthCheckItem`, `HealthStatus`, `TransportHeaders`). Contains zero JDBC, Servlet, JavaFX, or domain logic.
- **`iams-server`**: Jakarta Servlet 6.0 WAR (`iams-server.war`) exposing `/api/v1/health/live` and `/api/v1/health/ready`, request correlation (`X-Request-ID` + MDC), transport security filtering, deterministic JSON error handling, HikariCP + `TransactionManager`, explicit Flyway `MigrationRunner`, and append-only `JdbcAuditWriter`.
- **`iams-desktop`**: Standalone JavaFX 21 desktop shell communicating exclusively with `iams-server` over HTTP/JSON via `java.net.http.HttpClient.sendAsync()`. Contains no JDBC driver or database credentials.

---

## Prerequisites

- **JDK 21 LTS** (`JAVA_HOME` configured)
- **MySQL 8.0+** (local installation or Docker via `infrastructure/docker-compose.yml`)
- **Apache Tomcat 10.1** (`CATALINA_HOME` configured)
- Maven Wrapper (`./mvnw` / `mvnw.cmd`) is included in the repository.

---

## Build & Test Commands

```bash
# Build all modules, package WAR, and run unit + JavaFX smoke tests
./mvnw clean verify        # Linux / macOS
mvnw.cmd clean verify      # Windows
```

Run full **MySQL 8.0+ integration tests** (`MySqlFoundationIT`):

```bash
# Linux / macOS
export IAMS_IT_DB_URL="jdbc:mysql://127.0.0.1:3306/iams_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
export IAMS_IT_MIGRATION_USER="iams_migrator"
export IAMS_IT_MIGRATION_PASSWORD="<migrator-password>"
export IAMS_IT_RUNTIME_USER="iams_runtime"
export IAMS_IT_RUNTIME_PASSWORD="<runtime-password>"
./mvnw verify -Pintegration-tests
```

```powershell
# Windows PowerShell
$env:IAMS_IT_DB_URL = "jdbc:mysql://127.0.0.1:3306/iams_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
$env:IAMS_IT_MIGRATION_USER = "iams_migrator"
$env:IAMS_IT_MIGRATION_PASSWORD = "<migrator-password>"
$env:IAMS_IT_RUNTIME_USER = "iams_runtime"
$env:IAMS_IT_RUNTIME_PASSWORD = "<runtime-password>"
.\mvnw.cmd verify -Pintegration-tests
```

---

## Database Startup & Migrations

1. Start MySQL 8.0+ (either local service or `docker compose --env-file .env -f infrastructure/docker-compose.yml up -d` after setting `MYSQL_ROOT_PASSWORD` in an untracked `.env` copied from `.env.example`).
2. Initialize schemas and separated accounts using [infrastructure/mysql/01-init-schemas-and-migrator.sql](./infrastructure/mysql/01-init-schemas-and-migrator.sql) (replacing `CHANGE_ME_*` passwords). Ensure `log_bin_trust_function_creators=1` is set if MySQL binary logging is enabled so the non-`SUPER` migration account can create append-only triggers.
3. Run explicit Flyway migrations with `MigrationRunner` (never executed automatically by the runtime WAR; `useSSL=false` in `127.0.0.1` examples is for local loopback development only—remote databases must use configured TLS):
   - Windows:
     ```powershell
     $env:IAMS_MIGRATION_DB_URL = "jdbc:mysql://127.0.0.1:3306/iams?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
     $env:IAMS_MIGRATION_DB_USER = "iams_migrator"
     $env:IAMS_MIGRATION_DB_PASSWORD = "<migrator-password>"
     java -cp "iams-server\target\iams-server\WEB-INF\classes;iams-server\target\iams-server\WEB-INF\lib\*" et.edu.dbu.iams.server.db.MigrationRunner migrate
     ```
   - Linux / macOS: replace `;` with `:` in `-cp`.
4. Grant least-privilege runtime permissions via [infrastructure/mysql/02-grant-runtime-privileges.sql](./infrastructure/mysql/02-grant-runtime-privileges.sql).

---

## Backend Deployment & Desktop Execution

- **Deploy WAR:** Copy `iams-server/target/iams-server.war` to `$CATALINA_BASE/webapps/`, configure runtime `IAMS_DB_*` variables (see [infrastructure/tomcat/setenv.bat.example](./infrastructure/tomcat/setenv.bat.example) / [setenv.sh.example](./infrastructure/tomcat/setenv.sh.example)), and start Tomcat 10.1.
- **Verify endpoints:**
  - `GET http://127.0.0.1:8080/iams-server/api/v1/health/live`
  - `GET http://127.0.0.1:8080/iams-server/api/v1/health/ready`
- **Launch Desktop Client:**
  ```bash
  ./mvnw -pl iams-desktop javafx:run     # Linux / macOS
  mvnw.cmd -pl iams-desktop javafx:run   # Windows
  ```

---

## Additional Documentation

- [M00 Module Specification](./docs/m00-module-specification.md)
- [M00 Acceptance Record](./docs/m00-acceptance-record.md)
- [Development Setup](./docs/development-setup.md)
- [Architecture Overview](./docs/architecture-overview.md)
- [Configuration Reference](./docs/configuration-reference.md)
- [Deployment Guide](./docs/deployment-guide.md)
