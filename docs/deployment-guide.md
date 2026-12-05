# Deployment Guide (M00 Foundation)

## 1. MySQL 8.0+ Setup & Account Separation

1. Provision a MySQL 8.0+ server with `utf8mb4` character set, `utf8mb4_unicode_ci` collation, and `InnoDB` default storage engine.
2. If MySQL binary logging is enabled (`log_bin = ON`), set `log_bin_trust_function_creators = 1` (via `my.cnf`/`my.ini` or `SET PERSIST log_bin_trust_function_creators = 1;`) so the schema-scoped migration account can create `audit_log` triggers without requiring global `SUPER` privileges.
3. Run `infrastructure/mysql/01-init-schemas-and-migrator.sql` (substituting strong passwords for `CHANGE_ME_*`) to create the `iams` schema, the `iams_migrator` account, and the `iams_runtime` account.

---

## 2. Explicit Migration Execution

Build the backend first (`./mvnw clean package` or `mvnw.cmd clean package`), then run `MigrationRunner` with `iams_migrator` credentials. For remote database hosts, configure database TLS (`sslMode=VERIFY_CA` or `sslMode=VERIFY_IDENTITY` with `trustCertificateKeyStoreUrl`/`trustCertificateKeyStorePassword` rather than `useSSL=false`, which is strictly for local loopback development):

```bash
export IAMS_MIGRATION_DB_URL="jdbc:mysql://<db-host>:3306/iams?sslMode=VERIFY_IDENTITY&serverTimezone=UTC&characterEncoding=UTF-8"
export IAMS_MIGRATION_DB_USER="iams_migrator"
export IAMS_MIGRATION_DB_PASSWORD="<strong-migrator-password>"
java -cp "iams-server/target/iams-server/WEB-INF/classes:iams-server/target/iams-server/WEB-INF/lib/*" \
  et.edu.dbu.iams.server.db.MigrationRunner migrate
```

Verify migration state with `validate` or `info` subcommands.

Once `V1__init_infrastructure.sql` has created `audit_log` and `flyway_schema_history`, run `infrastructure/mysql/02-grant-runtime-privileges.sql` as MySQL admin/root so `iams_runtime` receives only `SELECT` on `flyway_schema_history` and `SELECT, INSERT` on `audit_log`.

---

## 3. Apache Tomcat 10.1 WAR Deployment

1. Install Apache Tomcat 10.1 running on **JDK 21 LTS**.
2. Copy `iams-server/target/iams-server.war` to `$CATALINA_BASE/webapps/iams-server.war`.
3. Configure external environment variables in `$CATALINA_BASE/bin/setenv.sh` (Linux/macOS) or `%CATALINA_BASE%\bin\setenv.bat` (Windows) using `infrastructure/tomcat/setenv.sh.example` / `setenv.bat.example` as templates. Use `iams_runtime` credentials—never `iams_migrator` or `root`.

---

## 4. HTTPS Configuration (Mandatory for Network Deployments)

Plaintext HTTP is accepted by `TransportSecurityFilter` **only** on loopback (`127.0.0.1`, `localhost`, `::1`). Any LAN or production deployment must serve HTTPS with **TLS 1.2 or TLS 1.3**:

### Option A: Tomcat TLS Connector
1. Provision a PKCS12 keystore (`iams-keystore.p12`) signed by your institutional CA (or trusted internal PKI) and place it outside version control in `$CATALINA_BASE/conf/`.
2. Add the HTTPS `<Connector>` from `infrastructure/tomcat/server-https-snippet.xml` to `$CATALINA_BASE/conf/server.xml` (configured with `protocols="TLSv1.2+TLSv1.3"`).
3. Supply `IAMS_KEYSTORE_PASSWORD` via environment/system properties rather than committing it.
4. Disable or restrict non-loopback plaintext connectors on port `8080` (`address="127.0.0.1"` or remove the HTTP connector in production).

### Option B: Reverse Proxy TLS Termination
If Nginx, Apache HTTP Server, or an institutional load balancer terminates TLS 1.2+:
1. Bind Tomcat's HTTP connector to loopback or an isolated internal network.
2. Set `IAMS_TRUST_PROXY=true` and `IAMS_TRUSTED_PROXIES=<proxy-ip>` so `TransportSecurityFilter` accepts `X-Forwarded-Proto: https` **only** from that proxy IP.

---

## 5. Desktop Client Backend Configuration

Configure workstations using environment variables or an external properties file (`~/.iams/desktop.properties`, `./iams-desktop.properties`, or `IAMS_DESKTOP_CONFIG`):

```properties
iams.backend.url=https://iams.dbu.edu.et:8443/iams-server
iams.client.connectTimeoutMs=5000
iams.client.requestTimeoutMs=10000
```

- Ensure the institutional CA certificate is imported into the workstation JDK 21 `cacerts` truststore if using an internal CA (`keytool -importcert`). Never disable TLS verification.
- For local loopback testing on a single workstation, `http://127.0.0.1:8080/iams-server` is permitted.
