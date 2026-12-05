# Development Setup Guide

This guide describes how to set up a local IAMS M00 development environment on **Windows**, **Linux**, and **macOS**.

---

## 1. Prerequisites

1. **Java 21 LTS** (Oracle JDK 21 or OpenJDK 21 / Temurin 21)
   - Verify: `java -version` and `javac -version` report Java `21.x`.
   - Ensure `JAVA_HOME` points to the JDK 21 installation directory.
2. **Apache Tomcat 10.1** (Servlet 6.0 compatible)
   - Extract Apache Tomcat `10.1.x` locally and set `CATALINA_HOME` to the extracted directory.
3. **MySQL 8.0+** (native installation or Docker Desktop / Docker Engine)
4. **Git**

Maven `3.9.x` is optional because the repository includes the Maven Wrapper (`mvnw` / `mvnw.cmd`).

---

## 2. Database Setup

### Option A: Docker Compose (Linux, macOS, Windows with Docker)

1. Copy `.env.example` to `.env` (kept untracked) and set `MYSQL_ROOT_PASSWORD`, or export `MYSQL_ROOT_PASSWORD` in your shell. Update the `CHANGE_ME_*` user passwords in `infrastructure/mysql/01-init-schemas-and-migrator.sql` locally before container initialization (do not commit real passwords).
2. Start MySQL 8.0:
   ```bash
   docker compose --env-file .env -f infrastructure/docker-compose.yml up -d
   ```
   `docker-compose.yml` configures `--character-set-server=utf8mb4`, `--collation-server=utf8mb4_unicode_ci`, `--default-storage-engine=InnoDB`, `--default-time-zone=+00:00`, and `--log-bin-trust-function-creators=1`.

### Option B: Local MySQL 8.0 Server (Windows / Linux / macOS)

1. Ensure the MySQL 8.0 service (`MySQL80` on Windows, `mysqld`/`mysql` on Linux/macOS) is running on port `3306`.
2. If binary logging (`log_bin = ON`) is active (the default on MySQL 8.0), permit trigger creation by the non-`SUPER` migration account:
   ```sql
   SET PERSIST log_bin_trust_function_creators = 1;
   ```
3. Execute `infrastructure/mysql/01-init-schemas-and-migrator.sql` (substituting local dev passwords for `CHANGE_ME_MIGRATION_PASSWORD` and `CHANGE_ME_RUNTIME_PASSWORD`) as `root`.

---

## 3. Build and Run Migrations

### Build and Unit + Smoke Tests

- **Windows (PowerShell / CMD):**
  ```powershell
  .\mvnw.cmd clean verify
  ```
- **Linux / macOS:**
  ```bash
  ./mvnw clean verify
  ```

This compiles `iams-api-contracts`, `iams-server`, and `iams-desktop`, runs unit tests and JavaFX desktop smoke tests, and packages `iams-server/target/iams-server.war`.

### Apply Flyway Migrations Explicitly

Migrations are never executed automatically by the Tomcat web application. Run `MigrationRunner` with the **migration** account (note that `useSSL=false` in the local `127.0.0.1` URLs below is for local loopback development only; remote database servers require configured TLS):

- **Windows (PowerShell):**
  ```powershell
  $env:IAMS_MIGRATION_DB_URL = "jdbc:mysql://127.0.0.1:3306/iams?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
  $env:IAMS_MIGRATION_DB_USER = "iams_migrator"
  $env:IAMS_MIGRATION_DB_PASSWORD = "<migrator-password>"
  $cp = "iams-server\target\iams-server\WEB-INF\classes;iams-server\target\iams-server\WEB-INF\lib\*"
  java -cp $cp et.edu.dbu.iams.server.db.MigrationRunner migrate
  ```
- **Linux / macOS (bash/zsh):**
  ```bash
  export IAMS_MIGRATION_DB_URL="jdbc:mysql://127.0.0.1:3306/iams?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
  export IAMS_MIGRATION_DB_USER="iams_migrator"
  export IAMS_MIGRATION_DB_PASSWORD="<migrator-password>"
  CP="iams-server/target/iams-server/WEB-INF/classes:iams-server/target/iams-server/WEB-INF/lib/*"
  java -cp "$CP" et.edu.dbu.iams.server.db.MigrationRunner migrate
  ```

After `V1__init_infrastructure.sql` creates `audit_log` and `flyway_schema_history`, run `infrastructure/mysql/02-grant-runtime-privileges.sql` as `root` to grant least-privilege access (`SELECT, INSERT` on `audit_log` and `SELECT` on `flyway_schema_history`) to `iams_runtime`.

---

## 4. Run Backend on Local Tomcat 10.1

1. Copy `iams-server/target/iams-server.war` to `$CATALINA_HOME/webapps/iams-server.war` (`%CATALINA_HOME%\webapps\iams-server.war` on Windows).
2. Configure runtime environment variables using `infrastructure/tomcat/setenv.bat.example` (Windows) or `infrastructure/tomcat/setenv.sh.example` (Linux/macOS) placed in Tomcat's `bin/` directory (`iams_runtime` credentials).
3. Start Tomcat (`%CATALINA_HOME%\bin\startup.bat` or `$CATALINA_HOME/bin/startup.sh`).
4. Check:
   - `http://127.0.0.1:8080/iams-server/api/v1/health/live`
   - `http://127.0.0.1:8080/iams-server/api/v1/health/ready`

---

## 5. Run Desktop Client

- **Windows:**
  ```powershell
  $env:IAMS_BACKEND_URL = "http://127.0.0.1:8080/iams-server"
  .\mvnw.cmd -pl iams-desktop javafx:run
  ```
- **Linux / macOS:**
  ```bash
  export IAMS_BACKEND_URL="http://127.0.0.1:8080/iams-server"
  ./mvnw -pl iams-desktop javafx:run
  ```

---

## 6. Run MySQL Integration Tests

Integration tests (`MySqlFoundationIT`) require a running MySQL 8.0+ instance with `iams_test` initialized:

```powershell
$env:IAMS_IT_DB_URL = "jdbc:mysql://127.0.0.1:3306/iams_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
$env:IAMS_IT_MIGRATION_USER = "iams_migrator"
$env:IAMS_IT_MIGRATION_PASSWORD = "<migrator-password>"
$env:IAMS_IT_RUNTIME_USER = "iams_runtime"
$env:IAMS_IT_RUNTIME_PASSWORD = "<runtime-password>"
.\mvnw.cmd verify -Pintegration-tests
```
