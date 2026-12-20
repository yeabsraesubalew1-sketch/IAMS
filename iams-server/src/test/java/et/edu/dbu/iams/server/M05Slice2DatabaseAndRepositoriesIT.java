package et.edu.dbu.iams.server;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.RecordDeliveryRequest;
import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetItemRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.contracts.UpdateAssetTypeRequest;
import et.edu.dbu.iams.contracts.UpdateDepartmentsRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.authorization.RolePermissionCatalog;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.MigrationRunner;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.DepartmentCustodyReferenceQuery;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import et.edu.dbu.iams.server.inventory.QuantityStockBucketRecord;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.json.JsonCodec;
import et.edu.dbu.iams.server.movement.AssetTransferRecord;
import et.edu.dbu.iams.server.movement.AssetTransferRepository;
import et.edu.dbu.iams.server.movement.BulkAllocationRecord;
import et.edu.dbu.iams.server.movement.BulkAllocationRepository;
import et.edu.dbu.iams.server.movement.JdbcM05DepartmentCustodyReferenceQuery;
import et.edu.dbu.iams.server.movement.M05CodeSequenceRepository;
import et.edu.dbu.iams.server.movement.M05WorkflowEnums;
import et.edu.dbu.iams.server.movement.MovementHistoryRepository;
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
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real MySQL 8.0+ Slice 2 integration test verifying:
 * - V8 schema, constraints, unique indexes, and fk_qsl_bulk_batch
 * - Least-privilege runtime grants on all M05 tables
 * - Whitelisted repository state transitions & snapshot immutability
 * - Live M01/M02/M03/M05 SPIs including combined ascending Level-14 deactivation locking
 *   and Category B/C + ineligible target supervisor evaluation
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class M05Slice2DatabaseAndRepositoriesIT {

    private static String dbUrl;
    private static String migrationUser;
    private static String migrationPassword;
    private static String runtimeUser;
    private static String runtimePassword;

    private static DatabaseManager runtimeDbManager;
    private static ServerServices services;
    private static Clock fixedClock;

    private static AuthenticatedPrincipal adminPrincipal;
    private static AuthenticatedPrincipal managerPrincipal;

    private static long deptAId;
    private static long deptBId;
    private static long loc1Id;
    private static long loc2Id;
    private static long laptopTypeId;
    private static long chairTypeId;
    private static long custAId;
    private static long custBId;
    private static long supA1Id;
    private static long supA2Id;
    private static long supBId;
    private static long asset1Id;
    private static long asset2Id;
    private static long asset3Id;
    private static long asset4Id;
    private static long centralChairBucketId;

    @BeforeAll
    static void setUpDatabase() throws Exception {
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

        MigrateResult migrate = MigrationRunner.migrate(dbUrl, migrationUser, migrationPassword);
        assertTrue(migrate.migrationsExecuted >= 8, "Expected at least V1 -> V8 migrations to execute");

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
        fixedClock = Clock.fixed(Instant.parse("2026-12-17T12:00:00Z"), ZoneId.of("Africa/Addis_Ababa"));
        services = ServerServices.createDefault(runtimeConfig, runtimeDbManager);

        String bootChallenge = services.bootstrapService().issueChallenge().rawChallenge();
        UserSummaryDto admin = services.bootstrapService().bootstrapInitialAdmin(
                new BootstrapAdminRequest("DBU-S2-ADM", "s2admin", "s2admin@dbu.edu.et", "Slice2 Admin", "StrongPass#2026"),
                bootChallenge, true, "req-s2-boot");
        adminPrincipal = toPrincipal(admin);

        deptAId = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("CS-S2", "Computer Science"), "req-s2-da").departmentId();
        deptBId = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("EE-S2", "Electrical Engineering"), "req-s2-db").departmentId();

        loc1Id = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Store", "S2-LOC1", null),
                "req-s2-l1").locationId();
        loc2Id = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Lab", "S2-LOC2", null),
                "req-s2-l2").locationId();

        UserSummaryDto mgr = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S2-MGR", "s2mgr", "s2mgr@dbu.edu.et", "Slice2 Manager", "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_MANAGER),
                        Set.of(), InventoryScopeDto.institutionWide()),
                "req-s2-mgr");
        managerPrincipal = toPrincipal(mgr);

        custAId = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S2-CA", "s2ca", "s2ca@dbu.edu.et", "Custodian A", "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_CUSTODIAN),
                        Set.of(deptAId, deptBId), null),
                "req-s2-ca").userId();
        custBId = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S2-CB", "s2cb", "s2cb@dbu.edu.et", "Custodian B", "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.ASSET_CUSTODIAN),
                        Set.of(deptBId), null),
                "req-s2-cb").userId();
        supA1Id = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S2-SA1", "s2sa1", "s2sa1@dbu.edu.et", "Supervisor A1", "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR),
                        Set.of(deptAId), null),
                "req-s2-sa1").userId();
        supA2Id = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S2-SA2", "s2sa2", "s2sa2@dbu.edu.et", "Supervisor A2", "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR),
                        Set.of(deptAId), null),
                "req-s2-sa2").userId();
        supBId = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S2-SB", "s2sb", "s2sb@dbu.edu.et", "Supervisor B", "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR),
                        Set.of(deptBId), null),
                "req-s2-sb").userId();

        AssetCategoryDto cat = services.assetCategoryService().createCategory(
                managerPrincipal, new CreateAssetCategoryRequest("IT-S2", "IT S2", null), "req-s2-cat");
        laptopTypeId = services.assetTypeService().createAssetType(
                managerPrincipal,
                new CreateAssetTypeRequest(cat.categoryId(), "LAP-S2", "Laptop S2", "Dell", "Pro", null,
                        InventoryMode.INDIVIDUALLY_TRACKED, true, false),
                "req-s2-t1").assetTypeId();
        chairTypeId = services.assetTypeService().createAssetType(
                managerPrincipal,
                new CreateAssetTypeRequest(cat.categoryId(), "CHR-S2", "Chair S2", null, null, null,
                        InventoryMode.QUANTITY_TRACKED, false, false),
                "req-s2-t2").assetTypeId();

        AcquisitionDetailDto acq = services.acquisitionService().createAcquisition(
                managerPrincipal,
                new CreateAcquisitionRequest(null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 1),
                        "Vendor", null, List.of(
                        new CreateAcquisitionLineRequest(laptopTypeId, new BigDecimal("500"), "ETB", 4, 0, null, null, null, null, "Laptops"),
                        new CreateAcquisitionLineRequest(chairTypeId, new BigDecimal("50"), "ETB", 20, 0, null, null, null, null, "Chairs")
                )),
                "req-s2-acq");
        long laptopLineId = acq.lines().stream().filter(l -> l.assetTypeId() == laptopTypeId).findFirst().orElseThrow().acquisitionLineId();
        long chairLineId = acq.lines().stream().filter(l -> l.assetTypeId() == chairTypeId).findFirst().orElseThrow().acquisitionLineId();

        services.acquisitionService().recordDelivery(managerPrincipal, acq.acquisitionId(), laptopLineId,
                new RecordDeliveryRequest(LocalDate.of(2026, 12, 2), 4, "DN-S2-1", "Delivered"), "req-s2-d1");
        services.acquisitionService().recordDelivery(managerPrincipal, acq.acquisitionId(), chairLineId,
                new RecordDeliveryRequest(LocalDate.of(2026, 12, 2), 20, "DN-S2-2", "Delivered"), "req-s2-d2");

        RegisterIndividualAssetsResponse reg = services.inventoryRegistrationService().registerIndividualAssets(
                managerPrincipal,
                new RegisterIndividualAssetsRequest(acq.acquisitionId(), laptopLineId, laptopTypeId, List.of(
                        new RegisterIndividualAssetItemRequest("DBU-S2-001", "SN-201", loc1Id, AssetCondition.NEW),
                        new RegisterIndividualAssetItemRequest("DBU-S2-002", "SN-202", loc1Id, AssetCondition.NEW),
                        new RegisterIndividualAssetItemRequest("DBU-S2-003", "SN-203", loc1Id, AssetCondition.NEW),
                        new RegisterIndividualAssetItemRequest("DBU-S2-004", "SN-204", loc1Id, AssetCondition.NEW)
                )),
                "req-s2-reg");
        asset1Id = reg.assets().get(0).assetId();
        asset2Id = reg.assets().get(1).assetId();
        asset3Id = reg.assets().get(2).assetId();
        asset4Id = reg.assets().get(3).assetId();

        centralChairBucketId = services.inventoryRegistrationService().recordStockReceipt(
                managerPrincipal, new RecordStockReceiptRequest(acq.acquisitionId(), chairLineId, chairTypeId, loc1Id, 20),
                "req-s2-rec").bucket().bucketId();

        // Allocate asset1..3 to Dept A with custAId (leave asset4 in Central Pool UNALLOCATED)
        services.transactionManager().executeVoid(conn -> {
            for (long aid : List.of(asset1Id, asset2Id, asset3Id)) {
                services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                aid, OperationalState.IN_SERVICE, AssetCondition.GOOD, AllocationState.ALLOCATED,
                                false, null, deptAId, custAId, loc1Id, VerificationState.PENDING,
                                null, null, managerPrincipal.userId(), fixedClock.instant()));
            }
        });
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
    void v8SchemaConstraintsAndLeastPrivilegeGrantsAreEnforcedInMySql() throws Exception {
        try (Connection conn = DriverManager.getConnection(dbUrl, runtimeUser, runtimePassword)) {
            // Verify InnoDB + utf8mb4_unicode_ci for all 6 V8 tables
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT TABLE_NAME, ENGINE, TABLE_COLLATION
                    FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN (
                        'm05_code_sequence', 'bulk_allocation_batch', 'bulk_allocation_batch_item',
                        'asset_transfer', 'asset_transfer_approval', 'movement_and_custody_history'
                    )
                    """);
                 ResultSet rs = ps.executeQuery()) {
                int count = 0;
                while (rs.next()) {
                    assertEquals("InnoDB", rs.getString("ENGINE"));
                    assertEquals("utf8mb4_unicode_ci", rs.getString("TABLE_COLLATION"));
                    count++;
                }
                assertEquals(6, count);
            }

            // 1. Verify zero broad schema-level privileges (no legacy SELECT/INSERT ON iams_test.* or iams.*)
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT TABLE_SCHEMA, PRIVILEGE_TYPE
                    FROM information_schema.SCHEMA_PRIVILEGES
                    WHERE TABLE_SCHEMA IN ('iams', DATABASE())
                      AND PRIVILEGE_TYPE <> 'USAGE'
                    """);
                 ResultSet rs = ps.executeQuery()) {
                assertFalse(rs.next(), "Runtime account must hold zero schema-wide privileges on iams or iams_test.");
            }
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SHOW GRANTS FOR CURRENT_USER()")) {
                String activeDb = conn.getCatalog();
                while (rs.next()) {
                    String grant = rs.getString(1);
                    assertFalse(grant.contains("ON `" + activeDb + "`.*"),
                            "Unexpected schema-wide test grant on active schema: " + grant);
                    assertFalse(grant.contains("ON `iams`.*"),
                            "Unexpected schema-wide production grant: " + grant);
                }
            }

            // 2. Verify M00-M04 read-only / update-only tables strictly deny INSERT (proves no schema.* INSERT bypass)
            conn.setAutoCommit(false);
            try {
                assertAccessDenied(() -> executeUpdate(conn, """
                        INSERT INTO flyway_schema_history
                            (installed_rank, version, description, type, script, installed_by, execution_time, success)
                        VALUES (9999, '999', 'hack', 'SQL', 'V999__hack.sql', 'hack', 1, 1)
                        """), "Expected INSERT denied on flyway_schema_history");
                assertAccessDenied(() -> executeUpdate(conn,
                        "UPDATE flyway_schema_history SET description = 'hack' WHERE 1 = 0"),
                        "Expected UPDATE denied on flyway_schema_history");
                assertAccessDenied(() -> executeUpdate(conn,
                        "DELETE FROM flyway_schema_history WHERE 1 = 0"),
                        "Expected DELETE denied on flyway_schema_history");

                assertAccessDenied(() -> executeUpdate(conn,
                        "INSERT INTO operational_role (role_id, role_code, display_name) VALUES (99, 'HACK', 'Hack')"),
                        "Expected INSERT denied on operational_role");
                assertAccessDenied(() -> executeUpdate(conn,
                        "UPDATE operational_role SET display_name = 'Hack' WHERE 1 = 0"),
                        "Expected UPDATE denied on operational_role");
                assertAccessDenied(() -> executeUpdate(conn,
                        "DELETE FROM operational_role WHERE 1 = 0"),
                        "Expected DELETE denied on operational_role");

                assertAccessDenied(() -> executeUpdate(conn,
                        "INSERT INTO bootstrap_state (singleton_id, state) VALUES (2, 'AVAILABLE')"),
                        "Expected INSERT denied on bootstrap_state");
                assertAccessDenied(() -> executeUpdate(conn,
                        "DELETE FROM bootstrap_state WHERE 1 = 0"),
                        "Expected DELETE denied on bootstrap_state");

                assertAccessDenied(() -> executeUpdate(conn,
                        "INSERT INTO governance_lock (singleton_id, lock_version) VALUES (2, 0)"),
                        "Expected INSERT denied on governance_lock");
                assertAccessDenied(() -> executeUpdate(conn,
                        "DELETE FROM governance_lock WHERE 1 = 0"),
                        "Expected DELETE denied on governance_lock");

                assertAccessDenied(() -> executeUpdate(conn,
                        "INSERT INTO system_policy (policy_key, scope_type, numeric_value, updated_at_utc) VALUES ('HACK', 'GLOBAL', 1, UTC_TIMESTAMP(6))"),
                        "Expected INSERT denied on system_policy");
                assertAccessDenied(() -> executeUpdate(conn,
                        "DELETE FROM system_policy WHERE 1 = 0"),
                        "Expected DELETE denied on system_policy");

                assertAccessDenied(() -> executeUpdate(conn,
                        "INSERT INTO location_hierarchy_lock (singleton_id, lock_version) VALUES (2, 0)"),
                        "Expected INSERT denied on location_hierarchy_lock");
                assertAccessDenied(() -> executeUpdate(conn,
                        "DELETE FROM location_hierarchy_lock WHERE 1 = 0"),
                        "Expected DELETE denied on location_hierarchy_lock");

                // Verify permitted SELECT/UPDATE still work on M00-M04 control tables
                for (String readable : List.of(
                        "flyway_schema_history", "operational_role",
                        "bootstrap_state", "governance_lock", "system_policy", "location_hierarchy_lock")) {
                    try (Statement st = conn.createStatement();
                         ResultSet rs = st.executeQuery("SELECT 1 FROM " + readable + " LIMIT 1")) {
                        rs.next();
                    }
                }
                executeUpdate(conn, "UPDATE bootstrap_state SET state = state WHERE 1 = 0");
            } finally {
                conn.rollback();
            }

            // 3. Verify runtime least-privilege denials on M05 + quantity_stock_ledger + M01/M03 append-only + M02/M03/M04 non-deletable tables
            for (String appendOnlyTable : List.of(
                    "bulk_allocation_batch", "bulk_allocation_batch_item",
                    "asset_transfer_approval", "movement_and_custody_history",
                    "quantity_stock_ledger", "audit_log", "acquisition_delivery")) {
                assertAccessDenied(() -> executeUpdate(conn,
                        "UPDATE " + appendOnlyTable + " SET " + (appendOnlyTable.equals("quantity_stock_ledger") ? "reason_text" :
                                appendOnlyTable.equals("acquisition_delivery") ? "notes" :
                                appendOnlyTable.equals("bulk_allocation_batch_item") ? "item_order" : "request_id")
                                + " = 'hack' WHERE 1 = 0"),
                        "Expected UPDATE denied (1142) on " + appendOnlyTable);
                assertAccessDenied(() -> executeUpdate(conn,
                        "DELETE FROM " + appendOnlyTable + " WHERE 1 = 0"),
                        "Expected DELETE denied (1142) on " + appendOnlyTable);
            }
            for (String nonDeletableTable : List.of(
                    "m05_code_sequence", "asset_transfer",
                    "individual_asset", "quantity_stock_bucket",
                    "department", "location", "asset_category", "asset_type",
                    "acquisition_code_sequence", "acquisition", "acquisition_line", "acquisition_correction_note")) {
                assertAccessDenied(() -> executeUpdate(conn,
                        "DELETE FROM " + nonDeletableTable + " WHERE 1 = 0"),
                        "Expected DELETE denied (1142) on " + nonDeletableTable);
            }

            // 4. Verify permitted SELECT, INSERT, and UPDATE operations for all 6 M05 tables + quantity_stock_ledger
            conn.setAutoCommit(false);
            try {
                for (String tbl : List.of(
                        "m05_code_sequence", "bulk_allocation_batch", "bulk_allocation_batch_item",
                        "asset_transfer", "asset_transfer_approval", "movement_and_custody_history",
                        "quantity_stock_ledger")) {
                    try (Statement st = conn.createStatement();
                         ResultSet rs = st.executeQuery("SELECT 1 FROM " + tbl + " LIMIT 1")) {
                        rs.next();
                    }
                }
                executeUpdate(conn, "INSERT INTO m05_code_sequence (sequence_kind, sequence_year, next_number) VALUES ('BATCH', 2099, 1)");
                executeUpdate(conn, "UPDATE m05_code_sequence SET next_number = 2 WHERE sequence_kind = 'BATCH' AND sequence_year = 2099");

                long privBatchId;
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO bulk_allocation_batch (
                            batch_code, batch_kind, target_department_id, target_location_id,
                            target_custodian_user_id, item_count, total_quantity, status,
                            acted_by_user_id, acted_by_person_id, request_id, created_at_utc
                        ) VALUES ('BAT-PRIV-1', 'INDIVIDUAL_ASSETS', ?, ?, ?, 1, 1, 'COMPLETED', ?, 'DBU-S2-MGR', 'req-priv', UTC_TIMESTAMP(6))
                        """, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setLong(1, deptAId);
                    ps.setLong(2, loc2Id);
                    ps.setLong(3, custAId);
                    ps.setLong(4, managerPrincipal.userId());
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        assertTrue(keys.next());
                        privBatchId = keys.getLong(1);
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO bulk_allocation_batch_item (
                            batch_id, item_order, asset_id, source_location_id, target_location_id, assigned_custodian_user_id
                        ) VALUES (?, 0, ?, ?, ?, ?)
                        """)) {
                    ps.setLong(1, privBatchId);
                    ps.setLong(2, asset1Id);
                    ps.setLong(3, loc1Id);
                    ps.setLong(4, loc2Id);
                    ps.setLong(5, custAId);
                    ps.executeUpdate();
                }

                long privTransferId;
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO asset_transfer (
                            transfer_code, transfer_mode, original_transfer_mode, asset_id, status,
                            source_department_id, destination_department_id, source_location_id, destination_location_id,
                            expected_return_date, requested_by_user_id, requested_by_person_id,
                            request_reason, requested_at_utc, version, updated_at_utc
                        ) VALUES ('TRF-PRIV-1', 'PERMANENT', 'PERMANENT', ?, 'REQUESTED', ?, ?, ?, ?, NULL, ?, 'DBU-S2-MGR', 'priv test', UTC_TIMESTAMP(6), 0, UTC_TIMESTAMP(6))
                        """, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setLong(1, asset2Id);
                    ps.setLong(2, deptAId);
                    ps.setLong(3, deptBId);
                    ps.setLong(4, loc1Id);
                    ps.setLong(5, loc2Id);
                    ps.setLong(6, managerPrincipal.userId());
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        assertTrue(keys.next());
                        privTransferId = keys.getLong(1);
                    }
                }
                executeUpdate(conn, "UPDATE asset_transfer SET status = 'APPROVED', approved_at_utc = UTC_TIMESTAMP(6), version = version + 1 WHERE transfer_id = " + privTransferId);
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO asset_transfer_approval (
                            transfer_id, approval_phase, required_party, decision,
                            decided_by_user_id, decided_by_person_id, decision_notes, request_id, decided_at_utc
                        ) VALUES (?, 'INITIAL_TRANSFER', 'SENDING_DEPARTMENT', 'APPROVE', ?, 'DBU-S2-SA1', 'ok', 'req-priv-app', UTC_TIMESTAMP(6))
                        """)) {
                    ps.setLong(1, privTransferId);
                    ps.setLong(2, supA1Id);
                    ps.executeUpdate();
                }

                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO movement_and_custody_history (
                            event_type, asset_id, bulk_allocation_batch_id, transfer_id,
                            from_department_id, to_department_id, from_location_id, to_location_id,
                            from_custodian_user_id, to_custodian_user_id, from_allocation_state,
                            to_allocation_state, asset_condition_at_event, reason, acted_by_user_id,
                            acted_by_person_id, request_id, occurred_at_utc
                        ) VALUES ('LOCATION_MOVE', ?, NULL, NULL, ?, ?, ?, ?, NULL, NULL, 'ALLOCATED', 'ALLOCATED', 'NEW', 'priv test', ?, 'DBU-S2-MGR', 'req-priv-hist', UTC_TIMESTAMP(6))
                        """)) {
                    ps.setLong(1, asset1Id);
                    ps.setLong(2, deptAId);
                    ps.setLong(3, deptAId);
                    ps.setLong(4, loc1Id);
                    ps.setLong(5, loc2Id);
                    ps.setLong(6, managerPrincipal.userId());
                    ps.executeUpdate();
                }

                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO quantity_stock_ledger (
                            bucket_id, movement_type, quantity_delta, reserved_delta,
                            reference_entity_type, reference_entity_id, reason_code, reason_text,
                            acted_by_user_id, acted_by_person_id, request_id, occurred_at_utc
                        ) VALUES (?, 'ALLOCATION', -1, 0, 'PRIV_TEST', '1', 'PRIV_TEST', 'priv test', ?, 'DBU-S2-MGR', 'req-priv-qsl', UTC_TIMESTAMP(6))
                        """)) {
                    ps.setLong(1, centralChairBucketId);
                    ps.setLong(2, managerPrincipal.userId());
                    ps.executeUpdate();
                }
            } finally {
                conn.rollback();
            }

            // 5. DB CHECK constraints reject invalid QUANTITY_STOCK custodian & self-transfer
            conn.setAutoCommit(false);
            try {
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO bulk_allocation_batch (
                                batch_code, batch_kind, target_department_id, target_location_id,
                                target_custodian_user_id, item_count, total_quantity, status,
                                acted_by_user_id, acted_by_person_id, request_id, created_at_utc
                            ) VALUES ('BAT-BAD-1', 'QUANTITY_STOCK', ?, ?, ?, 1, 5, 'COMPLETED', ?, 'DBU-S2-MGR', 'r1', UTC_TIMESTAMP(6))
                            """)) {
                        ps.setLong(1, deptAId);
                        ps.setLong(2, loc2Id);
                        ps.setLong(3, custAId);
                        ps.setLong(4, managerPrincipal.userId());
                        ps.executeUpdate();
                    }
                });
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO asset_transfer (
                                transfer_code, transfer_mode, original_transfer_mode, asset_id, status,
                                source_department_id, destination_department_id, source_location_id, destination_location_id,
                                expected_return_date, requested_by_user_id, requested_by_person_id,
                                request_reason, requested_at_utc, version, updated_at_utc
                            ) VALUES ('TRF-BAD-1', 'PERMANENT', 'PERMANENT', ?, 'REQUESTED', ?, ?, ?, ?, NULL, ?, 'DBU-S2-MGR', 'same dept', UTC_TIMESTAMP(6), 0, UTC_TIMESTAMP(6))
                            """)) {
                        ps.setLong(1, asset1Id);
                        ps.setLong(2, deptAId);
                        ps.setLong(3, deptAId);
                        ps.setLong(4, loc1Id);
                        ps.setLong(5, loc2Id);
                        ps.setLong(6, managerPrincipal.userId());
                        ps.executeUpdate();
                    }
                });
            } finally {
                conn.rollback();
            }
        }
    }

    @Test
    @Order(2)
    void sequenceBatchForeignKeyAndMovementHistoryWorkWithSplitPhaseStockGateway() {
        M05CodeSequenceRepository seqRepo = new M05CodeSequenceRepository();
        BulkAllocationRepository batchRepo = new BulkAllocationRepository();
        MovementHistoryRepository historyRepo = new MovementHistoryRepository();
        QuantityStockRepository stockRepo = new QuantityStockRepository();

        // Split-phase prepare (Level 2..12) -> insert bulk_allocation_batch (Level 14) -> recordPreparedPairedMovement (Level 15 fk_qsl_bulk_batch)
        BulkAllocationRecord createdBatch = services.transactionManager().executeInTransaction(conn -> {
            StockLedgerGateway.PreparedPairedMovement prepared = services.stockLedgerGateway().preparePairedMovement(
                    conn,
                    new StockLedgerGateway.PreparePairedMovementCommand(
                            centralChairBucketId, loc2Id, deptBId, StockMovementType.ALLOCATION,
                            5, null, "Slice 2 FK test", managerPrincipal, fixedClock.instant()
                    )
            );
            String batchCode = seqRepo.nextBatchCode(conn, 2026);
            assertEquals("BAT-2026-0001", batchCode);

            BulkAllocationRecord batch = batchRepo.insertBatch(
                    conn, batchCode, M05WorkflowEnums.BulkBatchKind.QUANTITY_STOCK,
                    deptBId, loc2Id, null, 1, 5, "Batch FK link",
                    managerPrincipal.userId(), managerPrincipal.institutionalPersonId(),
                    "req-s2-bat1", fixedClock.instant()
            );

            StockLedgerGateway.PairedMovementResult ledgerResult = services.stockLedgerGateway().recordPreparedPairedMovement(
                    conn, prepared, batch.batchId(), "BULK_ALLOCATION_BATCH", batch.batchCode(), "req-s2-bat1");
            assertEquals(batch.batchId(), ledgerResult.sourceEntry().bulkAllocationBatchId());
            assertEquals(batch.batchId(), ledgerResult.destinationEntry().bulkAllocationBatchId());
            return batch;
        });

        // Duplicate batchCode collides with 409 CONFLICT
        ApiException dupBatch = assertThrows(ApiException.class, () ->
                services.transactionManager().executeVoid(conn ->
                        batchRepo.insertBatch(
                                conn, createdBatch.batchCode(), M05WorkflowEnums.BulkBatchKind.QUANTITY_STOCK,
                                deptBId, loc2Id, null, 1, 5, "Dup",
                                managerPrincipal.userId(), managerPrincipal.institutionalPersonId(),
                                "req-s2-bat-dup", fixedClock.instant()
                        )));
        assertEquals(409, dupBatch.getHttpStatus());

        // Individual batch items & append-only movement history
        services.transactionManager().executeVoid(conn -> {
            String bat2Code = seqRepo.nextBatchCode(conn, 2026);
            assertEquals("BAT-2026-0002", bat2Code);
            BulkAllocationRecord indBatch = batchRepo.insertBatch(
                    conn, bat2Code, M05WorkflowEnums.BulkBatchKind.INDIVIDUAL_ASSETS,
                    deptAId, loc2Id, custAId, 1, 1, "Ind batch",
                    managerPrincipal.userId(), managerPrincipal.institutionalPersonId(),
                    "req-s2-bat2", fixedClock.instant());
            var items = batchRepo.insertItems(conn, indBatch.batchId(),
                    List.of(new BulkAllocationRepository.NewBatchItem(0, asset4Id, loc1Id, loc2Id, custAId)));
            assertEquals(1, items.size());

            historyRepo.insert(
                    conn, M05WorkflowEnums.InventoryMovementEventType.BULK_ALLOCATION,
                    asset4Id, indBatch.batchId(), null, null, deptAId, loc1Id, loc2Id,
                    null, custAId, AllocationState.UNALLOCATED, AllocationState.ALLOCATED,
                    AssetCondition.NEW, "Allocated in Slice 2 repo test",
                    managerPrincipal.userId(), managerPrincipal.institutionalPersonId(),
                    "req-s2-bat2", fixedClock.instant());

            assertEquals(1, historyRepo.listByAssetId(conn, asset4Id, 0L, 10).size());
            assertEquals(2, batchRepo.listBatches(conn, InventoryCollectionScope.global(), null, null, 0L, 10).size());

            QuantityStockBucketRecord destBucket = stockRepo.findBucketByIdentity(
                    conn, chairTypeId, loc2Id, deptBId).orElseThrow();
            assertEquals(5, destBucket.onHandQuantity());
            stockRepo.verifyProjectionMatchesLedger(conn, destBucket);
        });
    }

    @Test
    @Order(3)
    void assetTransferTransitionsEnforceWhitelistVersionAndSnapshotImmutability() {
        M05CodeSequenceRepository seqRepo = new M05CodeSequenceRepository();
        AssetTransferRepository transferRepo = new AssetTransferRepository();

        Instant t0 = fixedClock.instant();
        LocalDate retDate = LocalDate.of(2026, 12, 31);

        // Drive temporary transfer through full return lifecycle and verify snapshot immutability on every step
        services.transactionManager().executeVoid(conn -> {
            String trfCode = seqRepo.nextTransferCode(conn, 2026);
            assertEquals("TRF-2026-0001", trfCode);
            AssetTransferRecord initial = transferRepo.insertRequested(
                    conn, trfCode, M05WorkflowEnums.TransferMode.TEMPORARY,
                    asset1Id, deptAId, deptBId, loc1Id, loc2Id, custAId, custBId,
                    retDate, managerPrincipal.userId(), "DBU-S2-MGR", "Temp loan", t0);

            // Second open transfer on asset1Id rejected 409 CONFLICT via uk_asset_transfer_open_asset
            assertThrows(ApiException.class, () ->
                    transferRepo.insertRequested(
                            conn, "TRF-2026-9999", M05WorkflowEnums.TransferMode.PERMANENT,
                            asset1Id, deptAId, deptBId, loc1Id, loc2Id, custAId, custBId,
                            null, managerPrincipal.userId(), "DBU-S2-MGR", "Concurrent open", t0));

            // Distinct-person approval constraints (uk_ata_phase_person & reject notes)
            transferRepo.insertApproval(conn, initial.transferId(),
                    M05WorkflowEnums.TransferApprovalPhase.INITIAL_TRANSFER,
                    M05WorkflowEnums.TransferApprovalParty.SENDING_DEPARTMENT,
                    M05WorkflowEnums.ApprovalDecision.APPROVE,
                    supA1Id, "DBU-S2-SA1", "Send ok", "req-a1", t0.plusSeconds(10));
            assertThrows(ApiException.class, () ->
                    transferRepo.insertApproval(conn, initial.transferId(),
                            M05WorkflowEnums.TransferApprovalPhase.INITIAL_TRANSFER,
                            M05WorkflowEnums.TransferApprovalParty.RECEIVING_DEPARTMENT,
                            M05WorkflowEnums.ApprovalDecision.APPROVE,
                            supA1Id, "DBU-S2-SA1", "Dup person", "req-a2", t0.plusSeconds(11)));

            // Disallowed transition & stale version reject 409
            assertThrows(ApiException.class, () ->
                    transferRepo.markDispatched(conn, initial.transferId(), 0L, custAId, t0.plusSeconds(15)));

            AssetTransferRecord approved = transferRepo.markApproved(conn, initial.transferId(), 0L, t0.plusSeconds(20));
            assertSnapshotsIdentical(initial, approved);
            assertEquals(1L, approved.version());

            assertThrows(ApiException.class, () ->
                    transferRepo.markApproved(conn, initial.transferId(), 0L, t0.plusSeconds(21))); // stale version

            AssetTransferRecord dispatched = transferRepo.markDispatched(
                    conn, approved.transferId(), approved.version(), custAId, t0.plusSeconds(30));
            assertSnapshotsIdentical(initial, dispatched);

            // Cancel after DISPATCHED fails 409 cleanly
            assertThrows(ApiException.class, () ->
                    transferRepo.markCancelled(conn, dispatched.transferId(), dispatched.version(), "Too late", t0.plusSeconds(35)));

            AssetTransferRecord active = transferRepo.markAcceptedTemporary(
                    conn, dispatched.transferId(), dispatched.version(), custBId, t0.plusSeconds(40));
            assertSnapshotsIdentical(initial, active);

            AssetTransferRecord returned = transferRepo.markReturned(
                    conn, active.transferId(), active.version(), loc1Id, AssetCondition.GOOD,
                    "Returned intact", custBId, t0.plusSeconds(50));
            assertSnapshotsIdentical(initial, returned);

            AssetTransferRecord completed = transferRepo.markCompletedReturn(
                    conn, returned.transferId(), returned.version(), supA1Id, t0.plusSeconds(60), "Return closed");
            assertSnapshotsIdentical(initial, completed);
            assertEquals(M05WorkflowEnums.TransferStatus.COMPLETED, completed.status());
            assertEquals(5L, completed.version());

            // Test conversion preserving original_transfer_mode = TEMPORARY & expected_return_date
            String convCode = seqRepo.nextTransferCode(conn, 2026);
            AssetTransferRecord tConv = transferRepo.insertRequested(
                    conn, convCode, M05WorkflowEnums.TransferMode.TEMPORARY,
                    asset2Id, deptAId, deptBId, loc1Id, loc2Id, custAId, custBId,
                    retDate, managerPrincipal.userId(), "DBU-S2-MGR", "Convertible loan", t0);
            tConv = transferRepo.markApproved(conn, tConv.transferId(), tConv.version(), t0.plusSeconds(5));
            tConv = transferRepo.markDispatched(conn, tConv.transferId(), tConv.version(), custAId, t0.plusSeconds(6));
            tConv = transferRepo.markAcceptedTemporary(conn, tConv.transferId(), tConv.version(), custBId, t0.plusSeconds(7));
            tConv = transferRepo.markConversionRequested(conn, tConv.transferId(), tConv.version(),
                    supBId, "DBU-S2-SB", t0.plusSeconds(8), "Permanent need");
            tConv = transferRepo.markConvertedPermanent(conn, tConv.transferId(), tConv.version(),
                    managerPrincipal.userId(), t0.plusSeconds(9));
            assertEquals(M05WorkflowEnums.TransferMode.PERMANENT, tConv.transferMode());
            assertEquals(M05WorkflowEnums.TransferMode.TEMPORARY, tConv.originalTransferMode());
            assertEquals(retDate, tConv.expectedReturnDate());
            assertEquals(M05WorkflowEnums.ConversionStatus.APPROVED, tConv.conversionStatus());
            assertEquals(M05WorkflowEnums.TransferStatus.COMPLETED, tConv.status());
        });
    }

    @Test
    @Order(4)
    void concreteLiveSpisEnforceCustodyRoleSupervisorEligibilityArchiveAndP01Guards() throws Exception {
        M05CodeSequenceRepository seqRepo = new M05CodeSequenceRepository();
        AssetTransferRepository transferRepo = new AssetTransferRepository();
        Instant t0 = fixedClock.instant();
        LocalDate retDate = LocalDate.of(2026, 12, 31);

        // Setup:
        // 1) asset3 -> TEMPORARY DISPATCHED to custBId (Dept B) -> custBId blocked on DISPATCHED & ACTIVE temp custody
        // 2) custAId has immutable source_custodian_user_id snapshot on asset3; create custOnlyDeptB with ACTIVE snapshot test:
        //    actually move asset3 into ACTIVE with custBId as custodian, transfer asset1 is COMPLETED; verify custAId still owns asset2/asset1 in Dept A,
        //    and check Dept B membership removal on custAId (not custBId) while asset3 is ACTIVE in Dept B -> allowed!
        long trf3Id = services.transactionManager().executeInTransaction(conn -> {
            String code = seqRepo.nextTransferCode(conn, 2026);
            AssetTransferRecord t = transferRepo.insertRequested(
                    conn, code, M05WorkflowEnums.TransferMode.TEMPORARY,
                    asset3Id, deptAId, deptBId, loc1Id, loc2Id, custAId, custBId,
                    retDate, managerPrincipal.userId(), "DBU-S2-MGR", "SPI custody transfer", t0);
            t = transferRepo.markApproved(conn, t.transferId(), t.version(), t0.plusSeconds(1));
            t = transferRepo.markDispatched(conn, t.transferId(), t.version(), custAId, t0.plusSeconds(2));
            return t.transferId();
        });

        // While trf3 is DISPATCHED:
        // a) DepartmentArchiveGuard blocks Dept A and Dept B (409)
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.departmentService().archiveDepartment(adminPrincipal, deptBId, "Has open transfer", "req-spi-da"))
                .getHttpStatus());

        // b) P01 MandatoryCustodianChangeGuardQuery rejects false->true when an open transfer with NULL destination custodian exists!
        long assetTempNullId = asset4Id; // asset4 was allocated to Dept A in Order(2), give it a NULL-dest permanent transfer
        services.transactionManager().executeVoid(conn -> {
            String codeNull = seqRepo.nextTransferCode(conn, 2026);
            transferRepo.insertRequested(
                    conn, codeNull, M05WorkflowEnums.TransferMode.PERMANENT,
                    assetTempNullId, deptAId, deptBId, loc1Id, loc2Id, custAId, null,
                    null, managerPrincipal.userId(), "DBU-S2-MGR", "Null custodian pending transfer", t0);
        });
        UpdateAssetTypeRequest enableMandatory = JsonCodec.mapper().readValue(
                "{\"mandatoryCustodian\":true}", UpdateAssetTypeRequest.class);
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.assetTypeService().updateAssetType(managerPrincipal, laptopTypeId, enableMandatory, "req-spi-p01"))
                .getHttpStatus());

        // c) JdbcDispatchedTransferCustodyQuery blocks revoking ASSET_CUSTODIAN from custBId (409) & deactivating custBId (409)
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.userAccountService().revokeRole(
                        adminPrincipal, custBId, OperationalRoleCode.ASSET_CUSTODIAN, "Try revoke", "req-spi-rev"))
                .getHttpStatus());
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.accountLifecycleService().deactivateUser(
                        adminPrincipal, custBId, "Try deact", "req-spi-deact"))
                .getHttpStatus());

        // d) JdbcM05DepartmentCustodyReferenceQuery distinguishes DISPATCHED vs ACTIVE vs RETURNED vs source snapshot
        services.transactionManager().executeVoid(conn -> {
            var whileDispatched = new JdbcM05DepartmentCustodyReferenceQuery()
                    .findAndLockBlockingReferences(conn, custBId, Set.of(deptBId));
            assertEquals(1, whileDispatched.dispatchedDestinationTransferCodes().size());
            assertTrue(whileDispatched.activeTemporaryDestinationTransferCodes().isEmpty());

            // Advance trf3 to ACTIVE & update asset3 custodian to custBId (responsibleDept remains deptAId!)
            AssetTransferRecord disp = transferRepo.lockByIdForUpdate(conn, trf3Id).orElseThrow();
            transferRepo.markAcceptedTemporary(conn, trf3Id, disp.version(), custBId, t0.plusSeconds(3));
            services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset3Id, OperationalState.IN_SERVICE, AssetCondition.GOOD, AllocationState.RESERVED,
                            false, null, deptAId, custBId, loc2Id, VerificationState.PENDING,
                            null, null, managerPrincipal.userId(), t0.plusSeconds(3)));

            var whileActive = new JdbcM05DepartmentCustodyReferenceQuery()
                    .findAndLockBlockingReferences(conn, custBId, Set.of(deptBId));
            assertTrue(whileActive.dispatchedDestinationTransferCodes().isEmpty());
            assertEquals(1, whileActive.activeTemporaryDestinationTransferCodes().size());

            // Mark asset3 RETURNED & restore custAId: custBId unblocked on Dept B; custAId shows restoredCustodyTags on Dept A!
            AssetTransferRecord act = transferRepo.lockByIdForUpdate(conn, trf3Id).orElseThrow();
            transferRepo.markReturned(conn, trf3Id, act.version(), loc1Id, AssetCondition.GOOD,
                    "Returned", custBId, t0.plusSeconds(4));
            services.inventoryAssetLifecycleGateway().updateAssetState(conn,
                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset3Id, OperationalState.IN_SERVICE, AssetCondition.GOOD, AllocationState.RESERVED,
                            false, null, deptAId, custAId, loc1Id, VerificationState.PENDING,
                            null, null, managerPrincipal.userId(), t0.plusSeconds(4)));

            var afterReturnCustB = new JdbcM05DepartmentCustodyReferenceQuery()
                    .findAndLockBlockingReferences(conn, custBId, Set.of(deptBId));
            assertTrue(afterReturnCustB.isEmpty(), "custBId must be unblocked on Dept B after return");

            var afterReturnCustA = new JdbcM05DepartmentCustodyReferenceQuery()
                    .findAndLockBlockingReferences(conn, custAId, Set.of(deptAId));
            assertTrue(afterReturnCustA.restoredCustodyTags().contains("DBU-S2-003"));
        });

        // Verify custAId can drop Dept B membership even though custAId is source_custodian_user_id on transfers
        UserSummaryDto custANoB = services.userAccountService().replaceDepartments(
                adminPrincipal, custAId, new UpdateDepartmentsRequest(Set.of(deptAId), "Drop Dept B"), "req-spi-dropb");
        assertEquals(Set.of(deptAId), custANoB.departmentIds());

        // e) Supervisor Category B vs Category C & Ineligible Target Supervisor under live asset_transfer:
        // Transfer on asset4Id is REQUESTED (SENDING_DEPARTMENT = deptAId, requested_by_person_id = DBU-S2-MGR).
        // Create third supervisor supA3 whose person ID matches an additional REQUESTED transfer requester to test INELIGIBLE skip!
        UserSummaryDto supA3 = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S2-SA3", "s2sa3", "s2sa3@dbu.edu.et", "Supervisor A3", "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR),
                        Set.of(deptAId), null),
                "req-s2-sa3");

        // Record SENDING_DEPARTMENT approval on asset4 transfer by supA1 so supA1 becomes ineligible on RECEIVING? No, keep SENDING pending first:
        // Category B: supA1, supA2, supA3 all active in Dept A -> deactivating supA1 succeeds (200)!
        services.accountLifecycleService().deactivateUser(
                adminPrincipal, supA1Id, "Category B non-sole", "req-spi-catb");
        assertEquals(AccountStatus.DEACTIVATED, services.userAccountService().getUser(
                adminPrincipal, supA1Id, "req-chk-sa1").accountStatus());

        // Re-create a transfer where ONLY supA2 and supA3 exist; make supA3 the REQUESTER (SoD-ineligible for that transfer!):
        // First close asset4's open transfer cleanly so Category C isolates to the single open transfer where supA3 is ineligible:
        services.transactionManager().executeVoid(conn -> {
            long openAsset4Trf = findOpenTransferIdForAsset(conn, asset4Id);
            AssetTransferRecord rec = transferRepo.lockByIdForUpdate(conn, openAsset4Trf).orElseThrow();
            transferRepo.markCancelled(conn, openAsset4Trf, rec.version(), "Reset for Cat C test", t0.plusSeconds(10));

            String trfCatC = seqRepo.nextTransferCode(conn, 2026);
            transferRepo.insertRequested(
                    conn, trfCatC, M05WorkflowEnums.TransferMode.PERMANENT,
                    asset4Id, deptAId, deptBId, loc1Id, loc2Id, custAId, custBId,
                    null, supA3.userId(), supA3.institutionalPersonId(), "Requested by supA3", t0.plusSeconds(12));
        });

        // Since supA3 is the requester (ineligible per SoD!), supA2 is now the SOLE eligible supervisor for Dept A -> Category C 409!
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.accountLifecycleService().deactivateUser(
                        adminPrincipal, supA2Id, "Category C sole eligible", "req-spi-catc"))
                .getHttpStatus());

        // Conversely, deactivating INELIGIBLE supA3 themselves does NOT block (200) because supA3 is ineligible as approver on trfCatC!
        services.accountLifecycleService().deactivateUser(
                adminPrincipal, supA3.userId(), "Ineligible requester supervisor can deactivate", "req-spi-inelig");
        assertEquals(AccountStatus.DEACTIVATED, services.userAccountService().getUser(
                adminPrincipal, supA3.userId(), "req-chk-sa3").accountStatus());

        // f) Combined global ascending Level-14 locking on live asset_transfer via ServerServices.createDefault:
        // Grant custBId DEPARTMENT_SUPERVISOR in Dept B (with supBId already active in Dept B so Category B permits supervisor slot),
        // cancel trf3 first -> no, trf3 is already RETURNED; create a DISPATCHED transfer on asset2 (higher transfer_id) for custBId
        // while leaving a REQUESTED transfer on asset4 (lower transfer_id) with pending RECEIVING_DEPARTMENT = Dept B!
        // Create another user with BOTH ASSET_CUSTODIAN and DEPARTMENT_SUPERVISOR in Dept B, then hold locks in MySQL!
        UserSummaryDto dualB = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S2-DUALB", "s2dualb", "s2dualb@dbu.edu.et", "Dual B", "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_CUSTODIAN, OperationalRoleCode.DEPARTMENT_SUPERVISOR),
                        Set.of(deptBId), null),
                "req-s2-dualb");

        long lowerSupTrfId = services.transactionManager().executeInTransaction(conn ->
                findOpenTransferIdForAsset(conn, asset4Id)); // lower transfer_id REQUESTED (Dept B pending!)
        long higherDispTrfId = services.transactionManager().executeInTransaction(conn -> {
            // Re-open asset2 -> no, use asset3 (RETURNED -> close first)
            AssetTransferRecord r3 = transferRepo.lockByIdForUpdate(conn, trf3Id).orElseThrow();
            transferRepo.markCompletedReturn(conn, trf3Id, r3.version(), supA2Id, t0.plusSeconds(15), "Closed");

            String dispCode = seqRepo.nextTransferCode(conn, 2026);
            AssetTransferRecord higher = transferRepo.insertRequested(
                    conn, dispCode, M05WorkflowEnums.TransferMode.PERMANENT,
                    asset3Id, deptAId, deptBId, loc1Id, loc2Id, custAId, dualB.userId(),
                    null, managerPrincipal.userId(), "DBU-S2-MGR", "Higher ID dispatched", t0.plusSeconds(16));
            higher = transferRepo.markApproved(conn, higher.transferId(), higher.version(), t0.plusSeconds(17));
            higher = transferRepo.markDispatched(conn, higher.transferId(), higher.version(), custAId, t0.plusSeconds(18));
            return higher.transferId();
        });
        assertTrue(lowerSupTrfId < higherDispTrfId);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection holderConn = DriverManager.getConnection(dbUrl, runtimeUser, runtimePassword);
             Connection probeConn = DriverManager.getConnection(dbUrl, runtimeUser, runtimePassword)) {
            holderConn.setAutoCommit(false);
            try (PreparedStatement lockHigh = holderConn.prepareStatement(
                    "SELECT transfer_id FROM asset_transfer WHERE transfer_id = ? FOR UPDATE")) {
                lockHigh.setLong(1, higherDispTrfId);
                try (ResultSet rs = lockHigh.executeQuery()) {
                    assertTrue(rs.next());
                }
            }

            Future<Integer> deactFuture = pool.submit(() -> {
                try {
                    services.accountLifecycleService().deactivateUser(
                            adminPrincipal, dualB.userId(), "Dual role lock order proof", "req-s2-dualord");
                    return 200;
                } catch (ApiException ex) {
                    return ex.getHttpStatus();
                }
            });

            // Poll NOWAIT on lowerSupTrfId until deactivateUser grabs lowerSupTrfId and blocks on higherDispTrfId!
            boolean lowerLockedByDeact = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline && !lowerLockedByDeact) {
                probeConn.setAutoCommit(false);
                try (PreparedStatement nowaitLow = probeConn.prepareStatement(
                        "SELECT transfer_id FROM asset_transfer WHERE transfer_id = ? FOR UPDATE NOWAIT")) {
                    nowaitLow.setLong(1, lowerSupTrfId);
                    try (ResultSet rs = nowaitLow.executeQuery()) {
                        rs.next();
                    }
                    probeConn.rollback();
                    Thread.onSpinWait();
                } catch (SQLException lockEx) {
                    probeConn.rollback();
                    lowerLockedByDeact = true;
                }
            }
            assertTrue(lowerLockedByDeact, "Live JdbcM05DeactivationTransferGuard must lock lower transfer_id first");
            assertFalse(deactFuture.isDone());
            holderConn.rollback();
            assertEquals(409, deactFuture.get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        // Preserve fail-closed 503 on TECHNICIAN deactivation
        UserSummaryDto tech = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S2-TECH", "s2tech", "s2tech@dbu.edu.et", "Tech", "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE), Set.of(OperationalRoleCode.TECHNICIAN), Set.of(), null),
                "req-s2-tech");
        assertEquals(503, assertThrows(ApiException.class, () ->
                services.accountLifecycleService().deactivateUser(adminPrincipal, tech.userId(), "Tech", "req-s2-techd"))
                .getHttpStatus());
    }

    private static long findOpenTransferIdForAsset(Connection conn, long assetId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT transfer_id FROM asset_transfer WHERE open_asset_lock_key = ?")) {
            ps.setLong(1, assetId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                return rs.getLong(1);
            }
        }
    }

    private static void assertSnapshotsIdentical(AssetTransferRecord expected, AssetTransferRecord actual) {
        assertEquals(expected.transferId(), actual.transferId());
        assertEquals(expected.transferCode(), actual.transferCode());
        assertEquals(expected.originalTransferMode(), actual.originalTransferMode());
        assertEquals(expected.assetId(), actual.assetId());
        assertEquals(expected.sourceDepartmentId(), actual.sourceDepartmentId());
        assertEquals(expected.destinationDepartmentId(), actual.destinationDepartmentId());
        assertEquals(expected.sourceLocationId(), actual.sourceLocationId());
        assertEquals(expected.destinationLocationId(), actual.destinationLocationId());
        assertEquals(expected.sourceCustodianUserId(), actual.sourceCustodianUserId());
        assertEquals(expected.destinationCustodianUserId(), actual.destinationCustodianUserId());
        assertEquals(expected.expectedReturnDate(), actual.expectedReturnDate());
        assertEquals(expected.requestedByUserId(), actual.requestedByUserId());
        assertEquals(expected.requestedByPersonId(), actual.requestedByPersonId());
        assertEquals(expected.requestReason(), actual.requestReason());
        assertEquals(expected.requestedAtUtc(), actual.requestedAtUtc());
    }

    private static AuthenticatedPrincipal toPrincipal(UserSummaryDto user) {
        return new AuthenticatedPrincipal(
                0L,
                user.userId(),
                user.institutionalPersonId(),
                user.institutionalPersonId().toUpperCase(),
                user.username(),
                user.displayName(),
                user.authVersion(),
                user.roles(),
                user.affiliations(),
                user.departmentIds(),
                user.inventoryScope(),
                RolePermissionCatalog.capabilitiesForRoles(user.roles()),
                30
        );
    }

    private static void executeUpdate(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate(sql);
        }
    }

    private static void assertAccessDenied(org.junit.jupiter.api.function.Executable action, String message) {
        SQLException ex = assertThrows(SQLException.class, action, message);
        assertEquals(1142, ex.getErrorCode(),
                message + " (expected MySQL 1142 privilege denial, got " + ex.getErrorCode() + ": " + ex.getMessage() + ")");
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
