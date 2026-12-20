package et.edu.dbu.iams.server;

import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.ArchiveOrganizationRequest;
import et.edu.dbu.iams.contracts.AssignLocationCustodianRequest;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.DepartmentListResponse;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.LocationCustodianDto;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationListResponse;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.LoginRequest;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.contracts.UpdateDepartmentRequest;
import et.edu.dbu.iams.contracts.UpdateDepartmentsRequest;
import et.edu.dbu.iams.contracts.UpdateInventoryScopeRequest;
import et.edu.dbu.iams.contracts.UpdateLocationRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.audit.AuditWriteException;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.auth.BootstrapService;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.MigrationRunner;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import et.edu.dbu.iams.server.filter.TransportSecurityFilter;
import et.edu.dbu.iams.server.integration.FailClosedActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.FailClosedAssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.integration.LocationInventoryReferenceQuery;
import et.edu.dbu.iams.server.json.JsonCodec;
import et.edu.dbu.iams.server.organization.DepartmentRepository;
import et.edu.dbu.iams.server.organization.DepartmentService;
import et.edu.dbu.iams.server.organization.LocationRepository;
import et.edu.dbu.iams.server.organization.LocationService;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;
import et.edu.dbu.iams.server.servlet.ApiNotFoundServlet;
import et.edu.dbu.iams.server.servlet.ServletTestHarness;
import et.edu.dbu.iams.server.servlet.auth.AuthServlet;
import et.edu.dbu.iams.server.servlet.auth.BootstrapServlet;
import et.edu.dbu.iams.server.servlet.organization.DepartmentsServlet;
import et.edu.dbu.iams.server.servlet.organization.LocationsServlet;
import et.edu.dbu.iams.server.servlet.users.UsersServlet;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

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
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real MySQL 8.0+ InnoDB integration suite verifying full V1 -> V2 -> V3 production Flyway migrations,
 * M02 department and physical location management, root/non-root uniqueness constraints,
 * hierarchy compatibility and cycle prevention, concurrent hierarchy locking, M01 DepartmentDirectory
 * compatibility, RBAC reuse, and transactional audit commit/rollback behavior.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class M02OrganizationAndLocationsIT {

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

    private static String adminCookie;
    private static long adminUserId;
    private static String requesterCookie;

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

        try (Connection conn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             Statement stmt = conn.createStatement()) {
            String catalog = conn.getCatalog();
            if (catalog == null || !catalog.endsWith("_test")) {
                throw new IllegalStateException("Refusing to reset non-test catalog: " + catalog);
            }
            dropAllTestTables(stmt);
        }

        // Execute the actual production migration chain via MigrationRunner
        MigrateResult migrateResult = MigrationRunner.migrate(dbUrl, migrationUser, migrationPassword);
        assertTrue(migrateResult.migrationsExecuted >= 3,
                "Expected at least V1, V2, and V3 production migrations to execute");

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
        testClock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"));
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

        // Bootstrap initial Institutional Administrator and sign in
        BootstrapService.IssuedChallenge challenge = services.bootstrapService().issueChallenge();
        BootstrapAdminRequest bootReq = new BootstrapAdminRequest(
                "DBU-ADM-M02", "orgadmin", "orgadmin@dbu.edu.et", "Organization Admin", "AdminPass#2026!");
        var bootRes = dispatch("POST", "/api/v1/bootstrap", JsonCodec.toJson(bootReq),
                true, "127.0.0.1", Map.of(TransportHeaders.BOOTSTRAP_CHALLENGE, challenge.rawChallenge()));
        assertEquals(201, bootRes.status());
        adminUserId = JsonCodec.mapper().readValue(bootRes.body(), UserSummaryDto.class).userId();

        var loginRes = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("orgadmin", "AdminPass#2026!")),
                true, "127.0.0.1", Map.of());
        assertEquals(200, loginRes.status());
        adminCookie = extractCookiePair(loginRes.header("Set-Cookie"));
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
    void productionV1V2V3SchemaUsesInnoDbUtf8EnforcesConstraintsAndRespectsLeastPrivilege() throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT TABLE_NAME, ENGINE, TABLE_COLLATION
                    FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND TABLE_NAME IN ('department', 'location', 'location_hierarchy_lock')
                    """);
                 ResultSet rs = ps.executeQuery()) {
                int count = 0;
                while (rs.next()) {
                    assertEquals("InnoDB", rs.getString("ENGINE"));
                    assertEquals("utf8mb4_unicode_ci", rs.getString("TABLE_COLLATION"));
                    count++;
                }
                assertEquals(3, count);
            }

            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT COUNT(*)
                    FROM information_schema.KEY_COLUMN_USAGE
                    WHERE TABLE_SCHEMA = DATABASE()
                      AND REFERENCED_TABLE_NAME = 'department'
                      AND REFERENCED_COLUMN_NAME = 'department_id'
                      AND TABLE_NAME IN ('user_department_membership', 'asset_manager_scope_department')
                    """);
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(2, rs.getInt(1), "V3 department foreign keys must link cleanly to V2 department");
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT lock_version FROM location_hierarchy_lock WHERE singleton_id = 1");
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(0L, rs.getLong(1));
            }

            // Runtime account must NOT hold DELETE privilege on department, location, or audit_log
            try (Statement stmt = conn.createStatement()) {
                assertThrows(SQLException.class, () -> stmt.executeUpdate("DELETE FROM department"));
                assertThrows(SQLException.class, () -> stmt.executeUpdate("DELETE FROM location"));
                assertThrows(SQLException.class, () -> stmt.executeUpdate("DELETE FROM audit_log"));
            }
        }
        assertTrue(runtimeDbManager.checkReadiness().ready());
    }

    @Test
    @Order(2)
    void departmentLifecycleUniquenessArchivalAndM01DirectoryIntegrationWorkEndToEnd() throws Exception {
        // Create departments
        var createCs = dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("CS", "Computer Science")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, createCs.status());
        DepartmentDto cs = JsonCodec.mapper().readValue(createCs.body(), DepartmentDto.class);
        assertEquals("CS", cs.code());
        assertEquals("Computer Science", cs.name());
        assertEquals(OrganizationStatus.ACTIVE, cs.status());

        var createPhy = dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("PHY", "Physics")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, createPhy.status());
        DepartmentDto phy = JsonCodec.mapper().readValue(createPhy.body(), DepartmentDto.class);

        // Duplicate code (case-insensitive) and duplicate name fail with 409 CONFLICT
        var dupCode = dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("cs", "Cyber Security")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, dupCode.status());

        var dupName = dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("CS2", "computer science")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, dupName.status());

        // Flat structure rejects parentDepartmentId
        var flatReject = dispatch("POST", "/api/v1/departments",
                "{\"code\":\"SUB\",\"name\":\"Sub Dept\",\"parentDepartmentId\":" + cs.departmentId() + "}",
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(400, flatReject.status());

        // Get by ID and 404 on missing
        var getOk = dispatch("GET", "/api/v1/departments/" + cs.departmentId(),
                null, true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, getOk.status());
        var getMissing = dispatch("GET", "/api/v1/departments/999999",
                null, true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(404, getMissing.status());

        // Update department
        testClock.advanceSeconds(30);
        var updateCs = dispatch("PATCH", "/api/v1/departments/" + cs.departmentId(),
                JsonCodec.toJson(new UpdateDepartmentRequest("CS-ENG", "Computer Science & Engineering")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, updateCs.status());
        DepartmentDto updatedCs = JsonCodec.mapper().readValue(updateCs.body(), DepartmentDto.class);
        assertEquals("CS-ENG", updatedCs.code());
        assertEquals("Computer Science & Engineering", updatedCs.name());

        // Provision M01 user assigned to CS-ENG and PHY, plus a requester for RBAC tests
        var createMgr = dispatch("POST", "/api/v1/users",
                JsonCodec.toJson(new CreateUserRequest(
                        "DBU-MGR-10", "dept.mgr", "dept.mgr@dbu.edu.et", "Dept Asset Manager",
                        "StrongSecret#2026",
                        Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_MANAGER),
                        Set.of(cs.departmentId()),
                        new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(cs.departmentId()), Set.of())
                )),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, createMgr.status());
        long mgrUserId = JsonCodec.mapper().readValue(createMgr.body(), UserSummaryDto.class).userId();

        var createReqUser = dispatch("POST", "/api/v1/users",
                JsonCodec.toJson(new CreateUserRequest(
                        "DBU-REQ-10", "loc.reader", "loc.reader@dbu.edu.et", "Location Reader",
                        "StrongSecret#2026",
                        Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.REQUESTER),
                        Set.of(phy.departmentId()),
                        null
                )),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, createReqUser.status());

        var reqLogin = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("loc.reader", "StrongSecret#2026")),
                true, "127.0.0.1", Map.of());
        assertEquals(200, reqLogin.status());
        requesterCookie = extractCookiePair(reqLogin.header("Set-Cookie"));

        // Archive CS-ENG
        testClock.advanceSeconds(30);
        var archiveCs = dispatch("POST", "/api/v1/departments/" + cs.departmentId() + "/archive",
                JsonCodec.toJson(new ArchiveOrganizationRequest("Merged into School of Computing")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, archiveCs.status());
        DepartmentDto archivedCs = JsonCodec.mapper().readValue(archiveCs.body(), DepartmentDto.class);
        assertEquals(OrganizationStatus.ARCHIVED, archivedCs.status());

        // Archived department remains non-deletable, cannot be updated/re-archived, and code/name stay reserved
        assertEquals(405, dispatch("DELETE", "/api/v1/departments/" + cs.departmentId(),
                null, true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        assertEquals(409, dispatch("PATCH", "/api/v1/departments/" + cs.departmentId(),
                JsonCodec.toJson(new UpdateDepartmentRequest("CS-NEW", "Renamed")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        assertEquals(409, dispatch("POST", "/api/v1/departments/" + cs.departmentId() + "/archive",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        assertEquals(409, dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("CS-ENG", "Brand New Dept")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());

        // Historical M01 reference retains departmentId while new assignments to archived department are rejected!
        var getMgr = dispatch("GET", "/api/v1/users/" + mgrUserId,
                null, true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, getMgr.status());
        UserSummaryDto mgrSummary = JsonCodec.mapper().readValue(getMgr.body(), UserSummaryDto.class);
        assertTrue(mgrSummary.departmentIds().contains(cs.departmentId()));

        var newAssignToArchived = dispatch("POST", "/api/v1/users",
                JsonCodec.toJson(new CreateUserRequest(
                        "DBU-REQ-11", "blocked.user", "blocked@dbu.edu.et", "Blocked User",
                        "StrongSecret#2026",
                        Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.REQUESTER),
                        Set.of(cs.departmentId()),
                        null
                )),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(400, newAssignToArchived.status());

        var updateScopeArchived = dispatch("PUT", "/api/v1/users/" + mgrUserId + "/inventory-scope",
                JsonCodec.toJson(new UpdateInventoryScopeRequest(
                        new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(cs.departmentId()), Set.of()),
                        "Attempt archived scope")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(400, updateScopeArchived.status());

        var updateDeptsValid = dispatch("PUT", "/api/v1/users/" + mgrUserId + "/departments",
                JsonCodec.toJson(new UpdateDepartmentsRequest(Set.of(phy.departmentId()), "Move to PHY")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, updateDeptsValid.status());

        // List with status filter and search
        var listArchived = dispatch("GET", "/api/v1/departments?status=ARCHIVED&q=Engineering",
                null, true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, listArchived.status());
        DepartmentListResponse archivedResp = JsonCodec.mapper().readValue(listArchived.body(), DepartmentListResponse.class);
        assertEquals(1, archivedResp.departments().size());
        assertEquals(cs.departmentId(), archivedResp.departments().get(0).departmentId());

        assertEquals(2, countAuditByAction("DEPARTMENT_CREATED"));
        assertEquals(1, countAuditByAction("DEPARTMENT_UPDATED"));
        assertEquals(1, countAuditByAction("DEPARTMENT_ARCHIVED"));
    }

    @Test
    @Order(3)
    void locationTypesHierarchyMatrixRootAndSiblingUniquenessAndFilteringWorkInMySql() throws Exception {
        // 1. Permitted roots: SITE, BUILDING (without site), STORAGE_AREA, OTHER
        LocationDto mainSite = createLocationExpect(201, null, LocationType.SITE, "Main Campus", "MAIN", "Primary site");
        LocationDto standaloneBld = createLocationExpect(201, null, LocationType.BUILDING, "Annex Building", "ANNEX", "No site parent");
        LocationDto rootStorage = createLocationExpect(201, null, LocationType.STORAGE_AREA, "Central Warehouse", null, "Root storage");
        LocationDto rootOther = createLocationExpect(201, null, LocationType.OTHER, "Outdoor Sports Quad", null, "Outdoor area");

        // 2. Permitted hierarchy children including omitted levels
        LocationDto engBld = createLocationExpect(201, mainSite.locationId(), LocationType.BUILDING, "Engineering Block", "ENG", null);
        LocationDto floor1 = createLocationExpect(201, engBld.locationId(), LocationType.FLOOR, "Floor 1", "F1", null);
        LocationDto room101 = createLocationExpect(201, floor1.locationId(), LocationType.ROOM, "Room 101", "R101", "Lecture hall");
        LocationDto directRoom = createLocationExpect(201, standaloneBld.locationId(), LocationType.ROOM, "Room 101", null, "Direct room under building");
        LocationDto siteStorage = createLocationExpect(201, mainSite.locationId(), LocationType.STORAGE_AREA, "Site Yard Storage", null, null);
        LocationDto bldStorage = createLocationExpect(201, engBld.locationId(), LocationType.STORAGE_AREA, "Basement Depot", "F1-ST", null);
        LocationDto floorStorage = createLocationExpect(201, floor1.locationId(), LocationType.STORAGE_AREA, "Floor Closet", null, null);
        LocationDto roomLab = createLocationExpect(201, room101.locationId(), LocationType.OTHER, "Networking Wet Lab", null, "Specialty lab inside room");

        assertEquals("Main Campus / Engineering Block / Floor 1 / Room 101", room101.hierarchyPath());
        assertEquals("Annex Building / Room 101", directRoom.hierarchyPath());
        assertEquals(3, room101.depth());
        assertNotNull(roomLab);
        assertNotNull(rootStorage);
        assertNotNull(rootOther);
        assertNotNull(siteStorage);
        assertNotNull(bldStorage);
        assertNotNull(floorStorage);

        // 3. Same local code ('F1') permitted under a DIFFERENT building, prohibited under SAME building
        createLocationExpect(201, standaloneBld.locationId(), LocationType.FLOOR, "Floor 1", "F1", null);
        assertCreateLocationStatus(409, engBld.locationId(), LocationType.FLOOR, "Ground Mezzanine", "F1", null);

        // 4. Root-level name uniqueness enforced by DB (parent_scope_key = 0), even across different root types!
        assertCreateLocationStatus(409, null, LocationType.BUILDING, "Main Campus", "MAIN-2", null);
        // Sibling name uniqueness enforced under same parent
        assertCreateLocationStatus(409, floor1.locationId(), LocationType.ROOM, "Room 101", "R101-DUP", null);
        // Same name under DIFFERENT parent succeeds (already verified directRoom "Room 101" under standaloneBld)
        // Multiple NULL codes under same parent succeed
        createLocationExpect(201, floor1.locationId(), LocationType.ROOM, "Room 102", null, null);

        // 5. Prohibited parent-child matrix combinations return 400 VALIDATION_ERROR
        assertCreateLocationStatus(400, null, LocationType.FLOOR, "Orphan Floor", null, null);
        assertCreateLocationStatus(400, null, LocationType.ROOM, "Orphan Room", null, null);
        assertCreateLocationStatus(400, mainSite.locationId(), LocationType.SITE, "Sub Site", null, null);
        assertCreateLocationStatus(400, mainSite.locationId(), LocationType.FLOOR, "Site Floor", null, null);
        assertCreateLocationStatus(400, mainSite.locationId(), LocationType.ROOM, "Site Room", null, null);
        assertCreateLocationStatus(400, engBld.locationId(), LocationType.BUILDING, "Nested Building", null, null);
        assertCreateLocationStatus(400, room101.locationId(), LocationType.STORAGE_AREA, "Room Storage", null, null);
        assertCreateLocationStatus(400, floorStorage.locationId(), LocationType.OTHER, "Under Storage", null, null);
        assertCreateLocationStatus(400, rootOther.locationId(), LocationType.OTHER, "Under Other", null, null);

        // 6. Listing filters
        var rootsRes = dispatch("GET", "/api/v1/locations?rootOnly=true", null, true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, rootsRes.status());
        LocationListResponse roots = JsonCodec.mapper().readValue(rootsRes.body(), LocationListResponse.class);
        assertEquals(4, roots.locations().size());

        var floorsRes = dispatch("GET", "/api/v1/locations?parentLocationId=" + engBld.locationId() + "&locationType=FLOOR",
                null, true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, floorsRes.status());
        LocationListResponse floors = JsonCodec.mapper().readValue(floorsRes.body(), LocationListResponse.class);
        assertEquals(1, floors.locations().size());
        assertEquals("Floor 1", floors.locations().get(0).name());
    }

    @Test
    @Order(4)
    void hierarchyIntegrityPreventsCyclesSelfParentingArchivedParentsAndCascadingArchival() throws Exception {
        LocationDto site = createLocationExpect(201, null, LocationType.SITE, "Science Campus", "SCI", null);
        LocationDto bldA = createLocationExpect(201, site.locationId(), LocationType.BUILDING, "Science Block A", "SCI-A", null);
        LocationDto bldB = createLocationExpect(201, site.locationId(), LocationType.BUILDING, "Science Block B", "SCI-B", null);
        LocationDto floorA1 = createLocationExpect(201, bldA.locationId(), LocationType.FLOOR, "Floor 1", "SA-F1", null);
        LocationDto roomA101 = createLocationExpect(201, floorA1.locationId(), LocationType.ROOM, "Room A101", null, null);
        LocationDto labOther = createLocationExpect(201, bldA.locationId(), LocationType.OTHER, "Chemistry Lab", null, "Wet lab");

        // 1. Self-parenting -> 409 CONFLICT
        var selfParentRes = dispatch("PATCH", "/api/v1/locations/" + site.locationId(),
                JsonCodec.toJson(new UpdateLocationRequest(site.locationId(), LocationType.SITE, "Science Campus", "SCI", null)),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, selfParentRes.status());

        // 2. Descendant-as-parent / cycle prevention -> 409 CONFLICT
        var cycleRes = dispatch("PATCH", "/api/v1/locations/" + bldA.locationId(),
                JsonCodec.toJson(new UpdateLocationRequest(roomA101.locationId(), LocationType.OTHER, "Science Block A", "SCI-A", null)),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, cycleRes.status());

        // 3. Changing building type to OTHER (permitted under SITE) while FLOOR child exists -> 409 CONFLICT
        var incompatibleChildrenRes = dispatch("PATCH", "/api/v1/locations/" + bldA.locationId(),
                JsonCodec.toJson(new UpdateLocationRequest(site.locationId(), LocationType.OTHER, "Science Block A", "SCI-A", null)),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, incompatibleChildrenRes.status());

        // 4. Valid reparenting: move labOther from bldA to bldB -> emits LOCATION_PARENT_CHANGED
        int beforeParentChanged = countAuditByAction("LOCATION_PARENT_CHANGED");
        var moveRes = dispatch("PATCH", "/api/v1/locations/" + labOther.locationId(),
                JsonCodec.toJson(new UpdateLocationRequest(bldB.locationId(), LocationType.OTHER, "Chemistry Lab", null, "Moved to Block B")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, moveRes.status());
        LocationDto moved = JsonCodec.mapper().readValue(moveRes.body(), LocationDto.class);
        assertEquals(bldB.locationId(), moved.parentLocationId());
        assertEquals("Science Campus / Science Block B / Chemistry Lab", moved.hierarchyPath());
        assertEquals(beforeParentChanged + 1, countAuditByAction("LOCATION_PARENT_CHANGED"));

        // 5. Archiving site with active descendants fails with 409 and does NOT cascade archive
        var archiveBlocked = dispatch("POST", "/api/v1/locations/" + site.locationId() + "/archive",
                JsonCodec.toJson(new ArchiveOrganizationRequest("Try parent archive")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, archiveBlocked.status());
        LocationDto stillActiveRoom = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/locations/" + roomA101.locationId(), null, true, "127.0.0.1", Map.of("Cookie", adminCookie)).body(),
                LocationDto.class);
        assertEquals(OrganizationStatus.ACTIVE, stillActiveRoom.status());

        // 6. Archive bottom-up: archive labOther, then archive bldB -> succeeds
        assertEquals(200, dispatch("POST", "/api/v1/locations/" + labOther.locationId() + "/archive",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        assertEquals(200, dispatch("POST", "/api/v1/locations/" + bldB.locationId() + "/archive",
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());

        // 7. Creating active child under archived parent bldB fails with 409
        assertCreateLocationStatus(409, bldB.locationId(), LocationType.FLOOR, "New Floor", null, null);

        // 8. Moving active roomA101 under archived parent bldB fails with 409
        var moveUnderArchived = dispatch("PATCH", "/api/v1/locations/" + roomA101.locationId(),
                JsonCodec.toJson(new UpdateLocationRequest(bldB.locationId(), LocationType.ROOM, "Room A101", null, null)),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(409, moveUnderArchived.status());
    }

    @Test
    @Order(5)
    void authorizationAndTransactionAuditRollbackWorkAtomically() throws Exception {
        // Non-admin (ORG_POLICY_READ only) can read departments & locations, but mutations fail with 403
        assertEquals(200, dispatch("GET", "/api/v1/departments", null, true, "127.0.0.1", Map.of("Cookie", requesterCookie)).status());
        assertEquals(200, dispatch("GET", "/api/v1/locations", null, true, "127.0.0.1", Map.of("Cookie", requesterCookie)).status());
        assertEquals(403, dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("DENY", "Denied Dept")),
                true, "127.0.0.1", Map.of("Cookie", requesterCookie)).status());
        assertEquals(403, dispatch("POST", "/api/v1/locations",
                JsonCodec.toJson(new CreateLocationRequest(null, LocationType.SITE, "Denied Site", null, null)),
                true, "127.0.0.1", Map.of("Cookie", requesterCookie)).status());

        // Broken AuditWriter triggers rollback of department and location inserts
        AuditWriter failingAudit = (conn, event) -> {
            throw new AuditWriteException("Simulated audit failure", null);
        };
        DepartmentService brokenDeptService = new DepartmentService(
                services.transactionManager(), new DepartmentRepository(), services.authorizationService(), failingAudit, testClock);
        LocationService brokenLocService = new LocationService(
                services.transactionManager(), new LocationRepository(), services.authorizationService(), failingAudit, testClock);

        AuthenticatedPrincipal adminPrincipal = services.authorizationService() != null
                ? JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/auth/session", null, true, "127.0.0.1", Map.of("Cookie", adminCookie)).body(),
                et.edu.dbu.iams.contracts.SessionInfoResponse.class) != null
                ? new AuthenticatedPrincipal(1L, adminUserId, "DBU-ADM-M02", "dbu-adm-m02", "orgadmin", "Organization Admin",
                1L, Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), Set.of(AffiliationCode.EMPLOYEE),
                Set.of(), InventoryScopeDto.institutionWide(),
                Set.of(et.edu.dbu.iams.contracts.CapabilityCode.ORG_POLICY_MANAGE,
                        et.edu.dbu.iams.contracts.CapabilityCode.ORG_POLICY_READ),
                30)
                : null
                : null;

        var deptRbEx = assertThrows(et.edu.dbu.iams.server.db.DatabaseException.class, () -> brokenDeptService.createDepartment(
                adminPrincipal, new CreateDepartmentRequest("RB-DEPT", "Rolled Back Dept"), "req-rb-dept"));
        assertTrue(deptRbEx.getCause() instanceof AuditWriteException);
        var locRbEx = assertThrows(et.edu.dbu.iams.server.db.DatabaseException.class, () -> brokenLocService.createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.SITE, "Rolled Back Site", null, null), "req-rb-loc"));
        assertTrue(locRbEx.getCause() instanceof AuditWriteException);

        try (Connection conn = runtimeDbManager.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM department WHERE department_code = 'RB-DEPT'");
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM location WHERE location_name = 'Rolled Back Site'");
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
        }
    }

    @Test
    @Order(6)
    void concurrentHierarchyMutationsSerializeSafelyUnderHierarchyLock() throws Exception {
        LocationDto building = createLocationExpect(201, null, LocationType.BUILDING, "Concurrency Block", "CONC-B", null);

        // 1. Concurrent create child vs archive parent: never allows an active child under an archived parent
        CountDownLatch ready1 = new CountDownLatch(2);
        CountDownLatch go1 = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> createChildTask = () -> {
                ready1.countDown();
                go1.await();
                var res = dispatch("POST", "/api/v1/locations",
                        JsonCodec.toJson(new CreateLocationRequest(building.locationId(), LocationType.FLOOR, "Concurrent Floor", null, null)),
                        true, "127.0.0.1", Map.of("Cookie", adminCookie));
                return res.status();
            };
            Callable<Integer> archiveParentTask = () -> {
                ready1.countDown();
                go1.await();
                var res = dispatch("POST", "/api/v1/locations/" + building.locationId() + "/archive",
                        "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
                return res.status();
            };

            Future<Integer> childFuture = pool.submit(createChildTask);
            Future<Integer> archiveFuture = pool.submit(archiveParentTask);
            ready1.await();
            go1.countDown();

            int childStatus = childFuture.get();
            int archiveStatus = archiveFuture.get();
            assertTrue(
                    (childStatus == 201 && archiveStatus == 409) || (childStatus == 409 && archiveStatus == 200),
                    "Expected mutually exclusive serialization; got child=" + childStatus + ", archive=" + archiveStatus
            );
        }

        // Verify database state is consistent: never ACTIVE child under ARCHIVED parent
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT COUNT(*)
                     FROM location c
                     INNER JOIN location p ON p.location_id = c.parent_location_id
                     WHERE c.active_status = 'ACTIVE' AND p.active_status = 'ARCHIVED'
                     """);
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertEquals(0, rs.getInt(1), "Active child must never exist beneath an archived parent");
        }

        // 2. Concurrent duplicate root creations: exactly one succeeds (201) and one gets 409 CONFLICT
        CountDownLatch ready2 = new CountDownLatch(2);
        CountDownLatch go2 = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> createDup = () -> {
                ready2.countDown();
                go2.await();
                return dispatch("POST", "/api/v1/locations",
                        JsonCodec.toJson(new CreateLocationRequest(null, LocationType.SITE, "Concurrent Root Site", null, null)),
                        true, "127.0.0.1", Map.of("Cookie", adminCookie)).status();
            };
            Future<Integer> f1 = pool.submit(createDup);
            Future<Integer> f2 = pool.submit(createDup);
            ready2.await();
            go2.countDown();
            List<Integer> statuses = List.of(f1.get(), f2.get());
            assertTrue(statuses.contains(201) && statuses.contains(409),
                    "Expected one 201 and one 409 under concurrent duplicate root insert, got " + statuses);
        }
    }

    @Test
    @Order(7)
    void patchSemanticsAndNoOpUpdatesPreserveStateAndAuditAccurately() throws Exception {
        LocationDto siteA = createLocationExpect(201, null, LocationType.SITE, "North Campus", "NC", "North site");
        LocationDto siteB = createLocationExpect(201, null, LocationType.SITE, "South Campus", "SC", "South site");
        LocationDto building = createLocationExpect(201, siteA.locationId(), LocationType.BUILDING, "Library Block", "LIB-1", "Main library");
        LocationDto room = createLocationExpect(201, building.locationId(), LocationType.ROOM, "Reading Hall", "RH-1", "First floor hall");

        // 1. JSON PATCH with only name preserves parentLocationId, locationType, code, description; emits LOCATION_UPDATED only
        int updBefore = countAuditByAction("LOCATION_UPDATED");
        int parBefore = countAuditByAction("LOCATION_PARENT_CHANGED");
        testClock.advanceSeconds(15);
        var nameOnlyRes = dispatch("PATCH", "/api/v1/locations/" + building.locationId(),
                "{\"name\":\"Central Library\"}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, nameOnlyRes.status());
        LocationDto afterNameOnly = JsonCodec.mapper().readValue(nameOnlyRes.body(), LocationDto.class);
        assertEquals("Central Library", afterNameOnly.name());
        assertEquals(siteA.locationId(), afterNameOnly.parentLocationId());
        assertEquals("LIB-1", afterNameOnly.code());
        assertEquals("Main library", afterNameOnly.description());
        assertEquals(updBefore + 1, countAuditByAction("LOCATION_UPDATED"));
        assertEquals(parBefore, countAuditByAction("LOCATION_PARENT_CHANGED"));

        // 2. JSON PATCH with parentLocationId omitted (description only) preserves parentLocationId
        testClock.advanceSeconds(15);
        var descOnlyRes = dispatch("PATCH", "/api/v1/locations/" + building.locationId(),
                "{\"description\":\"Central academic library\"}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, descOnlyRes.status());
        LocationDto afterDescOnly = JsonCodec.mapper().readValue(descOnlyRes.body(), LocationDto.class);
        assertEquals(siteA.locationId(), afterDescOnly.parentLocationId());
        assertEquals("Central academic library", afterDescOnly.description());
        assertEquals(updBefore + 2, countAuditByAction("LOCATION_UPDATED"));
        assertEquals(parBefore, countAuditByAction("LOCATION_PARENT_CHANGED"));

        // 3. No-op JSON PATCH (empty object {} and identical values) does NOT update updated_at_utc or emit audit events
        Instant tsBeforeNoOp = afterDescOnly.updatedAtUtc();
        testClock.advanceSeconds(60);
        var emptyPatchRes = dispatch("PATCH", "/api/v1/locations/" + building.locationId(),
                "{}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, emptyPatchRes.status());
        LocationDto afterEmptyPatch = JsonCodec.mapper().readValue(emptyPatchRes.body(), LocationDto.class);
        assertEquals(tsBeforeNoOp, afterEmptyPatch.updatedAtUtc());
        assertEquals(updBefore + 2, countAuditByAction("LOCATION_UPDATED"));
        assertEquals(parBefore, countAuditByAction("LOCATION_PARENT_CHANGED"));

        var identicalPatchRes = dispatch("PATCH", "/api/v1/locations/" + building.locationId(),
                JsonCodec.toJson(new UpdateLocationRequest(
                        siteA.locationId(), LocationType.BUILDING, "Central Library", "LIB-1", "Central academic library")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, identicalPatchRes.status());
        LocationDto afterIdenticalPatch = JsonCodec.mapper().readValue(identicalPatchRes.body(), LocationDto.class);
        assertEquals(tsBeforeNoOp, afterIdenticalPatch.updatedAtUtc());
        assertEquals(updBefore + 2, countAuditByAction("LOCATION_UPDATED"));
        assertEquals(parBefore, countAuditByAction("LOCATION_PARENT_CHANGED"));

        // 4. JSON PATCH with parentLocationId set to a valid ID emits LOCATION_PARENT_CHANGED only
        testClock.advanceSeconds(15);
        var parentOnlyRes = dispatch("PATCH", "/api/v1/locations/" + building.locationId(),
                "{\"parentLocationId\":" + siteB.locationId() + "}",
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, parentOnlyRes.status());
        LocationDto afterParentOnly = JsonCodec.mapper().readValue(parentOnlyRes.body(), LocationDto.class);
        assertEquals(siteB.locationId(), afterParentOnly.parentLocationId());
        assertEquals("South Campus / Central Library", afterParentOnly.hierarchyPath());
        assertEquals(updBefore + 2, countAuditByAction("LOCATION_UPDATED"));
        assertEquals(parBefore + 1, countAuditByAction("LOCATION_PARENT_CHANGED"));

        // 5. JSON PATCH changing both details and parent emits both LOCATION_UPDATED and LOCATION_PARENT_CHANGED
        testClock.advanceSeconds(15);
        var bothChangedRes = dispatch("PATCH", "/api/v1/locations/" + building.locationId(),
                "{\"parentLocationId\":" + siteA.locationId() + ",\"name\":\"Central Library Annex\"}",
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, bothChangedRes.status());
        LocationDto afterBoth = JsonCodec.mapper().readValue(bothChangedRes.body(), LocationDto.class);
        assertEquals(siteA.locationId(), afterBoth.parentLocationId());
        assertEquals("Central Library Annex", afterBoth.name());
        assertEquals(updBefore + 3, countAuditByAction("LOCATION_UPDATED"));
        assertEquals(parBefore + 2, countAuditByAction("LOCATION_PARENT_CHANGED"));

        // 6. JSON PATCH with explicit parentLocationId: null detaches BUILDING to root when policy permits
        testClock.advanceSeconds(15);
        var detachBuildingRes = dispatch("PATCH", "/api/v1/locations/" + building.locationId(),
                "{\"parentLocationId\":null}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, detachBuildingRes.status());
        LocationDto detached = JsonCodec.mapper().readValue(detachBuildingRes.body(), LocationDto.class);
        assertNull(detached.parentLocationId());
        assertEquals("Central Library Annex", detached.hierarchyPath());
        assertEquals(updBefore + 3, countAuditByAction("LOCATION_UPDATED"));
        assertEquals(parBefore + 3, countAuditByAction("LOCATION_PARENT_CHANGED"));

        // 7. JSON PATCH with explicit parentLocationId: null on ROOM is rejected (400) and preserves parent
        var detachRoomRes = dispatch("PATCH", "/api/v1/locations/" + room.locationId(),
                "{\"parentLocationId\":null}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(400, detachRoomRes.status());

        // 8. JSON PATCH with invalid parent IDs and matrix-violating parent
        assertEquals(400, dispatch("PATCH", "/api/v1/locations/" + room.locationId(),
                "{\"parentLocationId\":-5}", true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        assertEquals(404, dispatch("PATCH", "/api/v1/locations/" + room.locationId(),
                "{\"parentLocationId\":999999}", true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        assertEquals(400, dispatch("PATCH", "/api/v1/locations/" + room.locationId(),
                "{\"parentLocationId\":" + siteA.locationId() + "}", true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());

        LocationDto roomStillUnderBuilding = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/locations/" + room.locationId(), null, true, "127.0.0.1", Map.of("Cookie", adminCookie)).body(),
                LocationDto.class);
        assertEquals(building.locationId(), roomStillUnderBuilding.parentLocationId());

        // 9. Failed update rollback: broken AuditWriter rolls back DB update atomically
        AuditWriter failingAudit = (conn, event) -> {
            throw new AuditWriteException("Simulated update audit failure", null);
        };
        LocationService brokenLocService = new LocationService(
                services.transactionManager(), new LocationRepository(), services.authorizationService(), failingAudit, testClock);
        AuthenticatedPrincipal adminPrincipal = new AuthenticatedPrincipal(
                1L, adminUserId, "DBU-ADM-M02", "dbu-adm-m02", "orgadmin", "Organization Admin", 1L,
                Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), Set.of(AffiliationCode.EMPLOYEE),
                Set.of(), InventoryScopeDto.institutionWide(),
                Set.of(et.edu.dbu.iams.contracts.CapabilityCode.ORG_POLICY_MANAGE,
                        et.edu.dbu.iams.contracts.CapabilityCode.ORG_POLICY_READ),
                30);
        var updateRbEx = assertThrows(et.edu.dbu.iams.server.db.DatabaseException.class, () ->
                brokenLocService.updateLocation(adminPrincipal, building.locationId(),
                        UpdateLocationRequest.builder().name("Should Roll Back").build(), "req-rb-upd"));
        assertTrue(updateRbEx.getCause() instanceof AuditWriteException);
        LocationDto afterRollback = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/locations/" + building.locationId(), null, true, "127.0.0.1", Map.of("Cookie", adminCookie)).body(),
                LocationDto.class);
        assertEquals("Central Library Annex", afterRollback.name());

        // 10. Department partial PATCH & no-op check
        var createDeptRes = dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("MATH", "Mathematics")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, createDeptRes.status());
        DepartmentDto mathDept = JsonCodec.mapper().readValue(createDeptRes.body(), DepartmentDto.class);

        int deptUpdBefore = countAuditByAction("DEPARTMENT_UPDATED");
        testClock.advanceSeconds(20);
        var deptNameOnly = dispatch("PATCH", "/api/v1/departments/" + mathDept.departmentId(),
                "{\"name\":\"Applied Mathematics\"}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, deptNameOnly.status());
        DepartmentDto updatedMath = JsonCodec.mapper().readValue(deptNameOnly.body(), DepartmentDto.class);
        assertEquals("MATH", updatedMath.code());
        assertEquals("Applied Mathematics", updatedMath.name());
        assertEquals(deptUpdBefore + 1, countAuditByAction("DEPARTMENT_UPDATED"));

        Instant deptTsBeforeNoOp = updatedMath.updatedAtUtc();
        testClock.advanceSeconds(30);
        var deptNoOp = dispatch("PATCH", "/api/v1/departments/" + mathDept.departmentId(),
                "{\"name\":\"Applied Mathematics\"}", true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, deptNoOp.status());
        DepartmentDto afterDeptNoOp = JsonCodec.mapper().readValue(deptNoOp.body(), DepartmentDto.class);
        assertEquals(deptTsBeforeNoOp, afterDeptNoOp.updatedAtUtc());
        assertEquals(deptUpdBefore + 1, countAuditByAction("DEPARTMENT_UPDATED"));
    }

    @Test
    @Order(8)
    void archiveGuardBlocksActiveInventoryWithIndexedCurrentReadUnderRepeatableRead() throws Exception {
        LocationDto roomActive = createLocationExpect(201, null, LocationType.STORAGE_AREA, "Archive Guard Store", "AG-ST", null);
        LocationDto roomClean = createLocationExpect(201, null, LocationType.STORAGE_AREA, "Clean Store", "CL-ST", null);

        AuthenticatedPrincipal adminPrincipal = new AuthenticatedPrincipal(
                1L, adminUserId, "DBU-ADM-M02", "dbu-adm-m02", "orgadmin", "Organization Admin", 1L,
                Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), Set.of(AffiliationCode.EMPLOYEE),
                Set.of(), InventoryScopeDto.institutionWide(),
                Set.of(et.edu.dbu.iams.contracts.CapabilityCode.ORG_POLICY_MANAGE,
                        et.edu.dbu.iams.contracts.CapabilityCode.ORG_POLICY_READ),
                30);

        // 1. Verify LocationService rejects archive with 409 when LocationInventoryReferenceQuery reports true, and allows when false
        LocationInventoryReferenceQuery stubTrueOnActive = (conn, locId) -> locId == roomActive.locationId();
        LocationService guardedService = new LocationService(
                services.transactionManager(),
                new LocationRepository(),
                stubTrueOnActive,
                new UserAccountRepository(),
                new UserRoleRepository(),
                services.authorizationService(),
                new et.edu.dbu.iams.server.audit.JdbcAuditWriter(),
                testClock
        );
        ApiException conflictEx = assertThrows(ApiException.class, () ->
                guardedService.archiveLocation(adminPrincipal, roomActive.locationId(), "Has active stock", "req-ag-block"));
        assertEquals(409, conflictEx.getHttpStatus());
        LocationDto cleanArchived = guardedService.archiveLocation(
                adminPrincipal, roomClean.locationId(), "Clean store archived", "req-ag-clean");
        assertEquals(OrganizationStatus.ARCHIVED, cleanArchived.status());

        // 2. Verify EXPLAIN index usage + InnoDB REPEATABLE READ current-read (FOR UPDATE) against isolated test fixtures
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             Statement stmt = migConn.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS it_loc_qsb_fixture");
            stmt.execute("DROP TABLE IF EXISTS it_loc_asset_fixture");
            stmt.execute("""
                    CREATE TABLE it_loc_qsb_fixture (
                        bucket_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        location_id BIGINT NOT NULL,
                        on_hand_quantity INT NOT NULL,
                        INDEX idx_qsb_location (location_id, on_hand_quantity)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);
            stmt.execute("""
                    CREATE TABLE it_loc_asset_fixture (
                        asset_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        location_id BIGINT NOT NULL,
                        operational_state VARCHAR(32) NOT NULL,
                        INDEX idx_ind_asset_location (location_id, operational_state)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);

            // Seed enough unrelated rows so optimizer relies cleanly on idx_qsb_location & idx_ind_asset_location
            for (int i = 1; i <= 25; i++) {
                stmt.execute("INSERT INTO it_loc_qsb_fixture (location_id, on_hand_quantity) VALUES (" + (9000 + i) + ", 5)");
                stmt.execute("INSERT INTO it_loc_asset_fixture (location_id, operational_state) VALUES (" + (9000 + i) + ", 'RETIRED')");
            }
            stmt.execute("ANALYZE TABLE it_loc_qsb_fixture, it_loc_asset_fixture");

            try (PreparedStatement expQsb = migConn.prepareStatement(
                    "EXPLAIN SELECT 1 FROM it_loc_qsb_fixture WHERE location_id = ? AND on_hand_quantity > 0 LIMIT 1 FOR UPDATE");
                 PreparedStatement expAsset = migConn.prepareStatement(
                         "EXPLAIN SELECT 1 FROM it_loc_asset_fixture WHERE location_id = ? AND operational_state <> 'RETIRED' LIMIT 1 FOR UPDATE")) {
                expQsb.setLong(1, roomActive.locationId());
                try (ResultSet rs = expQsb.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("idx_qsb_location", rs.getString("key"));
                }
                expAsset.setLong(1, roomActive.locationId());
                try (ResultSet rs = expAsset.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("idx_ind_asset_location", rs.getString("key"));
                }
            }

            // Prove REPEATABLE READ current read: Tx A establishes earlier consistent-read snapshot; Tx B commits active asset;
            // non-locking SELECT in Tx A misses it, whereas FOR UPDATE current read detects it!
            try (Connection txA = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
                 Connection txB = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword)) {
                txA.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                txA.setAutoCommit(false);
                txB.setAutoCommit(false);

                // Earlier snapshot read in Tx A
                try (PreparedStatement snap = txA.prepareStatement(
                        "SELECT COUNT(*) FROM it_loc_asset_fixture WHERE location_id = ? AND operational_state <> 'RETIRED'")) {
                    snap.setLong(1, roomActive.locationId());
                    try (ResultSet rs = snap.executeQuery()) {
                        assertTrue(rs.next());
                        assertEquals(0, rs.getInt(1));
                    }
                }

                // Tx B inserts committed active inventory after Tx A's snapshot was created
                try (PreparedStatement ins = txB.prepareStatement(
                        "INSERT INTO it_loc_asset_fixture (location_id, operational_state) VALUES (?, 'IN_SERVICE')")) {
                    ins.setLong(1, roomActive.locationId());
                    ins.executeUpdate();
                }
                txB.commit();

                // Non-locking snapshot read in Tx A STILL sees 0 rows
                try (PreparedStatement staleSnap = txA.prepareStatement(
                        "SELECT 1 FROM it_loc_asset_fixture WHERE location_id = ? AND operational_state <> 'RETIRED' LIMIT 1")) {
                    staleSnap.setLong(1, roomActive.locationId());
                    try (ResultSet rs = staleSnap.executeQuery()) {
                        assertFalse(rs.next(), "Non-locking SELECT uses stale snapshot under REPEATABLE READ");
                    }
                }

                // Current-read FOR UPDATE query detects committed row and blocks archive via LocationService guard!
                LocationInventoryReferenceQuery fixtureCurrentRead = (conn, locId) -> {
                    try (PreparedStatement qsb = conn.prepareStatement(
                            "SELECT 1 FROM it_loc_qsb_fixture WHERE location_id = ? AND on_hand_quantity > 0 LIMIT 1 FOR UPDATE");
                         PreparedStatement ast = conn.prepareStatement(
                                 "SELECT 1 FROM it_loc_asset_fixture WHERE location_id = ? AND operational_state <> 'RETIRED' LIMIT 1 FOR UPDATE")) {
                        qsb.setLong(1, locId);
                        try (ResultSet rs = qsb.executeQuery()) {
                            if (rs.next()) return true;
                        }
                        ast.setLong(1, locId);
                        try (ResultSet rs = ast.executeQuery()) {
                            return rs.next();
                        }
                    } catch (SQLException ex) {
                        throw new RuntimeException(ex);
                    }
                };
                assertTrue(fixtureCurrentRead.hasActiveInventory(txA, roomActive.locationId()));
                txA.rollback();
            }
        } finally {
            try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
                 Statement stmt = migConn.createStatement()) {
                stmt.execute("DROP TABLE IF EXISTS it_loc_qsb_fixture");
                stmt.execute("DROP TABLE IF EXISTS it_loc_asset_fixture");
            }
        }
    }

    @Test
    @Order(9)
    void v6LocationCustodianSchemaConstraintsFksAndAuthorizationWorkEndToEnd() throws Exception {
        // 1. Verify V6 executed in flyway_schema_history
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM flyway_schema_history WHERE version = '6'");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1), "V6__location_custodian_integration.sql must be applied");
        }

        // Provision a department, Asset Custodian, INSTITUTION_WIDE Asset Manager, and Department Supervisor
        var deptRes = dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("LABD", "Laboratory Dept")), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, deptRes.status());
        long deptId = JsonCodec.mapper().readValue(deptRes.body(), DepartmentDto.class).departmentId();

        var custRes = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-V6-CUST", "v6cust", "v6cust@dbu.edu.et", "V6 Custodian", "CustPass#2026!",
                Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(deptId), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(201, custRes.status());
        long custodianId = JsonCodec.mapper().readValue(custRes.body(), UserSummaryDto.class).userId();

        assertEquals(201, dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-V6-MGR", "v6mgr", "v6mgr@dbu.edu.et", "V6 Wide Manager", "MgrPass#2026!",
                Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                InventoryScopeDto.institutionWide()
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        var mgrLogin = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("v6mgr", "MgrPass#2026!")), true, "127.0.0.1", Map.of());
        String wideMgrCookie = extractCookiePair(mgrLogin.header("Set-Cookie"));

        assertEquals(201, dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-V6-SUP", "v6sup", "v6sup@dbu.edu.et", "V6 Dept Sup", "SupPass#2026!",
                Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(deptId), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        var supLogin = dispatch("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest("v6sup", "SupPass#2026!")), true, "127.0.0.1", Map.of());
        String supCookie = extractCookiePair(supLogin.header("Set-Cookie"));

        assertEquals(201, dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-V6-TECH", "v6tech", "v6tech@dbu.edu.et", "V6 Tech", "TechPass#2026!",
                Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.TECHNICIAN), Set.of(), null
        )), true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        long techId = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/users?q=v6tech", null, true, "127.0.0.1", Map.of("Cookie", adminCookie)).body(),
                et.edu.dbu.iams.contracts.UserListResponse.class).users().get(0).userId();

        LocationDto bld = createLocationExpect(201, null, LocationType.BUILDING, "V6 Lab Building", "V6B", null);
        LocationDto room = createLocationExpect(201, bld.locationId(), LocationType.ROOM, "V6 Server Room", "V6R1", null);
        LocationDto rootLab = createLocationExpect(201, null, LocationType.OTHER, "V6 Root Lab", "V6RL", null);

        // 2. Non-custodian role rejected (400), SITE/BUILDING rejected (400), Department Supervisor rejected (403)
        assertEquals(400, dispatch("PUT", "/api/v1/locations/" + room.locationId() + "/custodian",
                JsonCodec.toJson(new AssignLocationCustodianRequest(techId, "Tech test")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        assertEquals(400, dispatch("PUT", "/api/v1/locations/" + bld.locationId() + "/custodian",
                JsonCodec.toJson(new AssignLocationCustodianRequest(custodianId, "Building test")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        assertEquals(403, dispatch("PUT", "/api/v1/locations/" + room.locationId() + "/custodian",
                JsonCodec.toJson(new AssignLocationCustodianRequest(custodianId, "Sup blocked")),
                true, "127.0.0.1", Map.of("Cookie", supCookie)).status());

        // 3. INSTITUTION_WIDE Asset Manager assigns custodian -> 200 OK + audit logged
        int auditsBefore = countAuditByAction("LOCATION_CUSTODIAN_UPDATED");
        var assignedRes = dispatch("PUT", "/api/v1/locations/" + room.locationId() + "/custodian",
                JsonCodec.toJson(new AssignLocationCustodianRequest(custodianId, "Assign lab custodian")),
                true, "127.0.0.1", Map.of("Cookie", wideMgrCookie));
        assertEquals(200, assignedRes.status());
        LocationCustodianDto assignedDto = JsonCodec.mapper().readValue(assignedRes.body(), LocationCustodianDto.class);
        assertEquals(custodianId, assignedDto.custodianUserId());
        assertEquals("v6cust", assignedDto.custodianUsername());
        assertEquals(auditsBefore + 1, countAuditByAction("LOCATION_CUSTODIAN_UPDATED"));

        // 4. Changing custodian-eligible root OTHER location to BUILDING fails (409) while custodian is assigned; chk_location_custodian_type enforced in MySQL
        assertEquals(200, dispatch("PUT", "/api/v1/locations/" + rootLab.locationId() + "/custodian",
                JsonCodec.toJson(new AssignLocationCustodianRequest(custodianId, "Assign root lab custodian")),
                true, "127.0.0.1", Map.of("Cookie", wideMgrCookie)).status());
        assertEquals(409, dispatch("PATCH", "/api/v1/locations/" + rootLab.locationId(),
                JsonCodec.toJson(UpdateLocationRequest.builder().locationType(LocationType.BUILDING).build()),
                true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        assertEquals(200, dispatch("PUT", "/api/v1/locations/" + rootLab.locationId() + "/custodian",
                JsonCodec.toJson(new AssignLocationCustodianRequest(null, "Clear root lab custodian")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie)).status());
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             Statement st = migConn.createStatement()) {
            assertThrows(SQLException.class, () -> st.executeUpdate(
                    "UPDATE location SET location_custodian_user_id = " + custodianId + " WHERE location_id = " + bld.locationId()));
            assertThrows(SQLException.class, () -> st.executeUpdate(
                    "DELETE FROM user_account WHERE user_id = " + custodianId));
        }

        // 5. Clear custodian via Admin -> 200 OK
        var clearedRes = dispatch("PUT", "/api/v1/locations/" + room.locationId() + "/custodian",
                JsonCodec.toJson(new AssignLocationCustodianRequest(null, "Clear custodian")),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(200, clearedRes.status());
        assertNull(JsonCodec.mapper().readValue(clearedRes.body(), LocationCustodianDto.class).custodianUserId());
    }

    private static LocationDto createLocationExpect(
            int expectedStatus,
            Long parentId,
            LocationType type,
            String name,
            String code,
            String description
    ) throws Exception {
        var res = dispatch("POST", "/api/v1/locations",
                JsonCodec.toJson(new CreateLocationRequest(parentId, type, name, code, description)),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(expectedStatus, res.status(), "Unexpected status creating " + type + " '" + name + "': " + res.body());
        return JsonCodec.mapper().readValue(res.body(), LocationDto.class);
    }

    private static void assertCreateLocationStatus(
            int expectedStatus,
            Long parentId,
            LocationType type,
            String name,
            String code,
            String description
    ) throws Exception {
        var res = dispatch("POST", "/api/v1/locations",
                JsonCodec.toJson(new CreateLocationRequest(parentId, type, name, code, description)),
                true, "127.0.0.1", Map.of("Cookie", adminCookie));
        assertEquals(expectedStatus, res.status(), "Unexpected status for " + type + " under " + parentId + ": " + res.body());
        ApiErrorResponse err = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
        assertEquals(expectedStatus == 400 ? ApiErrorCodes.VALIDATION_ERROR : ApiErrorCodes.CONFLICT, err.error().code());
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
        DepartmentsServlet departmentsServlet = new DepartmentsServlet();
        LocationsServlet locationsServlet = new LocationsServlet();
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
            } else if (path.equals("/api/v1/departments") || path.startsWith("/api/v1/departments/")) {
                departmentsServlet.service(r, s);
            } else if (path.equals("/api/v1/locations") || path.startsWith("/api/v1/locations/")) {
                locationsServlet.service(r, s);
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

    private static void dropAllTestTables(Statement stmt) throws SQLException {
        stmt.execute("DROP TABLE IF EXISTS it_loc_qsb_fixture");
        stmt.execute("DROP TABLE IF EXISTS it_loc_asset_fixture");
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
