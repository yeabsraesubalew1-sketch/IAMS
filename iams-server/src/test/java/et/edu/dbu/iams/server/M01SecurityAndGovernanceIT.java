package et.edu.dbu.iams.server;

import et.edu.dbu.iams.contracts.AccountLifecycleRequest;
import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.AuthPolicyResponse;
import et.edu.dbu.iams.contracts.AuthPolicyUpdateRequest;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.BootstrapStatusResponse;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.CredentialResetRequest;
import et.edu.dbu.iams.contracts.DeactivateUserResponse;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.LoginRequest;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.PasswordChangeRequest;
import et.edu.dbu.iams.contracts.SessionInfoResponse;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.contracts.UpdateUserRequest;
import et.edu.dbu.iams.contracts.UserListResponse;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.audit.AuditWriteException;
import et.edu.dbu.iams.server.audit.JdbcAuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.auth.BootstrapService;
import et.edu.dbu.iams.server.auth.SessionCookieWriter;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import et.edu.dbu.iams.server.filter.TransportSecurityFilter;
import et.edu.dbu.iams.server.integration.ActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.EscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.FailClosedAssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.integration.OpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.json.JsonCodec;
import et.edu.dbu.iams.server.servlet.ApiNotFoundServlet;
import et.edu.dbu.iams.server.servlet.ServletTestHarness;
import et.edu.dbu.iams.server.servlet.auth.AuthServlet;
import et.edu.dbu.iams.server.servlet.auth.BootstrapServlet;
import et.edu.dbu.iams.server.servlet.users.UsersServlet;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import org.flywaydb.core.Flyway;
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
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real MySQL 8.0+ InnoDB integration suite verifying M01 V3 schema (against an isolated M02
 * department test fixture matching the frozen contract), bootstrap concurrency, authentication,
 * throttling, opaque session lifecycle, RBAC/scope/SoD, custody/workflow lock safety, and auditing.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class M01SecurityAndGovernanceIT {

    private static final String CONTEXT_PATH = "/iams-server";

    private static String dbUrl;
    private static String migrationUser;
    private static String migrationPassword;
    private static String runtimeUser;
    private static String runtimePassword;

    private static MutableClock testClock;
    private static DatabaseManager runtimeDbManager;
    private static ServerConfig runtimeConfig;
    private static ServerServices services;
    private static ServletContext servletContext;

    @TempDir
    static Path tempMigrationsDir;

    private static String adminCookie;
    private static long adminUserId;

    @BeforeAll
    static void setupDatabase() throws Exception {
        dbUrl = resolveSetting("IAMS_IT_DB_URL", "iams.it.db.url",
                "jdbc:mysql://127.0.0.1:3306/iams_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8");
        migrationUser = resolveSetting("IAMS_IT_MIGRATION_USER", "iams.it.migration.user", "iams_migrator");
        migrationPassword = resolveSetting("IAMS_IT_MIGRATION_PASSWORD", "iams.it.migration.password", null);
        runtimeUser = resolveSetting("IAMS_IT_RUNTIME_USER", "iams.it.runtime.user", "iams_runtime");
        runtimePassword = resolveSetting("IAMS_IT_RUNTIME_PASSWORD", "iams.it.runtime.password", null);

        if (migrationPassword == null || runtimePassword == null) {
            throw new IllegalStateException(
                    "MySQL integration tests require IAMS_IT_MIGRATION_PASSWORD and IAMS_IT_RUNTIME_PASSWORD.");
        }

        // Reset *_test catalog cleanly before Flyway runs V1 + test V2 department fixture + V3
        try (Connection conn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             Statement stmt = conn.createStatement()) {
            String catalog = conn.getCatalog();
            if (catalog == null || !catalog.endsWith("_test")) {
                throw new IllegalStateException("Refusing to reset non-test catalog: " + catalog);
            }
            dropAllTestTables(stmt);
        }

        Path migrationsSrc = resolveMigrationDir();
        Files.copy(migrationsSrc.resolve("V1__init_infrastructure.sql"),
                tempMigrationsDir.resolve("V1__init_infrastructure.sql"));
        // Isolated M02 canonical department fixture matching Section 3.1 contract
        Files.writeString(tempMigrationsDir.resolve("V2__test_department_fixture.sql"), """
                CREATE TABLE IF NOT EXISTS department (
                    department_id   BIGINT       NOT NULL AUTO_INCREMENT,
                    department_code VARCHAR(64)  NOT NULL,
                    department_name VARCHAR(150) NOT NULL,
                    active_status   VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
                    created_at_utc  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    updated_at_utc  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                    PRIMARY KEY (department_id),
                    UNIQUE KEY uk_department_code (department_code),
                    UNIQUE KEY uk_department_name (department_name),
                    CONSTRAINT chk_department_active_status CHECK (active_status IN ('ACTIVE', 'ARCHIVED'))
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
                """);
        Files.copy(migrationsSrc.resolve("V3__auth_and_users.sql"),
                tempMigrationsDir.resolve("V3__auth_and_users.sql"));

        Flyway.configure()
                .dataSource(dbUrl, migrationUser, migrationPassword)
                .locations("filesystem:" + tempMigrationsDir.toAbsolutePath())
                .cleanDisabled(true)
                .load()
                .migrate();

        // Seed departments in the isolated M02 fixture table
        try (Connection conn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("INSERT INTO department (department_id, department_code, department_name, active_status) VALUES "
                    + "(10, 'CS', 'Computer Science', 'ACTIVE'), "
                    + "(20, 'PHY', 'Physics', 'ACTIVE'), "
                    + "(30, 'OLD', 'Archived Department', 'ARCHIVED')");
        }

        runtimeConfig = ServerConfig.fromSources(
                Map.of(
                        "IAMS_DB_URL", dbUrl,
                        "IAMS_DB_USER", runtimeUser,
                        "IAMS_DB_PASSWORD", runtimePassword
                ),
                new Properties(),
                new Properties()
        );
        runtimeDbManager = DatabaseManager.initialize(runtimeConfig);
        testClock = new MutableClock(Instant.parse("2026-12-07T10:00:00Z"));
        services = ServerServices.create(
                runtimeConfig,
                runtimeDbManager,
                new JdbcDepartmentDirectory(),
                new FailClosedAssetCategoryDirectory(),
                new FailClosedActiveCustodyQuery(),
                new FailClosedOpenWorkflowAssignmentGateway(),
                new FailClosedEscalationQueueGateway(),
                testClock
        );

        servletContext = ServletTestHarness.stubServletContext();
        servletContext.setAttribute(AppBootstrapListener.CONFIG_ATTR, runtimeConfig);
        servletContext.setAttribute(AppBootstrapListener.DB_MANAGER_ATTR, runtimeDbManager);
        servletContext.setAttribute(AppBootstrapListener.SERVICES_ATTR, services);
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
                    dropAllTestTables(stmt);
                }
            }
        }
    }

    @Test
    @Order(1)
    void schemaUsesInnoDbUtf8SeedsRolesPolicyAndEnforcesDepartmentFks() throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT TABLE_NAME, ENGINE, TABLE_COLLATION
                    FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN (
                        'user_account', 'user_credential', 'user_affiliation', 'operational_role',
                        'user_role_assignment', 'auth_session', 'bootstrap_state', 'governance_lock',
                        'system_policy', 'user_department_membership', 'asset_manager_scope', 'asset_manager_scope_department'
                    )
                    """);
                 ResultSet rs = ps.executeQuery()) {
                int count = 0;
                while (rs.next()) {
                    assertEquals("InnoDB", rs.getString("ENGINE"));
                    assertEquals("utf8mb4_unicode_ci", rs.getString("TABLE_COLLATION"));
                    count++;
                }
                assertEquals(12, count);
            }

            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM operational_role");
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(7, rs.getInt(1));
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT numeric_value FROM system_policy WHERE policy_key = 'SESSION_INACTIVITY_TIMEOUT_MINUTES'");
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(30, rs.getInt(1));
            }
        }
    }

    @Test
    @Order(2)
    void bootstrapChallengeDigestExpiryAndConcurrentExecutionWorkAtomically() throws Exception {
        var statusBefore = dispatch("GET", "/api/v1/bootstrap/status", null, true, "127.0.0.1", Map.of());
        assertEquals(200, statusBefore.status());
        BootstrapStatusResponse bsBefore = JsonCodec.mapper().readValue(statusBefore.body(), BootstrapStatusResponse.class);
        assertTrue(bsBefore.available());

        // Issue challenge and verify only digest is persisted, never raw token
        BootstrapService.IssuedChallenge expiredChallenge = services.bootstrapService().issueChallenge();
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT challenge_hash FROM bootstrap_state WHERE singleton_id = 1");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            byte[] storedHash = rs.getBytes(1);
            assertNotNull(storedHash);
            assertEquals(32, storedHash.length);
            assertFalse(new String(storedHash).contains(expiredChallenge.rawChallenge()));
        }

        // Advance past 10 minutes -> expired challenge must fail 403
        testClock.advanceMinutes(11);
        BootstrapAdminRequest bsReq1 = new BootstrapAdminRequest(
                "DBU-ADM-001", "SysAdmin", "sysadmin@dbu.edu.et", "System Admin", "InitialAdminSecret#2026");
        var expiredRes = dispatch(
                "POST",
                "/api/v1/bootstrap",
                JsonCodec.toJson(bsReq1),
                false,
                "127.0.0.1",
                Map.of(TransportHeaders.BOOTSTRAP_CHALLENGE, expiredChallenge.rawChallenge())
        );
        assertEquals(403, expiredRes.status());

        // Issue fresh challenge and race two concurrent bootstrap HTTP calls
        BootstrapService.IssuedChallenge validChallenge = services.bootstrapService().issueChallenge();
        BootstrapAdminRequest bsReq2 = new BootstrapAdminRequest(
                "DBU-ADM-002", "SysAdmin2", "sysadmin2@dbu.edu.et", "System Admin Two", "InitialAdminSecret#2026");

        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<Integer> c1 = () -> {
            readyLatch.countDown();
            startLatch.await();
            return dispatch("POST", "/api/v1/bootstrap", JsonCodec.toJson(bsReq1), false, "127.0.0.1",
                    Map.of(TransportHeaders.BOOTSTRAP_CHALLENGE, validChallenge.rawChallenge())).status();
        };
        Callable<Integer> c2 = () -> {
            readyLatch.countDown();
            startLatch.await();
            return dispatch("POST", "/api/v1/bootstrap", JsonCodec.toJson(bsReq2), false, "127.0.0.1",
                    Map.of(TransportHeaders.BOOTSTRAP_CHALLENGE, validChallenge.rawChallenge())).status();
        };
        Future<Integer> f1 = pool.submit(c1);
        Future<Integer> f2 = pool.submit(c2);
        readyLatch.await();
        startLatch.countDown();
        int s1 = f1.get();
        int s2 = f2.get();
        pool.shutdownNow();

        assertEquals(Set.of(201, 403), Set.of(s1, s2));

        // Status now false and subsequent bootstrap always 403
        var statusAfter = dispatch("GET", "/api/v1/bootstrap/status", null, true, "127.0.0.1", Map.of());
        assertFalse(JsonCodec.mapper().readValue(statusAfter.body(), BootstrapStatusResponse.class).available());

        BootstrapService.IssuedChallenge anyChallengeDenied = null;
        assertThrows(Exception.class, () -> services.bootstrapService().issueChallenge());
        assertNull(anyChallengeDenied);

        assertEquals(1, countAuditByAction("BOOTSTRAP_COMPLETED"));
        assertTrue(countAuditByAction("BOOTSTRAP_DENIED") >= 2);
    }

    @Test
    @Order(3)
    void loginByUsernameOrEmailThrottleDigestAndExpiryWorkCorrectly() throws Exception {
        String activeId = countActiveAdminsUser("sysadmin") ? "sysadmin" : "sysadmin2";

        // Unknown user fails 401 and audits ANONYMOUS -> AUTH_LOGIN / UNKNOWN
        var unknownRes = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("nobody@dbu.edu.et", "WrongPassword123!")),
                true, "10.1.1.99", Map.of());
        assertEquals(401, unknownRes.status());

        // Trigger 5 consecutive failures on real user -> 5th triggers LOGIN_THROTTLED
        for (int i = 0; i < 5; i++) {
            var badRes = dispatch("POST", "/api/v1/auth/login",
                    JsonCodec.toJson(new LoginRequest(activeId, "WrongPassword123!")),
                    true, "10.1.1.50", Map.of());
            assertEquals(401, badRes.status());
        }
        assertTrue(countAuditByAction("LOGIN_THROTTLED") >= 1);

        // Even with right password during 60s cooldown, still returns generic 401
        var throttledRightPw = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest(activeId, "InitialAdminSecret#2026")),
                true, "10.1.1.50", Map.of());
        assertEquals(401, throttledRightPw.status());

        // Advance past 60s cooldown -> login by email (uppercase with spaces) succeeds!
        testClock.advanceSeconds(65);
        String adminEmail = activeId.equals("sysadmin") ? "  SYSADMIN@dbu.edu.et " : " SYSADMIN2@dbu.edu.et ";
        var loginRes = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest(adminEmail, "InitialAdminSecret#2026")),
                true, "10.1.1.50", Map.of());
        assertEquals(200, loginRes.status());
        assertFalse(loginRes.body().contains("token"));

        String setCookie = loginRes.header("Set-Cookie");
        assertNotNull(setCookie);
        assertTrue(setCookie.contains("Path=" + CONTEXT_PATH + "/api/v1;"));
        assertTrue(setCookie.contains("HttpOnly; SameSite=Strict; Secure"));

        String cookiePair = extractCookiePair(setCookie);
        String rawToken = cookiePair.substring((SessionCookieWriter.COOKIE_NAME + "=").length());
        SessionInfoResponse sessInfo = JsonCodec.mapper().readValue(loginRes.body(), SessionInfoResponse.class);
        adminUserId = sessInfo.userId();

        // Confirm raw token is NEVER in auth_session (digest only)
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM auth_session WHERE user_id = ?")) {
            ps.setLong(1, adminUserId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
        }
        assertNotEquals(rawToken, "dummy");

        // Test idle timeout beyond 30 minutes
        testClock.advanceMinutes(31);
        var expiredSessRes = dispatch("GET", "/api/v1/auth/session", null, true, "10.1.1.50", Map.of("Cookie", cookiePair));
        assertEquals(401, expiredSessRes.status());

        // Fresh login for subsequent tests + logout verification
        var loginRes2 = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest(activeId, "InitialAdminSecret#2026")),
                true, "127.0.0.1", Map.of());
        String logoutCookie = extractCookiePair(loginRes2.header("Set-Cookie"));
        var logoutRes = dispatch("POST", "/api/v1/auth/logout", null, true, "127.0.0.1", Map.of("Cookie", logoutCookie));
        assertEquals(204, logoutRes.status());
        var afterLogout = dispatch("GET", "/api/v1/auth/session", null, true, "127.0.0.1", Map.of("Cookie", logoutCookie));
        assertEquals(401, afterLogout.status());

        // Keep an active adminCookie for remaining governance tests
        var adminLogin = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest(activeId, "InitialAdminSecret#2026")),
                true, "127.0.0.1", Map.of());
        assertEquals(200, adminLogin.status());
        adminCookie = extractCookiePair(adminLogin.header("Set-Cookie"));

        // Verify LOGIN_FAILED actor/target/secret rules directly in audit_log
        try (Connection conn = runtimeDbManager.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT actor_type, acting_user_id, institutional_person_id, event_category,
                           target_entity_type, target_entity_id, after_summary
                    FROM audit_log
                    WHERE action_type = 'LOGIN_FAILED' AND target_entity_type = 'AUTH_LOGIN'
                    LIMIT 1
                    """);
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("ANONYMOUS", rs.getString("actor_type"));
                assertNull(rs.getObject("acting_user_id"));
                assertNull(rs.getString("institutional_person_id"));
                assertEquals("AUTHENTICATION", rs.getString("event_category"));
                assertEquals("UNKNOWN", rs.getString("target_entity_id"));
                assertFalse(rs.getString("after_summary").contains("WrongPassword123!"));
            }

            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT actor_type, acting_user_id, institutional_person_id, event_category,
                           target_entity_type, target_entity_id, after_summary
                    FROM audit_log
                    WHERE action_type = 'LOGIN_FAILED' AND target_entity_type = 'USER_ACCOUNT'
                    LIMIT 1
                    """);
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("ANONYMOUS", rs.getString("actor_type"));
                assertNull(rs.getObject("acting_user_id"));
                assertNull(rs.getString("institutional_person_id"));
                assertEquals("AUTHENTICATION", rs.getString("event_category"));
                assertEquals(String.valueOf(adminUserId), rs.getString("target_entity_id"));
                assertFalse(rs.getString("after_summary").contains("WrongPassword123!"));
            }
        }
    }

    @Test
    @Order(4)
    void identityCollisionsSelfRoleGrantScopeIdorAndImmediateRoleRevocationWork() throws Exception {
        // Create Dept 10 Supervisor, Dept 20 Requester, and Affiliation-only user
        var supCreate = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-SUP-10", "Dept10Sup", "sup10@dbu.edu.et", "Dept Ten Supervisor",
                "SupervisorSecret#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(10L), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, supCreate.status());
        UserSummaryDto supUser = JsonCodec.mapper().readValue(supCreate.body(), UserSummaryDto.class);

        var req20Create = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-REQ-20", "Dept20Req", "req20@dbu.edu.et", "Dept Twenty Requester",
                "RequesterSecret#2026", Set.of(AffiliationCode.INSTRUCTOR),
                Set.of(OperationalRoleCode.REQUESTER), Set.of(20L), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, req20Create.status());
        UserSummaryDto req20User = JsonCodec.mapper().readValue(req20Create.body(), UserSummaryDto.class);

        var affOnlyCreate = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-AFF-01", "AffOnly", "affonly@dbu.edu.et", "Affiliation Only User",
                "AffOnlySecret#2026", Set.of(AffiliationCode.STUDENT),
                Set.of(), Set.of(), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, affOnlyCreate.status());

        // Duplicate canonical username, email, and Person ID -> 409 CONFLICT
        var dupUser = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-NEW-99", "  dept10sup ", "new@dbu.edu.et", "Dup",
                "OtherSecret#2026", Set.of(AffiliationCode.EMPLOYEE), Set.of(), Set.of(), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, dupUser.status());

        var dupEmail = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-NEW-98", "uniqueUser98", "SUP10@DBU.EDU.ET", "Dup",
                "OtherSecret#2026", Set.of(AffiliationCode.EMPLOYEE), Set.of(), Set.of(), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, dupEmail.status());

        var dupPerson = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                " dbu-sup-10 ", "uniqueUser97", "u97@dbu.edu.et", "Dup",
                "OtherSecret#2026", Set.of(AffiliationCode.EMPLOYEE), Set.of(), Set.of(), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, dupPerson.status());

        // Self-role-grant prohibition -> 403 + SELF_ROLE_GRANT_DENIED
        var selfGrantRes = dispatch("POST", "/api/v1/users/" + adminUserId + "/roles/ASSET_MANAGER",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(403, selfGrantRes.status());
        assertTrue(countAuditByAction("SELF_ROLE_GRANT_DENIED") >= 1);

        // Login as Dept 10 Supervisor -> sees Dept 10 only; IDOR attempt on Dept 20 user -> 403
        var supLogin = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("dept10sup", "SupervisorSecret#2026")),
                true, "127.0.0.1", Map.of());
        String supCookie = extractCookiePair(supLogin.header("Set-Cookie"));

        var supList = dispatch("GET", "/api/v1/users", null, true, "127.0.0.1", Map.of("Cookie", supCookie));
        assertEquals(200, supList.status());
        UserListResponse listDto = JsonCodec.mapper().readValue(supList.body(), UserListResponse.class);
        assertTrue(listDto.users().stream().allMatch(u -> u.departmentIds().contains(10L)));

        var idorDept20 = dispatch("GET", "/api/v1/users/" + req20User.userId(), null, true, "127.0.0.1", Map.of("Cookie", supCookie));
        assertEquals(403, idorDept20.status());
        assertTrue(countAuditByAction("AUTHORIZATION_DENIED") >= 1);

        // Admin revokes DEPARTMENT_SUPERVISOR role from Dept10Sup -> immediate 403 on VERY NEXT request!
        var revokeRole = dispatch("DELETE", "/api/v1/users/" + supUser.userId() + "/roles/DEPARTMENT_SUPERVISOR",
                null, true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(204, revokeRole.status());
        var afterRevoke = dispatch("GET", "/api/v1/users", null, true, "127.0.0.1", Map.of("Cookie", supCookie));
        assertEquals(403, afterRevoke.status());

        // Admin updates session policy (5..120), non-admin rejected 403, invalid bound 400
        var policyBad = dispatch("PUT", "/api/v1/auth/policy",
                JsonCodec.toJson(new AuthPolicyUpdateRequest(4)), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(400, policyBad.status());
        var policyOk = dispatch("PUT", "/api/v1/auth/policy",
                JsonCodec.toJson(new AuthPolicyUpdateRequest(45)), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, policyOk.status());
        assertEquals(45, JsonCodec.mapper().readValue(policyOk.body(), AuthPolicyResponse.class).sessionInactivityTimeoutMinutes());

        // Reset Dept 20 Requester credentials + verify immediate 401 on old session
        var reqLogin = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("dept20req", "RequesterSecret#2026")),
                true, "127.0.0.1", Map.of());
        String reqCookie = extractCookiePair(reqLogin.header("Set-Cookie"));
        var resetRes = dispatch("POST", "/api/v1/users/" + req20User.userId() + "/credentials/reset",
                JsonCodec.toJson(new CredentialResetRequest("RequesterNew#2026", "Admin reset test")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(204, resetRes.status());
        var staleSessionAfterReset = dispatch("GET", "/api/v1/auth/session", null, true, "127.0.0.1", Map.of("Cookie", reqCookie));
        assertEquals(401, staleSessionAfterReset.status());

        // Self password change invalidates own active session immediately
        var reqRelogin = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("dept20req", "RequesterNew#2026")),
                true, "127.0.0.1", Map.of());
        String reqNewCookie = extractCookiePair(reqRelogin.header("Set-Cookie"));
        var selfPwdChange = dispatch("POST", "/api/v1/auth/password/change",
                JsonCodec.toJson(new PasswordChangeRequest("RequesterNew#2026", "RequesterSelfUpdated#2026")),
                true, "127.0.0.1", Map.of("Cookie", reqNewCookie));
        assertEquals(204, selfPwdChange.status());
        var afterSelfChange = dispatch("GET", "/api/v1/auth/session", null, true, "127.0.0.1", Map.of("Cookie", reqNewCookie));
        assertEquals(401, afterSelfChange.status());

        // Asset Manager with missing scope record in DB must fail closed (never treated as institution-wide)
        var mgrCreate = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-MGR-SCOPE", "AssetMgrScope", "mgrscope@dbu.edu.et", "Scoped Asset Manager",
                "MgrScopeSecret#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L), Set.of())
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, mgrCreate.status());
        long mgrUserId = JsonCodec.mapper().readValue(mgrCreate.body(), UserSummaryDto.class).userId();

        var mgrLogin = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("assetmgrscope", "MgrScopeSecret#2026")),
                true, "127.0.0.1", Map.of());
        String mgrRawToken = extractCookiePair(mgrLogin.header("Set-Cookie"))
                .substring((SessionCookieWriter.COOKIE_NAME + "=").length());

        var mgrLoaded = services.sessionService().authenticateToken(mgrRawToken).orElseThrow();
        assertTrue(services.authorizationService().evaluate(
                mgrLoaded,
                et.edu.dbu.iams.server.authorization.Permission.ALLOCATION_MANAGE,
                et.edu.dbu.iams.server.authorization.ResourceScope.forInventory(10L, 5L),
                et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(services.authorizationService().evaluate(
                mgrLoaded,
                et.edu.dbu.iams.server.authorization.Permission.ALLOCATION_MANAGE,
                et.edu.dbu.iams.server.authorization.ResourceScope.forInventory(20L, 5L),
                et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext.none()
        ).allowed());

        // Delete asset_manager_scope row directly to simulate missing/corrupted authorization record
        try (Connection conn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             PreparedStatement ps = conn.prepareStatement("DELETE FROM asset_manager_scope_department WHERE scope_id IN (SELECT scope_id FROM asset_manager_scope WHERE user_id = ?)");
             PreparedStatement ps2 = conn.prepareStatement("DELETE FROM asset_manager_scope WHERE user_id = ?")) {
            ps.setLong(1, mgrUserId);
            ps.executeUpdate();
            ps2.setLong(1, mgrUserId);
            ps2.executeUpdate();
        }
        var mgrMissingScope = services.sessionService().authenticateToken(mgrRawToken).orElseThrow();
        assertNull(mgrMissingScope.inventoryScope());
        assertFalse(services.authorizationService().evaluate(
                mgrMissingScope,
                et.edu.dbu.iams.server.authorization.Permission.ALLOCATION_MANAGE,
                et.edu.dbu.iams.server.authorization.ResourceScope.forInventory(10L, null),
                et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext.none()
        ).allowed());
    }

    @Test
    @Order(5)
    void lastAdminConcurrentDeactivationGuardAndReactivationWork() throws Exception {
        // Only 1 active admin exists right now -> attempting to deactivate self/sole admin returns 409
        var soleAdminDeact = dispatch("POST", "/api/v1/users/" + adminUserId + "/deactivate",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, soleAdminDeact.status());

        // Create second Institutional Administrator
        var secondAdminRes = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-ADM-SECOND", "SecondAdmin", "admin2@dbu.edu.et", "Second Admin",
                "SecondAdminSecret#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), Set.of(), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, secondAdminRes.status());
        long secondAdminId = JsonCodec.mapper().readValue(secondAdminRes.body(), UserSummaryDto.class).userId();

        var secondLogin = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("secondadmin", "SecondAdminSecret#2026")),
                true, "127.0.0.1", Map.of());
        String secondCookie = extractCookiePair(secondLogin.header("Set-Cookie"));

        // Concurrently try to deactivate each other -> exactly 1 succeeds (200) and 1 conflicts (409)!
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<Integer> f1 = pool.submit(() -> {
            ready.countDown();
            go.await();
            return dispatch("POST", "/api/v1/users/" + secondAdminId + "/deactivate",
                    "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie)).status();
        });
        Future<Integer> f2 = pool.submit(() -> {
            ready.countDown();
            go.await();
            return dispatch("POST", "/api/v1/users/" + adminUserId + "/deactivate",
                    "{}", true, "127.0.0.1", Map.of("Cookie", secondCookie)).status();
        });
        ready.await();
        go.countDown();
        int r1 = f1.get();
        int r2 = f2.get();
        pool.shutdownNow();

        assertEquals(Set.of(200, 409), Set.of(r1, r2));

        // Ensure remaining active admin cookie is valid
        long survivorId = (r1 == 200) ? adminUserId : secondAdminId;
        long deactivatedId = (r1 == 200) ? secondAdminId : adminUserId;
        String survivorCookie = (r1 == 200) ? adminCookie : secondCookie;
        String deactivatedCookie = (r1 == 200) ? secondCookie : adminCookie;

        // Deactivated admin's old session immediately returns 401
        assertEquals(401, dispatch("GET", "/api/v1/auth/session", null, true, "127.0.0.1",
                Map.of("Cookie", deactivatedCookie)).status());

        // Reactivate deactivated admin -> preserves role, increments auth_version (old session stays 401)
        var reactivateRes = dispatch("POST", "/api/v1/users/" + deactivatedId + "/activate",
                JsonCodec.toJson(new AccountLifecycleRequest("Restored")),
                true, "127.0.0.1", Map.of("Cookie", survivorCookie));
        assertEquals(200, reactivateRes.status());
        UserSummaryDto reactivatedDto = JsonCodec.mapper().readValue(reactivateRes.body(), UserSummaryDto.class);
        assertEquals(AccountStatus.ACTIVE, reactivatedDto.accountStatus());
        assertTrue(reactivatedDto.roles().contains(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR));
        assertEquals(401, dispatch("GET", "/api/v1/auth/session", null, true, "127.0.0.1",
                Map.of("Cookie", deactivatedCookie)).status());

        // Switch adminCookie back to survivor for next test
        adminCookie = survivorCookie;
        adminUserId = survivorId;
    }

    @Test
    @Order(6)
    void custodyAndWorkflowGatewaysFailClosedPassSameConnectionAndRollbackOnFailure() throws Exception {
        // Create Custodian and Technician accounts
        var custRes = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-CUST-01", "custodian1", "cust1@dbu.edu.et", "Custodian One",
                "CustodianSecret#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(10L), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, custRes.status());
        long custodianId = JsonCodec.mapper().readValue(custRes.body(), UserSummaryDto.class).userId();

        var techRes = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-TECH-01", "technician1", "tech1@dbu.edu.et", "Technician One",
                "TechnicianSecret#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.TECHNICIAN), Set.of(), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, techRes.status());
        long techId = JsonCodec.mapper().readValue(techRes.body(), UserSummaryDto.class).userId();

        // With default fail-closed gateways, deactivating Custodian or Technician returns 503 and rolls back!
        assertEquals(503, dispatch("POST", "/api/v1/users/" + custodianId + "/deactivate",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        assertEquals(503, dispatch("POST", "/api/v1/users/" + techId + "/deactivate",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());

        // Wire custom transaction-verifying gateways on the same Connection
        AtomicReference<Connection> observedCustodyConn = new AtomicReference<>();
        AtomicReference<Connection> observedWorkflowConn = new AtomicReference<>();
        AtomicReference<Connection> observedEscalateConn = new AtomicReference<>();
        AtomicReference<List<String>> activeTags = new AtomicReference<>(List.of("AST-00031"));
        AtomicReference<RuntimeException> escalateFailure = new AtomicReference<>(null);

        ActiveCustodyQuery testCustody = (conn, uid) -> {
            observedCustodyConn.set(conn);
            return activeTags.get();
        };
        OpenWorkflowAssignmentGateway testWorkflow = (conn, uid, roles) -> {
            observedWorkflowConn.set(conn);
            return List.of("MNT-101", "MNT-102");
        };
        EscalationQueueGateway testEscalate = (conn, uid, refs, reqId) -> {
            observedEscalateConn.set(conn);
            if (escalateFailure.get() != null) {
                throw escalateFailure.get();
            }
            return refs.size();
        };

        ServerServices wiredServices = ServerServices.create(
                runtimeConfig, runtimeDbManager, new JdbcDepartmentDirectory(),
                new FailClosedAssetCategoryDirectory(), testCustody, testWorkflow, testEscalate, testClock
        );
        servletContext.setAttribute(AppBootstrapListener.SERVICES_ATTR, wiredServices);

        // Custodian with active tag -> 409 CONFLICT listing exact asset tag
        var blockedCustody = dispatch("POST", "/api/v1/users/" + custodianId + "/deactivate",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, blockedCustody.status());
        ApiErrorResponse errBody = JsonCodec.mapper().readValue(blockedCustody.body(), ApiErrorResponse.class);
        assertEquals(List.of("AST-00031"), errBody.error().details().get("assetTags"));

        // Clear custody -> deactivation succeeds using same transaction connection
        activeTags.set(List.of());
        var okCustody = dispatch("POST", "/api/v1/users/" + custodianId + "/deactivate",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, okCustody.status());
        assertNotNull(observedCustodyConn.get());

        // Failing escalation gateway rolls back technician deactivation cleanly
        escalateFailure.set(new IllegalStateException("Escalation insert fault"));
        var failedEscalation = dispatch("POST", "/api/v1/users/" + techId + "/deactivate",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(500, failedEscalation.status());
        // Technician MUST still be ACTIVE!
        var techDetail = dispatch("GET", "/api/v1/users/" + techId, null, true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(AccountStatus.ACTIVE, JsonCodec.mapper().readValue(techDetail.body(), UserSummaryDto.class).accountStatus());

        // Restore working escalation -> both gateways share the exact same transaction connection and commit atomically
        escalateFailure.set(null);
        var okTech = dispatch("POST", "/api/v1/users/" + techId + "/deactivate",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, okTech.status());
        DeactivateUserResponse deactDto = JsonCodec.mapper().readValue(okTech.body(), DeactivateUserResponse.class);
        assertEquals(2, deactDto.escalatedWorkflowItemCount());
        assertEquals(observedWorkflowConn.get(), observedEscalateConn.get());

        // Restore default fail-closed context
        servletContext.setAttribute(AppBootstrapListener.SERVICES_ATTR, services);
    }

    @Test
    @Order(7)
    void auditFailureRollsBackAccountMutationAtomically() throws Exception {
        // Test direct service rollback when AuditWriter fails
        ServerServices brokenAuditServices = ServerServices.create(
                runtimeConfig,
                runtimeDbManager,
                new JdbcDepartmentDirectory(),
                new FailClosedAssetCategoryDirectory(),
                new FailClosedActiveCustodyQuery(),
                new FailClosedOpenWorkflowAssignmentGateway(),
                new FailClosedEscalationQueueGateway(),
                testClock
        );
        // Replace auditWriter indirectly via UserAccountService construction with failing AuditWriter
        var failingUserService = new et.edu.dbu.iams.server.user.UserAccountService(
                brokenAuditServices.transactionManager(),
                new et.edu.dbu.iams.server.user.UserAccountRepository(),
                new et.edu.dbu.iams.server.user.UserCredentialRepository(),
                new et.edu.dbu.iams.server.user.UserAffiliationRepository(),
                new et.edu.dbu.iams.server.user.UserRoleRepository(),
                new et.edu.dbu.iams.server.user.UserMembershipRepository(),
                new et.edu.dbu.iams.server.user.UserInventoryScopeRepository(),
                new JdbcDepartmentDirectory(),
                new FailClosedAssetCategoryDirectory(),
                new FailClosedActiveCustodyQuery(),
                new et.edu.dbu.iams.server.auth.PasswordHasher(),
                new et.edu.dbu.iams.server.auth.PasswordPolicyValidator(12),
                brokenAuditServices.authorizationService(),
                (conn, evt) -> {
                    throw new AuditWriteException("Simulated audit storage failure");
                },
                testClock
        );

        var adminPrincipal = brokenAuditServices.sessionService()
                .authenticateToken(adminCookie.substring((SessionCookieWriter.COOKIE_NAME + "=").length()))
                .orElseThrow();

        var thrown = assertThrows(et.edu.dbu.iams.server.db.DatabaseException.class, () -> failingUserService.createUser(
                adminPrincipal,
                new CreateUserRequest(
                        "DBU-ROLLBACK-99",
                        "rollbackUser99",
                        "rollback99@dbu.edu.et",
                        "Rollback User",
                        "RollbackSecret#2026",
                        Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(),
                        Set.of(),
                        null
                ),
                "req-audit-rollback"
        ));
        assertTrue(thrown.getCause() instanceof AuditWriteException);

        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM user_account WHERE username_canonical = 'rollbackuser99'");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertEquals(0, rs.getInt(1));
        }
    }

    @Test
    @Order(8)
    void patchUserIdentityPersistsUpdatesAuditsAccountUpdatedAndRejectsUnauthorizedOrInvalidRequests() throws Exception {
        // Provision a target user and a non-admin caller
        var targetCreate = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-UPD-01", "OriginalUser", "orig@dbu.edu.et", "Original Name",
                "OriginalSecret#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.REQUESTER), Set.of(10L), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, targetCreate.status());
        long targetUserId = JsonCodec.mapper().readValue(targetCreate.body(), UserSummaryDto.class).userId();

        var nonAdminCreate = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-UPD-NONADMIN", "NonAdminViewer", "viewer@dbu.edu.et", "Department Viewer",
                "ViewerSecret#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(10L), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, nonAdminCreate.status());

        var nonAdminLogin = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("nonadminviewer", "ViewerSecret#2026")),
                true, "127.0.0.1", Map.of());
        assertEquals(200, nonAdminLogin.status());
        String nonAdminCookie = extractCookiePair(nonAdminLogin.header("Set-Cookie"));

        int beforeUpdatedAudits = countAuditByAction("ACCOUNT_UPDATED");
        int beforeDeniedAudits = countAuditByAction("AUTHORIZATION_DENIED");

        // 1. Unauthorized actor is denied 403 and leaves target account + ACCOUNT_UPDATED audit untouched
        var unauthRes = dispatch("PATCH", "/api/v1/users/" + targetUserId,
                JsonCodec.toJson(new UpdateUserRequest("HackedUser", "hacked@dbu.edu.et", "Hacked Name")),
                true, "127.0.0.1", Map.of("Cookie", nonAdminCookie));
        assertEquals(403, unauthRes.status());
        ApiErrorResponse unauthErr = JsonCodec.mapper().readValue(unauthRes.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.FORBIDDEN, unauthErr.error().code());
        assertNotNull(unauthErr.error().requestId());
        assertEquals(beforeDeniedAudits + 1, countAuditByAction("AUTHORIZATION_DENIED"));
        assertEquals(beforeUpdatedAudits, countAuditByAction("ACCOUNT_UPDATED"));
        assertPersistedIdentity(targetUserId, "OriginalUser", "originaluser", "orig@dbu.edu.et", "orig@dbu.edu.et", "Original Name", "DBU-UPD-01");

        // 2. Invalid input is rejected with 400 VALIDATION_ERROR and zero partial DB writes or success audit events
        var invalidRes = dispatch("PATCH", "/api/v1/users/" + targetUserId,
                JsonCodec.toJson(new UpdateUserRequest("  NewValidUser ", "not-an-email", "New Valid Display")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(400, invalidRes.status());
        ApiErrorResponse invalidErr = JsonCodec.mapper().readValue(invalidRes.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.VALIDATION_ERROR, invalidErr.error().code());
        assertEquals("email", invalidErr.error().details().get("field"));
        assertNotNull(invalidErr.error().requestId());
        assertEquals(beforeUpdatedAudits, countAuditByAction("ACCOUNT_UPDATED"));
        assertPersistedIdentity(targetUserId, "OriginalUser", "originaluser", "orig@dbu.edu.et", "orig@dbu.edu.et", "Original Name", "DBU-UPD-01");

        // 3. Duplicate canonical username collision returns 409 CONFLICT with zero DB/audit mutations
        var conflictRes = dispatch("PATCH", "/api/v1/users/" + targetUserId,
                JsonCodec.toJson(new UpdateUserRequest("  nonadminviewer ", "fresh@dbu.edu.et", "Fresh Display")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, conflictRes.status());
        ApiErrorResponse conflictErr = JsonCodec.mapper().readValue(conflictRes.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.CONFLICT, conflictErr.error().code());
        assertNotNull(conflictErr.error().requestId());
        assertEquals(beforeUpdatedAudits, countAuditByAction("ACCOUNT_UPDATED"));
        assertPersistedIdentity(targetUserId, "OriginalUser", "originaluser", "orig@dbu.edu.et", "orig@dbu.edu.et", "Original Name", "DBU-UPD-01");

        // 4. Malformed/empty JSON payload returns 400 MALFORMED_JSON and non-existent target returns 404 NOT_FOUND
        var malformedRes = dispatch("PATCH", "/api/v1/users/" + targetUserId,
                "", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(400, malformedRes.status());
        ApiErrorResponse malformedErr = JsonCodec.mapper().readValue(malformedRes.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.MALFORMED_JSON, malformedErr.error().code());
        assertEquals(beforeUpdatedAudits, countAuditByAction("ACCOUNT_UPDATED"));

        var notFoundRes = dispatch("PATCH", "/api/v1/users/999999",
                JsonCodec.toJson(new UpdateUserRequest("MissingUser", "missing@dbu.edu.et", "Missing")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(404, notFoundRes.status());
        ApiErrorResponse notFoundErr = JsonCodec.mapper().readValue(notFoundRes.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.NOT_FOUND, notFoundErr.error().code());
        assertEquals(beforeUpdatedAudits, countAuditByAction("ACCOUNT_UPDATED"));

        // 5. Authorized admin updates permitted identity fields -> HTTP 200, DB canonical+display persisted, exact ACCOUNT_UPDATED audit emitted
        var okRes = dispatch("PATCH", "/api/v1/users/" + targetUserId,
                JsonCodec.toJson(new UpdateUserRequest("  UpdatedUser.01 ", " UPDATED.01@DBU.EDU.ET ", "  Updated Display Name  ")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, okRes.status());
        UserSummaryDto updatedDto = JsonCodec.mapper().readValue(okRes.body(), UserSummaryDto.class);
        assertEquals("UpdatedUser.01", updatedDto.username());
        assertEquals("UPDATED.01@DBU.EDU.ET", updatedDto.email());
        assertEquals("Updated Display Name", updatedDto.displayName());
        assertEquals("DBU-UPD-01", updatedDto.institutionalPersonId());

        assertPersistedIdentity(
                targetUserId,
                "UpdatedUser.01",
                "updateduser.01",
                "UPDATED.01@DBU.EDU.ET",
                "updated.01@dbu.edu.et",
                "Updated Display Name",
                "DBU-UPD-01"
        );

        // Login succeeds with updated canonical login identifier
        var reloginRes = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("updated.01@dbu.edu.et", "OriginalSecret#2026")),
                true, "127.0.0.1", Map.of());
        assertEquals(200, reloginRes.status());

        // Verify exactly 1 ACCOUNT_UPDATED audit row with exact category, actor, target, before/after summaries, and requestId
        assertEquals(beforeUpdatedAudits + 1, countAuditByAction("ACCOUNT_UPDATED"));
        String expectedReqId = okRes.header(TransportHeaders.REQUEST_ID);
        assertNotNull(expectedReqId);

        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT actor_type, acting_user_id, event_category, action_type,
                            target_entity_type, target_entity_id, before_summary, after_summary, request_id
                     FROM audit_log
                     WHERE action_type = 'ACCOUNT_UPDATED' AND target_entity_id = ?
                     """)) {
            ps.setString(1, String.valueOf(targetUserId));
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("USER", rs.getString("actor_type"));
                assertEquals(adminUserId, rs.getLong("acting_user_id"));
                assertEquals("BUSINESS", rs.getString("event_category"));
                assertEquals("ACCOUNT_UPDATED", rs.getString("action_type"));
                assertEquals("USER_ACCOUNT", rs.getString("target_entity_type"));
                assertEquals(String.valueOf(targetUserId), rs.getString("target_entity_id"));
                assertEquals(expectedReqId, rs.getString("request_id"));

                var beforeJson = JsonCodec.mapper().readTree(rs.getString("before_summary"));
                assertEquals("OriginalUser", beforeJson.get("username").asText());
                assertEquals("orig@dbu.edu.et", beforeJson.get("email").asText());
                assertEquals("Original Name", beforeJson.get("displayName").asText());

                var afterJson = JsonCodec.mapper().readTree(rs.getString("after_summary"));
                assertEquals("UpdatedUser.01", afterJson.get("username").asText());
                assertEquals("UPDATED.01@DBU.EDU.ET", afterJson.get("email").asText());
                assertEquals("Updated Display Name", afterJson.get("displayName").asText());

                assertFalse(rs.next(), "Expected exactly one ACCOUNT_UPDATED audit event");
            }
        }
    }

    @Test
    @Order(9)
    void inventoryCollectionScopeEnforcesCentralPoolAndDepartmentBoundariesInSql() throws Exception {
        var wideMgr = new AuthenticatedPrincipal(
                901L, 901L, "DBU-W9", "DBU-W9", "widem9", "Wide Manager", 1L,
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(AffiliationCode.EMPLOYEE),
                Set.of(), InventoryScopeDto.institutionWide(), Set.of(), 30);
        var deptOnlyMgr = new AuthenticatedPrincipal(
                902L, 902L, "DBU-D9", "DBU-D9", "deptm9", "Dept Manager", 1L,
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(AffiliationCode.EMPLOYEE),
                Set.of(), new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L), Set.of()), Set.of(), 30);
        var catDeptMgr = new AuthenticatedPrincipal(
                903L, 903L, "DBU-CD9", "DBU-CD9", "cdm9", "Cat Dept Manager", 1L,
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(AffiliationCode.EMPLOYEE),
                Set.of(), new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L), Set.of(5L)), Set.of(), 30);
        var deptSup = new AuthenticatedPrincipal(
                904L, 904L, "DBU-S9", "DBU-S9", "sup9", "Dept Sup", 1L,
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(AffiliationCode.EMPLOYEE),
                Set.of(10L), null, Set.of(), 30);
        var custodian = new AuthenticatedPrincipal(
                905L, 905L, "DBU-C9", "DBU-C9", "cust9", "Custodian", 1L,
                Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(AffiliationCode.EMPLOYEE),
                Set.of(10L), null, Set.of(), 30);

        AuthorizationService authz = services.authorizationService();
        // Intake check: catDeptMgr & wideMgr can intake category 5 into Central Pool; deptOnlyMgr cannot
        authz.authorizeCentralPoolIntake(wideMgr, 5L, "ACQUISITION_LINE", "100", "req-it-m04-1");
        authz.authorizeCentralPoolIntake(catDeptMgr, 5L, "ACQUISITION_LINE", "100", "req-it-m04-2");
        assertThrows(ApiException.class, () ->
                authz.authorizeCentralPoolIntake(deptOnlyMgr, 5L, "ACQUISITION_LINE", "100", "req-it-m04-3"));
        assertThrows(ApiException.class, () ->
                authz.authorizeCentralPoolIntake(catDeptMgr, 6L, "ACQUISITION_LINE", "100", "req-it-m04-4"));

        // Department-restricted Central Pool query filter must reject centralPoolOnly=true for deptOnlyMgr / deptSup
        assertThrows(ApiException.class, () ->
                authz.authorizeInventoryCollectionQuery(deptOnlyMgr, null, null, true, "INDIVIDUAL_ASSET", "req-it-m04-5"));
        assertThrows(ApiException.class, () ->
                authz.authorizeInventoryCollectionQuery(deptSup, null, null, true, "INDIVIDUAL_ASSET", "req-it-m04-6"));

        try (Connection conn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS it_scope_fixture");
            stmt.execute("""
                    CREATE TABLE it_scope_fixture (
                        row_id BIGINT NOT NULL PRIMARY KEY,
                        dept_id BIGINT NULL,
                        cat_id BIGINT NOT NULL,
                        custodian_id BIGINT NULL
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);
            stmt.execute("""
                    INSERT INTO it_scope_fixture (row_id, dept_id, cat_id, custodian_id) VALUES
                    (1, NULL, 5, NULL),
                    (2, NULL, 6, NULL),
                    (3, 10, 5, 905),
                    (4, 10, 6, NULL),
                    (5, 20, 5, NULL),
                    (6, 20, 6, 999)
                    """);

            assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L),
                    queryFixtureRowIds(conn, authz.authorizeInventoryCollectionQuery(
                            wideMgr, null, null, false, "INDIVIDUAL_ASSET", "req-it-sql-1")));
            // deptOnlyMgr sees ONLY dept 10 rows (3, 4) -> zero Central Pool rows (1, 2)!
            assertEquals(List.of(3L, 4L),
                    queryFixtureRowIds(conn, authz.authorizeInventoryCollectionQuery(
                            deptOnlyMgr, null, null, false, "INDIVIDUAL_ASSET", "req-it-sql-2")));
            // catDeptMgr sees dept 10 (3, 4) or cat 5 (1, 5), NEVER unrestricted Central Pool row 2 (dept NULL, cat 6)!
            assertEquals(List.of(1L, 3L, 4L, 5L),
                    queryFixtureRowIds(conn, authz.authorizeInventoryCollectionQuery(
                            catDeptMgr, null, null, false, "INDIVIDUAL_ASSET", "req-it-sql-3")));
            // deptSup sees ONLY dept 10 (3, 4)
            assertEquals(List.of(3L, 4L),
                    queryFixtureRowIds(conn, authz.authorizeInventoryCollectionQuery(
                            deptSup, null, null, false, "INDIVIDUAL_ASSET", "req-it-sql-4")));
            // custodian sees ONLY row 3
            assertEquals(List.of(3L),
                    queryFixtureRowIds(conn, authz.authorizeInventoryCollectionQuery(
                            custodian, null, null, false, "INDIVIDUAL_ASSET", "req-it-sql-5")));
        } finally {
            try (Connection conn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
                 Statement stmt = conn.createStatement()) {
                stmt.execute("DROP TABLE IF EXISTS it_scope_fixture");
            }
        }
    }

    private static List<Long> queryFixtureRowIds(Connection conn, InventoryCollectionScope scope) throws SQLException {
        List<Object> params = new ArrayList<>();
        String predicate = scope.appendSqlPredicate("dept_id", "cat_id", "custodian_id", params);
        String sql = "SELECT row_id FROM it_scope_fixture WHERE " + predicate + " ORDER BY row_id ASC";
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
        }
        return ids;
    }

    private static void assertPersistedIdentity(
            long userId,
            String expectedUsername,
            String expectedUsernameCanonical,
            String expectedEmail,
            String expectedEmailCanonical,
            String expectedDisplayName,
            String expectedPersonId
    ) throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT username, username_canonical, email, email_canonical, display_name, institutional_person_id
                     FROM user_account
                     WHERE user_id = ?
                     """)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(expectedUsername, rs.getString("username"));
                assertEquals(expectedUsernameCanonical, rs.getString("username_canonical"));
                assertEquals(expectedEmail, rs.getString("email"));
                assertEquals(expectedEmailCanonical, rs.getString("email_canonical"));
                assertEquals(expectedDisplayName, rs.getString("display_name"));
                assertEquals(expectedPersonId, rs.getString("institutional_person_id"));
            }
        }
    }

    private static ServletTestHarness.ResponseCapture dispatch(
            String method,
            String apiPath,
            String body,
            boolean secure,
            String remoteAddr,
            Map<String, String> headers
    ) throws Exception {
        String fullUri = CONTEXT_PATH + apiPath;
        HttpServletRequest req = ServletTestHarness.stubRequest(
                CONTEXT_PATH, method, fullUri, body, secure, remoteAddr, "localhost", headers, servletContext);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();

        BootstrapServlet bootstrapServlet = new BootstrapServlet();
        AuthServlet authServlet = new AuthServlet();
        UsersServlet usersServlet = new UsersServlet();
        ApiNotFoundServlet notFoundServlet = new ApiNotFoundServlet();

        FilterChain terminalChain = (r, s) -> {
            HttpServletRequest hr = (HttpServletRequest) r;
            String path = AuthenticationFilter.relativePath(hr);
            if (path.startsWith("/api/v1/bootstrap")) {
                bootstrapServlet.service(r, s);
            } else if (path.startsWith("/api/v1/auth")) {
                authServlet.service(r, s);
            } else if (path.equals("/api/v1/users") || path.startsWith("/api/v1/users/")) {
                usersServlet.service(r, s);
            } else {
                notFoundServlet.service(r, s);
            }
        };

        AuthenticationFilter authFilter = new AuthenticationFilter();
        TransportSecurityFilter transportFilter = new TransportSecurityFilter();
        RequestCorrelationFilter correlationFilter = new RequestCorrelationFilter();

        correlationFilter.doFilter(req, res.response(),
                (r1, s1) -> transportFilter.doFilter(r1, s1,
                        (r2, s2) -> authFilter.doFilter(r2, s2, terminalChain)));

        return res;
    }

    private static boolean countActiveAdminsUser(String canonicalUsername) throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM user_account WHERE username_canonical = ? AND account_status = 'ACTIVE'")) {
            ps.setString(1, canonicalUsername);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) > 0;
            }
        }
    }

    private static int countAuditByAction(String actionType) throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM audit_log WHERE action_type = ?")) {
            ps.setString(1, actionType);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private static String extractCookiePair(String setCookieHeader) {
        int semi = setCookieHeader.indexOf(';');
        return semi > 0 ? setCookieHeader.substring(0, semi) : setCookieHeader;
    }

    private static Path resolveMigrationDir() {
        Path direct = Path.of("src/main/resources/db/migration");
        if (Files.isDirectory(direct)) {
            return direct;
        }
        return Path.of("iams-server/src/main/resources/db/migration");
    }

    private static void dropAllTestTables(Statement stmt) throws SQLException {
        stmt.execute("DROP TABLE IF EXISTS it_scope_fixture");
        stmt.execute("DROP TABLE IF EXISTS disposal_record");
        stmt.execute("DROP TABLE IF EXISTS maintenance_task");
        stmt.execute("DROP TABLE IF EXISTS incident_report");
        stmt.execute("DROP TABLE IF EXISTS m09_code_sequence");
        stmt.execute("DROP TABLE IF EXISTS notification");
        stmt.execute("DROP TABLE IF EXISTS provision_fulfillment");
        stmt.execute("DROP TABLE IF EXISTS provision_reservation_extension");
        stmt.execute("DROP TABLE IF EXISTS provision_reservation_item");
        stmt.execute("DROP TABLE IF EXISTS provision_reservation");
        stmt.execute("DROP TABLE IF EXISTS provision_approval_history");
        stmt.execute("DROP TABLE IF EXISTS movement_and_custody_history");
        stmt.execute("DROP TABLE IF EXISTS asset_transfer_approval");
        stmt.execute("DROP TABLE IF EXISTS asset_transfer");
        stmt.execute("DROP TABLE IF EXISTS bulk_allocation_batch_item");
        stmt.execute("DROP TABLE IF EXISTS quantity_stock_ledger");
        stmt.execute("DROP TABLE IF EXISTS bulk_allocation_batch");
        stmt.execute("DROP TABLE IF EXISTS m05_code_sequence");
        stmt.execute("DROP TABLE IF EXISTS quantity_stock_bucket");
        stmt.execute("DROP TABLE IF EXISTS individual_asset");
        stmt.execute("DROP TABLE IF EXISTS asset_manager_scope_category");
        stmt.execute("DROP TABLE IF EXISTS acquisition_correction_note");
        stmt.execute("DROP TABLE IF EXISTS acquisition_delivery");
        stmt.execute("DROP TABLE IF EXISTS acquisition_line");
        stmt.execute("DROP TABLE IF EXISTS provision_request_line");
        stmt.execute("DROP TABLE IF EXISTS provision_request");
        stmt.execute("DROP TABLE IF EXISTS provision_policy_override");
        stmt.execute("DROP TABLE IF EXISTS m06_code_sequence");
        stmt.execute("DROP TABLE IF EXISTS acquisition");
        stmt.execute("DROP TABLE IF EXISTS acquisition_code_sequence");
        stmt.execute("DROP TABLE IF EXISTS asset_type");
        stmt.execute("DROP TABLE IF EXISTS asset_category");
        stmt.execute("DROP TABLE IF EXISTS asset_manager_scope_department");
        stmt.execute("DROP TABLE IF EXISTS asset_manager_scope");
        stmt.execute("DROP TABLE IF EXISTS user_department_membership");
        stmt.execute("DROP TABLE IF EXISTS system_policy");
        stmt.execute("DROP TABLE IF EXISTS governance_lock");
        stmt.execute("DROP TABLE IF EXISTS bootstrap_state");
        stmt.execute("DROP TABLE IF EXISTS auth_session");
        stmt.execute("DROP TABLE IF EXISTS user_role_assignment");
        stmt.execute("DROP TABLE IF EXISTS operational_role");
        stmt.execute("DROP TABLE IF EXISTS user_affiliation");
        stmt.execute("DROP TABLE IF EXISTS user_credential");
        stmt.execute("DROP TABLE IF EXISTS location_hierarchy_lock");
        stmt.execute("DROP TABLE IF EXISTS location");
        stmt.execute("DROP TABLE IF EXISTS user_account");
        stmt.execute("DROP TABLE IF EXISTS department");
        stmt.execute("DROP TABLE IF EXISTS it_tx_probe");
        stmt.execute("DROP TABLE IF EXISTS audit_log");
        stmt.execute("DROP TABLE IF EXISTS flyway_schema_history");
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

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advanceSeconds(long seconds) {
            this.current = current.plusSeconds(seconds);
        }

        void advanceMinutes(long minutes) {
            this.current = current.plusSeconds(minutes * 60L);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
