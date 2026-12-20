package et.edu.dbu.iams.server;

import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionLineDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryListResponse;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.ApproveCorrectionRequest;
import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.CorrectionNoteDto;
import et.edu.dbu.iams.contracts.CorrectionStatus;
import et.edu.dbu.iams.contracts.CorrectionType;
import et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateDateCorrectionRequest;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLineCorrectionRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.LoginRequest;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.PatchAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.PatchAcquisitionRequest;
import et.edu.dbu.iams.contracts.RecordDeliveryRequest;
import et.edu.dbu.iams.contracts.RejectCorrectionRequest;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.contracts.UpdateAssetTypeRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.auth.SessionCookieWriter;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.MigrationRunner;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import et.edu.dbu.iams.server.integration.AcquisitionLineProvenance;
import et.edu.dbu.iams.server.integration.AcquisitionRegistrationConsumptionResult;
import et.edu.dbu.iams.server.integration.DefaultAssetTypeInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.FailClosedActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.JdbcAssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.integration.ProvisionRequestLineSummary;
import et.edu.dbu.iams.server.json.JsonCodec;
import et.edu.dbu.iams.server.servlet.ServletTestHarness;
import et.edu.dbu.iams.server.servlet.acquisition.AcquisitionCorrectionsServlet;
import et.edu.dbu.iams.server.servlet.acquisition.AcquisitionsServlet;
import et.edu.dbu.iams.server.servlet.auth.AuthServlet;
import et.edu.dbu.iams.server.servlet.auth.BootstrapServlet;
import et.edu.dbu.iams.server.servlet.catalogue.AssetTypesServlet;
import et.edu.dbu.iams.server.servlet.catalogue.CategoriesServlet;
import et.edu.dbu.iams.server.servlet.organization.DepartmentsServlet;
import et.edu.dbu.iams.server.servlet.users.UsersServlet;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real MySQL 8.0+ integration and concurrency test suite for M03 Asset Catalogue & Acquisitions.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class M03CatalogueAndAcquisitionsIT {

    private static String dbUrl;
    private static String migrationUser;
    private static String migrationPassword;
    private static String runtimeUser;
    private static String runtimePassword;

    private static ServerConfig runtimeConfig;
    private static DatabaseManager runtimeDbManager;
    private static ServerServices services;
    private static ServletContext servletContext;
    private static Clock testClock;

    private static String admin1Cookie;
    private static String admin2Cookie;
    private static String wideMgrCookie;
    private static String restrictedMgrCookie;
    private static String adminAssetMgrCookie;

    private static AuthenticatedPrincipal wideMgrPrincipal;
    private static AuthenticatedPrincipal admin1Principal;

    private static long deptId;
    private static long compCatId;
    private static long labCatId;
    private static long laptopTypeId;
    private static long markerTypeId;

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

        MigrateResult migrateResult = MigrationRunner.migrate(dbUrl, migrationUser, migrationPassword);
        assertTrue(migrateResult.migrationsExecuted >= 8,
                "Expected at least V1 -> V8 migrations to execute");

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
        testClock = Clock.fixed(Instant.parse("2026-12-09T10:00:00Z"), ZoneId.of("Africa/Addis_Ababa"));
        services = ServerServices.createDefault(runtimeConfig, runtimeDbManager);
        // Re-create with deterministic fixed clock for business date assertions
        services = ServerServices.create(
                runtimeConfig,
                runtimeDbManager,
                new JdbcDepartmentDirectory(),
                new JdbcAssetCategoryDirectory(),
                new FailClosedActiveCustodyQuery(),
                new FailClosedOpenWorkflowAssignmentGateway(),
                new FailClosedEscalationQueueGateway(),
                testClock
        );

        servletContext = ServletTestHarness.stubServletContext();
        servletContext.setAttribute(AppBootstrapListener.CONFIG_ATTR, runtimeConfig);
        servletContext.setAttribute(AppBootstrapListener.DB_MANAGER_ATTR, runtimeDbManager);
        servletContext.setAttribute(AppBootstrapListener.SERVICES_ATTR, services);

        bootstrapAndProvisionActors();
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
    void schemaGrantsAndCheckConstraintsEnforceLeastPrivilegeAndPolicies() throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT TABLE_NAME, ENGINE, TABLE_COLLATION
                    FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN (
                        'asset_category', 'asset_type', 'acquisition_code_sequence',
                        'acquisition', 'acquisition_line', 'acquisition_delivery',
                        'acquisition_correction_note', 'asset_manager_scope_category'
                    )
                    """);
                 ResultSet rs = ps.executeQuery()) {
                int count = 0;
                while (rs.next()) {
                    assertEquals("InnoDB", rs.getString("ENGINE"));
                    assertEquals("utf8mb4_unicode_ci", rs.getString("TABLE_COLLATION"));
                    count++;
                }
                assertEquals(8, count);
            }

            // V6 (M02 location custodian integration) is now applied prior to future V7
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '6'");
                 ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }

            // DELETE by iams_runtime must fail on all M03 tables
            for (String table : List.of(
                    "asset_category", "asset_type", "acquisition_code_sequence",
                    "acquisition", "acquisition_line", "acquisition_delivery", "acquisition_correction_note")) {
                try (Statement st = conn.createStatement()) {
                    assertThrows(SQLException.class, () -> st.execute("DELETE FROM " + table + " WHERE 1=0"));
                }
            }

            // UPDATE by iams_runtime must fail on acquisition_delivery
            try (Statement st = conn.createStatement()) {
                assertThrows(SQLException.class,
                        () -> st.execute("UPDATE acquisition_delivery SET quantity_received = 99 WHERE 1=0"));
            }
        }

        // DB CHECK constraint chk_asset_type_quantity_flags rejects QUANTITY_TRACKED with borrow_eligible=1
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             PreparedStatement ps = migConn.prepareStatement("""
                     INSERT INTO asset_type (
                         category_id, type_name, type_name_canonical, manufacturer_canonical, model_canonical,
                         inventory_mode, borrow_eligible, mandatory_custodian, active_status,
                         created_by_user_id, updated_by_user_id, created_at_utc, updated_at_utc
                     ) VALUES (?, 'BadBulk', 'BADBULK', '', '', 'QUANTITY_TRACKED', 1, 0, 'ACTIVE', 1, 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                     """)) {
            ps.setLong(1, compCatId);
            assertThrows(SQLException.class, ps::executeUpdate);
        }
    }

    @Test
    @Order(2)
    void catalogueRulesOptionalManufacturerModelQuantityFlagsAndV5ScopeRegression() throws Exception {
        // OD-M03-06: Restricted Asset Manager cannot create top-level category (403)
        var restrictedCatRes = dispatch("POST", "/api/v1/catalogue/categories",
                JsonCodec.toJson(new CreateAssetCategoryRequest("FURN", "Furniture", "Office furniture")),
                restrictedMgrCookie);
        assertEquals(403, restrictedCatRes.status());

        // OD-M03-02: Optional manufacturer & model nullable + composite uniqueness 409
        var createdMarker = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, "MRK-01", "Whiteboard Marker", null, null,
                        "Generic bulk marker", InventoryMode.QUANTITY_TRACKED, false, false)),
                wideMgrCookie);
        assertEquals(201, createdMarker.status());
        AssetTypeDto marker = JsonCodec.mapper().readValue(createdMarker.body(), AssetTypeDto.class);
        markerTypeId = marker.assetTypeId();
        assertNull(marker.manufacturer());
        assertNull(marker.model());

        var dupMarker = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, null, "  whiteboard   marker ", "   ", null,
                        null, InventoryMode.QUANTITY_TRACKED, false, false)),
                wideMgrCookie);
        assertEquals(409, dupMarker.status());

        // OD-M03-03: QUANTITY_TRACKED rejects borrowEligible=true or mandatoryCustodian=true -> 400
        var badBulk = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, null, "Staples", null, null, null,
                        InventoryMode.QUANTITY_TRACKED, false, true)),
                wideMgrCookie);
        assertEquals(400, badBulk.status());

        // No-op PATCH emits zero audit events
        int auditsBefore = countAudits("ASSET_TYPE_UPDATED");
        var noopPatch = dispatch("PATCH", "/api/v1/catalogue/types/" + markerTypeId, "{}", wideMgrCookie);
        assertEquals(200, noopPatch.status());
        assertEquals(auditsBefore, countAudits("ASSET_TYPE_UPDATED"));

        // M01 V5 Category-Scope Regression: restrictedMgr has scope [compCatId] only (not labCatId)
        var inScopeTypeRes = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, "LAP-01", "Laptop", "Lenovo", "ThinkPad T14",
                        "Staff laptop", InventoryMode.INDIVIDUALLY_TRACKED, true, true)),
                restrictedMgrCookie);
        assertEquals(201, inScopeTypeRes.status());
        laptopTypeId = JsonCodec.mapper().readValue(inScopeTypeRes.body(), AssetTypeDto.class).assetTypeId();

        var outScopeTypeRes = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        labCatId, "MIC-01", "Microscope", null, null, null,
                        InventoryMode.INDIVIDUALLY_TRACKED, false, true)),
                restrictedMgrCookie);
        assertEquals(403, outScopeTypeRes.status());

        // Archiving category with active child types fails with 409
        var archiveBusyCat = dispatch("POST", "/api/v1/catalogue/categories/" + compCatId + "/archive",
                "{}", wideMgrCookie);
        assertEquals(409, archiveBusyCat.status());
    }

    @Test
    @Order(3)
    void concurrentAcquisitionCodeGenerationAndManualCollisionAreAtomic() throws Exception {
        // 8 concurrent threads create acquisitions with blank acquisitionCode -> 8 distinct ACQ-2026-NNNN codes
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                CreateAcquisitionRequest req = new CreateAcquisitionRequest(
                        null,
                        AcquisitionType.PURCHASE,
                        LocalDate.of(2026, 12, 5),
                        "Concurrent Vendor #" + idx,
                        null,
                        List.of(new CreateAcquisitionLineRequest(
                                markerTypeId, new BigDecimal("15.00"), "ETB",
                                10, 0, null, null, null, null, null))
                );
                var res = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(req), wideMgrCookie);
                assertEquals(201, res.status(), "Concurrent code gen failed: " + res.body());
                return JsonCodec.mapper().readValue(res.body(), AcquisitionDetailDto.class).acquisitionCode();
            }));
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        go.countDown();
        Set<String> generatedCodes = new java.util.HashSet<>();
        for (Future<String> f : futures) {
            String code = f.get(15, TimeUnit.SECONDS);
            assertTrue(code.startsWith("ACQ-2026-"), "Unexpected code format: " + code);
            assertTrue(generatedCodes.add(code), "Duplicate generated code: " + code);
        }
        assertEquals(threads, generatedCodes.size());

        // 2 concurrent threads submit identical manual code -> 1 commits (201), 1 gets 409
        CountDownLatch r2 = new CountDownLatch(2);
        CountDownLatch g2 = new CountDownLatch(1);
        List<Future<Integer>> manualFutures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            manualFutures.add(pool.submit(() -> {
                r2.countDown();
                g2.await(5, TimeUnit.SECONDS);
                CreateAcquisitionRequest req = new CreateAcquisitionRequest(
                        "MAN-2026-DUP",
                        AcquisitionType.DONATION,
                        LocalDate.of(2026, 12, 4),
                        "Donor Org",
                        null,
                        List.of(new CreateAcquisitionLineRequest(
                                markerTypeId, BigDecimal.ZERO, "ETB",
                                5, 5, LocalDate.of(2026, 12, 1), "GRN-DON", null, null, null))
                );
                return dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(req), wideMgrCookie).status();
            }));
        }
        assertTrue(r2.await(5, TimeUnit.SECONDS));
        g2.countDown();
        List<Integer> statuses = List.of(
                manualFutures.get(0).get(10, TimeUnit.SECONDS),
                manualFutures.get(1).get(10, TimeUnit.SECONDS));
        assertTrue(statuses.containsAll(List.of(201, 409)), "Expected 201 and 409, got: " + statuses);
        pool.shutdownNow();
    }

    @Test
    @Order(4)
    void multiLineRollbackDeliveryDatesAndProvisionLineFailClosed503() throws Exception {
        // Multi-line rollback when line 2 references non-existent AssetType
        long beforeAcqCount = countRows("acquisition");
        var failMulti = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                "ACQ-ROLLBACK-01",
                AcquisitionType.PURCHASE,
                LocalDate.of(2026, 12, 5),
                "Rollback Supplier",
                null,
                List.of(
                        new CreateAcquisitionLineRequest(
                                laptopTypeId, new BigDecimal("50000.00"), "ETB", 5, 0, null, null, null, null, null),
                        new CreateAcquisitionLineRequest(
                                999999L, new BigDecimal("100.00"), "ETB", 5, 0, null, null, null, null, null)
                ))), wideMgrCookie);
        assertEquals(404, failMulti.status());
        assertEquals(beforeAcqCount, countRows("acquisition"));

        // OD-M03-06: non-null originatingProvisionRequestLineId fails closed with 503 pre-M06
        var failProv = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null,
                AcquisitionType.PURCHASE,
                LocalDate.of(2026, 12, 5),
                "Prov Supplier",
                null,
                List.of(new CreateAcquisitionLineRequest(
                        laptopTypeId, new BigDecimal("50000.00"), "ETB", 2, 0, null, null, null, 777L, null))
        )), wideMgrCookie);
        assertEquals(503, failProv.status());

        // V9+ live FK fk_acq_line_prov_req_line: seed a real APPROVED provision_request_line
        long realProvLineId;
        try (Connection c = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword)) {
            long deptId;
            try (PreparedStatement ps = c.prepareStatement("SELECT department_id FROM department LIMIT 1");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                deptId = rs.getLong(1);
            }
            long u1;
            long u2;
            long u3;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT user_id FROM user_account WHERE username_canonical <> '__iams_system_scheduler__' ORDER BY user_id ASC LIMIT 3");
                 ResultSet rs = ps.executeQuery()) {
                rs.next(); u1 = rs.getLong(1);
                rs.next(); u2 = rs.getLong(1);
                rs.next(); u3 = rs.getLong(1);
            }
            long reqId;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO provision_request (request_code, primary_department_id, title, justification, "
                            + "approval_state, fulfillment_state, approval_cycle, requester_user_id, requester_person_id, "
                            + "stage1_approver_user_id, stage1_approver_person_id, stage1_decided_at_utc, "
                            + "stage2_approver_user_id, stage2_approver_person_id, stage2_decided_at_utc, "
                            + "version, created_at_utc, updated_at_utc) VALUES ('PRV-M03-TEST', ?, 'M03 FK Test', 'Verify FK', "
                            + "'APPROVED', 'NOT_STARTED', 1, ?, 'M03-REQ-P', ?, 'M03-S1-P', UTC_TIMESTAMP(6), "
                            + "?, 'M03-S2-P', UTC_TIMESTAMP(6), 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                    java.sql.Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, deptId);
                ps.setLong(2, u1);
                ps.setLong(3, u2);
                ps.setLong(4, u3);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) { keys.next(); reqId = keys.getLong(1); }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO provision_request_line (request_id, line_number, is_removed, line_kind, asset_type_id, "
                            + "proposed_type_status, requested_quantity, approved_quantity, reserved_quantity, fulfilled_quantity, "
                            + "cancelled_quantity, line_fulfillment_state, created_at_utc, updated_at_utc) "
                            + "VALUES (?, 1, 0, 'CATALOGUE_TYPE', ?, 'NOT_APPLICABLE', 2, 2, 0, 0, 0, 'NOT_STARTED', "
                            + "UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                    java.sql.Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, reqId);
                ps.setLong(2, laptopTypeId);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) { keys.next(); realProvLineId = keys.getLong(1); }
            }
        }
        // With stub M06 ProvisionRequestLineDirectory referencing the real V9 FK row, creation succeeds
        ServerServices stubM06Services = ServerServices.create(
                runtimeConfig,
                runtimeDbManager,
                new JdbcDepartmentDirectory(),
                new JdbcAssetCategoryDirectory(),
                new FailClosedActiveCustodyQuery(),
                new FailClosedOpenWorkflowAssignmentGateway(),
                new FailClosedEscalationQueueGateway(),
                new DefaultAssetTypeInventoryReferenceQuery(),
                (conn, lineId, typeId) -> new ProvisionRequestLineSummary(lineId, typeId, "APPROVED"),
                testClock
        );
        var createdWithProv = stubM06Services.acquisitionService().createAcquisition(
                wideMgrPrincipal,
                new CreateAcquisitionRequest(
                        null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 5), "M06 Prov PO", null,
                        List.of(new CreateAcquisitionLineRequest(
                                laptopTypeId, new BigDecimal("42000.00"), "ETB", 2, 0, null, null, null, realProvLineId, null))
                ),
                UUID.randomUUID().toString()
        );
        assertEquals(realProvLineId, createdWithProv.lines().get(0).originatingProvisionRequestLineId());
        // Nonexistent ID 777L must still be rejected by real DB FK constraint fk_acq_line_prov_req_line
        assertThrows(RuntimeException.class, () -> stubM06Services.acquisitionService().createAcquisition(
                wideMgrPrincipal,
                new CreateAcquisitionRequest(
                        null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 5), "M06 Bad FK PO", null,
                        List.of(new CreateAcquisitionLineRequest(
                                laptopTypeId, new BigDecimal("42000.00"), "ETB", 2, 0, null, null, null, 777L, null))
                ),
                UUID.randomUUID().toString()
        ));

        // OPENING_INVENTORY with historical deliveryDate < acquisitionDate succeeds; future deliveryDate -> 400
        var openRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                "OPEN-2026-01",
                AcquisitionType.OPENING_INVENTORY,
                LocalDate.of(2026, 12, 8),
                "DBU Physical Count 2026",
                "Opening balance",
                List.of(new CreateAcquisitionLineRequest(
                        laptopTypeId, new BigDecimal("35000.00"), "ETB", 10, 6,
                        LocalDate.of(2026, 11, 15), "OPEN-GRN-1", "Historical count", null, null))
        )), wideMgrCookie);
        assertEquals(201, openRes.status());
        AcquisitionDetailDto openDetail = JsonCodec.mapper().readValue(openRes.body(), AcquisitionDetailDto.class);
        long openLineId = openDetail.lines().get(0).acquisitionLineId();
        assertEquals(LocalDate.of(2026, 11, 15),
                openDetail.lines().get(0).deliveries().get(0).deliveryDate());

        // Future deliveryDate rejected (400)
        var futureDeliv = dispatch("POST",
                "/api/v1/acquisitions/" + openDetail.acquisitionId() + "/lines/" + openLineId + "/deliveries",
                JsonCodec.toJson(new RecordDeliveryRequest(LocalDate.of(2026, 12, 10), 2, "GRN-FUT", null)),
                wideMgrCookie);
        assertEquals(400, futureDeliv.status());

        // Over-expected partial delivery (6 + 6 = 12 > 10) succeeds with overExpected=true
        var overDeliv = dispatch("POST",
                "/api/v1/acquisitions/" + openDetail.acquisitionId() + "/lines/" + openLineId + "/deliveries",
                JsonCodec.toJson(new RecordDeliveryRequest(LocalDate.of(2026, 12, 1), 6, "GRN-2", "Extra units")),
                wideMgrCookie);
        assertEquals(201, overDeliv.status());
        AcquisitionLineDto overLine = JsonCodec.mapper().readValue(overDeliv.body(), AcquisitionLineDto.class);
        assertTrue(overLine.overExpected());
        assertEquals(12, overLine.cumulativeReceivedQuantity());
    }

    @Test
    @Order(5)
    void registrationGatewayModeLockCeilingConcurrencyAndRollbackAtomicity() throws Exception {
        // Create unlocked AssetType + acquisition with 20 received units
        var modeTypeRes = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, "PRN-01", "Printer", "HP", "LaserJet",
                        null, InventoryMode.INDIVIDUALLY_TRACKED, false, false)),
                wideMgrCookie);
        assertEquals(201, modeTypeRes.status());
        long prnTypeId = JsonCodec.mapper().readValue(modeTypeRes.body(), AssetTypeDto.class).assetTypeId();

        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                "ACQ-GATEWAY-01",
                AcquisitionType.PURCHASE,
                LocalDate.of(2026, 12, 5),
                "HP Distributor",
                null,
                List.of(new CreateAcquisitionLineRequest(
                        prnTypeId, new BigDecimal("18000.00"), "ETB", 20, 20,
                        LocalDate.of(2026, 12, 5), "GRN-PRN", null, null, null))
        )), wideMgrCookie);
        assertEquals(201, acqRes.status());
        long lineId = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class)
                .lines().get(0).acquisitionLineId();

        // OD-M03-04: Before M04 registration, inventoryMode remains updatable even after acquisition & delivery!
        var flipToQty = dispatch("PATCH", "/api/v1/catalogue/types/" + prnTypeId,
                JsonCodec.toJson(UpdateAssetTypeRequest.builder().inventoryMode(InventoryMode.QUANTITY_TRACKED).build()),
                wideMgrCookie);
        assertEquals(200, flipToQty.status());
        var flipBack = dispatch("PATCH", "/api/v1/catalogue/types/" + prnTypeId,
                JsonCodec.toJson(UpdateAssetTypeRequest.builder().inventoryMode(InventoryMode.INDIVIDUALLY_TRACKED).build()),
                wideMgrCookie);
        assertEquals(200, flipBack.status());

        // Simulated M04 failure (e.g. duplicate tag) between Phase 1 and Phase 2 rolls back cumulative_registered_quantity and inventory_mode_locked!
        int regAuditsBefore = countAudits("ACQUISITION_REGISTRATION_CONSUMED");
        int lockAuditsBefore = countAudits("ASSET_TYPE_MODE_LOCKED");
        assertThrows(RuntimeException.class, () -> services.transactionManager().executeVoid(conn -> {
            services.acquisitionRegistrationGateway().lockAndConsumeRegistrableQuantity(
                    conn, lineId, InventoryMode.INDIVIDUALLY_TRACKED, 1, wideMgrPrincipal, UUID.randomUUID().toString());
            throw new SQLIntegrityConstraintViolationException("Simulated M04 duplicate asset_tag_canonical");
        }));
        assertEquals(regAuditsBefore, countAudits("ACQUISITION_REGISTRATION_CONSUMED"));
        assertEquals(lockAuditsBefore, countAudits("ASSET_TYPE_MODE_LOCKED"));
        var stillUnlocked = dispatch("GET", "/api/v1/catalogue/types/" + prnTypeId, null, wideMgrCookie);
        assertFalse(JsonCodec.mapper().readValue(stillUnlocked.body(), AssetTypeDto.class).inventoryModeLocked());

        // Consume 19 units legitimately via split-phase contract -> locks inventory_mode_locked = 1 permanently
        AcquisitionLineProvenance prov = executeSplitPhaseRegistration(
                lineId, InventoryMode.INDIVIDUALLY_TRACKED, 19);
        assertEquals(1, prov.remainingRegistrableQuantity());
        var nowLocked = dispatch("GET", "/api/v1/catalogue/types/" + prnTypeId, null, wideMgrCookie);
        assertTrue(JsonCodec.mapper().readValue(nowLocked.body(), AssetTypeDto.class).inventoryModeLocked());

        // Subsequent inventoryMode change returns 409 CONFLICT
        var lockedPatch = dispatch("PATCH", "/api/v1/catalogue/types/" + prnTypeId,
                JsonCodec.toJson(UpdateAssetTypeRequest.builder().inventoryMode(InventoryMode.QUANTITY_TRACKED).build()),
                wideMgrCookie);
        assertEquals(409, lockedPatch.status());

        // Concurrent final-unit registration ceiling: 2 threads request delta=1 + 1 thread requests delta=2 -> at most 1 commits!
        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch r = new CountDownLatch(3);
        CountDownLatch g = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger conflicts = new AtomicInteger(0);
        List<Future<?>> futs = new ArrayList<>();
        for (int delta : List.of(1, 1, 2)) {
            futs.add(pool.submit(() -> {
                r.countDown();
                g.await(5, TimeUnit.SECONDS);
                try {
                    executeSplitPhaseRegistration(lineId, InventoryMode.INDIVIDUALLY_TRACKED, delta);
                    successes.incrementAndGet();
                } catch (ApiException ex) {
                    assertEquals(409, ex.getHttpStatus());
                    conflicts.incrementAndGet();
                }
                return null;
            }));
        }
        assertTrue(r.await(5, TimeUnit.SECONDS));
        g.countDown();
        for (Future<?> f : futs) {
            f.get(10, TimeUnit.SECONDS);
        }
        pool.shutdownNow();
        assertEquals(1, successes.get());
        assertEquals(2, conflicts.get());
    }

    @Test
    @Order(6)
    void concurrentModeFlipVsRegistrationAndCorrectionApprovalVsDeliveryHaveZeroDeadlocks() throws Exception {
        // Test 6: Concurrent inventoryMode flip vs first registration on an unlocked AssetType
        var typeRes = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, "SCAN-01", "Scanner", null, null, null,
                        InventoryMode.INDIVIDUALLY_TRACKED, false, false)),
                wideMgrCookie);
        long scanTypeId = JsonCodec.mapper().readValue(typeRes.body(), AssetTypeDto.class).assetTypeId();
        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                "ACQ-RACE-MODE", AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 5), "Vendor", null,
                List.of(new CreateAcquisitionLineRequest(
                        scanTypeId, new BigDecimal("5000.00"), "ETB", 5, 5,
                        LocalDate.of(2026, 12, 5), "GRN-S", null, null, null))
        )), wideMgrCookie);
        AcquisitionDetailDto raceAcq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long raceLineId = raceAcq.lines().get(0).acquisitionLineId();

        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch r1 = new CountDownLatch(2);
        CountDownLatch g1 = new CountDownLatch(1);
        Future<Integer> flipFuture = pool.submit(() -> {
            r1.countDown();
            g1.await(5, TimeUnit.SECONDS);
            return dispatch("PATCH", "/api/v1/catalogue/types/" + scanTypeId,
                    JsonCodec.toJson(UpdateAssetTypeRequest.builder().inventoryMode(InventoryMode.QUANTITY_TRACKED).build()),
                    wideMgrCookie).status();
        });
        Future<Integer> regFuture = pool.submit(() -> {
            r1.countDown();
            g1.await(5, TimeUnit.SECONDS);
            try {
                executeSplitPhaseRegistration(raceLineId, InventoryMode.INDIVIDUALLY_TRACKED, 1);
                return 200;
            } catch (ApiException ex) {
                return ex.getHttpStatus();
            }
        });
        assertTrue(r1.await(5, TimeUnit.SECONDS));
        g1.countDown();
        int flipStatus = flipFuture.get(10, TimeUnit.SECONDS);
        int regStatus = regFuture.get(10, TimeUnit.SECONDS);
        // Serialized: either registration won first (reg=200, flip=409) or flip won first (flip=200, reg=409)
        assertTrue((regStatus == 200 && flipStatus == 409) || (flipStatus == 200 && regStatus == 409),
                "Expected serialized outcome (200/409), got flip=" + flipStatus + ", reg=" + regStatus);

        // Test 5: Concurrent approveCostCorrection + recordDelivery + AcquisitionRegistrationGateway on same line
        var corrAcqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                "ACQ-CONC-LOCK", AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 5), "Lock Vendor", null,
                List.of(new CreateAcquisitionLineRequest(
                        laptopTypeId, new BigDecimal("40000.00"), "ETB", 10, 5,
                        LocalDate.of(2026, 12, 5), "GRN-L1", null, null, null))
        )), wideMgrCookie);
        AcquisitionDetailDto concAcq = JsonCodec.mapper().readValue(corrAcqRes.body(), AcquisitionDetailDto.class);
        long concAcqId = concAcq.acquisitionId();
        long concLineId = concAcq.lines().get(0).acquisitionLineId();

        var submitNoteRes = dispatch("POST",
                "/api/v1/acquisitions/" + concAcqId + "/lines/" + concLineId + "/corrections",
                JsonCodec.toJson(new CreateLineCorrectionRequest(
                        CorrectionType.COST_CORRECTION, new BigDecimal("41500.00"), "ETB", null, "Freight update")),
                wideMgrCookie);
        assertEquals(201, submitNoteRes.status());
        long noteId = JsonCodec.mapper().readValue(submitNoteRes.body(), CorrectionNoteDto.class).correctionNoteId();

        CountDownLatch r2 = new CountDownLatch(3);
        CountDownLatch g2 = new CountDownLatch(1);
        Future<Integer> approveFut = pool.submit(() -> {
            r2.countDown();
            g2.await(5, TimeUnit.SECONDS);
            return dispatch("POST", "/api/v1/acquisition-corrections/" + noteId + "/approve",
                    JsonCodec.toJson(new ApproveCorrectionRequest("Approved")), admin1Cookie).status();
        });
        Future<Integer> delivFut = pool.submit(() -> {
            r2.countDown();
            g2.await(5, TimeUnit.SECONDS);
            return dispatch("POST", "/api/v1/acquisitions/" + concAcqId + "/lines/" + concLineId + "/deliveries",
                    JsonCodec.toJson(new RecordDeliveryRequest(LocalDate.of(2026, 12, 6), 2, "GRN-L2", null)),
                    wideMgrCookie).status();
        });
        Future<Integer> gwFut = pool.submit(() -> {
            r2.countDown();
            g2.await(5, TimeUnit.SECONDS);
            executeSplitPhaseRegistration(concLineId, InventoryMode.INDIVIDUALLY_TRACKED, 2);
            return 200;
        });
        assertTrue(r2.await(5, TimeUnit.SECONDS));
        g2.countDown();
        assertEquals(200, approveFut.get(10, TimeUnit.SECONDS));
        assertEquals(201, delivFut.get(10, TimeUnit.SECONDS));
        assertEquals(200, gwFut.get(10, TimeUnit.SECONDS));
        pool.shutdownNow();
    }

    @Test
    @Order(7)
    void directPatch409AndCorrectionWorkflowsSodStaleBaselineAndDeliveryIsolation() throws Exception {
        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                "ACQ-CORR-01", AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 5), "Supplier X", "Initial note",
                List.of(new CreateAcquisitionLineRequest(
                        laptopTypeId, new BigDecimal("30000.00"), "ETB", 10, 5,
                        LocalDate.of(2026, 12, 2), "GRN-X1", null, null, "Initial line note"))
        )), wideMgrCookie);
        assertEquals(201, acqRes.status());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long acqId = acq.acquisitionId();
        long lineId = acq.lines().get(0).acquisitionLineId();

        // Register 3 units via split-phase gateway
        executeSplitPhaseRegistration(lineId, InventoryMode.INDIVIDUALLY_TRACKED, 3);

        // Direct PATCH on protected fields returns 409 CONFLICT
        for (String badHeaderPatch : List.of(
                "{\"acquisitionDate\":\"2026-12-01\"}",
                "{\"acquisitionType\":\"DONATION\"}",
                "{\"sourceDetails\":\"Rewritten\"}",
                "{\"acquisitionCode\":\"REWRITTEN\"}"
        )) {
            assertEquals(409, dispatch("PATCH", "/api/v1/acquisitions/" + acqId, badHeaderPatch, wideMgrCookie).status());
        }
        for (String badLinePatch : List.of(
                "{\"unitCost\":1.00}",
                "{\"currency\":\"USD\"}",
                "{\"expectedQuantity\":99}",
                "{\"cumulativeReceivedQuantity\":99}"
        )) {
            assertEquals(409, dispatch("PATCH", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId,
                    badLinePatch, wideMgrCookie).status());
        }

        // Mutable notes & lineNotes PATCH succeed cleanly
        assertEquals(200, dispatch("PATCH", "/api/v1/acquisitions/" + acqId,
                JsonCodec.toJson(new PatchAcquisitionRequest("Updated header remark")), wideMgrCookie).status());
        assertEquals(200, dispatch("PATCH", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId,
                JsonCodec.toJson(new PatchAcquisitionLineRequest("Updated line remark")), wideMgrCookie).status());

        // Submit COST_CORRECTION -> PENDING_APPROVAL; duplicate pending -> 409
        var costNoteRes = dispatch("POST", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/corrections",
                JsonCodec.toJson(new CreateLineCorrectionRequest(
                        CorrectionType.COST_CORRECTION, new BigDecimal("32000.00"), "USD", null, "FX adjustment")),
                wideMgrCookie);
        assertEquals(201, costNoteRes.status());
        long note1Id = JsonCodec.mapper().readValue(costNoteRes.body(), CorrectionNoteDto.class).correctionNoteId();
        assertEquals(409, dispatch("POST", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/corrections",
                JsonCodec.toJson(new CreateLineCorrectionRequest(
                        CorrectionType.COST_CORRECTION, new BigDecimal("33000.00"), "USD", null, "Dup")),
                wideMgrCookie).status());

        // Asset Manager cannot approve -> 403
        assertEquals(403, dispatch("POST", "/api/v1/acquisition-corrections/" + note1Id + "/approve",
                "{}", wideMgrCookie).status());

        // Reject leaves effective cost unchanged; Cancel also leaves effective cost unchanged
        assertEquals(200, dispatch("POST", "/api/v1/acquisition-corrections/" + note1Id + "/reject",
                JsonCodec.toJson(new RejectCorrectionRequest("Missing customs invoice")), admin1Cookie).status());

        // Submit another COST_CORRECTION by dual-role Admin+Mgr, test SoD self-approval -> 403!
        var selfNoteRes = dispatch("POST", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/corrections",
                JsonCodec.toJson(new CreateLineCorrectionRequest(
                        CorrectionType.COST_CORRECTION, new BigDecimal("31000.00"), "ETB", null, "Self test")),
                adminAssetMgrCookie);
        assertEquals(201, selfNoteRes.status());
        long selfNoteId = JsonCodec.mapper().readValue(selfNoteRes.body(), CorrectionNoteDto.class).correctionNoteId();
        assertEquals(403, dispatch("POST", "/api/v1/acquisition-corrections/" + selfNoteId + "/approve",
                "{}", adminAssetMgrCookie).status());

        // Distinct Admin (admin1) approves -> effective updated, original_* preserved
        assertEquals(200, dispatch("POST", "/api/v1/acquisition-corrections/" + selfNoteId + "/approve",
                JsonCodec.toJson(new ApproveCorrectionRequest("Verified")), admin1Cookie).status());

        // Simulate stale baseline: submit note, then directly shift effective_unit_cost in DB as migrator -> approve 409!
        var staleNoteRes = dispatch("POST", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/corrections",
                JsonCodec.toJson(new CreateLineCorrectionRequest(
                        CorrectionType.COST_CORRECTION, new BigDecimal("31500.00"), "ETB", null, "Stale check")),
                wideMgrCookie);
        long staleNoteId = JsonCodec.mapper().readValue(staleNoteRes.body(), CorrectionNoteDto.class).correctionNoteId();
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             PreparedStatement ps = migConn.prepareStatement(
                     "UPDATE acquisition_line SET effective_unit_cost = 29999.00 WHERE acquisition_line_id = ?")) {
            ps.setLong(1, lineId);
            ps.executeUpdate();
        }
        assertEquals(409, dispatch("POST", "/api/v1/acquisition-corrections/" + staleNoteId + "/approve",
                "{}", admin1Cookie).status());
        assertEquals(200, dispatch("POST", "/api/v1/acquisition-corrections/" + staleNoteId + "/cancel",
                "{}", wideMgrCookie).status());

        // OD-M03-07: RECEIVED_QUANTITY_CORRECTION (< registered=3 -> 409; >= 3 -> immediate APPLIED without Admin)
        assertEquals(409, dispatch("POST", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/corrections",
                JsonCodec.toJson(new CreateLineCorrectionRequest(
                        CorrectionType.RECEIVED_QUANTITY_CORRECTION, null, null, 2, "Below registered")),
                wideMgrCookie).status());
        var qtyCorrRes = dispatch("POST", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/corrections",
                JsonCodec.toJson(new CreateLineCorrectionRequest(
                        CorrectionType.RECEIVED_QUANTITY_CORRECTION, null, null, 4, "1 damaged in transit")),
                wideMgrCookie);
        assertEquals(201, qtyCorrRes.status());
        assertEquals(CorrectionStatus.APPLIED,
                JsonCodec.mapper().readValue(qtyCorrRes.body(), CorrectionNoteDto.class).correctionStatus());

        // OD-M03-07: DATE_CORRECTION -> immediate APPLIED, original_acquisition_date & delivery_date untouched!
        var dateCorrRes = dispatch("POST", "/api/v1/acquisitions/" + acqId + "/corrections",
                JsonCodec.toJson(new CreateDateCorrectionRequest(LocalDate.of(2026, 12, 3), "Corrected PO date")),
                wideMgrCookie);
        assertEquals(201, dateCorrRes.status());

        var reloaded = dispatch("GET", "/api/v1/acquisitions/" + acqId, null, wideMgrCookie);
        AcquisitionDetailDto finalDetail = JsonCodec.mapper().readValue(reloaded.body(), AcquisitionDetailDto.class);
        assertEquals(LocalDate.of(2026, 12, 5), finalDetail.originalAcquisitionDate());
        assertEquals(LocalDate.of(2026, 12, 3), finalDetail.effectiveAcquisitionDate());
        assertEquals(LocalDate.of(2026, 12, 2),
                finalDetail.lines().get(0).deliveries().get(0).deliveryDate());
        assertEquals(0, new BigDecimal("30000.00").compareTo(finalDetail.lines().get(0).originalUnitCost()));
        assertEquals("ETB", finalDetail.lines().get(0).originalCurrency());
        assertEquals(4, finalDetail.lines().get(0).cumulativeReceivedQuantity());

        // List acquisitions with pendingRegistrationOnly=true
        var pendingList = dispatch("GET", "/api/v1/acquisitions?pendingRegistrationOnly=true", null, wideMgrCookie);
        assertEquals(200, pendingList.status());
        AcquisitionSummaryListResponse summaryList = JsonCodec.mapper().readValue(
                pendingList.body(), AcquisitionSummaryListResponse.class);
        assertTrue(summaryList.acquisitions().stream().anyMatch(s -> s.acquisitionId() == acqId));
    }

    @Test
    @Order(8)
    void barrierSynchronizedConcurrencyAcrossGatewayDeliveryLineNotesAssetTypeAndCorrections() throws Exception {
        // Create fresh AssetType & Acquisition so we can exercise all lock paths under CountDownLatch barriers
        var typeRes = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, "CONC-8", "Concurrent Switch", "Cisco", "C9200",
                        "Initial desc", InventoryMode.INDIVIDUALLY_TRACKED, true, true)),
                wideMgrCookie);
        assertEquals(201, typeRes.status());
        long typeId = JsonCodec.mapper().readValue(typeRes.body(), AssetTypeDto.class).assetTypeId();

        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                "ACQ-CONC-REG-08",
                AcquisitionType.PURCHASE,
                LocalDate.of(2026, 12, 5),
                "Network Supplier",
                "Initial header note",
                List.of(new CreateAcquisitionLineRequest(
                        typeId, new BigDecimal("25000.00"), "ETB", 20, 10,
                        LocalDate.of(2026, 12, 4), "GRN-C1", null, null, "Initial line note"))
        )), wideMgrCookie);
        assertEquals(201, acqRes.status());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long acqId = acq.acquisitionId();
        long lineId = acq.lines().get(0).acquisitionLineId();

        // Round 1: 4-way barrier exercising Gateway vs Delivery vs Line-Note PATCH vs AssetType PATCH
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch r1 = new CountDownLatch(4);
        CountDownLatch g1 = new CountDownLatch(1);

        Future<Integer> gwFut = pool.submit(() -> {
            r1.countDown();
            g1.await(5, TimeUnit.SECONDS);
            executeSplitPhaseRegistration(lineId, InventoryMode.INDIVIDUALLY_TRACKED, 4);
            return 200;
        });
        Future<Integer> delivFut = pool.submit(() -> {
            r1.countDown();
            g1.await(5, TimeUnit.SECONDS);
            return dispatch("POST", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/deliveries",
                    JsonCodec.toJson(new RecordDeliveryRequest(LocalDate.of(2026, 12, 6), 5, "GRN-C2", "Batch 2")),
                    wideMgrCookie).status();
        });
        Future<Integer> lineNoteFut = pool.submit(() -> {
            r1.countDown();
            g1.await(5, TimeUnit.SECONDS);
            return dispatch("PATCH", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId,
                    JsonCodec.toJson(new PatchAcquisitionLineRequest("Concurrent line note")),
                    wideMgrCookie).status();
        });
        Future<Integer> typeUpdateFut = pool.submit(() -> {
            r1.countDown();
            g1.await(5, TimeUnit.SECONDS);
            return dispatch("PATCH", "/api/v1/catalogue/types/" + typeId,
                    JsonCodec.toJson(UpdateAssetTypeRequest.builder().description("Updated switch desc").build()),
                    wideMgrCookie).status();
        });

        assertTrue(r1.await(5, TimeUnit.SECONDS));
        g1.countDown();
        assertEquals(200, gwFut.get(10, TimeUnit.SECONDS));
        assertEquals(201, delivFut.get(10, TimeUnit.SECONDS));
        assertEquals(200, lineNoteFut.get(10, TimeUnit.SECONDS));
        assertEquals(200, typeUpdateFut.get(10, TimeUnit.SECONDS));

        AcquisitionDetailDto afterR1 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/acquisitions/" + acqId, null, wideMgrCookie).body(),
                AcquisitionDetailDto.class);
        assertEquals(15, afterR1.lines().get(0).cumulativeReceivedQuantity());
        assertEquals(4, afterR1.lines().get(0).cumulativeRegisteredQuantity());
        assertEquals("Concurrent line note", afterR1.lines().get(0).lineNotes());
        AssetTypeDto afterR1Type = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/catalogue/types/" + typeId, null, wideMgrCookie).body(),
                AssetTypeDto.class);
        assertTrue(afterR1Type.inventoryModeLocked());
        assertEquals("Updated switch desc", afterR1Type.description());

        // Round 2: Concurrent Date Correction vs Header Notes PATCH vs Cost Correction Approve
        var submitCostRes = dispatch("POST",
                "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/corrections",
                JsonCodec.toJson(new CreateLineCorrectionRequest(
                        CorrectionType.COST_CORRECTION, new BigDecimal("26500.00"), "ETB", null, "FX update")),
                wideMgrCookie);
        assertEquals(201, submitCostRes.status());
        long costNoteId = JsonCodec.mapper().readValue(submitCostRes.body(), CorrectionNoteDto.class)
                .correctionNoteId();

        CountDownLatch r2 = new CountDownLatch(3);
        CountDownLatch g2 = new CountDownLatch(1);
        Future<Integer> dateCorrFut = pool.submit(() -> {
            r2.countDown();
            g2.await(5, TimeUnit.SECONDS);
            return dispatch("POST", "/api/v1/acquisitions/" + acqId + "/corrections",
                    JsonCodec.toJson(new CreateDateCorrectionRequest(LocalDate.of(2026, 12, 3), "Invoice date fix")),
                    wideMgrCookie).status();
        });
        Future<Integer> headerNoteFut = pool.submit(() -> {
            r2.countDown();
            g2.await(5, TimeUnit.SECONDS);
            return dispatch("PATCH", "/api/v1/acquisitions/" + acqId,
                    JsonCodec.toJson(new PatchAcquisitionRequest("Concurrent header note")),
                    wideMgrCookie).status();
        });
        Future<Integer> approveFut = pool.submit(() -> {
            r2.countDown();
            g2.await(5, TimeUnit.SECONDS);
            return dispatch("POST", "/api/v1/acquisition-corrections/" + costNoteId + "/approve",
                    JsonCodec.toJson(new ApproveCorrectionRequest("Approved")), admin1Cookie).status();
        });

        assertTrue(r2.await(5, TimeUnit.SECONDS));
        g2.countDown();
        assertEquals(201, dateCorrFut.get(10, TimeUnit.SECONDS));
        assertEquals(200, headerNoteFut.get(10, TimeUnit.SECONDS));
        assertEquals(200, approveFut.get(10, TimeUnit.SECONDS));

        AcquisitionDetailDto afterR2 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/acquisitions/" + acqId, null, wideMgrCookie).body(),
                AcquisitionDetailDto.class);
        assertEquals(LocalDate.of(2026, 12, 3), afterR2.effectiveAcquisitionDate());
        assertEquals("Concurrent header note", afterR2.notes());
        assertEquals(0, new BigDecimal("26500.00").compareTo(afterR2.lines().get(0).effectiveUnitCost()));

        // Round 3: Concurrent Approve vs Cancel on same pending COST_CORRECTION -> exactly 1 wins (200) and 1 gets 409
        var submitNote2 = dispatch("POST",
                "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/corrections",
                JsonCodec.toJson(new CreateLineCorrectionRequest(
                        CorrectionType.COST_CORRECTION, new BigDecimal("27000.00"), "ETB", null, "Race test")),
                wideMgrCookie);
        assertEquals(201, submitNote2.status());
        long costNote2Id = JsonCodec.mapper().readValue(submitNote2.body(), CorrectionNoteDto.class)
                .correctionNoteId();

        CountDownLatch r3 = new CountDownLatch(2);
        CountDownLatch g3 = new CountDownLatch(1);
        Future<Integer> appRace = pool.submit(() -> {
            r3.countDown();
            g3.await(5, TimeUnit.SECONDS);
            return dispatch("POST", "/api/v1/acquisition-corrections/" + costNote2Id + "/approve",
                    JsonCodec.toJson(new ApproveCorrectionRequest("Approve race")), admin1Cookie).status();
        });
        Future<Integer> canRace = pool.submit(() -> {
            r3.countDown();
            g3.await(5, TimeUnit.SECONDS);
            return dispatch("POST", "/api/v1/acquisition-corrections/" + costNote2Id + "/cancel",
                    "{}", wideMgrCookie).status();
        });
        assertTrue(r3.await(5, TimeUnit.SECONDS));
        g3.countDown();
        List<Integer> raceStatuses = List.of(
                appRace.get(10, TimeUnit.SECONDS),
                canRace.get(10, TimeUnit.SECONDS));
        assertTrue(raceStatuses.containsAll(List.of(200, 409)),
                "Expected 200 and 409 for approve vs cancel race, got: " + raceStatuses);

        CorrectionNoteDto finalNote2 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/acquisition-corrections/" + costNote2Id, null, wideMgrCookie).body(),
                CorrectionNoteDto.class);
        AcquisitionDetailDto afterR3 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/acquisitions/" + acqId, null, wideMgrCookie).body(),
                AcquisitionDetailDto.class);
        if (finalNote2.correctionStatus() == CorrectionStatus.APPLIED) {
            assertEquals(0, new BigDecimal("27000.00").compareTo(afterR3.lines().get(0).effectiveUnitCost()));
        } else {
            assertEquals(CorrectionStatus.CANCELLED, finalNote2.correctionStatus());
            assertEquals(0, new BigDecimal("26500.00").compareTo(afterR3.lines().get(0).effectiveUnitCost()));
        }

        pool.shutdownNow();
    }

    @Test
    @Order(9)
    void controlledLockStageInterleavingPreventsDeadlockAndCategoryScopeBypass() throws Exception {
        // Create fresh AssetType & Acquisition for controlled InnoDB lock-stage interleaving
        var typeRes = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, "LOCK-9", "Interleaved Switch", "Cisco", "C9300",
                        "Initial desc", InventoryMode.INDIVIDUALLY_TRACKED, false, false)),
                wideMgrCookie);
        assertEquals(201, typeRes.status());
        long typeId = JsonCodec.mapper().readValue(typeRes.body(), AssetTypeDto.class).assetTypeId();

        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                "ACQ-LOCK-STAGE-09",
                AcquisitionType.PURCHASE,
                LocalDate.of(2026, 12, 5),
                "Network Supplier",
                null,
                List.of(new CreateAcquisitionLineRequest(
                        typeId, new BigDecimal("25000.00"), "ETB", 20, 10,
                        LocalDate.of(2026, 12, 4), "GRN-L9", null, null, null))
        )), wideMgrCookie);
        assertEquals(201, acqRes.status());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long acqId = acq.acquisitionId();
        long lineId = acq.lines().get(0).acquisitionLineId();

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            // Stage 1: Hold X-lock on acquisition row in H1, then launch Gateway (locks asset_type -> blocks on acquisition).
            // Verify via FOR UPDATE NOWAIT that Gateway holds asset_type while H1 holds acquisition, then launch
            // AssetType mode-flip PATCH and recordDelivery behind it before releasing H1.
            try (Connection h1 = runtimeDbManager.getConnection()) {
                h1.setAutoCommit(false);
                try (PreparedStatement ps = h1.prepareStatement(
                        "SELECT acquisition_id FROM acquisition WHERE acquisition_id = ? FOR UPDATE")) {
                    ps.setLong(1, acqId);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                    }
                }

                Future<Integer> gwFut = pool.submit(() -> {
                    executeSplitPhaseRegistration(lineId, InventoryMode.INDIVIDUALLY_TRACKED, 4);
                    return 200;
                });

                awaitRowLockedNowait("SELECT asset_type_id FROM asset_type WHERE asset_type_id = ? FOR UPDATE NOWAIT", typeId);
                assertFalse(gwFut.isDone(), "Gateway must remain blocked on acquisition while holding asset_type");

                CountDownLatch rQueued = new CountDownLatch(2);
                Future<Integer> typeFlipFut = pool.submit(() -> {
                    rQueued.countDown();
                    return dispatch("PATCH", "/api/v1/catalogue/types/" + typeId,
                            JsonCodec.toJson(UpdateAssetTypeRequest.builder()
                                    .inventoryMode(InventoryMode.QUANTITY_TRACKED)
                                    .build()),
                            wideMgrCookie).status();
                });
                Future<Integer> delivFut = pool.submit(() -> {
                    rQueued.countDown();
                    return dispatch("POST", "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/deliveries",
                            JsonCodec.toJson(new RecordDeliveryRequest(LocalDate.of(2026, 12, 6), 5, "GRN-L9-2", "Queued")),
                            wideMgrCookie).status();
                });
                assertTrue(rQueued.await(5, TimeUnit.SECONDS));
                Thread.sleep(150);
                assertFalse(typeFlipFut.isDone(), "AssetType PATCH must wait behind Gateway's asset_type lock");
                assertFalse(delivFut.isDone(), "Delivery POST must wait behind Gateway's asset_type lock");

                h1.commit();

                assertEquals(200, gwFut.get(10, TimeUnit.SECONDS));
                assertEquals(409, typeFlipFut.get(10, TimeUnit.SECONDS));
                assertEquals(201, delivFut.get(10, TimeUnit.SECONDS));
            }

            AcquisitionDetailDto afterS1 = JsonCodec.mapper().readValue(
                    dispatch("GET", "/api/v1/acquisitions/" + acqId, null, wideMgrCookie).body(),
                    AcquisitionDetailDto.class);
            assertEquals(15, afterS1.lines().get(0).cumulativeReceivedQuantity());
            assertEquals(4, afterS1.lines().get(0).cumulativeRegisteredQuantity());
            AssetTypeDto afterS1Type = JsonCodec.mapper().readValue(
                    dispatch("GET", "/api/v1/catalogue/types/" + typeId, null, wideMgrCookie).body(),
                    AssetTypeDto.class);
            assertTrue(afterS1Type.inventoryModeLocked());
            assertEquals(InventoryMode.INDIVIDUALLY_TRACKED, afterS1Type.inventoryMode());

            // Stage 2: Controlled category-move interleaving vs restrictedMgr delivery (verifies 409 CONFLICT, no bypass).
            var catTypeRes = dispatch("POST", "/api/v1/catalogue/types",
                    JsonCodec.toJson(new CreateAssetTypeRequest(
                            compCatId, "LOCK-CAT-9", "Cat Move Target", null, null, null,
                            InventoryMode.INDIVIDUALLY_TRACKED, true, true)),
                    wideMgrCookie);
            assertEquals(201, catTypeRes.status());
            long catTypeId = JsonCodec.mapper().readValue(catTypeRes.body(), AssetTypeDto.class).assetTypeId();
            var catAcqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                    "ACQ-LOCK-CAT-09", AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 5), "Supplier", null,
                    List.of(new CreateAcquisitionLineRequest(
                            catTypeId, new BigDecimal("1000.00"), "ETB", 10, 5,
                            LocalDate.of(2026, 12, 4), "GRN-C9", null, null, null))
            )), wideMgrCookie);
            assertEquals(201, catAcqRes.status());
            AcquisitionDetailDto catAcq = JsonCodec.mapper().readValue(catAcqRes.body(), AcquisitionDetailDto.class);
            long catAcqId = catAcq.acquisitionId();
            long catLineId = catAcq.lines().get(0).acquisitionLineId();

            try (Connection h2 = runtimeDbManager.getConnection()) {
                h2.setAutoCommit(false);
                try (PreparedStatement ps = h2.prepareStatement(
                        "SELECT asset_type_id FROM asset_type WHERE asset_type_id = ? FOR UPDATE")) {
                    ps.setLong(1, catTypeId);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                    }
                }
                CountDownLatch delivStarted = new CountDownLatch(1);
                Future<Integer> restrictedDeliv = pool.submit(() -> {
                    delivStarted.countDown();
                    return dispatch("POST", "/api/v1/acquisitions/" + catAcqId + "/lines/" + catLineId + "/deliveries",
                            JsonCodec.toJson(new RecordDeliveryRequest(LocalDate.of(2026, 12, 6), 2, "GRN-C9-2", null)),
                            restrictedMgrCookie).status();
                });
                assertTrue(delivStarted.await(5, TimeUnit.SECONDS));
                Thread.sleep(150);
                assertFalse(restrictedDeliv.isDone(), "Restricted manager delivery must wait on asset_type lock");

                try (PreparedStatement upd = h2.prepareStatement(
                        "UPDATE asset_type SET category_id = ? WHERE asset_type_id = ?")) {
                    upd.setLong(1, labCatId);
                    upd.setLong(2, catTypeId);
                    assertEquals(1, upd.executeUpdate());
                }
                h2.commit();

                assertEquals(409, restrictedDeliv.get(10, TimeUnit.SECONDS));
            }
            AcquisitionDetailDto afterS2 = JsonCodec.mapper().readValue(
                    dispatch("GET", "/api/v1/acquisitions/" + catAcqId, null, wideMgrCookie).body(),
                    AcquisitionDetailDto.class);
            assertEquals(5, afterS2.lines().get(0).cumulativeReceivedQuantity());

            // Stage 3: Controlled lock-stage interleaving for Cancel vs Approve COST_CORRECTION.
            var noteRes = dispatch("POST",
                    "/api/v1/acquisitions/" + acqId + "/lines/" + lineId + "/corrections",
                    JsonCodec.toJson(new CreateLineCorrectionRequest(
                            CorrectionType.COST_CORRECTION, new BigDecimal("28000.00"), "ETB", null, "Stage 3")),
                    wideMgrCookie);
            assertEquals(201, noteRes.status());
            long noteId = JsonCodec.mapper().readValue(noteRes.body(), CorrectionNoteDto.class).correctionNoteId();

            try (Connection h3 = runtimeDbManager.getConnection()) {
                h3.setAutoCommit(false);
                try (PreparedStatement ps = h3.prepareStatement(
                        "SELECT acquisition_id FROM acquisition WHERE acquisition_id = ? FOR UPDATE")) {
                    ps.setLong(1, acqId);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                    }
                }
                Future<Integer> cancelFut = pool.submit(() -> dispatch(
                        "POST", "/api/v1/acquisition-corrections/" + noteId + "/cancel", "{}", wideMgrCookie).status());

                awaitRowLockedNowait("SELECT asset_type_id FROM asset_type WHERE asset_type_id = ? FOR UPDATE NOWAIT", typeId);
                assertFalse(cancelFut.isDone(), "Cancel must hold asset_type while waiting on acquisition");

                CountDownLatch appQueued = new CountDownLatch(1);
                Future<Integer> approveFut = pool.submit(() -> {
                    appQueued.countDown();
                    return dispatch("POST", "/api/v1/acquisition-corrections/" + noteId + "/approve",
                            JsonCodec.toJson(new ApproveCorrectionRequest("Approve stage 3")), admin1Cookie).status();
                });
                assertTrue(appQueued.await(5, TimeUnit.SECONDS));
                Thread.sleep(150);
                assertFalse(approveFut.isDone(), "Approve must wait on acquisition lock");

                h3.commit();

                List<Integer> outcomes = List.of(
                        cancelFut.get(10, TimeUnit.SECONDS),
                        approveFut.get(10, TimeUnit.SECONDS));
                assertTrue(outcomes.containsAll(List.of(200, 409)),
                        "Expected [200, 409] for controlled cancel vs approve interleaving, got: " + outcomes);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Order(10)
    void splitPhaseRegistrationGatewayEnforcesDelayedAuditOwnershipContextAndAtomicRollback() throws Exception {
        var typeRes = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, "SPLIT-10", "Split Phase Asset", "Dell", "OptiPlex",
                        null, InventoryMode.INDIVIDUALLY_TRACKED, false, false)),
                wideMgrCookie);
        assertEquals(201, typeRes.status());
        long typeId = JsonCodec.mapper().readValue(typeRes.body(), AssetTypeDto.class).assetTypeId();

        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                "ACQ-SPLIT-10", AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 5), "Dell Dist", null,
                List.of(new CreateAcquisitionLineRequest(
                        typeId, new BigDecimal("22000.00"), "ETB", 5, 5,
                        LocalDate.of(2026, 12, 4), "GRN-SP10", null, null, null))
        )), wideMgrCookie);
        assertEquals(201, acqRes.status());
        long lineId = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class)
                .lines().get(0).acquisitionLineId();

        String reqId1 = "req-split-ok-" + UUID.randomUUID();
        int auditsBefore = countAudits("ACQUISITION_REGISTRATION_CONSUMED");
        int lockAuditsBefore = countAudits("ASSET_TYPE_MODE_LOCKED");

        // 1. Verify Phase 1 returns immutable descriptors WITHOUT writing audit_log until Phase 2 runs
        AcquisitionRegistrationConsumptionResult completed = services.transactionManager().executeInTransaction(conn -> {
            AcquisitionRegistrationConsumptionResult consumed =
                    services.acquisitionRegistrationGateway().lockAndConsumeRegistrableQuantity(
                            conn, lineId, InventoryMode.INDIVIDUALLY_TRACKED, 2, wideMgrPrincipal, reqId1);
            assertEquals(typeId, consumed.provenance().assetTypeId());
            assertEquals(InventoryMode.INDIVIDUALLY_TRACKED, consumed.provenance().inventoryMode());
            assertEquals(2, consumed.consumedQuantity());
            assertEquals(2, consumed.pendingAudits().size());
            assertFalse(consumed.areAuditsAppended());
            assertThrows(UnsupportedOperationException.class, () -> consumed.pendingAudits().clear());

            // Same-connection check proves M03 has NOT inserted audit_log rows yet
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM audit_log WHERE request_id = ?")) {
                ps.setString(1, reqId1);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1), "Phase 1 must not write audit_log before appendRegistrationAudits");
                }
            }

            // Phase 2 executes on exact same connection & context
            services.acquisitionRegistrationGateway().appendRegistrationAudits(
                    conn, consumed, wideMgrPrincipal, reqId1);
            assertTrue(consumed.areAuditsAppended());

            // Replay on same result is rejected (exactly-once guarantee)
            assertThrows(IllegalStateException.class, () ->
                    services.acquisitionRegistrationGateway().appendRegistrationAudits(
                            conn, consumed, wideMgrPrincipal, reqId1));
            return consumed;
        });

        assertEquals(auditsBefore + 1, countAudits("ACQUISITION_REGISTRATION_CONSUMED"));
        assertEquals(lockAuditsBefore + 1, countAudits("ASSET_TYPE_MODE_LOCKED"));

        // Verify actor & requestId persisted accurately in audit_log
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT acting_user_id, institutional_person_id, action_type FROM audit_log WHERE request_id = ?")) {
            ps.setString(1, reqId1);
            try (ResultSet rs = ps.executeQuery()) {
                int rows = 0;
                while (rs.next()) {
                    assertEquals(wideMgrPrincipal.userId(), rs.getLong("acting_user_id"));
                    assertEquals(wideMgrPrincipal.institutionalPersonId(), rs.getString("institutional_person_id"));
                    rows++;
                }
                assertEquals(2, rows);
            }
        }

        // 2. Context mismatch guards (wrong actor, wrong requestId, or different Connection)
        String reqId2 = "req-split-mismatch-" + UUID.randomUUID();
        assertThrows(RuntimeException.class, () -> services.transactionManager().executeVoid(conn -> {
            AcquisitionRegistrationConsumptionResult c2 =
                    services.acquisitionRegistrationGateway().lockAndConsumeRegistrableQuantity(
                            conn, lineId, InventoryMode.INDIVIDUALLY_TRACKED, 1, wideMgrPrincipal, reqId2);
            assertThrows(IllegalStateException.class, () ->
                    services.acquisitionRegistrationGateway().appendRegistrationAudits(
                            conn, c2, admin1Principal, reqId2));
            assertThrows(IllegalStateException.class, () ->
                    services.acquisitionRegistrationGateway().appendRegistrationAudits(
                            conn, c2, wideMgrPrincipal, "wrong-request-id"));
            try (Connection otherConn = runtimeDbManager.getConnection()) {
                assertThrows(IllegalStateException.class, () ->
                        services.acquisitionRegistrationGateway().appendRegistrationAudits(
                                otherConn, c2, wideMgrPrincipal, reqId2));
            }
            throw new IllegalStateException("Force rollback of c2");
        }));

        // 3. Audit append failure rolls back both line consumption and asset_type mode lock on an unlocked type
        var unlockedRes = dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, "SPLIT-FAIL", "Split Fail Type", null, null, null,
                        InventoryMode.QUANTITY_TRACKED, false, false)),
                wideMgrCookie);
        long failTypeId = JsonCodec.mapper().readValue(unlockedRes.body(), AssetTypeDto.class).assetTypeId();
        var failAcqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                "ACQ-SPLIT-FAIL", AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 5), "Vendor", null,
                List.of(new CreateAcquisitionLineRequest(
                        failTypeId, new BigDecimal("100.00"), "ETB", 5, 5,
                        LocalDate.of(2026, 12, 4), "GRN-SF", null, null, null))
        )), wideMgrCookie);
        long failLineId = JsonCodec.mapper().readValue(failAcqRes.body(), AcquisitionDetailDto.class)
                .lines().get(0).acquisitionLineId();

        var failingGateway = new et.edu.dbu.iams.server.acquisition.JdbcAcquisitionRegistrationGateway(
                new et.edu.dbu.iams.server.catalogue.AssetTypeRepository(),
                new et.edu.dbu.iams.server.acquisition.AcquisitionRepository(),
                (conn, event) -> {
                    throw new et.edu.dbu.iams.server.audit.AuditWriteException("Simulated Phase-2 audit failure", null);
                },
                testClock
        );

        String reqIdFail = "req-split-fail-" + UUID.randomUUID();
        assertThrows(et.edu.dbu.iams.server.db.DatabaseException.class, () ->
                services.transactionManager().executeVoid(conn -> {
                    AcquisitionRegistrationConsumptionResult consumed = failingGateway.lockAndConsumeRegistrableQuantity(
                            conn, failLineId, InventoryMode.QUANTITY_TRACKED, 2, wideMgrPrincipal, reqIdFail);
                    failingGateway.appendRegistrationAudits(conn, consumed, wideMgrPrincipal, reqIdFail);
                }));

        // Verify zero registered quantity, zero audit rows, and asset_type remains unlocked
        assertFalse(JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/catalogue/types/" + failTypeId, null, wideMgrCookie).body(),
                AssetTypeDto.class).inventoryModeLocked());
        AcquisitionDetailDto afterFailAcq = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/acquisitions/" + JsonCodec.mapper().readValue(failAcqRes.body(), AcquisitionDetailDto.class).acquisitionId(),
                        null, wideMgrCookie).body(),
                AcquisitionDetailDto.class);
        assertEquals(0, afterFailAcq.lines().get(0).cumulativeRegisteredQuantity());
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM audit_log WHERE request_id = ?")) {
            ps.setString(1, reqIdFail);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
        }
    }

    private static AcquisitionLineProvenance executeSplitPhaseRegistration(
            long lineId,
            InventoryMode expectedMode,
            int delta
    ) {
        String reqId = UUID.randomUUID().toString();
        return services.transactionManager().executeInTransaction(conn -> {
            AcquisitionRegistrationConsumptionResult result =
                    services.acquisitionRegistrationGateway().lockAndConsumeRegistrableQuantity(
                            conn, lineId, expectedMode, delta, wideMgrPrincipal, reqId);
            services.acquisitionRegistrationGateway().appendRegistrationAudits(
                    conn, result, wideMgrPrincipal, reqId);
            return result.provenance();
        });
    }

    private static void awaitRowLockedNowait(String nowaitSql, long id) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            try (Connection probe = runtimeDbManager.getConnection()) {
                probe.setAutoCommit(false);
                try (PreparedStatement ps = probe.prepareStatement(nowaitSql)) {
                    ps.setLong(1, id);
                    ps.executeQuery();
                    probe.rollback();
                } catch (SQLException ex) {
                    probe.rollback();
                    if (ex.getErrorCode() == 3572) {
                        return;
                    }
                    throw ex;
                }
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Timed out waiting for row lock id=" + id);
    }

    private static void bootstrapAndProvisionActors() throws Exception {
        String challenge = services.bootstrapService().issueChallenge().rawChallenge();
        var bs = dispatchNoCookie("POST", "/api/v1/bootstrap",
                JsonCodec.toJson(new BootstrapAdminRequest(
                        "DBU-ADM-1", "admin1", "admin1@dbu.edu.et", "Primary Admin",
                        "AdminSecret#2026")),
                Map.of(TransportHeaders.BOOTSTRAP_CHALLENGE, challenge));
        assertEquals(201, bs.status());

        admin1Cookie = login("admin1", "AdminSecret#2026");
        var deptRes = dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("IT", "Information Technology")), admin1Cookie);
        assertEquals(201, deptRes.status());
        deptId = JsonCodec.mapper().readValue(deptRes.body(), DepartmentDto.class).departmentId();

        // Second Admin
        assertEquals(201, dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-ADM-2", "admin2", "admin2@dbu.edu.et", "Second Admin",
                "AdminSecret2#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), Set.of(), null
        )), admin1Cookie).status());
        admin2Cookie = login("admin2", "AdminSecret2#2026");

        // INSTITUTION_WIDE Asset Manager
        assertEquals(201, dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-MGR-WIDE", "widemgr", "widemgr@dbu.edu.et", "Wide Asset Manager",
                "WideMgrSecret#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(deptId),
                InventoryScopeDto.institutionWide()
        )), admin1Cookie).status());
        wideMgrCookie = login("widemgr", "WideMgrSecret#2026");

        String wideToken = wideMgrCookie.substring((SessionCookieWriter.COOKIE_NAME + "=").length());
        wideMgrPrincipal = services.sessionService().authenticateToken(wideToken).orElseThrow();
        String admin1Token = admin1Cookie.substring((SessionCookieWriter.COOKIE_NAME + "=").length());
        admin1Principal = services.sessionService().authenticateToken(admin1Token).orElseThrow();

        // Create two categories: Computing & Laboratory
        var compRes = dispatch("POST", "/api/v1/catalogue/categories",
                JsonCodec.toJson(new CreateAssetCategoryRequest("COMP", "Computing", "IT equipment")), wideMgrCookie);
        assertEquals(201, compRes.status());
        compCatId = JsonCodec.mapper().readValue(compRes.body(), AssetCategoryDto.class).categoryId();

        var labRes = dispatch("POST", "/api/v1/catalogue/categories",
                JsonCodec.toJson(new CreateAssetCategoryRequest("LAB", "Laboratory", "Lab equipment")), wideMgrCookie);
        assertEquals(201, labRes.status());
        labCatId = JsonCodec.mapper().readValue(labRes.body(), AssetCategoryDto.class).categoryId();

        // Category-restricted Asset Manager (scoped to compCatId via M01 V5)
        assertEquals(201, dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-MGR-CAT", "catmgr", "catmgr@dbu.edu.et", "Restricted Cat Manager",
                "CatMgrSecret#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(deptId),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(), Set.of(compCatId))
        )), admin1Cookie).status());
        restrictedMgrCookie = login("catmgr", "CatMgrSecret#2026");

        // Dual-role Admin + Asset Manager for SoD self-approval test
        assertEquals(201, dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-DUAL-1", "dualmgr", "dualmgr@dbu.edu.et", "Dual Admin Manager",
                "DualSecret#2026", Set.of(AffiliationCode.EMPLOYEE),
                Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR, OperationalRoleCode.ASSET_MANAGER),
                Set.of(deptId),
                InventoryScopeDto.institutionWide()
        )), admin1Cookie).status());
        adminAssetMgrCookie = login("dualmgr", "DualSecret#2026");
    }

    private static String login(String username, String password) throws Exception {
        var res = dispatchNoCookie("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest(username, password)), Map.of());
        assertEquals(200, res.status(), "Login failed for " + username + ": " + res.body());
        String setCookie = res.header("Set-Cookie");
        int semi = setCookie.indexOf(';');
        return semi > 0 ? setCookie.substring(0, semi) : setCookie;
    }

    private static ServletTestHarness.ResponseCapture dispatchNoCookie(
            String method,
            String path,
            String body,
            Map<String, String> headers
    ) throws Exception {
        return dispatchInternal(method, path, body, headers);
    }

    private static ServletTestHarness.ResponseCapture dispatch(
            String method,
            String path,
            String body,
            String cookie
    ) throws Exception {
        Map<String, String> headers = cookie != null ? Map.of("Cookie", cookie) : Map.of();
        return dispatchInternal(method, path, body, headers);
    }

    private static ServletTestHarness.ResponseCapture dispatchInternal(
            String method,
            String path,
            String body,
            Map<String, String> headers
    ) throws Exception {
        HttpServlet servlet = resolveServlet(path);
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "/iams-server", method, "/iams-server" + path, body, true, "127.0.0.1", "localhost",
                headers, servletContext);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();
        AuthenticationFilter authFilter = new AuthenticationFilter();
        new RequestCorrelationFilter().doFilter(req, res.response(),
                (r, s) -> authFilter.doFilter(r, s, servlet::service));
        return res;
    }

    private static HttpServlet resolveServlet(String path) {
        if (path.startsWith("/api/v1/bootstrap")) return new BootstrapServlet();
        if (path.startsWith("/api/v1/auth")) return new AuthServlet();
        if (path.startsWith("/api/v1/users")) return new UsersServlet();
        if (path.startsWith("/api/v1/departments")) return new DepartmentsServlet();
        if (path.startsWith("/api/v1/catalogue/categories")) return new CategoriesServlet();
        if (path.startsWith("/api/v1/catalogue/types")) return new AssetTypesServlet();
        if (path.startsWith("/api/v1/acquisitions")) return new AcquisitionsServlet();
        if (path.startsWith("/api/v1/acquisition-corrections")) return new AcquisitionCorrectionsServlet();
        throw new IllegalArgumentException("Unmapped test path: " + path);
    }

    private static int countAudits(String actionType) throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM audit_log WHERE action_type = ?")) {
            ps.setString(1, actionType);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private static long countRows(String table) throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM " + table);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    private static void dropAllTestTables(Statement stmt) throws SQLException {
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
}
