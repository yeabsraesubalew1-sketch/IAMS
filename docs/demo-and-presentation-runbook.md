# IAMS Release 1.0 — Demo & Presentation Runbook

**Institution:** Debre Berhan University — College of Computing  
**Project:** Institutional Asset Management System (IAMS) — Release 1.0  
**Stack:** Java 21 LTS • JavaFX 21 Desktop • Apache Tomcat 10.1 (Jakarta Servlet 6.0) • MySQL 8.0+ InnoDB • Flyway • HikariCP • Jackson

> [!WARNING]
> **Demo Credentials Only:** Passwords shown in this runbook (`CHANGE_ME_*`, demo user passwords) are strictly for **local development and academic demonstration**. Production/LAN deployments must use unique external secrets and HTTPS (TLS 1.2+).

---

## 1. Architecture at a Glance (Key Talking Points for Presentation)

1. **Strict 3-Module Separation:**
   - `iams-api-contracts`: pure HTTP/JSON DTOs and enums (zero DB, Servlet, or JavaFX dependencies).
   - `iams-server`: authoritative Tomcat 10.1 WAR owning auth, RBAC, SoD, transactions, Flyway migrations, business rules, and MySQL persistence.
   - `iams-desktop`: JavaFX 21 client talking **exclusively** via HTTP/JSON (`java.net.http.HttpClient.sendAsync()`) — **zero JDBC drivers, zero DB credentials**.
2. **Defense-in-Depth Security & Auditability:**
   - Argon2id password hashing + server-managed opaque sessions (idle timeout default 30 min).
   - Every protected endpoint enforces RBAC, department/inventory scope, and Separation of Duties (`user_id` AND canonical `institutional_person_id`).
   - Append-only `audit_log` protected by MySQL `BEFORE UPDATE` / `BEFORE DELETE` triggers + HTTP `405` on mutating verbs.
   - Least-privilege `iams_runtime` DB account (zero `DELETE` on business/history/ledger tables).
3. **Concurrency & Data Integrity:**
   - Global 20-level top-down database lock hierarchy (`docs/database-lock-order.md`).
   - Split-phase M04/M05/M06 gateways, optimistic `version` checks (`409 Conflict` with Refresh UX), atomic bulk rollback, and idempotent reservation expiry using a dedicated non-login `SYSTEM-SCHEDULER` actor.

---

## 2. Database Setup & Sequential Flyway Migrations (`V1`–`V11`)

> [!IMPORTANT]
> **Pre-Demo Operator Checklist:** Before starting Tomcat for the live demo, ensure you have (1) backed up `iams` (`mysqldump`), (2) migrated `iams` from `V7 -> V11` with `MigrationRunner migrate`, (3) run `02-grant-runtime-privileges.sql` as MySQL `root`, and (4) copied the latest `iams-server\target\iams-server.war` into `C:\tomcat\apache-tomcat-10.1.62\webapps\`. (Both `V7 -> V11` and `V8 -> V11` upgrade paths have been verified on `iams_test`.)

```powershell
# 1. Start MySQL 8.0+ (already running locally on 127.0.0.1:3306)
# 2. Run explicit Flyway migrations (never executed automatically by Tomcat):
$env:IAMS_MIGRATION_DB_URL = "jdbc:mysql://127.0.0.1:3306/iams?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
$env:IAMS_MIGRATION_DB_USER = "iams_migrator"
$env:IAMS_MIGRATION_DB_PASSWORD = "<migrator-password>"
java -cp "iams-server\target\iams-server\WEB-INF\classes;iams-server\target\iams-server\WEB-INF\lib\*" `
  et.edu.dbu.iams.server.db.MigrationRunner migrate

# 3. Apply least-privilege runtime grants (run as MySQL root/admin):
mysql -h 127.0.0.1 -P 3306 -u root -p < infrastructure\mysql\02-grant-runtime-privileges.sql
```

*(Note: `useSSL=false` is strictly for local `127.0.0.1` demo/development.)*

---

## 3. Starting the Backend (Apache Tomcat 10.1)

1. Copy `iams-server\target\iams-server.war` into `C:\tomcat\apache-tomcat-10.1.62\webapps\`.
2. Ensure `C:\tomcat\apache-tomcat-10.1.62\bin\setenv.bat` sets:
   - `IAMS_DB_URL=jdbc:mysql://127.0.0.1:3306/iams?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8`
   - `IAMS_DB_USER=iams_runtime`
   - `IAMS_DB_PASSWORD=<runtime-password>`
   - `IAMS_TIMEZONE=Africa/Addis_Ababa`
   - `IAMS_PROVISION_EXPIRY_ENABLED=true`
   - `IAMS_PROVISION_EXPIRY_INTERVAL_MINUTES=15`
3. Start Tomcat:
   ```powershell
   C:\tomcat\apache-tomcat-10.1.62\bin\startup.bat
   ```
4. Verify health endpoints:
   - `http://127.0.0.1:8080/iams-server/api/v1/health/live` -> `{"status":"UP",...}`
   - `http://127.0.0.1:8080/iams-server/api/v1/health/ready` -> `{"status":"UP",...}`

---

## 4. First-Time Bootstrap Administrator (Fresh Database Only)

```powershell
java -cp "iams-server\target\iams-server\WEB-INF\classes;iams-server\target\iams-server\WEB-INF\lib\*" `
  et.edu.dbu.iams.server.auth.BootstrapAdminCommand
```

Enter the printed 10-minute loopback challenge token in the desktop **Sign In & Setup** screen to create the first Institutional Administrator. Once completed, bootstrap locks permanently (`HTTP 403`).

---

## 5. Starting the JavaFX Desktop Application

```powershell
$env:IAMS_BACKEND_URL = "http://127.0.0.1:8080/iams-server"
.\mvnw.cmd -pl iams-desktop javafx:run
```

---

## 6. Recommended Live Presentation Scenario (~8–10 Minutes)

| Step | Actor / Account | Screen | Action & What to Highlight |
|---:|---|---|---|
| 1 | Admin | `Foundation Status` | Show backend `UP`, DB connectivity, Flyway `v11`, and loopback transport note. |
| 2 | Admin | `Dashboard & Reports` | Show live KPIs, **Assets by Category PieChart**, **Assets by Department BarChart**, and download an **RFC 4180 CSV** report. |
| 3 | Admin | `Organization` | Show flat **Departments** (Central Pool = NULL dept) and nested **Locations** (`Site > Building > Floor > Room`). |
| 4 | Asset Manager | `Catalogue` & `Acquisitions` | Show locked `INDIVIDUALLY_TRACKED` vs `QUANTITY_TRACKED` modes and multi-line acquisition provenance. |
| 5 | Asset Manager | `Inventory & Stock` | Show 7-dimensional asset state, separate Allocation vs Borrowing Derived Availability, and append-only stock ledger. |
| 6 | Requester (Person 1) | `Provision Requests` | Create & submit a multi-line request (1 catalogue item + 1 proposed new Asset Type). Point out `"Historical Estimate (Non-Accounting)"`. |
| 7 | Dept Supervisor (Person 2) | `Provision Requests` | Demonstrate **SoD**: Requester cannot approve own request (`403`). Approve Stage 1 as Person 2. |
| 8 | Asset Manager (Person 3) | `Provision Requests` | Attempt Stage 2 while proposed type is `PENDING_REVIEW` -> blocked (`409`). Resolve proposed type atomically (`CREATE_NEW_TYPE`), set **Priority Rank**, approve Stage 2, reserve units, and fulfill partially! |
| 9 | Admin | `Reservations & Expiry` | Show active reservation with expiry timestamp & extension cap. Trigger **Run Expiry Sweep** -> releases only unfulfilled units idempotently with `SYSTEM` attribution! |
| 10 | Requester -> Asset Manager -> Tech -> Admin | `Incidents, Maint & Disposal` | Report incident (state stays `IN_SERVICE`), place **Reviewer Hold**, create 5-state **Maintenance Task** (`UNDER_MAINTENANCE`), finish as `BEYOND_REPAIR`, propose **Disposal**, show proposer self-approval blocked (`403`), Admin approves, Asset Manager completes physical disposal -> `RETIRED`! |
| 11 | Admin | `Audit Log Inspector` & `Notifications` | Filter append-only audit trail (show business + `403` denial + `SYSTEM` expiry entries), export CSV, and show in-app notifications inbox. |

---

## 7. Known Limitations & Recovery Notes

- **Temporary Borrowing (`FR-BRW-01..04`)** and **Physical Verification (`FR-VER-01..04`)** are documented as deferred to Release 1.1 (`docs/release-1-implementation-roadmap.md`).
- **Escalation & Reassignment Queue (`FR-USR-04`)** remains fail-closed (`503`); sole-supervisor deactivation is guarded with `HTTP 409`.
- **Charts & Exports:** Release 1.0 uses built-in **JavaFX Charts** and **RFC 4180 CSV** exports instead of bundling JasperReports binary PDF / JFreeChart JARs.
- **Recovery:** If a conflict (`409`) banner appears during concurrent edits, click **Refresh Latest** to reload the server-authoritative `version`. If Tomcat restarts, committed DB rows, unread notifications, and scheduled expiry resume cleanly with zero duplicate side effects.
