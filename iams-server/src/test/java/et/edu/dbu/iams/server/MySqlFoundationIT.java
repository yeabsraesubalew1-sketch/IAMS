package et.edu.dbu.iams.server;

import et.edu.dbu.iams.contracts.HealthStatus;
import et.edu.dbu.iams.contracts.ReadyHealthResponse;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.JdbcAuditWriter;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.MigrationRunner;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import et.edu.dbu.iams.server.health.ReadyHealthServlet;
import et.edu.dbu.iams.server.json.JsonCodec;
import et.edu.dbu.iams.server.servlet.ServletTestHarness;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TimeZone;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real MySQL 8.0+ integration tests verifying Flyway migrations, HikariCP pool,
 * readiness checks, UTC audit persistence, transactional rollback, and append-only enforcement.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MySqlFoundationIT {

    private static final Calendar UTC_CAL = Calendar.getInstance(TimeZone.getTimeZone("UTC"));

    private static String dbUrl;
    private static String migrationUser;
    private static String migrationPassword;
    private static String runtimeUser;
    private static String runtimePassword;

    private static DatabaseManager runtimeDbManager;
    private static TransactionManager runtimeTxManager;
    private static JdbcAuditWriter auditWriter;

    @BeforeAll
    static void setupDatabase() throws SQLException {
        dbUrl = resolveSetting("IAMS_IT_DB_URL", "iams.it.db.url",
                "jdbc:mysql://127.0.0.1:3306/iams_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8");
        migrationUser = resolveSetting("IAMS_IT_MIGRATION_USER", "iams.it.migration.user", "iams_migrator");
        migrationPassword = resolveSetting("IAMS_IT_MIGRATION_PASSWORD", "iams.it.migration.password", null);
        runtimeUser = resolveSetting("IAMS_IT_RUNTIME_USER", "iams.it.runtime.user", "iams_runtime");
        runtimePassword = resolveSetting("IAMS_IT_RUNTIME_PASSWORD", "iams.it.runtime.password", null);

        if (migrationPassword == null || runtimePassword == null) {
            throw new IllegalStateException(
                    "MySQL integration tests require IAMS_IT_MIGRATION_PASSWORD and IAMS_IT_RUNTIME_PASSWORD "
                            + "(or -Diams.it.migration.password=... -Diams.it.runtime.password=...)."
            );
        }

        // Clean test database tables so Flyway migration runs repeatably from a clean state
        try (Connection conn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword)) {
            dropAllTablesInTestCatalog(conn);
        }

        MigrateResult migrateResult = MigrationRunner.migrate(dbUrl, migrationUser, migrationPassword);
        assertTrue(migrateResult.migrationsExecuted >= 1, "Expected V1 migration to execute");

        // Auxiliary table in test schema solely to test multi-write transaction commit/rollback
        try (Connection conn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE it_tx_probe (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        marker VARCHAR(100) NOT NULL
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);
        }

        ServerConfig runtimeConfig = ServerConfig.fromSources(
                Map.of(
                        "IAMS_DB_URL", dbUrl,
                        "IAMS_DB_USER", runtimeUser,
                        "IAMS_DB_PASSWORD", runtimePassword
                ),
                new Properties(),
                new Properties()
        );
        runtimeDbManager = DatabaseManager.initialize(runtimeConfig);
        runtimeTxManager = new TransactionManager(runtimeDbManager.getDataSource());
        auditWriter = new JdbcAuditWriter();
    }

    @AfterAll
    static void tearDown() throws SQLException {
        if (runtimeDbManager != null) {
            runtimeDbManager.close();
        }
        if (migrationPassword != null) {
            try (Connection conn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
                 Statement stmt = conn.createStatement()) {
                if (conn.getCatalog() != null && conn.getCatalog().endsWith("_test")) {
                    stmt.execute("DROP TABLE IF EXISTS it_tx_probe");
                }
            }
        }
    }

    @Test
    @Order(1)
    void schemaUsesInnoDbUtf8AndTriggersExist() throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT ENGINE, TABLE_COLLATION
                    FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'audit_log'
                    """);
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("InnoDB", rs.getString("ENGINE"));
                assertEquals("utf8mb4_unicode_ci", rs.getString("TABLE_COLLATION"));
            }

            try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
                 PreparedStatement ps = migConn.prepareStatement("""
                    SELECT TRIGGER_NAME
                    FROM information_schema.TRIGGERS
                    WHERE EVENT_OBJECT_SCHEMA = DATABASE() AND EVENT_OBJECT_TABLE = 'audit_log'
                    ORDER BY TRIGGER_NAME
                    """);
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("trg_audit_log_prevent_delete", rs.getString(1));
                assertTrue(rs.next());
                assertEquals("trg_audit_log_prevent_update", rs.getString(1));
            }
        }
    }

    @Test
    @Order(2)
    void readinessEndpointReturnsUpWithRealMySqlAndDownWithBadCredentials() throws Exception {
        DatabaseManager.ReadinessResult readiness = runtimeDbManager.checkReadiness();
        assertTrue(readiness.ready());
        assertEquals(HealthStatus.UP, readiness.checks().get("database").status());
        assertEquals(HealthStatus.UP, readiness.checks().get("migrations").status());

        ServletContext ctx = ServletTestHarness.stubServletContext();
        ctx.setAttribute(AppBootstrapListener.CONFIG_ATTR,
                ServerConfig.fromSources(Map.of(), new Properties(), new Properties()));
        ctx.setAttribute(AppBootstrapListener.DB_MANAGER_ATTR, runtimeDbManager);

        ReadyHealthServlet servlet = new ReadyHealthServlet();
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "GET", "/api/v1/health/ready", null, false, "127.0.0.1", "localhost", Map.of(), ctx);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();
        new RequestCorrelationFilter().doFilter(req, res.response(), servlet::service);

        assertEquals(200, res.status());
        ReadyHealthResponse body = JsonCodec.mapper().readValue(res.body(), ReadyHealthResponse.class);
        assertEquals(HealthStatus.UP, body.status());
        assertEquals(HealthStatus.UP, body.checks().get("migrations").status());

        // Verify failure mode does not expose credentials or SQL
        ServerConfig badConfig = ServerConfig.fromSources(
                Map.of(
                        "IAMS_DB_URL", dbUrl,
                        "IAMS_DB_USER", runtimeUser,
                        "IAMS_DB_PASSWORD", "wrong-secret-password"
                ),
                new Properties(),
                new Properties()
        );
        try (DatabaseManager badDb = DatabaseManager.initialize(badConfig)) {
            DatabaseManager.ReadinessResult failed = badDb.checkReadiness();
            assertFalse(failed.ready());
            assertEquals(HealthStatus.DOWN, failed.checks().get("database").status());
            assertFalse(failed.checks().get("database").message().contains("wrong-secret-password"));
        }
    }

    @Test
    @Order(3)
    void auditInsertionPersistsUtcTimestampNullableActorsAndJsonSummaries() throws Exception {
        Instant expectedUtc = Instant.parse("2026-12-04T19:45:12.654321Z").truncatedTo(ChronoUnit.MICROS);
        String requestId = "req-" + UUID.randomUUID();

        AuditEvent event = AuditEvent.builder()
                .occurredAt(expectedUtc)
                .actorType("SYSTEM")
                .actingUserId(null)
                .institutionalPersonId(null)
                .category(AuditCategory.SYSTEM)
                .actionType("INFRASTRUCTURE_BOOT")
                .targetEntityType("SERVER")
                .targetEntityId("iams-server-1")
                .beforeSummary(Map.of("state", "STOPPED", "count", 0))
                .afterSummary(Map.of("state", "RUNNING", "count", 1))
                .reason("M00 verification insert")
                .requestId(requestId)
                .build();

        runtimeTxManager.executeVoid(conn -> auditWriter.append(conn, event));

        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT occurred_at_utc, actor_type, acting_user_id, institutional_person_id,
                            event_category, action_type, target_entity_type, target_entity_id,
                            before_summary, after_summary, reason, request_id
                     FROM audit_log
                     WHERE request_id = ?
                     """)) {
            ps.setString(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                Timestamp ts = rs.getTimestamp("occurred_at_utc", UTC_CAL);
                assertEquals(expectedUtc, ts.toInstant().truncatedTo(ChronoUnit.MICROS));
                assertEquals("SYSTEM", rs.getString("actor_type"));
                assertNull(rs.getObject("acting_user_id"));
                assertNull(rs.getString("institutional_person_id"));
                assertEquals("SYSTEM", rs.getString("event_category"));
                assertEquals("INFRASTRUCTURE_BOOT", rs.getString("action_type"));
                assertEquals("SERVER", rs.getString("target_entity_type"));
                assertEquals("iams-server-1", rs.getString("target_entity_id"));
                assertTrue(rs.getString("before_summary").contains("\"STOPPED\""));
                assertTrue(rs.getString("after_summary").contains("\"RUNNING\""));
                assertEquals("M00 verification insert", rs.getString("reason"));
                assertEquals(requestId, rs.getString("request_id"));
            }
        }
    }

    @Test
    @Order(4)
    void transactionParticipationCommitsAndRollsBackAtomically() throws Exception {
        String committedMarker = "commit-" + UUID.randomUUID();
        String committedReqId = "req-" + UUID.randomUUID();

        runtimeTxManager.executeVoid(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO it_tx_probe (marker) VALUES (?)")) {
                ps.setString(1, committedMarker);
                ps.executeUpdate();
            }
            auditWriter.append(conn, AuditEvent.builder()
                    .actorType("USER")
                    .actingUserId(42L)
                    .institutionalPersonId("DBU-EMP-0042")
                    .category(AuditCategory.BUSINESS)
                    .actionType("TX_COMMIT_PROBE")
                    .targetEntityType("PROBE")
                    .targetEntityId(committedMarker)
                    .afterSummary(Map.of("marker", committedMarker))
                    .requestId(committedReqId)
                    .build());
        });

        assertEquals(1, countProbeRows(committedMarker));
        assertEquals(1, countAuditRows(committedReqId));

        String rolledBackMarker = "rollback-" + UUID.randomUUID();
        String rolledBackReqId = "req-" + UUID.randomUUID();

        assertThrows(IllegalStateException.class, () -> runtimeTxManager.executeVoid(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO it_tx_probe (marker) VALUES (?)")) {
                ps.setString(1, rolledBackMarker);
                ps.executeUpdate();
            }
            auditWriter.append(conn, AuditEvent.builder()
                    .actorType("USER")
                    .actingUserId(42L)
                    .institutionalPersonId("DBU-EMP-0042")
                    .category(AuditCategory.BUSINESS)
                    .actionType("TX_ROLLBACK_PROBE")
                    .targetEntityType("PROBE")
                    .targetEntityId(rolledBackMarker)
                    .afterSummary(Map.of("marker", rolledBackMarker))
                    .requestId(rolledBackReqId)
                    .build());
            throw new IllegalStateException("Forced business failure to test atomic rollback");
        }));

        assertEquals(0, countProbeRows(rolledBackMarker));
        assertEquals(0, countAuditRows(rolledBackReqId));
    }

    @Test
    @Order(5)
    void appendOnlyTriggersAndRuntimePrivilegesRejectUpdateAndDelete() throws SQLException {
        // Even with the privileged migration account, triggers block UPDATE and DELETE
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             Statement stmt = migConn.createStatement()) {
            SQLException updateEx = assertThrows(SQLException.class,
                    () -> stmt.executeUpdate("UPDATE audit_log SET reason = 'tampered'"));
            assertEquals("45000", updateEx.getSQLState());
            assertTrue(updateEx.getMessage().contains("append-only"));

            SQLException deleteEx = assertThrows(SQLException.class,
                    () -> stmt.executeUpdate("DELETE FROM audit_log"));
            assertEquals("45000", deleteEx.getSQLState());
            assertTrue(deleteEx.getMessage().contains("append-only"));
        }

        // Runtime account also lacks UPDATE, DELETE, and DDL privileges on audit_log
        try (Connection rtConn = runtimeDbManager.getConnection();
             Statement stmt = rtConn.createStatement()) {
            assertThrows(SQLException.class,
                    () -> stmt.executeUpdate("UPDATE audit_log SET reason = 'tampered'"));
            assertThrows(SQLException.class,
                    () -> stmt.executeUpdate("DELETE FROM audit_log"));
            assertThrows(SQLException.class,
                    () -> stmt.execute("DROP TRIGGER trg_audit_log_prevent_delete"));
        }
    }

    @Test
    @Order(6)
    void readinessReportsDownWhenMigrationsArePendingWithoutModifyingSchema(@TempDir Path tempMigrations) throws Exception {
        // Copy V1 and add an unapplied V2 migration in an isolated directory
        Path v1Source = Path.of("src/main/resources/db/migration/V1__init_infrastructure.sql");
        if (!Files.isRegularFile(v1Source)) {
            v1Source = Path.of("iams-server/src/main/resources/db/migration/V1__init_infrastructure.sql");
        }
        Files.copy(v1Source, tempMigrations.resolve("V1__init_infrastructure.sql"));
        Files.writeString(tempMigrations.resolve("V2__pending_probe.sql"),
                "CREATE TABLE it_should_not_exist (id BIGINT NOT NULL PRIMARY KEY) ENGINE=InnoDB;");

        DatabaseManager pendingDbManager = DatabaseManager.fromDataSource(
                (HikariDataSource) runtimeDbManager.getDataSource(),
                "filesystem:" + tempMigrations.toAbsolutePath()
        );

        int historyCountBefore;
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM flyway_schema_history");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            historyCountBefore = rs.getInt(1);
            assertTrue(historyCountBefore >= 1);
        }

        DatabaseManager.ReadinessResult readiness = pendingDbManager.checkReadiness();
        assertFalse(readiness.ready());
        assertEquals(HealthStatus.UP, readiness.checks().get("database").status());
        assertEquals(HealthStatus.DOWN, readiness.checks().get("migrations").status());
        String migMsg = readiness.checks().get("migrations").message();
        assertFalse(migMsg.contains("V2__pending_probe"));
        assertFalse(migMsg.contains("it_should_not_exist"));

        // Verify ReadyHealthServlet returns HTTP 503 with safe response body
        ServletContext ctx = ServletTestHarness.stubServletContext();
        ctx.setAttribute(AppBootstrapListener.CONFIG_ATTR,
                ServerConfig.fromSources(Map.of(), new Properties(), new Properties()));
        ctx.setAttribute(AppBootstrapListener.DB_MANAGER_ATTR, pendingDbManager);

        ReadyHealthServlet servlet = new ReadyHealthServlet();
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "GET", "/api/v1/health/ready", null, false, "127.0.0.1", "localhost", Map.of(), ctx);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();
        new RequestCorrelationFilter().doFilter(req, res.response(), servlet::service);

        assertEquals(503, res.status());
        ReadyHealthResponse body = JsonCodec.mapper().readValue(res.body(), ReadyHealthResponse.class);
        assertEquals(HealthStatus.DOWN, body.status());
        assertEquals(HealthStatus.DOWN, body.checks().get("migrations").status());
        assertFalse(res.body().contains("V2__pending_probe"));
        assertFalse(res.body().contains(runtimePassword));
        assertFalse(res.body().contains("jdbc:"));

        // Readiness check must NOT have executed V2 or modified flyway_schema_history
        try (Connection conn = runtimeDbManager.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT COUNT(*) FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'it_should_not_exist'
                    """);
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM flyway_schema_history");
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(historyCountBefore, rs.getInt(1));
            }
        }
    }

    @Test
    @Order(7)
    void readinessReportsDownForFailedAndMissingMigrationHistory() throws Exception {
        // 1. Failed migration entry in isolated test schema
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             PreparedStatement ps = migConn.prepareStatement("""
                     INSERT INTO flyway_schema_history
                     (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success)
                     VALUES (99, '99', 'failed probe', 'SQL', 'V99__failed.sql', 0, 'iams_migrator', 1, 0)
                     """)) {
            ps.executeUpdate();
        }
        try {
            DatabaseManager.ReadinessResult failedResult = runtimeDbManager.checkReadiness();
            assertFalse(failedResult.ready());
            assertEquals(HealthStatus.UP, failedResult.checks().get("database").status());
            assertEquals(HealthStatus.DOWN, failedResult.checks().get("migrations").status());
        } finally {
            try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
                 Statement stmt = migConn.createStatement()) {
                stmt.executeUpdate("DELETE FROM flyway_schema_history WHERE installed_rank = 99");
            }
        }

        // Confirm UP again before testing missing history table
        assertTrue(runtimeDbManager.checkReadiness().ready());

        // 2. Missing flyway_schema_history in isolated test schema
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             Statement stmt = migConn.createStatement()) {
            if (migConn.getCatalog() == null || !migConn.getCatalog().endsWith("_test")) {
                throw new IllegalStateException("Refusing to drop tables outside *_test schema");
            }
            stmt.execute("DROP TABLE flyway_schema_history");
        }

        DatabaseManager.ReadinessResult missingResult = runtimeDbManager.checkReadiness();
        assertFalse(missingResult.ready());
        assertEquals(HealthStatus.UP, missingResult.checks().get("database").status());
        assertEquals(HealthStatus.DOWN, missingResult.checks().get("migrations").status());

        // Verify readiness did not create flyway_schema_history
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT COUNT(*) FROM information_schema.TABLES
                     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'flyway_schema_history'
                     """);
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertEquals(0, rs.getInt(1));
        }

        // Restore isolated test schema cleanly via MigrationRunner
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword)) {
            dropAllTablesInTestCatalog(migConn);
        }
        MigrationRunner.migrate(dbUrl, migrationUser, migrationPassword);
        assertTrue(runtimeDbManager.checkReadiness().ready());
    }

    private static void dropAllTablesInTestCatalog(Connection conn) throws SQLException {
        String catalog = conn.getCatalog();
        if (catalog == null || !catalog.endsWith("_test")) {
            throw new IllegalStateException("Refusing to reset non-test catalog: " + catalog);
        }
        List<String> tables = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT TABLE_NAME
                FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'
                ORDER BY TABLE_NAME
                """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
        }
        if (tables.isEmpty()) {
            return;
        }
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("SET FOREIGN_KEY_CHECKS = 0");
            try {
                for (String table : tables) {
                    stmt.execute("DROP TABLE IF EXISTS `" + table.replace("`", "``") + "`");
                }
            } finally {
                stmt.execute("SET FOREIGN_KEY_CHECKS = 1");
            }
        }
    }

    private static int countProbeRows(String marker) throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM it_tx_probe WHERE marker = ?")) {
            ps.setString(1, marker);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                return rs.getInt(1);
            }
        }
    }

    private static int countAuditRows(String requestId) throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM audit_log WHERE request_id = ?")) {
            ps.setString(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                return rs.getInt(1);
            }
        }
    }

    private static String resolveSetting(String envKey, String sysPropKey, String fallback) {
        String envVal = System.getenv(envKey);
        if (envVal != null && !envVal.isBlank()) {
            return envVal.trim();
        }
        String propVal = System.getProperty(sysPropKey);
        if (propVal != null && !propVal.isBlank()) {
            return propVal.trim();
        }
        return fallback;
    }
}
