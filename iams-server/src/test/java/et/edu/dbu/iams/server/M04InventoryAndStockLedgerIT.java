package et.edu.dbu.iams.server;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.DeactivateUserResponse;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.AllocationEligibility;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.ArchiveOrganizationRequest;
import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.BorrowingEligibility;
import et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.IndividualAssetListResponse;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.LoginRequest;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.QuantityStockBucketListResponse;
import et.edu.dbu.iams.contracts.RecordDeliveryRequest;
import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RecordStockReceiptResponse;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetItemRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockLedgerListResponse;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.contracts.UpdateAssetTypeRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.contracts.VerificationState;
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
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.FailClosedProvisionRequestLineDirectory;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.JdbcAssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import et.edu.dbu.iams.server.inventory.JdbcActiveCustodyQuery;
import et.edu.dbu.iams.server.inventory.JdbcAssetTypeInventoryReferenceQuery;
import et.edu.dbu.iams.server.inventory.JdbcLocationInventoryReferenceQuery;
import et.edu.dbu.iams.server.inventory.QuantityStockBucketRecord;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.json.JsonCodec;
import et.edu.dbu.iams.server.servlet.ServletTestHarness;
import et.edu.dbu.iams.server.servlet.acquisition.AcquisitionsServlet;
import et.edu.dbu.iams.server.servlet.auth.AuthServlet;
import et.edu.dbu.iams.server.servlet.auth.BootstrapServlet;
import et.edu.dbu.iams.server.servlet.catalogue.AssetTypesServlet;
import et.edu.dbu.iams.server.servlet.catalogue.CategoriesServlet;
import et.edu.dbu.iams.server.servlet.inventory.InventoryAssetsServlet;
import et.edu.dbu.iams.server.servlet.inventory.StockBucketsServlet;
import et.edu.dbu.iams.server.servlet.inventory.StockReceiptsServlet;
import et.edu.dbu.iams.server.servlet.organization.DepartmentsServlet;
import et.edu.dbu.iams.server.servlet.organization.LocationsServlet;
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
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real MySQL 8.0+ integration, concurrency, rollback, archive-guard, and SPI verification suite for M04.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class M04InventoryAndStockLedgerIT {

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

    private static String adminCookie;
    private static String wideMgrCookie;
    private static String catMgrCookie;
    private static String deptOnlyMgrCookie;
    private static String custodianCookie;

    private static AuthenticatedPrincipal wideMgrPrincipal;
    private static AuthenticatedPrincipal adminPrincipal;

    private static long deptAId;
    private static long deptBId;
    private static long custodianUserId;
    private static long compCatId;
    private static long labCatId;
    private static long laptopTypeId;
    private static long chairTypeId;
    private static long loc1Id;
    private static long loc2Id;

    private static long scenarioBAcqId;
    private static long scenarioBLaptopLineId;
    private static long scenarioBChairLineId;
    private static long centralChairBucketId;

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
        testClock = Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneId.of("Africa/Addis_Ababa"));
        services = ServerServices.create(
                runtimeConfig,
                runtimeDbManager,
                new JdbcDepartmentDirectory(),
                new JdbcAssetCategoryDirectory(),
                new JdbcActiveCustodyQuery(),
                new FailClosedOpenWorkflowAssignmentGateway(),
                new FailClosedEscalationQueueGateway(),
                new JdbcAssetTypeInventoryReferenceQuery(),
                new FailClosedProvisionRequestLineDirectory(),
                new JdbcLocationInventoryReferenceQuery(),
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
    void v7SchemaCheckConstraintsAndLeastPrivilegeGrantsWorkInMySql() throws Exception {
        try (Connection conn = runtimeDbManager.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT TABLE_NAME, ENGINE, TABLE_COLLATION
                    FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN (
                        'individual_asset', 'quantity_stock_bucket', 'quantity_stock_ledger'
                    )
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

            // Runtime least-privilege denials: NO DELETE on M04 tables, NO UPDATE on ledger
            for (String table : List.of("individual_asset", "quantity_stock_bucket", "quantity_stock_ledger")) {
                try (Statement st = conn.createStatement()) {
                    assertThrows(SQLException.class, () -> st.execute("DELETE FROM " + table + " WHERE 1=0"));
                }
            }
            try (Statement st = conn.createStatement()) {
                assertThrows(SQLException.class,
                        () -> st.execute("UPDATE quantity_stock_ledger SET quantity_delta = 1 WHERE 1=0"));
            }
        }

        // Verify CHECK constraints directly on MySQL 8.0
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword)) {
            // Create a temporary acquisition line to test DB CHECK constraints safely and roll back
            migConn.setAutoCommit(false);
            try {
                // Create an acquisition line via committed API so FK exists
                var tmpAcqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                        null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 10),
                        "Check Constraint Probe", null,
                        List.of(new CreateAcquisitionLineRequest(
                                laptopTypeId, new BigDecimal("1000"), "ETB", 1, 1,
                                LocalDate.of(2026, 12, 10), "CHK-1", null, null, null))
                )), wideMgrCookie);
                assertEquals(201, tmpAcqRes.status());
                long tmpLineId = JsonCodec.mapper().readValue(tmpAcqRes.body(), AcquisitionDetailDto.class)
                        .lines().get(0).acquisitionLineId();

                // 1. ALLOCATED with NULL department rejected by chk_ind_asset_pool_consistency
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = migConn.prepareStatement("""
                            INSERT INTO individual_asset (
                                asset_tag, asset_tag_canonical, asset_type_id, acquisition_line_id,
                                operational_state, asset_condition, allocation_state, responsible_department_id,
                                location_id, created_by_user_id, updated_by_user_id, created_at_utc, updated_at_utc
                            ) VALUES ('CHK-1', 'CHK-1', ?, ?, 'IN_SERVICE', 'NEW', 'ALLOCATED', NULL, ?, 1, 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                            """)) {
                        ps.setLong(1, laptopTypeId);
                        ps.setLong(2, tmpLineId);
                        ps.setLong(3, loc1Id);
                        ps.executeUpdate();
                    }
                });

                // 2. UNALLOCATED with non-NULL department rejected by chk_ind_asset_pool_consistency
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = migConn.prepareStatement("""
                            INSERT INTO individual_asset (
                                asset_tag, asset_tag_canonical, asset_type_id, acquisition_line_id,
                                operational_state, asset_condition, allocation_state, responsible_department_id,
                                location_id, created_by_user_id, updated_by_user_id, created_at_utc, updated_at_utc
                            ) VALUES ('CHK-2', 'CHK-2', ?, ?, 'IN_SERVICE', 'NEW', 'UNALLOCATED', ?, ?, 1, 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                            """)) {
                        ps.setLong(1, laptopTypeId);
                        ps.setLong(2, tmpLineId);
                        ps.setLong(3, deptAId);
                        ps.setLong(4, loc1Id);
                        ps.executeUpdate();
                    }
                });

                // 3. RESERVED allows both NULL and non-NULL department
                try (PreparedStatement ps = migConn.prepareStatement("""
                        INSERT INTO individual_asset (
                            asset_tag, asset_tag_canonical, asset_type_id, acquisition_line_id,
                            operational_state, asset_condition, allocation_state, responsible_department_id,
                            location_id, created_by_user_id, updated_by_user_id, created_at_utc, updated_at_utc
                        ) VALUES ('CHK-RES-1', 'CHK-RES-1', ?, ?, 'IN_SERVICE', 'NEW', 'RESERVED', NULL, ?, 1, 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                        """)) {
                    ps.setLong(1, laptopTypeId);
                    ps.setLong(2, tmpLineId);
                    ps.setLong(3, loc1Id);
                    assertEquals(1, ps.executeUpdate());
                }

                // 4. RETIRED with active allocation / missing retired_at_utc rejected by chk_ind_asset_retired_clean
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = migConn.prepareStatement("""
                            INSERT INTO individual_asset (
                                asset_tag, asset_tag_canonical, asset_type_id, acquisition_line_id,
                                operational_state, asset_condition, allocation_state, responsible_department_id,
                                retired_at_utc, location_id, created_by_user_id, updated_by_user_id, created_at_utc, updated_at_utc
                            ) VALUES ('CHK-RET-BAD', 'CHK-RET-BAD', ?, ?, 'RETIRED', 'UNUSABLE', 'UNALLOCATED', NULL, NULL, ?, 1, 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                            """)) {
                        ps.setLong(1, laptopTypeId);
                        ps.setLong(2, tmpLineId);
                        ps.setLong(3, loc1Id);
                        ps.executeUpdate();
                    }
                });

                // 5. Ledger movement CHECK constraints (e.g., RESERVATION with non-zero quantity_delta, ADJUSTMENT without reason_code)
                try (PreparedStatement ps = migConn.prepareStatement("""
                        INSERT INTO quantity_stock_bucket (
                            asset_type_id, location_id, responsible_department_id,
                            on_hand_quantity, reserved_quantity, created_at_utc, updated_at_utc
                        ) VALUES (?, ?, NULL, 10, 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                        """, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setLong(1, chairTypeId);
                    ps.setLong(2, loc1Id);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        assertTrue(keys.next());
                        long tmpBucketId = keys.getLong(1);
                        assertThrows(SQLException.class, () -> {
                            try (PreparedStatement lps = migConn.prepareStatement("""
                                    INSERT INTO quantity_stock_ledger (
                                        bucket_id, movement_type, quantity_delta, reserved_delta, reference_entity_id,
                                        acted_by_user_id, acted_by_person_id, request_id, occurred_at_utc
                                    ) VALUES (?, 'RESERVATION', 1, 1, 'PRV-1', 1, 'DBU-ADM-1', 'req-chk', UTC_TIMESTAMP(6))
                                    """)) {
                                lps.setLong(1, tmpBucketId);
                                lps.executeUpdate();
                            }
                        });
                        assertThrows(SQLException.class, () -> {
                            try (PreparedStatement lps = migConn.prepareStatement("""
                                    INSERT INTO quantity_stock_ledger (
                                        bucket_id, movement_type, quantity_delta, reserved_delta, reason_code, reason_text,
                                        acted_by_user_id, acted_by_person_id, request_id, occurred_at_utc
                                    ) VALUES (?, 'ADJUSTMENT', -2, 0, '  ', 'missing code', 1, 'DBU-ADM-1', 'req-chk', UTC_TIMESTAMP(6))
                                    """)) {
                                lps.setLong(1, tmpBucketId);
                                lps.executeUpdate();
                            }
                        });
                    }
                }
            } finally {
                migConn.rollback();
            }
        }
    }

    @Test
    @Order(2)
    void scenarioBPartialDeliveriesDualModeRegistrationConditionPolicyAndAuditsWorkEndToEnd() throws Exception {
        // Multi-line acquisition: 30 laptops (INDIVIDUALLY_TRACKED), 50 chairs (QUANTITY_TRACKED)
        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null,
                AcquisitionType.PURCHASE,
                LocalDate.of(2026, 12, 10),
                "Scenario B Central Procurement",
                "Partial delivery test",
                List.of(
                        new CreateAcquisitionLineRequest(
                                laptopTypeId, new BigDecimal("42000.00"), "ETB", 30, 20,
                                LocalDate.of(2026, 12, 11), "GRN-B-1", "Delivery 1 of 20", null, "Laptops"),
                        new CreateAcquisitionLineRequest(
                                chairTypeId, new BigDecimal("2500.00"), "ETB", 50, 50,
                                LocalDate.of(2026, 12, 11), "GRN-B-2", "All 50 chairs", null, "Chairs")
                )
        )), wideMgrCookie);
        assertEquals(201, acqRes.status());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        scenarioBAcqId = acq.acquisitionId();
        scenarioBLaptopLineId = acq.lines().get(0).acquisitionLineId();
        scenarioBChairLineId = acq.lines().get(1).acquisitionLineId();

        // PURCHASE acquisition rejects DAMAGED condition -> 400
        var damagedReject = dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(scenarioBAcqId, scenarioBLaptopLineId, laptopTypeId,
                        List.of(new RegisterIndividualAssetItemRequest("AST-BAD-COND", null, loc1Id, AssetCondition.DAMAGED)))
        ), wideMgrCookie);
        assertEquals(400, damagedReject.status());

        // Register first 20 laptops across loc1 and loc2
        List<RegisterIndividualAssetItemRequest> batch1 = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            batch1.add(new RegisterIndividualAssetItemRequest(
                    String.format("AST-%04d", i),
                    String.format("SN-LTP-%04d", i),
                    i <= 12 ? loc1Id : loc2Id,
                    i == 1 ? null : AssetCondition.NEW // test null condition defaults to NEW
            ));
        }
        var reg1Res = dispatch("POST", "/api/v1/inventory/assets",
                JsonCodec.toJson(new RegisterIndividualAssetsRequest(
                        scenarioBAcqId, scenarioBLaptopLineId, laptopTypeId, batch1)),
                wideMgrCookie);
        assertEquals(201, reg1Res.status(), reg1Res.body());
        RegisterIndividualAssetsResponse reg1 = JsonCodec.mapper().readValue(
                reg1Res.body(), RegisterIndividualAssetsResponse.class);
        assertEquals(20, reg1.cumulativeReceivedQuantity());
        assertEquals(20, reg1.cumulativeRegisteredQuantity());
        assertEquals(0, reg1.remainingRegistrableQuantity());
        assertEquals(20, reg1.assets().size());
        IndividualAssetDto firstAsset = reg1.assets().get(0);
        assertEquals("AST-0001", firstAsset.assetTag());
        assertEquals(OperationalState.IN_SERVICE, firstAsset.operationalState());
        assertEquals(AssetCondition.NEW, firstAsset.condition());
        assertEquals(AllocationState.UNALLOCATED, firstAsset.allocationState());
        assertNull(firstAsset.responsibleDepartmentId());
        assertEquals(VerificationState.PENDING, firstAsset.verificationState());
        assertEquals(AllocationEligibility.AVAILABLE, firstAsset.derivedAvailability().allocationEligibility());
        assertEquals(BorrowingEligibility.AVAILABLE_CENTRAL_POOL, firstAsset.derivedAvailability().borrowingEligibility());

        // Verify 21st unit before delivery 2 -> 409 CONFLICT
        var overrunRes = dispatch("POST", "/api/v1/inventory/assets",
                JsonCodec.toJson(new RegisterIndividualAssetsRequest(
                        scenarioBAcqId, scenarioBLaptopLineId, laptopTypeId,
                        List.of(new RegisterIndividualAssetItemRequest("AST-0021", null, loc1Id, AssetCondition.GOOD)))),
                wideMgrCookie);
        assertEquals(409, overrunRes.status());

        // Delivery 2 of remaining 10 laptops
        var del2Res = dispatch("POST",
                "/api/v1/acquisitions/" + scenarioBAcqId + "/lines/" + scenarioBLaptopLineId + "/deliveries",
                JsonCodec.toJson(new RecordDeliveryRequest(
                        LocalDate.of(2026, 12, 12), 10, "GRN-B-3", "Second delivery")),
                wideMgrCookie);
        assertEquals(201, del2Res.status());

        List<RegisterIndividualAssetItemRequest> batch2 = new ArrayList<>();
        for (int i = 21; i <= 30; i++) {
            batch2.add(new RegisterIndividualAssetItemRequest(
                    String.format("AST-%04d", i), null, loc2Id, AssetCondition.GOOD));
        }
        var reg2Res = dispatch("POST", "/api/v1/inventory/assets",
                JsonCodec.toJson(new RegisterIndividualAssetsRequest(
                        scenarioBAcqId, scenarioBLaptopLineId, laptopTypeId, batch2)),
                wideMgrCookie);
        assertEquals(201, reg2Res.status());
        RegisterIndividualAssetsResponse reg2 = JsonCodec.mapper().readValue(
                reg2Res.body(), RegisterIndividualAssetsResponse.class);
        assertEquals(30, reg2.cumulativeRegisteredQuantity());
        assertEquals(0, reg2.remainingRegistrableQuantity());

        // OPENING_INVENTORY permits DAMAGED condition and reports UNAVAILABLE DerivedAvailability
        var openRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.OPENING_INVENTORY, LocalDate.of(2026, 12, 10),
                "Opening Inventory Audit", null,
                List.of(new CreateAcquisitionLineRequest(
                        laptopTypeId, BigDecimal.ZERO, "ETB", 1, 1,
                        LocalDate.of(2026, 12, 10), "OPEN-1", null, null, null))
        )), wideMgrCookie);
        assertEquals(201, openRes.status());
        AcquisitionDetailDto openAcq = JsonCodec.mapper().readValue(openRes.body(), AcquisitionDetailDto.class);
        var openRegRes = dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(openAcq.acquisitionId(), openAcq.lines().get(0).acquisitionLineId(),
                        laptopTypeId, List.of(new RegisterIndividualAssetItemRequest(
                        "AST-OPEN-DMG", null, loc1Id, AssetCondition.DAMAGED)))
        ), wideMgrCookie);
        assertEquals(201, openRegRes.status());
        IndividualAssetDto dmgAsset = JsonCodec.mapper().readValue(
                openRegRes.body(), RegisterIndividualAssetsResponse.class).assets().get(0);
        assertEquals(AllocationEligibility.UNAVAILABLE, dmgAsset.derivedAvailability().allocationEligibility());
        assertEquals(BorrowingEligibility.UNAVAILABLE, dmgAsset.derivedAvailability().borrowingEligibility());

        // Quantity stock RECEIPT: first 30 chairs, then 20 chairs -> same Central Pool bucket
        var rec1Res = dispatch("POST", "/api/v1/inventory/stock-receipts",
                JsonCodec.toJson(new RecordStockReceiptRequest(
                        scenarioBAcqId, scenarioBChairLineId, chairTypeId, loc1Id, 30)),
                wideMgrCookie);
        assertEquals(201, rec1Res.status(), rec1Res.body());
        RecordStockReceiptResponse rec1 = JsonCodec.mapper().readValue(
                rec1Res.body(), RecordStockReceiptResponse.class);
        assertTrue(rec1.bucketCreated());
        assertEquals(30, rec1.bucket().onHandQuantity());
        assertEquals(30, rec1.bucket().availableQuantity());
        assertEquals(StockMovementType.RECEIPT, rec1.ledgerEntry().movementType());
        assertEquals(30, rec1.ledgerEntry().quantityDelta());
        centralChairBucketId = rec1.bucket().bucketId();

        var rec2Res = dispatch("POST", "/api/v1/inventory/stock-receipts",
                JsonCodec.toJson(new RecordStockReceiptRequest(
                        scenarioBAcqId, scenarioBChairLineId, chairTypeId, loc1Id, 20)),
                wideMgrCookie);
        assertEquals(201, rec2Res.status());
        RecordStockReceiptResponse rec2 = JsonCodec.mapper().readValue(
                rec2Res.body(), RecordStockReceiptResponse.class);
        assertFalse(rec2.bucketCreated());
        assertEquals(centralChairBucketId, rec2.bucket().bucketId());
        assertEquals(50, rec2.bucket().onHandQuantity());
        assertEquals(0, rec2.remainingRegistrableQuantity());
    }

    @Test
    @Order(3)
    void duplicateTagModeMismatchAndProvenanceMismatchRollBackAtomicallyWithZeroOrphanAudits() throws Exception {
        // Create unlocked asset type + acquisition line so we can prove rollback leaves inventoryModeLocked == false
        var typeRes = dispatch("POST", "/api/v1/catalogue/types", JsonCodec.toJson(new CreateAssetTypeRequest(
                compCatId, "PRJ-ROLL", "Projector Rollback", "Epson", "EB-1", null,
                InventoryMode.INDIVIDUALLY_TRACKED, true, false
        )), wideMgrCookie);
        assertEquals(201, typeRes.status());
        long unlockedTypeId = JsonCodec.mapper().readValue(typeRes.body(), AssetTypeDto.class).assetTypeId();

        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 10),
                "Rollback Verification", null,
                List.of(new CreateAcquisitionLineRequest(
                        unlockedTypeId, new BigDecimal("15000"), "ETB", 5, 5,
                        LocalDate.of(2026, 12, 10), "GRN-ROLL", null, null, null))
        )), wideMgrCookie);
        assertEquals(201, acqRes.status());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long acqId = acq.acquisitionId();
        long lineId = acq.lines().get(0).acquisitionLineId();

        // 1. Batch where item 1 is new ("AST-ROLL-1") and item 2 collides case-insensitively with "AST-0001"
        String dupReqId = "req-dup-rollback-" + UUID.randomUUID();
        var dupRes = dispatchWithRequestId("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(acqId, lineId, unlockedTypeId, List.of(
                        new RegisterIndividualAssetItemRequest("AST-ROLL-1", null, loc1Id, AssetCondition.NEW),
                        new RegisterIndividualAssetItemRequest(" ast-0001 ", null, loc1Id, AssetCondition.NEW)
                ))
        ), wideMgrCookie, dupReqId);
        assertEquals(409, dupRes.status());
        ApiErrorResponse dupErr = JsonCodec.mapper().readValue(dupRes.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.CONFLICT, dupErr.error().code());

        // Verify AST-ROLL-1 was NOT persisted, M03 registered == 0, type remains unlocked, and 0 audit rows
        assertZeroRows("SELECT COUNT(*) FROM individual_asset WHERE asset_tag_canonical = 'AST-ROLL-1'");
        assertZeroAuditRowsForRequest(dupReqId);
        AcquisitionDetailDto afterDupAcq = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/acquisitions/" + acqId, null, wideMgrCookie).body(),
                AcquisitionDetailDto.class);
        assertEquals(0, afterDupAcq.lines().get(0).cumulativeRegisteredQuantity());
        assertFalse(JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/catalogue/types/" + unlockedTypeId, null, wideMgrCookie).body(),
                AssetTypeDto.class).inventoryModeLocked());

        // 2. Authoritative inventory mode mismatch (trying QUANTITY_TRACKED receipt on INDIVIDUALLY_TRACKED line) -> 409
        String modeReqId = "req-mode-mismatch-" + UUID.randomUUID();
        var modeRes = dispatchWithRequestId("POST", "/api/v1/inventory/stock-receipts", JsonCodec.toJson(
                new RecordStockReceiptRequest(acqId, lineId, unlockedTypeId, loc1Id, 1)
        ), wideMgrCookie, modeReqId);
        assertEquals(409, modeRes.status());
        assertZeroAuditRowsForRequest(modeReqId);

        // 3. Provenance mismatch (wrong acquisitionId and wrong assetTypeId) -> 409 + clean rollback
        String provReqId = "req-prov-mismatch-" + UUID.randomUUID();
        var provRes = dispatchWithRequestId("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(scenarioBAcqId, lineId, unlockedTypeId,
                        List.of(new RegisterIndividualAssetItemRequest("AST-PROV-1", null, loc1Id, AssetCondition.NEW)))
        ), wideMgrCookie, provReqId);
        assertEquals(409, provRes.status());
        assertZeroRows("SELECT COUNT(*) FROM individual_asset WHERE asset_tag_canonical = 'AST-PROV-1'");
        assertZeroAuditRowsForRequest(provReqId);
        assertFalse(JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/catalogue/types/" + unlockedTypeId, null, wideMgrCookie).body(),
                AssetTypeDto.class).inventoryModeLocked());
    }

    @Test
    @Order(4)
    void concurrentReversedLocationBatchesAndFinalUnitCeilingRaceSerializeWithoutDeadlocks() throws Exception {
        // Part A: Two separate lines on one acquisition, concurrent reversed location order [L2, L1] vs [L1, L2]
        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 10),
                "Concurrency Acquisition", null,
                List.of(
                        new CreateAcquisitionLineRequest(
                                laptopTypeId, new BigDecimal("40000"), "ETB", 4, 4,
                                LocalDate.of(2026, 12, 10), "GRN-C1", null, null, null),
                        new CreateAcquisitionLineRequest(
                                laptopTypeId, new BigDecimal("40000"), "ETB", 4, 4,
                                LocalDate.of(2026, 12, 10), "GRN-C2", null, null, null),
                        new CreateAcquisitionLineRequest(
                                laptopTypeId, new BigDecimal("40000"), "ETB", 1, 1,
                                LocalDate.of(2026, 12, 10), "GRN-RACE", null, null, null)
                )
        )), wideMgrCookie);
        assertEquals(201, acqRes.status());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long acqId = acq.acquisitionId();
        long lineA = acq.lines().get(0).acquisitionLineId();
        long lineB = acq.lines().get(1).acquisitionLineId();
        long raceLine = acq.lines().get(2).acquisitionLineId();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch gate1 = new CountDownLatch(1);
            Future<ServletTestHarness.ResponseCapture> f1 = pool.submit(() -> {
                gate1.await(5, TimeUnit.SECONDS);
                return dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                        new RegisterIndividualAssetsRequest(acqId, lineA, laptopTypeId, List.of(
                                new RegisterIndividualAssetItemRequest("AST-ORD-A1", null, loc2Id, AssetCondition.NEW),
                                new RegisterIndividualAssetItemRequest("AST-ORD-A2", null, loc1Id, AssetCondition.GOOD)
                        ))), wideMgrCookie);
            });
            Future<ServletTestHarness.ResponseCapture> f2 = pool.submit(() -> {
                gate1.await(5, TimeUnit.SECONDS);
                return dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                        new RegisterIndividualAssetsRequest(acqId, lineB, laptopTypeId, List.of(
                                new RegisterIndividualAssetItemRequest("AST-ORD-B1", null, loc1Id, AssetCondition.NEW),
                                new RegisterIndividualAssetItemRequest("AST-ORD-B2", null, loc2Id, AssetCondition.GOOD)
                        ))), wideMgrCookie);
            });
            gate1.countDown();
            ServletTestHarness.ResponseCapture r1 = f1.get(15, TimeUnit.SECONDS);
            ServletTestHarness.ResponseCapture r2 = f2.get(15, TimeUnit.SECONDS);
            assertEquals(201, r1.status(), r1.body());
            assertEquals(201, r2.status(), r2.body());

            // Verify response order preserves original request order ([L2, L1] and [L1, L2])
            RegisterIndividualAssetsResponse resp1 = JsonCodec.mapper().readValue(
                    r1.body(), RegisterIndividualAssetsResponse.class);
            assertEquals("AST-ORD-A1", resp1.assets().get(0).assetTag());
            assertEquals(loc2Id, resp1.assets().get(0).locationId());
            assertEquals("AST-ORD-A2", resp1.assets().get(1).assetTag());
            assertEquals(loc1Id, resp1.assets().get(1).locationId());

            RegisterIndividualAssetsResponse resp2 = JsonCodec.mapper().readValue(
                    r2.body(), RegisterIndividualAssetsResponse.class);
            assertEquals("AST-ORD-B1", resp2.assets().get(0).assetTag());
            assertEquals(loc1Id, resp2.assets().get(0).locationId());
            assertEquals("AST-ORD-B2", resp2.assets().get(1).assetTag());
            assertEquals(loc2Id, resp2.assets().get(1).locationId());

            // Part B: Concurrent final-unit ceiling race -> one 201, one 409
            CountDownLatch gate2 = new CountDownLatch(1);
            Future<ServletTestHarness.ResponseCapture> c1 = pool.submit(() -> {
                gate2.await(5, TimeUnit.SECONDS);
                return dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                        new RegisterIndividualAssetsRequest(acqId, raceLine, laptopTypeId, List.of(
                                new RegisterIndividualAssetItemRequest("AST-FINAL-1", null, loc1Id, AssetCondition.NEW)
                        ))), wideMgrCookie);
            });
            Future<ServletTestHarness.ResponseCapture> c2 = pool.submit(() -> {
                gate2.await(5, TimeUnit.SECONDS);
                return dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                        new RegisterIndividualAssetsRequest(acqId, raceLine, laptopTypeId, List.of(
                                new RegisterIndividualAssetItemRequest("AST-FINAL-2", null, loc1Id, AssetCondition.NEW)
                        ))), wideMgrCookie);
            });
            gate2.countDown();
            int s1 = c1.get(15, TimeUnit.SECONDS).status();
            int s2 = c2.get(15, TimeUnit.SECONDS).status();
            assertEquals(Set.of(201, 409), Set.of(s1, s2),
                    "Expected exactly one 201 and one 409 on final unit race, got " + s1 + " & " + s2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Order(5)
    void locationArchiveGuardLiveTableRepeatableReadAndArchivedLocationGuardWork() throws Exception {
        // Create two dedicated locations: L_SNAP (for REPEATABLE READ snapshot test) and L_RET (retired/zero-qty)
        var snapLocRes = dispatch("POST", "/api/v1/locations", JsonCodec.toJson(new CreateLocationRequest(
                null, LocationType.STORAGE_AREA, "Snapshot Guard Store", "LOC-SNAP", null)), adminCookie);
        assertEquals(201, snapLocRes.status());
        long snapLocId = JsonCodec.mapper().readValue(snapLocRes.body(), LocationDto.class).locationId();

        var retLocRes = dispatch("POST", "/api/v1/locations", JsonCodec.toJson(new CreateLocationRequest(
                null, LocationType.STORAGE_AREA, "Retirable Store", "LOC-RET", null)), adminCookie);
        assertEquals(201, retLocRes.status());
        long retLocId = JsonCodec.mapper().readValue(retLocRes.body(), LocationDto.class).locationId();

        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 10),
                "Archive Guard Probe", null,
                List.of(
                        new CreateAcquisitionLineRequest(
                                laptopTypeId, new BigDecimal("1000"), "ETB", 2, 2,
                                LocalDate.of(2026, 12, 10), "GRN-AG-1", null, null, null),
                        new CreateAcquisitionLineRequest(
                                chairTypeId, new BigDecimal("500"), "ETB", 5, 5,
                                LocalDate.of(2026, 12, 10), "GRN-AG-2", null, null, null)
                )
        )), wideMgrCookie);
        assertEquals(201, acqRes.status());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long laptopLine = acq.lines().get(0).acquisitionLineId();
        long chairLine = acq.lines().get(1).acquisitionLineId();

        // Live REPEATABLE READ snapshot test: txA reads empty snapshot BEFORE txB commits registration at snapLocId
        try (Connection txA = runtimeDbManager.getConnection()) {
            txA.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            txA.setAutoCommit(false);
            try {
                try (PreparedStatement snapRead = txA.prepareStatement(
                        "SELECT COUNT(*) FROM individual_asset WHERE location_id = ?")) {
                    snapRead.setLong(1, snapLocId);
                    try (ResultSet rs = snapRead.executeQuery()) {
                        assertTrue(rs.next());
                        assertEquals(0, rs.getInt(1));
                    }
                }

                // Concurrent committed M04 registration on snapLocId
                var regSnapRes = dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                        new RegisterIndividualAssetsRequest(acq.acquisitionId(), laptopLine, laptopTypeId,
                                List.of(new RegisterIndividualAssetItemRequest("AST-SNAP-1", null, snapLocId, AssetCondition.NEW)))
                ), wideMgrCookie);
                assertEquals(201, regSnapRes.status());

                // Stale non-locking read in txA still sees 0 rows, whereas JdbcLocationInventoryReferenceQuery FOR UPDATE sees 1!
                try (PreparedStatement staleRead = txA.prepareStatement(
                        "SELECT COUNT(*) FROM individual_asset WHERE location_id = ?")) {
                    staleRead.setLong(1, snapLocId);
                    try (ResultSet rs = staleRead.executeQuery()) {
                        assertTrue(rs.next());
                        assertEquals(0, rs.getInt(1));
                    }
                }
                assertTrue(new JdbcLocationInventoryReferenceQuery().hasActiveInventory(txA, snapLocId));
            } finally {
                txA.rollback();
            }
        }

        // LocationService.archiveLocation rejects snapLocId with 409 CONFLICT
        var archiveBlocked = dispatch("POST", "/api/v1/locations/" + snapLocId + "/archive",
                JsonCodec.toJson(new ArchiveOrganizationRequest("Try archive with active asset")), adminCookie);
        assertEquals(409, archiveBlocked.status());

        // Location with ONLY retired individual asset AND zero-on-hand bucket (with historical ledger!) CAN be archived
        var regRetRes = dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(acq.acquisitionId(), laptopLine, laptopTypeId,
                        List.of(new RegisterIndividualAssetItemRequest("AST-TO-RETIRE", null, retLocId, AssetCondition.NEW)))
        ), wideMgrCookie);
        assertEquals(201, regRetRes.status());
        long retireAssetId = JsonCodec.mapper().readValue(
                regRetRes.body(), RegisterIndividualAssetsResponse.class).assets().get(0).assetId();

        var recRetRes = dispatch("POST", "/api/v1/inventory/stock-receipts", JsonCodec.toJson(
                new RecordStockReceiptRequest(acq.acquisitionId(), chairLine, chairTypeId, retLocId, 5)
        ), wideMgrCookie);
        assertEquals(201, recRetRes.status());
        long retBucketId = JsonCodec.mapper().readValue(
                recRetRes.body(), RecordStockReceiptResponse.class).bucket().bucketId();

        // Transition asset to RETIRED via InventoryAssetLifecycleGateway and dispose all 5 chairs via StockLedgerGateway
        services.transactionManager().executeVoid(conn -> {
            services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                            retireAssetId, OperationalState.RETIRED, AssetCondition.UNUSABLE,
                            AllocationState.UNALLOCATED, false, null, null, null, retLocId,
                            VerificationState.VERIFIED, testClock.instant(), testClock.instant(),
                            adminPrincipal.userId(), testClock.instant()));
            services.stockLedgerGateway().recordSingleBucketMovement(conn,
                    new StockLedgerGateway.SingleBucketMovementCommand(
                            retBucketId, StockMovementType.DISPOSAL, -5, 0, null,
                            null, "Test disposal clearing bucket to zero", null, null,
                            "DISPOSAL", "DSP-TEST-1", wideMgrPrincipal, "req-dsp-" + UUID.randomUUID(),
                            testClock.instant()));
        });

        var archiveOk = dispatch("POST", "/api/v1/locations/" + retLocId + "/archive",
                JsonCodec.toJson(new ArchiveOrganizationRequest("Empty after retirement & disposal")), adminCookie);
        assertEquals(200, archiveOk.status(), archiveOk.body());

        // Attempting registration against archived retLocId returns 409 and rolls back M03 registered quantity
        var acq2Res = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 10),
                "Archived Location Guard", null,
                List.of(new CreateAcquisitionLineRequest(
                        chairTypeId, new BigDecimal("100"), "ETB", 3, 3,
                        LocalDate.of(2026, 12, 10), "GRN-AR-1", null, null, null))
        )), wideMgrCookie);
        assertEquals(201, acq2Res.status());
        AcquisitionDetailDto acq2 = JsonCodec.mapper().readValue(acq2Res.body(), AcquisitionDetailDto.class);
        long acq2LineId = acq2.lines().get(0).acquisitionLineId();
        var recArchFail = dispatch("POST", "/api/v1/inventory/stock-receipts", JsonCodec.toJson(
                new RecordStockReceiptRequest(acq2.acquisitionId(), acq2LineId, chairTypeId, retLocId, 2)
        ), wideMgrCookie);
        assertEquals(409, recArchFail.status());
        AcquisitionDetailDto acq2After = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/acquisitions/" + acq2.acquisitionId(), null, wideMgrCookie).body(),
                AcquisitionDetailDto.class);
        assertEquals(0, acq2After.lines().get(0).cumulativeRegisteredQuantity());
    }

    @Test
    @Order(6)
    void stockLedgerGatewayEnforcesTransferConservationOverflowAndReconciliationFailClosed() throws Exception {
        // Create a second Central Pool bucket for chairs at loc2 via an initial receipt of 5
        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 10),
                "Gateway Conservation", null,
                List.of(new CreateAcquisitionLineRequest(
                        chairTypeId, new BigDecimal("2500"), "ETB", 5, 5,
                        LocalDate.of(2026, 12, 10), "GRN-GW-1", null, null, null))
        )), wideMgrCookie);
        assertEquals(201, acqRes.status());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        var recLoc2 = dispatch("POST", "/api/v1/inventory/stock-receipts", JsonCodec.toJson(
                new RecordStockReceiptRequest(acq.acquisitionId(), acq.lines().get(0).acquisitionLineId(),
                        chairTypeId, loc2Id, 5)), wideMgrCookie);
        assertEquals(201, recLoc2.status());
        long bucketLoc2Id = JsonCodec.mapper().readValue(recLoc2.body(), RecordStockReceiptResponse.class)
                .bucket().bucketId();

        // 1. Paired TRANSFER (centralChairBucketId [50] -> bucketLoc2Id [5], qty 15) conserves institutional stock (35 + 20 = 55)
        StockLedgerGateway.PairedMovementResult transferResult = services.transactionManager().executeInTransaction(conn ->
                services.stockLedgerGateway().recordPairedMovement(conn, new StockLedgerGateway.PairedMovementCommand(
                        centralChairBucketId, bucketLoc2Id, StockMovementType.TRANSFER, 15, null,
                        "TRANSFER", "TRF-1001", null, "Move chairs to loc2",
                        wideMgrPrincipal, "req-trf-" + UUID.randomUUID(), testClock.instant())));
        assertEquals(-15, transferResult.sourceEntry().quantityDelta());
        assertEquals(15, transferResult.destinationEntry().quantityDelta());
        assertEquals("TRF-1001", transferResult.sourceEntry().referenceEntityId());
        assertEquals("TRF-1001", transferResult.destinationEntry().referenceEntityId());

        // 2. Single-bucket TRANSFER rejected
        assertThrows(ApiException.class, () -> services.transactionManager().executeVoid(conn ->
                services.stockLedgerGateway().recordPairedMovement(conn, new StockLedgerGateway.PairedMovementCommand(
                        centralChairBucketId, centralChairBucketId, StockMovementType.TRANSFER, 5, null,
                        "TRANSFER", "TRF-BAD", null, null, wideMgrPrincipal, "req-bad", testClock.instant()))));
        assertThrows(ApiException.class, () -> services.transactionManager().executeVoid(conn ->
                services.stockLedgerGateway().recordSingleBucketMovement(conn, new StockLedgerGateway.SingleBucketMovementCommand(
                        centralChairBucketId, StockMovementType.TRANSFER, -5, 0, null, null, null, null, null,
                        "TRANSFER", "TRF-SINGLE", wideMgrPrincipal, "req-single", testClock.instant()))));

        // 3. Over-transfer exceeding available balance rejected (409)
        ApiException overEx = assertThrows(ApiException.class, () -> services.transactionManager().executeVoid(conn ->
                services.stockLedgerGateway().recordPairedMovement(conn, new StockLedgerGateway.PairedMovementCommand(
                        centralChairBucketId, bucketLoc2Id, StockMovementType.TRANSFER, 999, null,
                        "TRANSFER", "TRF-OVER", null, null, wideMgrPrincipal, "req-over", testClock.instant()))));
        assertEquals(409, overEx.getHttpStatus());

        // 4. Math.addExact overflow guard (set bucket temporarily to Integer.MAX_VALUE via migrationUser, verify 400, then restore)
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword)) {
            migConn.setAutoCommit(false);
            try {
                // Verify directly on an isolated transaction that reconciliation mismatch fails closed (409)
                try (PreparedStatement ps = migConn.prepareStatement(
                        "UPDATE quantity_stock_bucket SET on_hand_quantity = 999 WHERE bucket_id = ?")) {
                    ps.setLong(1, bucketLoc2Id);
                    ps.executeUpdate();
                }
                migConn.commit();

                ApiException mismatchEx = assertThrows(ApiException.class, () ->
                        services.transactionManager().executeVoid(conn ->
                                services.stockLedgerGateway().recordSingleBucketMovement(conn,
                                        new StockLedgerGateway.SingleBucketMovementCommand(
                                                bucketLoc2Id, StockMovementType.ADJUSTMENT, 1, 0, null,
                                                "COUNT", "Should fail closed", null, null, null, null,
                                                wideMgrPrincipal, "req-mismatch", testClock.instant()))));
                assertEquals(409, mismatchEx.getHttpStatus());
            } finally {
                // Restore bucketLoc2Id projection back to 20 (5 + 15)
                try (PreparedStatement ps = migConn.prepareStatement(
                        "UPDATE quantity_stock_bucket SET on_hand_quantity = 20 WHERE bucket_id = ?")) {
                    ps.setLong(1, bucketLoc2Id);
                    ps.executeUpdate();
                }
                migConn.commit();
            }
        }

        // Verify Math.addExact overflow when bucket is Integer.MAX_VALUE and ledger matches Integer.MAX_VALUE
        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword)) {
            migConn.setAutoCommit(false);
            long maxBucketId;
            try (PreparedStatement ps = migConn.prepareStatement("""
                    INSERT INTO quantity_stock_bucket (
                        asset_type_id, location_id, responsible_department_id,
                        on_hand_quantity, reserved_quantity, created_at_utc, updated_at_utc
                    ) VALUES (?, ?, ?, ?, 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    """, Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, chairTypeId);
                ps.setLong(2, loc1Id);
                ps.setLong(3, deptBId);
                ps.setInt(4, Integer.MAX_VALUE);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    assertTrue(keys.next());
                    maxBucketId = keys.getLong(1);
                }
            }
            try (PreparedStatement lps = migConn.prepareStatement("""
                    INSERT INTO quantity_stock_ledger (
                        bucket_id, movement_type, quantity_delta, reserved_delta, reason_code, reason_text,
                        acted_by_user_id, acted_by_person_id, request_id, occurred_at_utc
                    ) VALUES (?, 'ADJUSTMENT', ?, 0, 'INIT_MAX', 'Max int probe', 1, 'DBU-ADM-1', 'req-max', UTC_TIMESTAMP(6))
                    """)) {
                lps.setLong(1, maxBucketId);
                lps.setInt(2, Integer.MAX_VALUE);
                lps.executeUpdate();
            }
            migConn.commit();

            ApiException overflowEx = assertThrows(ApiException.class, () ->
                    services.transactionManager().executeVoid(conn ->
                            services.stockLedgerGateway().recordSingleBucketMovement(conn,
                                    new StockLedgerGateway.SingleBucketMovementCommand(
                                            maxBucketId, StockMovementType.ADJUSTMENT, 1, 0, null,
                                            "OVERFLOW", "Must fail via Math.addExact", null, null, null, null,
                                            wideMgrPrincipal, "req-overflow", testClock.instant()))));
            assertEquals(400, overflowEx.getHttpStatus());
        }
    }

    @Test
    @Order(7)
    void scopeIsolationStableLedgerPaginationCustodyBlockAndAssetTypeHistoryLockWorkEndToEnd() throws Exception {
        // 1. Create a Laboratory category asset type + acquisition to test category-restricted Asset Manager (catMgrCookie -> compCatId only)
        var labTypeRes = dispatch("POST", "/api/v1/catalogue/types", JsonCodec.toJson(new CreateAssetTypeRequest(
                labCatId, "SCOPE-LAB", "Lab Scope Gauge", null, null, null,
                InventoryMode.INDIVIDUALLY_TRACKED, false, false
        )), wideMgrCookie);
        assertEquals(201, labTypeRes.status());
        long labTypeId = JsonCodec.mapper().readValue(labTypeRes.body(), AssetTypeDto.class).assetTypeId();

        var labAcqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 10),
                "Lab Scope Probe", null,
                List.of(new CreateAcquisitionLineRequest(
                        labTypeId, new BigDecimal("5000"), "ETB", 2, 2,
                        LocalDate.of(2026, 12, 10), "GRN-LAB", null, null, null))
        )), wideMgrCookie);
        assertEquals(201, labAcqRes.status());
        AcquisitionDetailDto labAcq = JsonCodec.mapper().readValue(labAcqRes.body(), AcquisitionDetailDto.class);
        long labLineId = labAcq.lines().get(0).acquisitionLineId();

        // catMgr (compCatId only) denied intake for labCatId -> 403
        var catDenied = dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(labAcq.acquisitionId(), labLineId, labTypeId,
                        List.of(new RegisterIndividualAssetItemRequest("AST-LAB-DENIED", null, loc1Id, AssetCondition.NEW)))
        ), catMgrCookie);
        assertEquals(403, catDenied.status());

        // deptOnlyMgr (deptAId only, zero categoryIds) denied intake -> 403, and denied centralPoolOnly=true -> 403
        var deptMgrIntakeDenied = dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(labAcq.acquisitionId(), labLineId, labTypeId,
                        List.of(new RegisterIndividualAssetItemRequest("AST-DEPT-DENIED", null, loc1Id, AssetCondition.NEW)))
        ), deptOnlyMgrCookie);
        assertEquals(403, deptMgrIntakeDenied.status());
        assertEquals(403, dispatch("GET", "/api/v1/inventory/assets?centralPoolOnly=true", null, deptOnlyMgrCookie).status());

        // deptOnlyMgr general list sees 0 Central Pool assets (dept == NULL)
        IndividualAssetListResponse deptMgrList = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/inventory/assets", null, deptOnlyMgrCookie).body(),
                IndividualAssetListResponse.class);
        assertEquals(0, deptMgrList.totalElements());

        // Register a lab asset via wideMgr, then verify catMgr cannot read lab asset (403)
        var labRegOk = dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(labAcq.acquisitionId(), labLineId, labTypeId,
                        List.of(new RegisterIndividualAssetItemRequest("AST-LAB-1", null, loc1Id, AssetCondition.NEW)))
        ), wideMgrCookie);
        assertEquals(201, labRegOk.status());
        long labAssetId = JsonCodec.mapper().readValue(
                labRegOk.body(), RegisterIndividualAssetsResponse.class).assets().get(0).assetId();
        assertEquals(403, dispatch("GET", "/api/v1/inventory/assets/" + labAssetId, null, catMgrCookie).status());

        // 2. Stable ledger pagination under identical occurred_at_utc timestamps (insert 3 ADJUSTMENTs with same fixed testClock)
        for (int i = 1; i <= 3; i++) {
            int idx = i;
            services.transactionManager().executeVoid(conn ->
                    services.stockLedgerGateway().recordSingleBucketMovement(conn,
                            new StockLedgerGateway.SingleBucketMovementCommand(
                                    centralChairBucketId, StockMovementType.ADJUSTMENT, 1, 0, null,
                                    "RECON-" + idx, "Equal timestamp pagination probe " + idx, null, null,
                                    null, null, wideMgrPrincipal, "req-pg-" + idx + "-" + UUID.randomUUID(),
                                    testClock.instant())));
        }
        StockLedgerListResponse page0 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/inventory/stock-buckets/" + centralChairBucketId + "/ledger?page=0&size=3",
                        null, wideMgrCookie).body(),
                StockLedgerListResponse.class);
        StockLedgerListResponse page1 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/inventory/stock-buckets/" + centralChairBucketId + "/ledger?page=1&size=3",
                        null, wideMgrCookie).body(),
                StockLedgerListResponse.class);
        assertEquals(3, page0.entries().size());
        assertFalse(page1.entries().isEmpty());
        Set<Long> seenIds = new LinkedHashSet<>();
        page0.entries().forEach(e -> assertTrue(seenIds.add(e.ledgerEntryId())));
        page1.entries().forEach(e -> assertTrue(seenIds.add(e.ledgerEntryId())));
        assertTrue(page0.entries().get(0).ledgerEntryId() > page0.entries().get(1).ledgerEntryId());

        // 3. JdbcActiveCustodyQuery blocks custodian deactivation (409 listing tag), and allows after retirement
        services.transactionManager().executeVoid(conn ->
                services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                labAssetId, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                AllocationState.ALLOCATED, false, null, deptAId, custodianUserId, loc1Id,
                                VerificationState.VERIFIED, testClock.instant(), null,
                                adminPrincipal.userId(), testClock.instant())));

        // Custodian can read assigned asset, gets 403 on unassigned asset & stock bucket ledger
        assertEquals(200, dispatch("GET", "/api/v1/inventory/assets/" + labAssetId, null, custodianCookie).status());
        assertEquals(403, dispatch("GET", "/api/v1/inventory/stock-buckets/" + centralChairBucketId + "/ledger",
                null, custodianCookie).status());

        var deactBlocked = dispatch("POST", "/api/v1/users/" + custodianUserId + "/deactivate",
                "{\"reason\":\"Staff departure\"}", adminCookie);
        assertEquals(409, deactBlocked.status());
        assertTrue(deactBlocked.body().contains("AST-LAB-1"));

        // Retire asset via InventoryAssetLifecycleGateway, then deactivation succeeds (200)
        services.transactionManager().executeVoid(conn ->
                services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                labAssetId, OperationalState.RETIRED, AssetCondition.UNUSABLE,
                                AllocationState.UNALLOCATED, false, null, null, null, loc1Id,
                                VerificationState.VERIFIED, testClock.instant(), testClock.instant(),
                                adminPrincipal.userId(), testClock.instant())));
        var deactOk = dispatch("POST", "/api/v1/users/" + custodianUserId + "/deactivate",
                "{\"reason\":\"Cleared custody\"}", adminCookie);
        assertEquals(200, deactOk.status(), deactOk.body());

        // 4. JdbcAssetTypeInventoryReferenceQuery blocks mode flip even after all assets of labTypeId are RETIRED
        var modeFlipBlocked = dispatch("PATCH", "/api/v1/catalogue/types/" + labTypeId,
                JsonCodec.toJson(UpdateAssetTypeRequest.builder().inventoryMode(InventoryMode.QUANTITY_TRACKED).build()),
                wideMgrCookie);
        assertEquals(409, modeFlipBlocked.status());
    }

    @Test
    @Order(9)
    void repeatableReadEarlierSnapshotReconcilesCurrentCommittedLedgerWithoutFalseMismatch() throws Exception {
        long rrLocId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/locations",
                JsonCodec.toJson(new CreateLocationRequest(null, LocationType.STORAGE_AREA, "RR Reconcile Room", "RR-REC", null)),
                adminCookie).body(), LocationDto.class).locationId();

        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 11),
                "Repeatable Read Reconciliation", null,
                List.of(
                        new CreateAcquisitionLineRequest(
                                chairTypeId, new BigDecimal("1000"), "ETB", 4, 4,
                                LocalDate.of(2026, 12, 11), "GRN-RR-1", null, null, null),
                        new CreateAcquisitionLineRequest(
                                chairTypeId, new BigDecimal("1000"), "ETB", 6, 6,
                                LocalDate.of(2026, 12, 11), "GRN-RR-2", null, null, null)
                )
        )), wideMgrCookie);
        assertEquals(201, acqRes.status(), acqRes.body());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long line1Id = acq.lines().get(0).acquisitionLineId();
        long line2Id = acq.lines().get(1).acquisitionLineId();

        var initialReceipt = dispatch("POST", "/api/v1/inventory/stock-receipts", JsonCodec.toJson(
                new RecordStockReceiptRequest(acq.acquisitionId(), line1Id, chairTypeId, rrLocId, 4)), wideMgrCookie);
        assertEquals(201, initialReceipt.status(), initialReceipt.body());
        long bucketId = JsonCodec.mapper().readValue(
                initialReceipt.body(), RecordStockReceiptResponse.class).bucket().bucketId();

        CountDownLatch txBSnapshotPinned = new CountDownLatch(1);
        CountDownLatch txACommitted = new CountDownLatch(1);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<StockLedgerEntryDto> txBFuture = pool.submit(() -> {
                try (Connection connB = runtimeDbManager.getConnection()) {
                    connB.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                    connB.setAutoCommit(false);
                    try {
                        // Establish Transaction B's REPEATABLE READ consistent-read snapshot BEFORE Transaction A writes
                        try (PreparedStatement preLine = connB.prepareStatement(
                                "SELECT COUNT(*) FROM acquisition_line WHERE acquisition_line_id = ?")) {
                            preLine.setLong(1, line2Id);
                            try (ResultSet rs = preLine.executeQuery()) {
                                assertTrue(rs.next());
                                assertEquals(1, rs.getInt(1));
                            }
                        }
                        try (PreparedStatement preLedger = connB.prepareStatement(
                                "SELECT COALESCE(SUM(quantity_delta), 0) FROM quantity_stock_ledger WHERE bucket_id = ?")) {
                            preLedger.setLong(1, bucketId);
                            try (ResultSet rs = preLedger.executeQuery()) {
                                assertTrue(rs.next());
                                assertEquals(4L, rs.getLong(1));
                            }
                        }

                        txBSnapshotPinned.countDown();
                        assertTrue(txACommitted.await(10, TimeUnit.SECONDS), "Timed out waiting for Transaction A");

                        // Ordinary snapshot read in B still observes stale 4
                        try (PreparedStatement staleLedger = connB.prepareStatement(
                                "SELECT COALESCE(SUM(quantity_delta), 0) FROM quantity_stock_ledger WHERE bucket_id = ?")) {
                            staleLedger.setLong(1, bucketId);
                            try (ResultSet rs = staleLedger.executeQuery()) {
                                assertTrue(rs.next());
                                assertEquals(4L, rs.getLong(1));
                            }
                        }

                        // Locking bucket + FOR SHARE ledger reconciliation in B must observe A's committed +6 (sum=10)
                        StockLedgerEntryDto adjustment = services.stockLedgerGateway().recordSingleBucketMovement(
                                connB,
                                new StockLedgerGateway.SingleBucketMovementCommand(
                                        bucketId, StockMovementType.ADJUSTMENT, 3, 0, null,
                                        "RR-RECON", "Adjustment after earlier snapshot", null, null,
                                        null, null, wideMgrPrincipal, "req-rr-b-" + UUID.randomUUID(),
                                        testClock.instant()));
                        connB.commit();
                        return adjustment;
                    } catch (Throwable ex) {
                        connB.rollback();
                        throw ex;
                    }
                }
            });

            assertTrue(txBSnapshotPinned.await(10, TimeUnit.SECONDS), "Timed out waiting for Transaction B snapshot");

            // Transaction A performs a concurrent stock receipt via InventoryRegistrationService and commits
            RecordStockReceiptResponse txAResult = services.inventoryRegistrationService().recordStockReceipt(
                    wideMgrPrincipal,
                    new RecordStockReceiptRequest(acq.acquisitionId(), line2Id, chairTypeId, rrLocId, 6),
                    "req-rr-a-" + UUID.randomUUID()
            );
            assertEquals(10, txAResult.bucket().onHandQuantity());
            txACommitted.countDown();

            StockLedgerEntryDto txBEntry = txBFuture.get(15, TimeUnit.SECONDS);
            assertEquals(3, txBEntry.quantityDelta());

            // Verify final committed bucket projection equals BIGINT ledger sums with exactly 3 ledger entries (4 + 6 + 3 = 13)
            try (Connection verifyConn = runtimeDbManager.getConnection()) {
                QuantityStockRepository repo = new QuantityStockRepository();
                QuantityStockBucketRecord bucket = repo.findBucketRecordById(verifyConn, bucketId).orElseThrow();
                assertEquals(13, bucket.onHandQuantity());
                assertEquals(0, bucket.reservedQuantity());

                try (PreparedStatement ps = verifyConn.prepareStatement(
                        "SELECT COUNT(*), COALESCE(SUM(quantity_delta), 0), COALESCE(SUM(reserved_delta), 0) "
                                + "FROM quantity_stock_ledger WHERE bucket_id = ?")) {
                    ps.setLong(1, bucketId);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                        assertEquals(3, rs.getInt(1));
                        assertEquals(13L, rs.getLong(2));
                        assertEquals(0L, rs.getLong(3));
                    }
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Order(10)
    void activeLocationInvariantEnforcedAcrossM04SpiGatewaysWithDeterministicLockOrder() throws Exception {
        long spiLoc1 = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/locations",
                JsonCodec.toJson(new CreateLocationRequest(null, LocationType.STORAGE_AREA, "SPI Room 1", "SPI-1", null)),
                adminCookie).body(), LocationDto.class).locationId();
        long spiLoc2 = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/locations",
                JsonCodec.toJson(new CreateLocationRequest(null, LocationType.STORAGE_AREA, "SPI Room 2", "SPI-2", null)),
                adminCookie).body(), LocationDto.class).locationId();
        long spiLocToArchive = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/locations",
                JsonCodec.toJson(new CreateLocationRequest(null, LocationType.STORAGE_AREA, "SPI Room Archive", "SPI-AR", null)),
                adminCookie).body(), LocationDto.class).locationId();

        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 11),
                "SPI Location Guard Acquisition", null,
                List.of(
                        new CreateAcquisitionLineRequest(
                                laptopTypeId, new BigDecimal("35000"), "ETB", 2, 2,
                                LocalDate.of(2026, 12, 11), "GRN-SPI-L", null, null, null),
                        new CreateAcquisitionLineRequest(
                                chairTypeId, new BigDecimal("1200"), "ETB", 20, 20,
                                LocalDate.of(2026, 12, 11), "GRN-SPI-C", null, null, null)
                )
        )), wideMgrCookie);
        assertEquals(201, acqRes.status(), acqRes.body());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long laptopLineId = acq.lines().get(0).acquisitionLineId();
        long chairLineId = acq.lines().get(1).acquisitionLineId();

        // Register 2 laptops at spiLoc1
        var regRes = dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(acq.acquisitionId(), laptopLineId, laptopTypeId, List.of(
                        new RegisterIndividualAssetItemRequest("AST-SPI-1", null, spiLoc1, AssetCondition.NEW),
                        new RegisterIndividualAssetItemRequest("AST-SPI-2", null, spiLoc1, AssetCondition.GOOD)
                ))), wideMgrCookie);
        assertEquals(201, regRes.status(), regRes.body());
        RegisterIndividualAssetsResponse regAssets = JsonCodec.mapper().readValue(
                regRes.body(), RegisterIndividualAssetsResponse.class);
        long asset1Id = regAssets.assets().get(0).assetId();
        long asset2Id = regAssets.assets().get(1).assetId();

        // Receive 10 chairs at spiLoc1, 2 at spiLoc2, and 5 at spiLocToArchive then dispose all 5 -> 0 on hand at spiLocToArchive
        long bucket1Id = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/inventory/stock-receipts",
                JsonCodec.toJson(new RecordStockReceiptRequest(acq.acquisitionId(), chairLineId, chairTypeId, spiLoc1, 10)),
                wideMgrCookie).body(), RecordStockReceiptResponse.class).bucket().bucketId();
        long bucket2Id = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/inventory/stock-receipts",
                JsonCodec.toJson(new RecordStockReceiptRequest(acq.acquisitionId(), chairLineId, chairTypeId, spiLoc2, 2)),
                wideMgrCookie).body(), RecordStockReceiptResponse.class).bucket().bucketId();
        long archivedBucketId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/inventory/stock-receipts",
                JsonCodec.toJson(new RecordStockReceiptRequest(acq.acquisitionId(), chairLineId, chairTypeId, spiLocToArchive, 5)),
                wideMgrCookie).body(), RecordStockReceiptResponse.class).bucket().bucketId();

        services.transactionManager().executeVoid(conn ->
                services.stockLedgerGateway().recordSingleBucketMovement(conn,
                        new StockLedgerGateway.SingleBucketMovementCommand(
                                archivedBucketId, StockMovementType.DISPOSAL, -5, 0, null,
                                null, "Clear bucket before archive", null, null,
                                "DISPOSAL", "DSP-SPI-0", wideMgrPrincipal, "req-dsp-spi-" + UUID.randomUUID(),
                                testClock.instant())));

        // M02 archive of spiLocToArchive succeeds when 0 stock remains, while archiving spiLoc1 still fails with 409
        assertEquals(200, dispatch("POST", "/api/v1/locations/" + spiLocToArchive + "/archive",
                JsonCodec.toJson(new ArchiveOrganizationRequest("Zero inventory left")), adminCookie).status());
        assertEquals(409, dispatch("POST", "/api/v1/locations/" + spiLoc1 + "/archive",
                JsonCodec.toJson(new ArchiveOrganizationRequest("Still holds active assets & stock")), adminCookie).status());

        // 1. Asset cannot be moved to an archived location through InventoryAssetLifecycleGateway
        ApiException assetArchEx = assertThrows(ApiException.class, () ->
                services.transactionManager().executeVoid(conn ->
                        services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                                new InventoryAssetLifecycleGateway.AssetStateMutation(
                                        asset1Id, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                        AllocationState.UNALLOCATED, false, null, null, null, spiLocToArchive,
                                        VerificationState.VERIFIED, testClock.instant(), null,
                                        adminPrincipal.userId(), testClock.instant()))));
        assertEquals(409, assetArchEx.getHttpStatus());
        assertEquals(spiLoc1, services.inventoryQueryService()
                .getIndividualAsset(wideMgrPrincipal, asset1Id, "req-chk-1").locationId());

        // lockActiveLocationsAndAssetsForUpdate also rejects archived destination locations with 409
        ApiException lockArchEx = assertThrows(ApiException.class, () ->
                services.transactionManager().executeVoid(conn ->
                        services.inventoryAssetLifecycleGateway().lockActiveLocationsAndAssetsForUpdate(
                                conn, List.of(spiLocToArchive), List.of(asset1Id))));
        assertEquals(409, lockArchEx.getHttpStatus());

        // 2. Asset mutation succeeds at a valid ACTIVE location (spiLoc2)
        var movedAsset = services.transactionManager().executeInTransaction(conn ->
                services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                asset1Id, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                AllocationState.UNALLOCATED, false, null, null, null, spiLoc2,
                                VerificationState.VERIFIED, testClock.instant(), null,
                                adminPrincipal.userId(), testClock.instant())));
        assertEquals(spiLoc2, movedAsset.locationId());

        // 3. Multiple affected locations lock cleanly in ascending location_id order regardless of request order
        ExecutorService lockPool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch gate = new CountDownLatch(1);
            Future<List<Long>> fA = lockPool.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                return services.transactionManager().executeInTransaction(conn ->
                        services.inventoryAssetLifecycleGateway()
                                .lockActiveLocationsAndAssetsForUpdate(
                                        conn, List.of(spiLoc2, spiLoc1), List.of(asset2Id, asset1Id))
                                .stream().map(a -> a.assetId()).toList());
            });
            Future<List<Long>> fB = lockPool.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                return services.transactionManager().executeInTransaction(conn ->
                        services.inventoryAssetLifecycleGateway()
                                .lockActiveLocationsAndAssetsForUpdate(
                                        conn, List.of(spiLoc1, spiLoc2), List.of(asset1Id, asset2Id))
                                .stream().map(a -> a.assetId()).toList());
            });
            gate.countDown();
            List<Long> expectedIds = List.of(Math.min(asset1Id, asset2Id), Math.max(asset1Id, asset2Id));
            assertEquals(expectedIds, fA.get(10, TimeUnit.SECONDS));
            assertEquals(expectedIds, fB.get(10, TimeUnit.SECONDS));
        } finally {
            lockPool.shutdownNow();
        }

        // 4. Single-bucket movement cannot increase stock at archived location spiLocToArchive (0 on hand)
        String failedSingleReqId = "req-spi-single-fail-" + UUID.randomUUID();
        ApiException singleArchEx = assertThrows(ApiException.class, () ->
                services.transactionManager().executeVoid(conn ->
                        services.stockLedgerGateway().recordSingleBucketMovement(conn,
                                new StockLedgerGateway.SingleBucketMovementCommand(
                                        archivedBucketId, StockMovementType.ADJUSTMENT, 4, 0, null,
                                        "ADJ-ARCH", "Must not revive archived bucket", null, null,
                                        null, null, wideMgrPrincipal, failedSingleReqId, testClock.instant()))));
        assertEquals(409, singleArchEx.getHttpStatus());
        assertZeroRows("SELECT COUNT(*) FROM quantity_stock_ledger WHERE request_id = '" + failedSingleReqId + "'");

        // 5. Paired movement cannot increase stock at archived destination location, and rolls back atomically
        String failedPairedReqId = "req-spi-paired-fail-" + UUID.randomUUID();
        ApiException pairedArchEx = assertThrows(ApiException.class, () ->
                services.transactionManager().executeVoid(conn ->
                        services.stockLedgerGateway().recordPairedMovement(conn,
                                new StockLedgerGateway.PairedMovementCommand(
                                        bucket1Id, archivedBucketId, StockMovementType.TRANSFER, 3, null,
                                        "TRANSFER", "TRF-ARCH-DST", null, "Move to archived destination",
                                        wideMgrPrincipal, failedPairedReqId, testClock.instant()))));
        assertEquals(409, pairedArchEx.getHttpStatus());
        assertZeroRows("SELECT COUNT(*) FROM quantity_stock_ledger WHERE request_id = '" + failedPairedReqId + "'");

        try (Connection verifyConn = runtimeDbManager.getConnection()) {
            QuantityStockRepository repo = new QuantityStockRepository();
            assertEquals(10, repo.findBucketRecordById(verifyConn, bucket1Id).orElseThrow().onHandQuantity());
            assertEquals(0, repo.findBucketRecordById(verifyConn, archivedBucketId).orElseThrow().onHandQuantity());
        }

        // Valid paired transfer between ACTIVE spiLoc1 -> spiLoc2 succeeds and conserves stock (10 + 2 -> 7 + 5)
        StockLedgerGateway.PairedMovementResult okPaired = services.transactionManager().executeInTransaction(conn ->
                services.stockLedgerGateway().recordPairedMovement(conn,
                        new StockLedgerGateway.PairedMovementCommand(
                                bucket1Id, bucket2Id, StockMovementType.TRANSFER, 3, null,
                                "TRANSFER", "TRF-SPI-OK", null, "Transfer between active rooms",
                                wideMgrPrincipal, "req-spi-paired-ok-" + UUID.randomUUID(), testClock.instant())));
        assertEquals(-3, okPaired.sourceEntry().quantityDelta());
        assertEquals(3, okPaired.destinationEntry().quantityDelta());
    }

    @Test
    @Order(11)
    void paginationLargeOffsetOverflowAndBoundariesAcrossAllThreeQueryPaths() throws Exception {
        // Ensure we have at least 2 assets, 2 buckets, and >= 2 ledger entries on centralChairBucketId
        IndividualAssetListResponse assetsPage0 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/inventory/assets?page=0&size=1", null, wideMgrCookie).body(),
                IndividualAssetListResponse.class);
        assertTrue(assetsPage0.totalElements() >= 2, "Expected >= 2 assets");
        assertEquals(1, assetsPage0.assets().size());
        assertEquals(0, assetsPage0.page());
        assertEquals(1, assetsPage0.size());

        IndividualAssetListResponse assetsPage1 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/inventory/assets?page=1&size=1", null, wideMgrCookie).body(),
                IndividualAssetListResponse.class);
        assertEquals(1, assetsPage1.assets().size());
        assertTrue(assetsPage0.assets().get(0).assetId() > assetsPage1.assets().get(0).assetId());

        // Large page that previously overflowed 32-bit int multiplication (100_000_000 * 25 = 2_500_000_000 > Integer.MAX_VALUE)
        var largeAssetsRes = dispatch("GET", "/api/v1/inventory/assets?page=100000000&size=25", null, wideMgrCookie);
        assertEquals(200, largeAssetsRes.status(), largeAssetsRes.body());
        IndividualAssetListResponse largeAssets = JsonCodec.mapper().readValue(
                largeAssetsRes.body(), IndividualAssetListResponse.class);
        assertTrue(largeAssets.assets().isEmpty());
        assertEquals(100_000_000, largeAssets.page());
        assertEquals(25, largeAssets.size());
        assertTrue(largeAssets.totalElements() >= 2);

        // Stock buckets: page 0, page 1, overflow-scale page, and empty filter
        QuantityStockBucketListResponse bucketsPage0 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/inventory/stock-buckets?page=0&size=1", null, wideMgrCookie).body(),
                QuantityStockBucketListResponse.class);
        assertTrue(bucketsPage0.totalElements() >= 2);
        assertEquals(1, bucketsPage0.buckets().size());

        QuantityStockBucketListResponse bucketsPage1 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/inventory/stock-buckets?page=1&size=1", null, wideMgrCookie).body(),
                QuantityStockBucketListResponse.class);
        assertEquals(1, bucketsPage1.buckets().size());
        assertTrue(bucketsPage0.buckets().get(0).bucketId() < bucketsPage1.buckets().get(0).bucketId());

        var largeBucketsRes = dispatch("GET", "/api/v1/inventory/stock-buckets?page=100000000&size=25", null, wideMgrCookie);
        assertEquals(200, largeBucketsRes.status(), largeBucketsRes.body());
        QuantityStockBucketListResponse largeBuckets = JsonCodec.mapper().readValue(
                largeBucketsRes.body(), QuantityStockBucketListResponse.class);
        assertTrue(largeBuckets.buckets().isEmpty());
        assertEquals(100_000_000, largeBuckets.page());
        assertEquals(25, largeBuckets.size());

        // Bucket ledger: page 0, boundary page 1, and overflow-scale page
        StockLedgerListResponse ledgerPage0 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/inventory/stock-buckets/" + centralChairBucketId + "/ledger?page=0&size=1",
                        null, wideMgrCookie).body(),
                StockLedgerListResponse.class);
        assertTrue(ledgerPage0.totalElements() >= 2);
        assertEquals(1, ledgerPage0.entries().size());

        StockLedgerListResponse ledgerPage1 = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/inventory/stock-buckets/" + centralChairBucketId + "/ledger?page=1&size=1",
                        null, wideMgrCookie).body(),
                StockLedgerListResponse.class);
        assertEquals(1, ledgerPage1.entries().size());
        assertTrue(ledgerPage0.entries().get(0).ledgerEntryId() > ledgerPage1.entries().get(0).ledgerEntryId());

        var largeLedgerRes = dispatch(
                "GET", "/api/v1/inventory/stock-buckets/" + centralChairBucketId + "/ledger?page=100000000&size=25",
                null, wideMgrCookie);
        assertEquals(200, largeLedgerRes.status(), largeLedgerRes.body());
        StockLedgerListResponse largeLedger = JsonCodec.mapper().readValue(
                largeLedgerRes.body(), StockLedgerListResponse.class);
        assertTrue(largeLedger.entries().isEmpty());
        assertEquals(100_000_000, largeLedger.page());
        assertEquals(25, largeLedger.size());

        // Default page size (25), empty-result query, and max/negative bounds enforcement
        IndividualAssetListResponse defaultPage = JsonCodec.mapper().readValue(
                dispatch("GET", "/api/v1/inventory/assets?assetTag=NON-EXISTENT-TAG-XYZ", null, wideMgrCookie).body(),
                IndividualAssetListResponse.class);
        assertTrue(defaultPage.assets().isEmpty());
        assertEquals(0, defaultPage.page());
        assertEquals(25, defaultPage.size());
        assertEquals(0, defaultPage.totalElements());
        assertEquals(0, defaultPage.totalPages());

        assertEquals(400, dispatch("GET", "/api/v1/inventory/assets?size=101", null, wideMgrCookie).status());
        assertEquals(400, dispatch("GET", "/api/v1/inventory/stock-buckets?size=101", null, wideMgrCookie).status());
        assertEquals(400, dispatch(
                "GET", "/api/v1/inventory/stock-buckets/" + centralChairBucketId + "/ledger?page=-1",
                null, wideMgrCookie).status());
    }

    @Test
    @Order(12)
    void m01AccountDeactivationAndM04AssetMutationSerializeInCanonicalOrderWithoutDeadlockAndValidateLifecycle()
            throws Exception {
        // Provision dedicated active location, second active department, and an archived department
        long testLoc2Id = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/locations",
                JsonCodec.toJson(new CreateLocationRequest(null, LocationType.STORAGE_AREA, "M01-M04 Room", "M14-R", null)),
                adminCookie).body(), LocationDto.class).locationId();
        long deptActiveHighId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("BIO", "Biology")), adminCookie).body(),
                DepartmentDto.class).departmentId();
        long deptToArchiveId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("ARC", "Archived Dept")), adminCookie).body(),
                DepartmentDto.class).departmentId();
        assertEquals(200, dispatch("POST", "/api/v1/departments/" + deptToArchiveId + "/archive",
                JsonCodec.toJson(new ArchiveOrganizationRequest("Decommission department")), adminCookie).status());

        // Provision acquisition & register dedicated test assets
        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 12),
                "M01-M04 Serialization Acquisition", null,
                List.of(new CreateAcquisitionLineRequest(
                        laptopTypeId, new BigDecimal("42000"), "ETB", 10, 10,
                        LocalDate.of(2026, 12, 12), "GRN-M14", null, null, null))
        )), wideMgrCookie);
        assertEquals(201, acqRes.status(), acqRes.body());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long acqLineId = acq.lines().get(0).acquisitionLineId();

        List<RegisterIndividualAssetItemRequest> regItems = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            regItems.add(new RegisterIndividualAssetItemRequest("AST-M14-" + i, null, loc1Id, AssetCondition.NEW));
        }
        var regRes = dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(acq.acquisitionId(), acqLineId, laptopTypeId, regItems)
        ), wideMgrCookie);
        assertEquals(201, regRes.status(), regRes.body());
        RegisterIndividualAssetsResponse regBody = JsonCodec.mapper().readValue(
                regRes.body(), RegisterIndividualAssetsResponse.class);
        List<Long> assetIds = regBody.assets().stream().map(IndividualAssetDto::assetId).toList();

        // 1. Deterministic latch interleaving A: M01 locks user_account first -> M04 waits on user_account -> M01 commits DEACTIVATED -> M04 fails 409 & rolls back
        long custDetAId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/users", JsonCodec.toJson(
                new CreateUserRequest(
                        "DBU-M14-A", "custm14a", "custm14a@dbu.edu.et", "Cust M14 A", "CustM14Secret#1",
                        Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_CUSTODIAN),
                        Set.of(deptAId), null)),
                adminCookie).body(), UserSummaryDto.class).userId();
        long assetDetAId = assetIds.get(0);

        CountDownLatch m01HoldsUserLock = new CountDownLatch(1);
        CountDownLatch m04ProceedingToLock = new CountDownLatch(1);
        JdbcActiveCustodyQuery realCustodyQuery = new JdbcActiveCustodyQuery();
        ServerServices instrumentedM01Services = ServerServices.create(
                runtimeConfig,
                runtimeDbManager,
                new JdbcDepartmentDirectory(),
                new JdbcAssetCategoryDirectory(),
                (conn, uid) -> {
                    m01HoldsUserLock.countDown();
                    try {
                        assertTrue(m04ProceedingToLock.await(10, TimeUnit.SECONDS),
                                "Timed out waiting for M04 thread to start");
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(ex);
                    }
                    return realCustodyQuery.findAndLockActiveCustodyTags(conn, uid);
                },
                new FailClosedOpenWorkflowAssignmentGateway(),
                new FailClosedEscalationQueueGateway(),
                new JdbcAssetTypeInventoryReferenceQuery(),
                new FailClosedProvisionRequestLineDirectory(),
                new JdbcLocationInventoryReferenceQuery(),
                testClock
        );

        ExecutorService pairPool = Executors.newFixedThreadPool(2);
        try {
            Future<DeactivateUserResponse> m01Future = pairPool.submit(() ->
                    instrumentedM01Services.accountLifecycleService().deactivateUser(
                            adminPrincipal, custDetAId, "Deactivate before M04 custody assignment",
                            "req-m14-m01-" + UUID.randomUUID()));

            assertTrue(m01HoldsUserLock.await(10, TimeUnit.SECONDS), "Timed out waiting for M01 user lock");

            Future<ApiException> m04Future = pairPool.submit(() -> {
                m04ProceedingToLock.countDown();
                return assertThrows(ApiException.class, () ->
                        services.transactionManager().executeVoid(conn ->
                                services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                                assetDetAId, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                                AllocationState.ALLOCATED, false, null, deptAId, custDetAId, loc1Id,
                                                VerificationState.VERIFIED, testClock.instant(), null,
                                                adminPrincipal.userId(), testClock.instant()))));
            });

            DeactivateUserResponse deactRes = m01Future.get(15, TimeUnit.SECONDS);
            assertEquals(AccountStatus.DEACTIVATED, deactRes.user().accountStatus());
            ApiException m04RejectEx = m04Future.get(15, TimeUnit.SECONDS);
            assertEquals(409, m04RejectEx.getHttpStatus());

            IndividualAssetDto afterFailedAssign = services.inventoryQueryService()
                    .getIndividualAsset(wideMgrPrincipal, assetDetAId, "req-chk-m14a");
            assertNull(afterFailedAssign.individualCustodianUserId());
            assertEquals(AllocationState.UNALLOCATED, afterFailedAssign.allocationState());
            assertNull(afterFailedAssign.responsibleDepartmentId());

            // 2. Deterministic latch interleaving B: M04 pre-locks user_account first -> M01 waits on user_account -> M04 commits custody -> M01 detects custody & returns 409
            long custDetBId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/users", JsonCodec.toJson(
                    new CreateUserRequest(
                            "DBU-M14-B", "custm14b", "custm14b@dbu.edu.et", "Cust M14 B", "CustM14Secret#2",
                            Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_CUSTODIAN),
                            Set.of(deptAId), null)),
                    adminCookie).body(), UserSummaryDto.class).userId();
            long assetDetBId = assetIds.get(1);

            CountDownLatch m04LockedUser = new CountDownLatch(1);
            CountDownLatch m01Dispatched = new CountDownLatch(1);
            Future<Void> m04CommitFuture = pairPool.submit(() -> {
                services.transactionManager().executeVoid(conn -> {
                    services.inventoryAssetLifecycleGateway().lockDependenciesAndAssetsForUpdate(
                            conn,
                            new InventoryAssetLifecycleGateway.AssetLockRequest(
                                    List.of(adminPrincipal.userId()),
                                    List.of(custDetBId),
                                    List.of(loc1Id),
                                    List.of(deptAId),
                                    List.of(assetDetBId)));
                    m04LockedUser.countDown();
                    try {
                        assertTrue(m01Dispatched.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(ex);
                    }
                    services.inventoryAssetLifecycleGateway().updateAssetState(
                            conn,
                            new InventoryAssetLifecycleGateway.AssetStateMutation(
                                    assetDetBId, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                    AllocationState.ALLOCATED, false, null, deptAId, custDetBId, loc1Id,
                                    VerificationState.VERIFIED, testClock.instant(), null,
                                    adminPrincipal.userId(), testClock.instant()));
                });
                return null;
            });

            assertTrue(m04LockedUser.await(10, TimeUnit.SECONDS));
            Future<ApiException> m01BlockedThenConflict = pairPool.submit(() -> {
                m01Dispatched.countDown();
                return assertThrows(ApiException.class, () ->
                        services.accountLifecycleService().deactivateUser(
                                adminPrincipal, custDetBId, "Should block then fail 409 custody active",
                                "req-m14-m01b-" + UUID.randomUUID()));
            });

            m04CommitFuture.get(15, TimeUnit.SECONDS);
            ApiException m01Conflict = m01BlockedThenConflict.get(15, TimeUnit.SECONDS);
            assertEquals(409, m01Conflict.getHttpStatus());
            assertTrue(m01Conflict.getMessage().contains("custody")
                    || m01Conflict.getDetails().toString().contains("AST-M14-1"));

            // 3. Concurrent CyclicBarrier race across 5 iterations using real M01 & M04 paths (0 deadlocks, serializable mutual exclusion)
            for (int k = 0; k < 5; k++) {
                long raceCustId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/users", JsonCodec.toJson(
                        new CreateUserRequest(
                                "DBU-M14-R" + k, "custrace" + k, "custrace" + k + "@dbu.edu.et",
                                "Cust Race " + k, "CustRaceSecret#" + k,
                                Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_CUSTODIAN),
                                Set.of(deptAId), null)),
                        adminCookie).body(), UserSummaryDto.class).userId();
                long raceAssetId = assetIds.get(2 + k);
                CyclicBarrier raceBarrier = new CyclicBarrier(2);

                Future<Boolean> m01Outcome = pairPool.submit(() -> {
                    raceBarrier.await(10, TimeUnit.SECONDS);
                    try {
                        services.accountLifecycleService().deactivateUser(
                                adminPrincipal, raceCustId, "Concurrent race " + raceAssetId,
                                "req-race-m01-" + UUID.randomUUID());
                        return true; // deactivated
                    } catch (ApiException ex) {
                        assertEquals(409, ex.getHttpStatus(), ex.getMessage());
                        return false; // blocked because custodian now active
                    }
                });

                Future<Boolean> m04Outcome = pairPool.submit(() -> {
                    raceBarrier.await(10, TimeUnit.SECONDS);
                    try {
                        services.transactionManager().executeVoid(conn ->
                                services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                                raceAssetId, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                                AllocationState.ALLOCATED, false, null, deptAId, raceCustId, loc1Id,
                                                VerificationState.VERIFIED, testClock.instant(), null,
                                                adminPrincipal.userId(), testClock.instant())));
                        return true; // assigned
                    } catch (ApiException ex) {
                        assertEquals(409, ex.getHttpStatus(), ex.getMessage());
                        return false; // rejected because user deactivated
                    }
                });

                boolean deactivated = m01Outcome.get(15, TimeUnit.SECONDS);
                boolean assigned = m04Outcome.get(15, TimeUnit.SECONDS);
                assertTrue(deactivated ^ assigned,
                        "Expected strict mutual exclusion (exactly one succeeds) on race " + k
                                + ", got deactivated=" + deactivated + " assigned=" + assigned);

                IndividualAssetDto finalAsset = services.inventoryQueryService()
                        .getIndividualAsset(wideMgrPrincipal, raceAssetId, "req-chk-race-" + k);
                if (assigned) {
                    assertEquals(raceCustId, finalAsset.individualCustodianUserId());
                } else {
                    assertNull(finalAsset.individualCustodianUserId());
                    assertEquals(AllocationState.UNALLOCATED, finalAsset.allocationState());
                }
            }

            // 4. Direct deactivated custodian rejection & archived department rejection + atomic rollback
            long probeAssetId = assetIds.get(7);
            ApiException deactivatedCustEx = assertThrows(ApiException.class, () ->
                    services.transactionManager().executeVoid(conn ->
                            services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                                            probeAssetId, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                            AllocationState.ALLOCATED, false, null, deptAId, custDetAId, loc1Id,
                                            VerificationState.VERIFIED, testClock.instant(), null,
                                            adminPrincipal.userId(), testClock.instant()))));
            assertEquals(409, deactivatedCustEx.getHttpStatus());

            ApiException archivedDeptEx = assertThrows(ApiException.class, () ->
                    services.transactionManager().executeVoid(conn ->
                            services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                                            probeAssetId, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                            AllocationState.ALLOCATED, false, null, deptToArchiveId, null, loc1Id,
                                            VerificationState.VERIFIED, testClock.instant(), null,
                                            adminPrincipal.userId(), testClock.instant()))));
            assertEquals(409, archivedDeptEx.getHttpStatus());

            IndividualAssetDto untouchedProbe = services.inventoryQueryService()
                    .getIndividualAsset(wideMgrPrincipal, probeAssetId, "req-chk-probe");
            assertNull(untouchedProbe.responsibleDepartmentId());
            assertNull(untouchedProbe.individualCustodianUserId());
            assertEquals(AllocationState.UNALLOCATED, untouchedProbe.allocationState());

            // 5. Reversed user-ID, location-ID, department-ID, and asset-ID ordering behind barrier serializes cleanly
            long orderAssetLow = Math.min(assetIds.get(7), assetIds.get(8));
            long orderAssetHigh = Math.max(assetIds.get(7), assetIds.get(8));
            long userLow = Math.min(adminPrincipal.userId(), wideMgrPrincipal.userId());
            long userHigh = Math.max(adminPrincipal.userId(), wideMgrPrincipal.userId());
            long locLow = Math.min(loc1Id, testLoc2Id);
            long locHigh = Math.max(loc1Id, testLoc2Id);
            long deptLow = Math.min(deptAId, deptActiveHighId);
            long deptHigh = Math.max(deptAId, deptActiveHighId);

            CyclicBarrier revBarrier = new CyclicBarrier(2);
            Future<List<Long>> fwdLocks = pairPool.submit(() -> {
                revBarrier.await(10, TimeUnit.SECONDS);
                return services.transactionManager().executeInTransaction(conn ->
                        services.inventoryAssetLifecycleGateway().lockDependenciesAndAssetsForUpdate(
                                conn,
                                new InventoryAssetLifecycleGateway.AssetLockRequest(
                                        List.of(userLow, userHigh),
                                        List.of(custDetBId),
                                        List.of(locLow, locHigh),
                                        List.of(deptLow, deptHigh),
                                        List.of(orderAssetLow, orderAssetHigh)))
                                .stream().map(a -> a.assetId()).toList());
            });
            Future<List<Long>> revLocks = pairPool.submit(() -> {
                revBarrier.await(10, TimeUnit.SECONDS);
                return services.transactionManager().executeInTransaction(conn ->
                        services.inventoryAssetLifecycleGateway().lockDependenciesAndAssetsForUpdate(
                                conn,
                                new InventoryAssetLifecycleGateway.AssetLockRequest(
                                        List.of(userHigh, userLow),
                                        List.of(custDetBId),
                                        List.of(locHigh, locLow),
                                        List.of(deptHigh, deptLow),
                                        List.of(orderAssetHigh, orderAssetLow)))
                                .stream().map(a -> a.assetId()).toList());
            });

            List<Long> expectedOrder = List.of(orderAssetLow, orderAssetHigh);
            assertEquals(expectedOrder, fwdLocks.get(15, TimeUnit.SECONDS));
            assertEquals(expectedOrder, revLocks.get(15, TimeUnit.SECONDS));
        } finally {
            pairPool.shutdownNow();
        }
    }

    @Test
    @Order(13)
    void inactiveActorRejectedUnderRowLocksAcrossUpdateAndPreLockPathsWithDeterministicM01Race() throws Exception {
        // Provision acquisition & 3 fresh Central Pool assets
        var acqRes = dispatch("POST", "/api/v1/acquisitions", JsonCodec.toJson(new CreateAcquisitionRequest(
                null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 13),
                "Actor Validation Acquisition", null,
                List.of(new CreateAcquisitionLineRequest(
                        laptopTypeId, new BigDecimal("45000"), "ETB", 3, 3,
                        LocalDate.of(2026, 12, 13), "GRN-ACT", null, null, null))
        )), wideMgrCookie);
        assertEquals(201, acqRes.status(), acqRes.body());
        AcquisitionDetailDto acq = JsonCodec.mapper().readValue(acqRes.body(), AcquisitionDetailDto.class);
        long acqLineId = acq.lines().get(0).acquisitionLineId();

        var regRes = dispatch("POST", "/api/v1/inventory/assets", JsonCodec.toJson(
                new RegisterIndividualAssetsRequest(acq.acquisitionId(), acqLineId, laptopTypeId, List.of(
                        new RegisterIndividualAssetItemRequest("AST-ACT-1", null, loc1Id, AssetCondition.NEW),
                        new RegisterIndividualAssetItemRequest("AST-ACT-2", null, loc1Id, AssetCondition.NEW),
                        new RegisterIndividualAssetItemRequest("AST-ACT-3", null, loc1Id, AssetCondition.NEW)
                ))
        ), wideMgrCookie);
        assertEquals(201, regRes.status(), regRes.body());
        RegisterIndividualAssetsResponse regBody = JsonCodec.mapper().readValue(
                regRes.body(), RegisterIndividualAssetsResponse.class);
        long asset1Id = regBody.assets().get(0).assetId();
        long asset2Id = regBody.assets().get(1).assetId();
        long asset3Id = regBody.assets().get(2).assetId();

        // Provision 2 active acting users and authenticate both BEFORE any deactivation
        long actor1Id = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/users", JsonCodec.toJson(
                new CreateUserRequest(
                        "DBU-ACT-1", "actorrace1", "actorrace1@dbu.edu.et", "Actor Race 1", "ActorSecret#1",
                        Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_MANAGER, OperationalRoleCode.ASSET_CUSTODIAN),
                        Set.of(deptAId), InventoryScopeDto.institutionWide())),
                adminCookie).body(), UserSummaryDto.class).userId();
        String actor1Cookie = login("actorrace1", "ActorSecret#1");
        AuthenticatedPrincipal preAuthActor1 = services.sessionService().authenticateToken(
                actor1Cookie.substring((SessionCookieWriter.COOKIE_NAME + "=").length())).orElseThrow();

        long actor2Id = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/users", JsonCodec.toJson(
                new CreateUserRequest(
                        "DBU-ACT-2", "actorrace2", "actorrace2@dbu.edu.et", "Actor Race 2", "ActorSecret#2",
                        Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_MANAGER),
                        Set.of(deptAId), InventoryScopeDto.institutionWide())),
                adminCookie).body(), UserSummaryDto.class).userId();
        String actor2Cookie = login("actorrace2", "ActorSecret#2");
        AuthenticatedPrincipal preAuthActor2 = services.sessionService().authenticateToken(
                actor2Cookie.substring((SessionCookieWriter.COOKIE_NAME + "=").length())).orElseThrow();

        // 1. M01 deactivation wins: M04 already authenticated actor1, pauses before actor lock; M01 locks actor1 and deactivates;
        //    M04 resumes, acquires actor1 lock after M01 commits DEACTIVATED, rejects with 403 FORBIDDEN, and leaves asset1 unchanged.
        CountDownLatch m04Authenticated = new CountDownLatch(1);
        CountDownLatch m01HoldingActorLock = new CountDownLatch(1);
        CountDownLatch m04EnteringActorLock = new CountDownLatch(1);

        JdbcActiveCustodyQuery realCustodyQuery = new JdbcActiveCustodyQuery();
        ServerServices instrumentedM01Services = ServerServices.create(
                runtimeConfig,
                runtimeDbManager,
                new JdbcDepartmentDirectory(),
                new JdbcAssetCategoryDirectory(),
                (conn, uid) -> {
                    try {
                        assertTrue(m04Authenticated.await(10, TimeUnit.SECONDS),
                                "Timed out waiting for M04 pre-authentication");
                        m01HoldingActorLock.countDown();
                        assertTrue(m04EnteringActorLock.await(10, TimeUnit.SECONDS),
                                "Timed out waiting for M04 to proceed to actor lock");
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(ex);
                    }
                    return realCustodyQuery.findAndLockActiveCustodyTags(conn, uid);
                },
                new FailClosedOpenWorkflowAssignmentGateway(),
                new FailClosedEscalationQueueGateway(),
                new JdbcAssetTypeInventoryReferenceQuery(),
                new FailClosedProvisionRequestLineDirectory(),
                new JdbcLocationInventoryReferenceQuery(),
                testClock
        );

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ApiException> m04PausedThenRejected = pool.submit(() -> {
                // Pre-authenticated principal captured before M01 deactivation
                assertEquals(actor1Id, preAuthActor1.userId());
                m04Authenticated.countDown();
                assertTrue(m01HoldingActorLock.await(10, TimeUnit.SECONDS),
                        "Timed out waiting for M01 to acquire actor lock");
                m04EnteringActorLock.countDown();

                return assertThrows(ApiException.class, () ->
                        services.transactionManager().executeVoid(conn ->
                                services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                                asset1Id, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                                AllocationState.ALLOCATED, false, null, deptAId, null, loc1Id,
                                                VerificationState.VERIFIED, testClock.instant(), null,
                                                preAuthActor1.userId(), testClock.instant()))));
            });

            Future<DeactivateUserResponse> m01DeactivatesActor1 = pool.submit(() ->
                    instrumentedM01Services.accountLifecycleService().deactivateUser(
                            adminPrincipal, actor1Id, "Deactivate actor while M04 request paused",
                            "req-act-m01-wins-" + UUID.randomUUID()));

            DeactivateUserResponse actor1Deact = m01DeactivatesActor1.get(15, TimeUnit.SECONDS);
            assertEquals(AccountStatus.DEACTIVATED, actor1Deact.user().accountStatus());

            ApiException actorRejected = m04PausedThenRejected.get(15, TimeUnit.SECONDS);
            assertEquals(403, actorRejected.getHttpStatus());
            assertEquals(ApiErrorCodes.FORBIDDEN, actorRejected.getErrorCode());

            IndividualAssetDto asset1After = services.inventoryQueryService()
                    .getIndividualAsset(wideMgrPrincipal, asset1Id, "req-chk-act1");
            assertEquals(AssetCondition.NEW, asset1After.condition());
            assertEquals(AllocationState.UNALLOCATED, asset1After.allocationState());
            assertNull(asset1After.responsibleDepartmentId());
            assertEquals(wideMgrPrincipal.userId(), asset1After.updatedByUserId());

            // 2. M04 mutation wins: M04 locks active actor2 first; M01 deactivation waits; M04 commits; M01 then deactivates actor2.
            CountDownLatch m04LockedActor2 = new CountDownLatch(1);
            CountDownLatch m01StartingDeact2 = new CountDownLatch(1);

            Future<Void> m04WinsFuture = pool.submit(() -> {
                services.transactionManager().executeVoid(conn -> {
                    services.inventoryAssetLifecycleGateway().lockDependenciesAndAssetsForUpdate(
                            conn,
                            new InventoryAssetLifecycleGateway.AssetLockRequest(
                                    List.of(preAuthActor2.userId()),
                                    List.of(),
                                    List.of(loc1Id),
                                    List.of(deptAId),
                                    List.of(asset2Id)));
                    m04LockedActor2.countDown();
                    try {
                        assertTrue(m01StartingDeact2.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(ex);
                    }
                    services.inventoryAssetLifecycleGateway().updateAssetState(
                            conn,
                            new InventoryAssetLifecycleGateway.AssetStateMutation(
                                    asset2Id, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                    AllocationState.ALLOCATED, false, null, deptAId, null, loc1Id,
                                    VerificationState.VERIFIED, testClock.instant(), null,
                                    preAuthActor2.userId(), testClock.instant()));
                });
                return null;
            });

            assertTrue(m04LockedActor2.await(10, TimeUnit.SECONDS));
            Future<DeactivateUserResponse> m01AfterM04Future = pool.submit(() -> {
                m01StartingDeact2.countDown();
                return services.accountLifecycleService().deactivateUser(
                        adminPrincipal, actor2Id, "Deactivate actor2 after M04 mutation",
                        "req-act-m04-wins-" + UUID.randomUUID());
            });

            m04WinsFuture.get(15, TimeUnit.SECONDS);
            DeactivateUserResponse actor2Deact = m01AfterM04Future.get(15, TimeUnit.SECONDS);
            assertEquals(AccountStatus.DEACTIVATED, actor2Deact.user().accountStatus());

            IndividualAssetDto asset2After = services.inventoryQueryService()
                    .getIndividualAsset(wideMgrPrincipal, asset2Id, "req-chk-act2");
            assertEquals(AssetCondition.GOOD, asset2After.condition());
            assertEquals(AllocationState.ALLOCATED, asset2After.allocationState());
            assertEquals(deptAId, asset2After.responsibleDepartmentId());
            assertEquals(actor2Id, asset2After.updatedByUserId());

            // 3. Inactive actor supplied directly to updateAssetState -> 403 FORBIDDEN & atomic rollback
            ApiException directInactiveEx = assertThrows(ApiException.class, () ->
                    services.transactionManager().executeVoid(conn ->
                            services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                                            asset3Id, OperationalState.IN_SERVICE, AssetCondition.FAIR,
                                            AllocationState.ALLOCATED, false, null, deptAId, null, loc1Id,
                                            VerificationState.VERIFIED, testClock.instant(), null,
                                            actor1Id, testClock.instant()))));
            assertEquals(403, directInactiveEx.getHttpStatus());
            assertEquals(ApiErrorCodes.FORBIDDEN, directInactiveEx.getErrorCode());

            // 4. SPI pre-lock path: deactivated acting user in AssetLockRequest rejected with 403 FORBIDDEN
            //    BEFORE downstream locations/departments/assets are checked or locked (even if downstream IDs don't exist)
            ApiException preLockInactiveEx = assertThrows(ApiException.class, () ->
                    services.transactionManager().executeVoid(conn ->
                            services.inventoryAssetLifecycleGateway().lockDependenciesAndAssetsForUpdate(
                                    conn,
                                    new InventoryAssetLifecycleGateway.AssetLockRequest(
                                            List.of(actor1Id),
                                            List.of(),
                                            List.of(999_999L),
                                            List.of(999_999L),
                                            List.of(asset3Id)))));
            assertEquals(403, preLockInactiveEx.getHttpStatus());
            assertEquals(ApiErrorCodes.FORBIDDEN, preLockInactiveEx.getErrorCode());

            IndividualAssetDto asset3After = services.inventoryQueryService()
                    .getIndividualAsset(wideMgrPrincipal, asset3Id, "req-chk-act3");
            assertEquals(AssetCondition.NEW, asset3After.condition());
            assertEquals(AllocationState.UNALLOCATED, asset3After.allocationState());
            assertNull(asset3After.responsibleDepartmentId());
            assertEquals(wideMgrPrincipal.userId(), asset3After.updatedByUserId());
        } finally {
            pool.shutdownNow();
        }
    }

    private static void bootstrapAndProvisionActors() throws Exception {
        String challenge = services.bootstrapService().issueChallenge().rawChallenge();
        assertEquals(201, dispatchNoCookie("POST", "/api/v1/bootstrap",
                JsonCodec.toJson(new BootstrapAdminRequest(
                        "DBU-ADM-1", "admin1", "admin1@dbu.edu.et", "Primary Admin", "AdminSecret#2026")),
                Map.of(TransportHeaders.BOOTSTRAP_CHALLENGE, challenge)).status());
        adminCookie = login("admin1", "AdminSecret#2026");
        adminPrincipal = services.sessionService().authenticateToken(
                adminCookie.substring((SessionCookieWriter.COOKIE_NAME + "=").length())).orElseThrow();

        deptAId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("CS", "Computer Science")), adminCookie).body(),
                DepartmentDto.class).departmentId();
        deptBId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/departments",
                JsonCodec.toJson(new CreateDepartmentRequest("PHY", "Physics")), adminCookie).body(),
                DepartmentDto.class).departmentId();

        loc1Id = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/locations",
                JsonCodec.toJson(new CreateLocationRequest(null, LocationType.STORAGE_AREA, "Central Warehouse A", "WH-A", null)),
                adminCookie).body(), LocationDto.class).locationId();
        loc2Id = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/locations",
                JsonCodec.toJson(new CreateLocationRequest(null, LocationType.STORAGE_AREA, "Central Warehouse B", "WH-B", null)),
                adminCookie).body(), LocationDto.class).locationId();

        // Institution-Wide Asset Manager
        assertEquals(201, dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-MGR-WIDE", "widemgr", "widemgr@dbu.edu.et", "Wide Mgr", "WideMgrSecret#2026",
                Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_MANAGER),
                Set.of(deptAId), InventoryScopeDto.institutionWide())), adminCookie).status());
        wideMgrCookie = login("widemgr", "WideMgrSecret#2026");
        wideMgrPrincipal = services.sessionService().authenticateToken(
                wideMgrCookie.substring((SessionCookieWriter.COOKIE_NAME + "=").length())).orElseThrow();

        // Categories
        compCatId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/catalogue/categories",
                JsonCodec.toJson(new CreateAssetCategoryRequest("COMP", "Computing", null)),
                wideMgrCookie).body(), AssetCategoryDto.class).categoryId();
        labCatId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/catalogue/categories",
                JsonCodec.toJson(new CreateAssetCategoryRequest("LAB", "Laboratory", null)),
                wideMgrCookie).body(), AssetCategoryDto.class).categoryId();

        // Asset Types
        laptopTypeId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, "LTP", "Desktop Computer", "Dell", "OptiPlex", null,
                        InventoryMode.INDIVIDUALLY_TRACKED, true, false)),
                wideMgrCookie).body(), AssetTypeDto.class).assetTypeId();
        chairTypeId = JsonCodec.mapper().readValue(dispatch("POST", "/api/v1/catalogue/types",
                JsonCodec.toJson(new CreateAssetTypeRequest(
                        compCatId, "CHR", "Classroom Chair", null, null, null,
                        InventoryMode.QUANTITY_TRACKED, false, false)),
                wideMgrCookie).body(), AssetTypeDto.class).assetTypeId();

        // Category-restricted Asset Manager (compCatId)
        assertEquals(201, dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-MGR-CAT", "catmgr", "catmgr@dbu.edu.et", "Cat Mgr", "CatMgrSecret#2026",
                Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(), Set.of(compCatId)))), adminCookie).status());
        catMgrCookie = login("catmgr", "CatMgrSecret#2026");

        // Department-only Asset Manager (deptAId only)
        assertEquals(201, dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-MGR-DEPT", "deptmgr", "deptmgr@dbu.edu.et", "Dept Only Mgr", "DeptMgrSecret#2026",
                Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(deptAId),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(deptAId), Set.of()))), adminCookie).status());
        deptOnlyMgrCookie = login("deptmgr", "DeptMgrSecret#2026");

        // Asset Custodian
        var custRes = dispatch("POST", "/api/v1/users", JsonCodec.toJson(new CreateUserRequest(
                "DBU-CUST-1", "cust1", "cust1@dbu.edu.et", "Custodian One", "CustSecret#2026",
                Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(deptAId), null)),
                adminCookie);
        assertEquals(201, custRes.status());
        custodianUserId = JsonCodec.mapper().readValue(custRes.body(), UserSummaryDto.class).userId();
        custodianCookie = login("cust1", "CustSecret#2026");
    }

    private static void assertZeroRows(String countSql) throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(countSql);
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertEquals(0, rs.getInt(1));
        }
    }

    private static void assertZeroAuditRowsForRequest(String requestId) throws SQLException {
        try (Connection conn = runtimeDbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM audit_log WHERE request_id = ?")) {
            ps.setString(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
        }
    }

    private static String login(String username, String password) throws Exception {
        var res = dispatchNoCookie("POST", "/api/v1/auth/login",
                JsonCodec.toJson(new LoginRequest(username, password)), Map.of());
        assertEquals(200, res.status(), res.body());
        String setCookie = res.header("Set-Cookie");
        assertNotNull(setCookie);
        int semi = setCookie.indexOf(';');
        return semi > 0 ? setCookie.substring(0, semi) : setCookie;
    }

    private static ServletTestHarness.ResponseCapture dispatch(String method, String path, String body, String cookie)
            throws Exception {
        return dispatchWithRequestId(method, path, body, cookie, UUID.randomUUID().toString());
    }

    private static ServletTestHarness.ResponseCapture dispatchWithRequestId(
            String method, String path, String body, String cookie, String requestId) throws Exception {
        Map<String, String> headers = cookie != null ? Map.of("Cookie", cookie) : Map.of();
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "", method, path, body, false, "127.0.0.1", "localhost", headers, servletContext);
        req.setAttribute(RequestCorrelationFilter.REQUEST_ID_ATTR, requestId);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();
        AuthenticationFilter authFilter = new AuthenticationFilter();
        HttpServlet servlet = routeServlet(path);
        new RequestCorrelationFilter().doFilter(req, res.response(),
                (r, s) -> authFilter.doFilter(r, s, servlet::service));
        return res;
    }

    private static ServletTestHarness.ResponseCapture dispatchNoCookie(
            String method, String path, String body, Map<String, String> headers) throws Exception {
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "", method, path, body, false, "127.0.0.1", "localhost", headers, servletContext);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();
        HttpServlet servlet = routeServlet(path);
        new RequestCorrelationFilter().doFilter(req, res.response(), servlet::service);
        return res;
    }

    private static HttpServlet routeServlet(String path) {
        String cleanPath = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
        if (cleanPath.startsWith("/api/v1/bootstrap")) {
            return new BootstrapServlet();
        }
        if (cleanPath.startsWith("/api/v1/auth")) {
            return new AuthServlet();
        }
        if (cleanPath.startsWith("/api/v1/users")) {
            return new UsersServlet();
        }
        if (cleanPath.startsWith("/api/v1/departments")) {
            return new DepartmentsServlet();
        }
        if (cleanPath.startsWith("/api/v1/locations")) {
            return new LocationsServlet();
        }
        if (cleanPath.startsWith("/api/v1/catalogue/categories")) {
            return new CategoriesServlet();
        }
        if (cleanPath.startsWith("/api/v1/catalogue/types")) {
            return new AssetTypesServlet();
        }
        if (cleanPath.startsWith("/api/v1/acquisitions")) {
            return new AcquisitionsServlet();
        }
        if (cleanPath.startsWith("/api/v1/inventory/assets")) {
            return new InventoryAssetsServlet();
        }
        if (cleanPath.startsWith("/api/v1/inventory/stock-buckets")) {
            return new StockBucketsServlet();
        }
        if (cleanPath.startsWith("/api/v1/inventory/stock-receipts")) {
            return new StockReceiptsServlet();
        }
        throw new IllegalArgumentException("Unmapped test route: " + path);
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
