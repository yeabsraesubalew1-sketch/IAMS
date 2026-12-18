package et.edu.dbu.iams.server;

import et.edu.dbu.iams.contracts.AcceptTransferRequest;
import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.AllocateIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.AllocateIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.AllocateStockRequest;
import et.edu.dbu.iams.contracts.AllocateStockResponse;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApprovalDecision;
import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.AssetTransferDetailDto;
import et.edu.dbu.iams.contracts.AssetTransferDto;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.AssignAssetCustodianRequest;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.CancelTransferRequest;
import et.edu.dbu.iams.contracts.CloseTransferReturnRequest;
import et.edu.dbu.iams.contracts.ConvertTransferRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.CreateAssetTransferRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.DispatchTransferRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.MoveAssetLocationRequest;
import et.edu.dbu.iams.contracts.MoveStockLocationRequest;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.PairedStockMovementResponse;
import et.edu.dbu.iams.contracts.RecordDeliveryRequest;
import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetItemRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.ReturnTransferRequest;
import et.edu.dbu.iams.contracts.StockReturnRequest;
import et.edu.dbu.iams.contracts.StockTransferRequest;
import et.edu.dbu.iams.contracts.TransferApprovalParty;
import et.edu.dbu.iams.contracts.TransferDecisionRequest;
import et.edu.dbu.iams.contracts.TransferMode;
import et.edu.dbu.iams.contracts.TransferStatus;
import et.edu.dbu.iams.contracts.UpdateDepartmentsRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.audit.AuditWriteException;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.RolePermissionCatalog;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.MigrationRunner;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
import et.edu.dbu.iams.server.inventory.IndividualAssetRepository;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.movement.AllocationService;
import et.edu.dbu.iams.server.movement.AssetTransferRepository;
import et.edu.dbu.iams.server.movement.BulkAllocationRepository;
import et.edu.dbu.iams.server.movement.InventoryMovementService;
import et.edu.dbu.iams.server.movement.M05CodeSequenceRepository;
import et.edu.dbu.iams.server.movement.MovementHistoryRepository;
import et.edu.dbu.iams.server.movement.TransferWorkflowService;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Slice 5 real MySQL 8.0+ end-to-end integration, rollback, and concurrency suite for M05
 * using {@code iams_migrator} for Flyway V1–V8 and {@code iams_runtime} for all runtime operations.
 */
class M05AllocationsAndTransfersIT {

    private static String dbUrl;
    private static String migrationUser;
    private static String migrationPassword;
    private static String runtimeUser;
    private static String runtimePassword;

    private static ServerConfig runtimeConfig;
    private static DatabaseManager runtimeDbManager;
    private static ServerServices services;
    private static Clock fixedClock;

    private static AuthenticatedPrincipal adminPrincipal;
    private static AuthenticatedPrincipal managerPrincipal;
    private static AuthenticatedPrincipal supAPrincipal;
    private static AuthenticatedPrincipal supBPrincipal;
    private static AuthenticatedPrincipal custAPrincipal;
    private static AuthenticatedPrincipal custBPrincipal;

    private static long deptAId;
    private static long deptBId;
    private static long deptCId;
    private static long locPoolId;
    private static long locAId;
    private static long locBId;
    private static long locB2Id;
    private static long catId;
    private static long laptopTypeId;
    private static long chairTypeId;
    private static long paperTypeId;
    private static long acqId;
    private static long laptopLineId;
    private static long chairLineId;
    private static long paperLineId;
    private static long centralPaperBucketId;

    private static final AtomicInteger TAG_SEQ = new AtomicInteger(100);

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
        assertEquals(8, migrate.migrationsExecuted);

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
        fixedClock = Clock.fixed(Instant.parse("2026-12-18T08:00:00Z"), ZoneId.of("Africa/Addis_Ababa"));
        services = ServerServices.createDefault(runtimeConfig, runtimeDbManager);

        String bootChallenge = services.bootstrapService().issueChallenge().rawChallenge();
        UserSummaryDto admin = services.bootstrapService().bootstrapInitialAdmin(
                new BootstrapAdminRequest("DBU-S5-ADM", "s5admin", "s5admin@dbu.edu.et", "S5 Admin", "StrongPass#2026"),
                bootChallenge, true, "req-s5-boot");
        adminPrincipal = toPrincipal(admin);

        DepartmentDto deptA = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("CS-S5", "Computer Science"), "req-s5-da");
        DepartmentDto deptB = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("EE-S5", "Electrical Engineering"), "req-s5-db");
        DepartmentDto deptC = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("ME-S5", "Mechanical Engineering"), "req-s5-dc");
        deptAId = deptA.departmentId();
        deptBId = deptB.departmentId();
        deptCId = deptC.departmentId();

        LocationDto locPool = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Central Pool", "LOC-S5-P", null), "req-s5-lp");
        LocationDto locA = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Dept A Lab", "LOC-S5-A", null), "req-s5-la");
        LocationDto locB = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Dept B Lab 1", "LOC-S5-B1", null), "req-s5-lb1");
        LocationDto locB2 = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Dept B Lab 2", "LOC-S5-B2", null), "req-s5-lb2");
        locPoolId = locPool.locationId();
        locAId = locA.locationId();
        locBId = locB.locationId();
        locB2Id = locB2.locationId();

        managerPrincipal = toPrincipal(services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5-MGR", "s5mgr", "s5mgr@dbu.edu.et", "S5 Asset Manager",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), InventoryScopeDto.institutionWide()),
                "req-s5-mgr"));

        supAPrincipal = toPrincipal(services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5-SUPA", "s5supa", "s5supa@dbu.edu.et", "S5 Sup A",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(deptAId), null),
                "req-s5-supa"));
        supBPrincipal = toPrincipal(services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5-SUPB", "s5supb", "s5supb@dbu.edu.et", "S5 Sup B",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(deptBId), null),
                "req-s5-supb"));
        custAPrincipal = toPrincipal(services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5-CUSTA", "s5custa", "s5custa@dbu.edu.et", "S5 Custodian A",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(deptAId), null),
                "req-s5-custa"));
        custBPrincipal = toPrincipal(services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5-CUSTB", "s5custb", "s5custb@dbu.edu.et", "S5 Custodian B",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(deptBId), null),
                "req-s5-custb"));

        AssetCategoryDto cat = services.assetCategoryService().createCategory(
                managerPrincipal, new CreateAssetCategoryRequest("IT-S5", "IT & Furniture", "Slice 5 category"), "req-s5-cat");
        catId = cat.categoryId();

        AssetTypeDto laptopType = services.assetTypeService().createAssetType(
                managerPrincipal,
                new CreateAssetTypeRequest(catId, "LAP-S5", "Laptop", "Dell", "Lat55", null,
                        InventoryMode.INDIVIDUALLY_TRACKED, true, true),
                "req-s5-t1");
        AssetTypeDto chairType = services.assetTypeService().createAssetType(
                managerPrincipal,
                new CreateAssetTypeRequest(catId, "CHR-S5", "Lab Chair", "Local", "CH1", null,
                        InventoryMode.INDIVIDUALLY_TRACKED, true, false),
                "req-s5-t2");
        AssetTypeDto paperType = services.assetTypeService().createAssetType(
                managerPrincipal,
                new CreateAssetTypeRequest(catId, "PAP-S5", "Ream Paper", null, null, null,
                        InventoryMode.QUANTITY_TRACKED, false, false),
                "req-s5-t3");
        laptopTypeId = laptopType.assetTypeId();
        chairTypeId = chairType.assetTypeId();
        paperTypeId = paperType.assetTypeId();

        AcquisitionDetailDto acq = services.acquisitionService().createAcquisition(
                managerPrincipal,
                new CreateAcquisitionRequest(null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 1), "Supplier", null,
                        List.of(
                                new CreateAcquisitionLineRequest(laptopTypeId, new BigDecimal("50000"), "ETB", 80, 0, null, null, null, null, "Laptops"),
                                new CreateAcquisitionLineRequest(chairTypeId, new BigDecimal("3000"), "ETB", 80, 0, null, null, null, null, "Chairs"),
                                new CreateAcquisitionLineRequest(paperTypeId, new BigDecimal("500"), "ETB", 500, 0, null, null, null, null, "Paper")
                        )),
                "req-s5-acq");
        acqId = acq.acquisitionId();
        laptopLineId = acq.lines().stream().filter(l -> l.assetTypeId() == laptopTypeId).findFirst().orElseThrow().acquisitionLineId();
        chairLineId = acq.lines().stream().filter(l -> l.assetTypeId() == chairTypeId).findFirst().orElseThrow().acquisitionLineId();
        paperLineId = acq.lines().stream().filter(l -> l.assetTypeId() == paperTypeId).findFirst().orElseThrow().acquisitionLineId();

        services.acquisitionService().recordDelivery(managerPrincipal, acqId, laptopLineId,
                new RecordDeliveryRequest(LocalDate.of(2026, 12, 2), 80, "DN-S5-1", "Laptops"), "req-s5-d1");
        services.acquisitionService().recordDelivery(managerPrincipal, acqId, chairLineId,
                new RecordDeliveryRequest(LocalDate.of(2026, 12, 2), 80, "DN-S5-2", "Chairs"), "req-s5-d2");
        services.acquisitionService().recordDelivery(managerPrincipal, acqId, paperLineId,
                new RecordDeliveryRequest(LocalDate.of(2026, 12, 2), 500, "DN-S5-3", "Paper"), "req-s5-d3");

        centralPaperBucketId = services.inventoryRegistrationService().recordStockReceipt(
                managerPrincipal, new RecordStockReceiptRequest(acqId, paperLineId, paperTypeId, locPoolId, 400), "req-s5-rec")
                .bucket().bucketId();
    }

    @AfterAll
    static void tearDownDatabase() {
        if (runtimeDbManager != null) {
            runtimeDbManager.close();
        }
    }

    // --- 3.A: Permanent Acceptance, Temporary Return Restoration, Damaged Return, Supervisor & Cross-Dept SoD ---

    @Test
    void permanentTransferApprovalDispatchAcceptTransfersOwnershipAndWritesHistoryAndAudit() throws Exception {
        long assetId = registerAndAllocateLaptopToDeptA("PERM");

        AssetTransferDto created = services.transferWorkflowService().createTransfer(
                custAPrincipal,
                new CreateAssetTransferRequest(
                        assetId, TransferMode.PERMANENT, deptBId, locBId, custBPrincipal.userId(), null, "Permanent handoff"),
                "req-perm-create");
        assertEquals(TransferStatus.REQUESTED, created.status());

        approveAllThreeParties(created.transferId(), managerPrincipal, supAPrincipal, supBPrincipal, created.version());
        AssetTransferDetailDto approved = services.transferWorkflowService().getTransferDetail(
                managerPrincipal, created.transferId(), "req-perm-get");
        assertEquals(TransferStatus.APPROVED, approved.transfer().status());

        AssetTransferDetailDto dispatched = services.transferWorkflowService().dispatchTransfer(
                custAPrincipal, created.transferId(), new DispatchTransferRequest("Handed over", approved.transfer().version()), "req-perm-disp");
        assertEquals(TransferStatus.DISPATCHED, dispatched.transfer().status());

        AssetTransferDetailDto accepted = services.transferWorkflowService().acceptTransfer(
                custBPrincipal, created.transferId(), new AcceptTransferRequest("Accepted permanently", dispatched.transfer().version()), "req-perm-acc");
        assertEquals(TransferStatus.COMPLETED, accepted.transfer().status());

        // Verify persisted DB state directly
        try (Connection conn = runtimeConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT responsible_department_id, individual_custodian_user_id, location_id, allocation_state FROM individual_asset WHERE asset_id = ?")) {
                ps.setLong(1, assetId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(deptBId, rs.getLong("responsible_department_id"));
                    assertEquals(custBPrincipal.userId(), rs.getLong("individual_custodian_user_id"));
                    assertEquals(locBId, rs.getLong("location_id"));
                    assertEquals("ALLOCATED", rs.getString("allocation_state"));
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT status, open_asset_lock_key, accepted_by_user_id, completed_by_user_id FROM asset_transfer WHERE transfer_id = ?")) {
                ps.setLong(1, created.transferId());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("COMPLETED", rs.getString("status"));
                    assertNull(rs.getObject("open_asset_lock_key"));
                    assertEquals(custBPrincipal.userId(), rs.getLong("accepted_by_user_id"));
                    assertEquals(custBPrincipal.userId(), rs.getLong("completed_by_user_id"));
                }
            }
            assertEquals(3, countRows(conn, "SELECT COUNT(*) FROM asset_transfer_approval WHERE transfer_id = ? AND approval_phase = 'INITIAL_TRANSFER'", created.transferId()));
            assertEquals(2, countRows(conn, "SELECT COUNT(*) FROM movement_and_custody_history WHERE transfer_id = ? AND event_type IN ('TRANSFER_DISPATCHED','TRANSFER_ACCEPTED')", created.transferId()));
            assertTrue(countRows(conn, "SELECT COUNT(*) FROM audit_log WHERE target_entity_type = 'ASSET_TRANSFER' AND target_entity_id = ? AND action_type = 'ASSET_TRANSFER_ACCEPTED'", String.valueOf(created.transferId())) >= 1);
        }

        // Source department supervisor no longer owns or can move this asset
        ApiException lostOwnership = assertThrows(ApiException.class, () ->
                services.inventoryMovementService().moveAssetLocation(
                        supAPrincipal, assetId, new MoveAssetLocationRequest(locB2Id, "Unauthorized move"), "req-perm-stale-sup"));
        assertEquals(403, lostOwnership.getHttpStatus());
    }

    @Test
    void temporaryReturnRestoresEligibleSourceCustodianWhileKeepingReturnAndCompletionDistinct() throws Exception {
        long assetId = registerAndAllocateLaptopToDeptA("TREST");

        AssetTransferDto created = services.transferWorkflowService().createTransfer(
                custAPrincipal,
                new CreateAssetTransferRequest(
                        assetId, TransferMode.TEMPORARY, deptBId, locBId, custBPrincipal.userId(),
                        LocalDate.now().plusDays(14), "Temporary project"),
                "req-tr-create");
        approveAllThreeParties(created.transferId(), managerPrincipal, supAPrincipal, supBPrincipal, created.version());
        AssetTransferDetailDto approved = services.transferWorkflowService().getTransferDetail(managerPrincipal, created.transferId(), "req-tr-g");
        AssetTransferDetailDto dispatched = services.transferWorkflowService().dispatchTransfer(
                custAPrincipal, created.transferId(), new DispatchTransferRequest("Go", approved.transfer().version()), "req-tr-d");
        AssetTransferDetailDto active = services.transferWorkflowService().acceptTransfer(
                custBPrincipal, created.transferId(), new AcceptTransferRequest("Here", dispatched.transfer().version()), "req-tr-a");
        assertEquals(TransferStatus.ACTIVE, active.transfer().status());

        // Step 1: physical return -> RETURNED (restores custAPrincipal while asset remains RESERVED)
        AssetTransferDetailDto returned = services.transferWorkflowService().returnTransfer(
                custBPrincipal, created.transferId(),
                new ReturnTransferRequest(locAId, AssetCondition.GOOD, "Returned in good condition", active.transfer().version()),
                "req-tr-ret");
        assertEquals(TransferStatus.RETURNED, returned.transfer().status());
        assertEquals(custAPrincipal.userId(), returned.transfer().sourceCustodianUserId());

        try (Connection conn = runtimeConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT responsible_department_id, individual_custodian_user_id, location_id, allocation_state FROM individual_asset WHERE asset_id = ?")) {
                ps.setLong(1, assetId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(deptAId, rs.getLong("responsible_department_id"));
                    assertEquals(custAPrincipal.userId(), rs.getLong("individual_custodian_user_id"));
                    assertEquals(locAId, rs.getLong("location_id"));
                    assertEquals("RESERVED", rs.getString("allocation_state"));
                }
            }
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM movement_and_custody_history WHERE transfer_id = ? AND event_type = 'TRANSFER_RETURN_RECEIVED' AND to_custodian_user_id = ?", created.transferId(), custAPrincipal.userId()));
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM audit_log WHERE target_entity_type = 'INDIVIDUAL_ASSET' AND target_entity_id = ? AND action_type = 'ASSET_CUSTODIAN_RESTORED_ON_RETURN'", String.valueOf(assetId)));
        }

        // Cannot re-return already RETURNED transfer
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.transferWorkflowService().returnTransfer(
                        supBPrincipal, created.transferId(),
                        new ReturnTransferRequest(locAId, AssetCondition.GOOD, "Dup", returned.transfer().version()),
                        "req-tr-dup-ret")).getHttpStatus());

        // Step 2: separate closure -> COMPLETED (releases RESERVED -> ALLOCATED)
        AssetTransferDetailDto closed = services.transferWorkflowService().closeTransferReturn(
                supAPrincipal, created.transferId(),
                new CloseTransferReturnRequest("Verified return", returned.transfer().version()),
                "req-tr-close");
        assertEquals(TransferStatus.COMPLETED, closed.transfer().status());

        try (Connection conn = runtimeConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT allocation_state, individual_custodian_user_id, responsible_department_id FROM individual_asset WHERE asset_id = ?")) {
                ps.setLong(1, assetId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("ALLOCATED", rs.getString("allocation_state"));
                    assertEquals(custAPrincipal.userId(), rs.getLong("individual_custodian_user_id"));
                    assertEquals(deptAId, rs.getLong("responsible_department_id"));
                }
            }
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM movement_and_custody_history WHERE transfer_id = ? AND event_type = 'TRANSFER_RETURN_CLOSED'", created.transferId()));
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM audit_log WHERE target_entity_type = 'ASSET_TRANSFER' AND target_entity_id = ? AND action_type = 'ASSET_TRANSFER_RETURN_CLOSED'", String.valueOf(created.transferId())));
        }
    }

    @Test
    void damagedTemporaryReturnAppliesReviewerHoldBlocksNewMovesAndRecordsHistoryAndAudit() throws Exception {
        long assetId = registerAndAllocateLaptopToDeptA("DMG");

        AssetTransferDto created = services.transferWorkflowService().createTransfer(
                custAPrincipal,
                new CreateAssetTransferRequest(
                        assetId, TransferMode.TEMPORARY, deptBId, locBId, custBPrincipal.userId(),
                        LocalDate.now().plusDays(10), "Loan damaged test"),
                "req-dmg-create");
        approveAllThreeParties(created.transferId(), managerPrincipal, supAPrincipal, supBPrincipal, created.version());
        AssetTransferDetailDto approved = services.transferWorkflowService().getTransferDetail(managerPrincipal, created.transferId(), "req-dmg-g");
        AssetTransferDetailDto dispatched = services.transferWorkflowService().dispatchTransfer(
                custAPrincipal, created.transferId(), new DispatchTransferRequest("Go", approved.transfer().version()), "req-dmg-d");
        AssetTransferDetailDto active = services.transferWorkflowService().acceptTransfer(
                custBPrincipal, created.transferId(), new AcceptTransferRequest("Here", dispatched.transfer().version()), "req-dmg-a");

        AssetTransferDetailDto returned = services.transferWorkflowService().returnTransfer(
                custBPrincipal, created.transferId(),
                new ReturnTransferRequest(locAId, AssetCondition.DAMAGED, "Cracked bezel on return", active.transfer().version()),
                "req-dmg-ret");
        assertEquals(TransferStatus.RETURNED, returned.transfer().status());

        String persistedHoldReason;
        try (Connection conn = runtimeConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT asset_condition, reviewer_hold_active, reviewer_hold_reason, allocation_state, "
                            + "responsible_department_id, individual_custodian_user_id FROM individual_asset WHERE asset_id = ?")) {
                ps.setLong(1, assetId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("DAMAGED", rs.getString("asset_condition"));
                    assertTrue(rs.getBoolean("reviewer_hold_active"));
                    persistedHoldReason = rs.getString("reviewer_hold_reason");
                    assertNotNull(persistedHoldReason);
                    assertTrue(persistedHoldReason.contains("Cracked bezel"));
                    assertEquals("RESERVED", rs.getString("allocation_state"));
                    assertEquals(deptAId, rs.getLong("responsible_department_id"));
                    assertEquals(custAPrincipal.userId(), rs.getLong("individual_custodian_user_id"));
                }
            }
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM movement_and_custody_history WHERE transfer_id = ? AND event_type = 'TRANSFER_RETURN_RECEIVED' AND asset_condition_at_event = 'DAMAGED'", created.transferId()));
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM audit_log WHERE target_entity_type = 'ASSET_TRANSFER' AND target_entity_id = ? AND action_type = 'ASSET_TRANSFER_RETURN_RECEIVED'", String.valueOf(created.transferId())));
        }

        // Held asset cannot undergo normal location movement before closure -> 409 CONFLICT
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.inventoryMovementService().moveAssetLocation(
                        supAPrincipal, assetId, new MoveAssetLocationRequest(locPoolId, "Try move held before close"), "req-dmg-move")).getHttpStatus());

        // Under OD-M05-07, closeTransferReturn transitions RETURNED -> COMPLETED and RESERVED -> ALLOCATED while preserving reviewer hold and restored custody
        AssetTransferDetailDto closed = services.transferWorkflowService().closeTransferReturn(
                supAPrincipal, created.transferId(),
                new CloseTransferReturnRequest("Return inspection recorded; hold retained", returned.transfer().version()),
                "req-dmg-close");
        assertEquals(TransferStatus.COMPLETED, closed.transfer().status());

        try (Connection conn = runtimeConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT allocation_state, reviewer_hold_active, reviewer_hold_reason, "
                            + "responsible_department_id, individual_custodian_user_id FROM individual_asset WHERE asset_id = ?")) {
                ps.setLong(1, assetId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("ALLOCATED", rs.getString("allocation_state"));
                    assertTrue(rs.getBoolean("reviewer_hold_active"));
                    assertEquals(persistedHoldReason, rs.getString("reviewer_hold_reason"));
                    assertEquals(deptAId, rs.getLong("responsible_department_id"));
                    assertEquals(custAPrincipal.userId(), rs.getLong("individual_custodian_user_id"));
                }
            }
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM movement_and_custody_history WHERE transfer_id = ? AND event_type = 'TRANSFER_RETURN_CLOSED'", created.transferId()));
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM audit_log WHERE target_entity_type = 'ASSET_TRANSFER' AND target_entity_id = ? AND action_type = 'ASSET_TRANSFER_RETURN_CLOSED'", String.valueOf(created.transferId())));
        }

        // Held asset remains blocked from normal movement even after transfer closure -> 409 CONFLICT
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.inventoryMovementService().moveAssetLocation(
                        supAPrincipal, assetId, new MoveAssetLocationRequest(locPoolId, "Try move held after close"), "req-dmg-move-after")).getHttpStatus());
    }

    @Test
    void approvalRejectsMissingEligibleSupervisor409AndSamePersonCrossDeptSod403OnInitialAndConversion() throws Exception {
        // 1. Missing eligible supervisor (409): deptEmptySup has ZERO supervisors
        DepartmentDto deptNoSup = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("NOSUP-S5", "No Supervisor Dept"), "req-nosup-d");
        LocationDto locNoSup = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "NoSup Building", "LOC-S5-NS", null), "req-nosup-l");
        long chairId = registerAndAllocateChairToDeptA("NOSUP");

        AssetTransferDto noSupTransfer = services.transferWorkflowService().createTransfer(
                custAPrincipal,
                new CreateAssetTransferRequest(chairId, TransferMode.PERMANENT, deptNoSup.departmentId(), locNoSup.locationId(), null, null, "Need chair"),
                "req-nosup-create");
        ApiException missingSupEx = assertThrows(ApiException.class, () ->
                services.transferWorkflowService().approveTransfer(
                        managerPrincipal, noSupTransfer.transferId(),
                        new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Approve attempt", noSupTransfer.version()),
                        "req-nosup-app"));
        assertEquals(409, missingSupEx.getHttpStatus());

        try (Connection conn = runtimeConnection()) {
            assertEquals(0, countRows(conn, "SELECT COUNT(*) FROM asset_transfer_approval WHERE transfer_id = ?", noSupTransfer.transferId()));
            try (PreparedStatement ps = conn.prepareStatement("SELECT status FROM asset_transfer WHERE transfer_id = ?")) {
                ps.setLong(1, noSupTransfer.transferId());
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("REQUESTED", rs.getString("status"));
                }
            }
        }
        services.transferWorkflowService().cancelTransfer(
                managerPrincipal, noSupTransfer.transferId(),
                new CancelTransferRequest("Cleanup no-sup", noSupTransfer.version()), "req-nosup-cancel");

        // 2. Cross-department same-person SoD (403) on BOTH initial approvals and conversion approvals
        AuthenticatedPrincipal dualSup = toPrincipal(services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5-DUALSUP", "s5dualsup", "s5dualsup@dbu.edu.et", "Dual Supervisor",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(deptAId, deptBId), null),
                "req-dualsup-user"));

        AssetTransferDto tSod = services.transferWorkflowService().createTransfer(
                managerPrincipal,
                new CreateAssetTransferRequest(chairId, TransferMode.TEMPORARY, deptBId, locBId, null, LocalDate.now().plusDays(15), "Test SoD"),
                "req-tsod-c");
        AssetTransferDetailDto afterSend = services.transferWorkflowService().approveTransfer(
                dualSup, tSod.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "Send side", tSod.version()),
                "req-tsod-send");
        // Same person attempts RECEIVING_DEPARTMENT -> 403 FORBIDDEN, zero second row committed
        assertEquals(403, assertThrows(ApiException.class, () ->
                services.transferWorkflowService().approveTransfer(
                        dualSup, tSod.transferId(),
                        new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "Self recv", afterSend.transfer().version()),
                        "req-tsod-recv-fail")).getHttpStatus());
        try (Connection conn = runtimeConnection()) {
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM asset_transfer_approval WHERE transfer_id = ? AND approval_phase = 'INITIAL_TRANSFER'", tSod.transferId()));
        }

        // Distinct supervisors complete initial approvals; requester cannot self-approve as ASSET_MANAGER
        AssetTransferDetailDto afterRecv = services.transferWorkflowService().approveTransfer(
                supBPrincipal, tSod.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "Recv B", afterSend.transfer().version()), "req-tsod-rb");
        assertEquals(403, assertThrows(ApiException.class, () ->
                services.transferWorkflowService().approveTransfer(
                        managerPrincipal, tSod.transferId(),
                        new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Mgr self", afterRecv.transfer().version()), "req-tsod-mgr-self")).getHttpStatus());
        AuthenticatedPrincipal mgr2 = toPrincipal(services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5-MGR2", "s5mgr2", "s5mgr2@dbu.edu.et", "Manager Two",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), InventoryScopeDto.institutionWide()),
                "req-s5-mgr2"));
        AssetTransferDetailDto approved = services.transferWorkflowService().approveTransfer(
                mgr2, tSod.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Mgr2 ok", afterRecv.transfer().version()), "req-tsod-mgr2");
        assertEquals(TransferStatus.APPROVED, approved.transfer().status());
    }

    @Test
    void approvalRejectsSamePersonCrossDeptSodOnConversionAsWell() throws Exception {
        long chairId = registerAndAllocateChairToDeptA("CONVSOD");
        AuthenticatedPrincipal dualSup = toPrincipal(services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5-DUAL2", "s5dual2", "s5dual2@dbu.edu.et", "Dual Sup 2",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(deptAId, deptBId), null),
                "req-dual2-user"));

        AssetTransferDto created = services.transferWorkflowService().createTransfer(
                custAPrincipal,
                new CreateAssetTransferRequest(chairId, TransferMode.TEMPORARY, deptBId, locBId, null, LocalDate.now().plusDays(20), "Conv SoD"),
                "req-csod-c");
        approveAllThreeParties(created.transferId(), managerPrincipal, supAPrincipal, supBPrincipal, created.version());
        AssetTransferDetailDto approved = services.transferWorkflowService().getTransferDetail(managerPrincipal, created.transferId(), "req-csod-g");
        AssetTransferDetailDto disp = services.transferWorkflowService().dispatchTransfer(
                supAPrincipal, created.transferId(), new DispatchTransferRequest("Go", approved.transfer().version()), "req-csod-d");
        AssetTransferDetailDto active = services.transferWorkflowService().acceptTransfer(
                supBPrincipal, created.transferId(), new AcceptTransferRequest("Here", disp.transfer().version()), "req-csod-a");

        AssetTransferDetailDto convReq = services.transferWorkflowService().requestConversion(
                supBPrincipal, created.transferId(), new ConvertTransferRequest("Make permanent", active.transfer().version()), "req-csod-conv");
        services.transferWorkflowService().decideConversion(
                dualSup, created.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "Send conv", convReq.transfer().version()),
                "req-csod-s1");

        assertEquals(403, assertThrows(ApiException.class, () ->
                services.transferWorkflowService().decideConversion(
                        dualSup, created.transferId(),
                        new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "Self recv conv", convReq.transfer().version()),
                        "req-csod-s2")).getHttpStatus());
        try (Connection conn = runtimeConnection()) {
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM asset_transfer_approval WHERE transfer_id = ? AND approval_phase = 'PERMANENT_CONVERSION'", created.transferId()));
        }
    }

    // --- 3.B & Bulk Atomicity ---

    @Test
    void quantityStockAllocationLocationMoveTransferReturnAnd30ItemBulkRollbackMaintainProjectionIntegrity() throws Exception {
        // 30-item bulk allocation + 1 ineligible item -> atomic rollback < 10s, then 30 valid + duplicate batchCode 409
        List<RegisterIndividualAssetItemRequest> regItems = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            regItems.add(new RegisterIndividualAssetItemRequest(
                    nextTag("BLK30-" + i), "SN-B30-" + i, locPoolId, AssetCondition.NEW));
        }
        RegisterIndividualAssetsResponse bulkReg = services.inventoryRegistrationService().registerIndividualAssets(
                managerPrincipal, new RegisterIndividualAssetsRequest(acqId, chairLineId, chairTypeId, regItems), "req-blk30-reg");
        List<Long> valid30 = bulkReg.assets().stream().map(a -> a.assetId()).toList();
        long brokenId = valid30.get(29);
        services.transactionManager().executeVoid(conn ->
                services.inventoryAssetLifecycleGateway().updateAssetState(
                        conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                brokenId, OperationalState.UNDER_MAINTENANCE, AssetCondition.FAIR,
                                AllocationState.UNALLOCATED, false, null, null, null, locPoolId,
                                et.edu.dbu.iams.contracts.VerificationState.PENDING, null, null,
                                managerPrincipal.userId(), fixedClock.instant())));

        long t0 = System.nanoTime();
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.allocationService().allocateIndividualAssets(
                        managerPrincipal,
                        new AllocateIndividualAssetsRequest("BATCH-FAIL-30", deptAId, locAId, null, "Lab 30 fail", valid30),
                        "req-blk30-fail")).getHttpStatus());
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        assertTrue(elapsedMs < 10_000, "Atomic 30-item rollback took too long: " + elapsedMs + "ms");

        try (Connection conn = runtimeConnection()) {
            assertEquals(0, countRows(conn, "SELECT COUNT(*) FROM bulk_allocation_batch WHERE batch_code = ?", "BATCH-FAIL-30"));
            assertEquals(AllocationState.UNALLOCATED,
                    new IndividualAssetRepository().findById(conn, valid30.get(0)).orElseThrow().allocationState());
        }

        services.transactionManager().executeVoid(conn ->
                services.inventoryAssetLifecycleGateway().updateAssetState(
                        conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                brokenId, OperationalState.IN_SERVICE, AssetCondition.NEW,
                                AllocationState.UNALLOCATED, false, null, null, null, locPoolId,
                                et.edu.dbu.iams.contracts.VerificationState.PENDING, null, null,
                                managerPrincipal.userId(), fixedClock.instant())));
        AllocateIndividualAssetsResponse ok30 = services.allocationService().allocateIndividualAssets(
                managerPrincipal,
                new AllocateIndividualAssetsRequest("BATCH-OK-30", deptAId, locAId, null, "Lab 30 ok", valid30),
                "req-blk30-ok");
        assertEquals(30, ok30.allocatedAssets().size());
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.allocationService().allocateIndividualAssets(
                        managerPrincipal,
                        new AllocateIndividualAssetsRequest("BATCH-OK-30", deptAId, locAId, null, "Dup", valid30),
                        "req-blk30-dup")).getHttpStatus());

        // Quantity stock split-phase lifecycle in isolated stock locations/bucket so test ordering is independent:
        // Pool (400) -> Allocate 100 to Dept A (locStkA) -> Location-move 40 to locStkA2 -> Transfer 30 Dept A(locStkA)->Dept B(locStkB) -> Return 20 Dept B->Pool
        long locStkA = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Stock Lab A1", "LOC-S5-SA1", null), "req-stkloc-a1").locationId();
        long locStkA2 = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Stock Lab A2", "LOC-S5-SA2", null), "req-stkloc-a2").locationId();
        long locStkB = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Stock Lab B", "LOC-S5-SB", null), "req-stkloc-b").locationId();
        long isoPaperTypeId = services.assetTypeService().createAssetType(
                managerPrincipal,
                new CreateAssetTypeRequest(catId, "PAP-ISO", "Isolated Paper", null, null, null,
                        InventoryMode.QUANTITY_TRACKED, false, false),
                "req-iso-ptype").assetTypeId();
        AcquisitionDetailDto isoAcq = services.acquisitionService().createAcquisition(
                managerPrincipal,
                new CreateAcquisitionRequest(null, AcquisitionType.PURCHASE, LocalDate.of(2026, 12, 1), "Supplier", null,
                        List.of(new CreateAcquisitionLineRequest(isoPaperTypeId, new BigDecimal("500"), "ETB", 400, 0, null, null, null, null, "Iso Paper"))),
                "req-iso-acq");
        long isoLineId = isoAcq.lines().get(0).acquisitionLineId();
        services.acquisitionService().recordDelivery(managerPrincipal, isoAcq.acquisitionId(), isoLineId,
                new RecordDeliveryRequest(LocalDate.of(2026, 12, 2), 400, "DN-ISO-1", "Iso Paper"), "req-iso-deliv");
        long isoPoolBucketId = services.inventoryRegistrationService().recordStockReceipt(
                managerPrincipal, new RecordStockReceiptRequest(isoAcq.acquisitionId(), isoLineId, isoPaperTypeId, locPoolId, 400), "req-iso-rec")
                .bucket().bucketId();

        AllocateStockResponse allocStock = services.allocationService().allocateQuantityStock(
                managerPrincipal,
                new AllocateStockRequest("STK-BAT-01", isoPoolBucketId, deptAId, locStkA, 100, "Initial dept stock"),
                "req-stk-alloc");
        long deptABucket1 = allocStock.movement().destinationBucket().bucketId();
        assertEquals(allocStock.batch().batchId(), allocStock.movement().sourceLedgerEntry().bulkAllocationBatchId());
        assertEquals(allocStock.batch().batchId(), allocStock.movement().destinationLedgerEntry().bulkAllocationBatchId());

        PairedStockMovementResponse movedLoc = services.inventoryMovementService().moveStockLocation(
                managerPrincipal, deptABucket1, new MoveStockLocationRequest(locStkA2, 40, "Move shelf"), "req-stk-loc");
        long deptABucket2 = movedLoc.destinationBucket().bucketId();
        assertEquals(deptAId, movedLoc.destinationBucket().responsibleDepartmentId());
        assertEquals(60, movedLoc.sourceBucket().onHandQuantity());
        assertEquals(40, movedLoc.destinationBucket().onHandQuantity());

        PairedStockMovementResponse xfer = services.inventoryMovementService().transferStock(
                managerPrincipal, new StockTransferRequest(deptABucket1, deptBId, locStkB, 30, "Transfer paper to EE"), "req-stk-xfer");
        long deptBBucket = xfer.destinationBucket().bucketId();
        assertEquals(deptBId, xfer.destinationBucket().responsibleDepartmentId());
        assertEquals(30, xfer.sourceBucket().onHandQuantity());
        assertEquals(30, xfer.destinationBucket().onHandQuantity());

        PairedStockMovementResponse ret = services.inventoryMovementService().returnStockToCentralPool(
                managerPrincipal, new StockReturnRequest(deptBBucket, locPoolId, 20, "Return surplus"), "req-stk-ret");
        assertEquals(10, ret.sourceBucket().onHandQuantity());
        assertEquals(320, ret.destinationBucket().onHandQuantity());

        // Over-reserved failure (409) leaves zero ledger writes
        services.transactionManager().executeVoid(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE quantity_stock_bucket SET reserved_quantity = 10 WHERE bucket_id = ?")) {
                ps.setLong(1, deptBBucket);
                ps.executeUpdate();
            }
        });
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.inventoryMovementService().returnStockToCentralPool(
                        managerPrincipal, new StockReturnRequest(deptBBucket, locPoolId, 5, "Over reserved"), "req-stk-resv-fail")).getHttpStatus());

        try (Connection conn = runtimeConnection()) {
            // Verify zero asset_transfer rows created for stock operations
            assertEquals(0, countRows(conn, "SELECT COUNT(*) FROM asset_transfer WHERE request_reason IN ('Transfer paper to EE','Return surplus')"));
            // Reconcile every bucket projection against SUM(quantity_delta) in ledger
            for (long bId : List.of(isoPoolBucketId, deptABucket1, deptABucket2, deptBBucket)) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT qsb.on_hand_quantity, COALESCE(SUM(qsl.quantity_delta), 0) AS s "
                                + "FROM quantity_stock_bucket qsb LEFT JOIN quantity_stock_ledger qsl ON qsl.bucket_id = qsb.bucket_id "
                                + "WHERE qsb.bucket_id = ? GROUP BY qsb.bucket_id, qsb.on_hand_quantity")) {
                    ps.setLong(1, bId);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                        assertEquals(rs.getInt("on_hand_quantity"), rs.getInt("s"));
                    }
                }
            }
            assertTrue(countRows(conn, "SELECT COUNT(*) FROM audit_log WHERE action_type IN ('STOCK_ALLOCATED_FROM_CENTRAL_POOL','STOCK_LOCATION_MOVED','STOCK_TRANSFERRED','STOCK_RETURNED')") >= 4);
        }
    }

    // --- 3.C: Forced Transaction Rollback Across M00/M04/M05 Tables ---

    @Test
    void forcedAuditFailureRollsBackM05WorkflowHistoryM04AssetAndSplitPhaseStockLedger() throws Exception {
        AtomicBoolean failAudit = new AtomicBoolean(false);
        AuditWriter failingAudit = (conn, event) -> {
            if (failAudit.get()) {
                throw new AuditWriteException("Injected post-ledger/post-history audit failure");
            }
            services.auditWriter().append(conn, event);
        };

        AllocationService localAlloc = new AllocationService(
                services.transactionManager(), new M05CodeSequenceRepository(), new BulkAllocationRepository(),
                new MovementHistoryRepository(), new IndividualAssetRepository(), new QuantityStockRepository(),
                services.inventoryAssetLifecycleGateway(), services.stockLedgerGateway(),
                new UserRoleRepository(), new UserMembershipRepository(), services.authorizationService(),
                failingAudit, fixedClock, runtimeConfig.institutionalTimezone());

        TransferWorkflowService localTransfer = new TransferWorkflowService(
                services.transactionManager(), new M05CodeSequenceRepository(), new AssetTransferRepository(),
                new MovementHistoryRepository(), services.inventoryAssetLifecycleGateway(),
                new UserRoleRepository(), new UserMembershipRepository(), services.authorizationService(),
                failingAudit, fixedClock, runtimeConfig.institutionalTimezone());

        // Scenario 1: Individual asset transfer creation rolls back asset RESERVED state, transfer row, history/audit
        long chairId = registerAndAllocateChairToDeptA("RBXFER");
        int poolBefore;
        long transfersBefore;
        try (Connection conn = runtimeConnection()) {
            poolBefore = new QuantityStockRepository().findBucketRecordById(conn, centralPaperBucketId).orElseThrow().onHandQuantity();
            transfersBefore = countRows(conn, "SELECT COUNT(*) FROM asset_transfer");
        }

        failAudit.set(true);
        assertThrows(RuntimeException.class, () ->
                localTransfer.createTransfer(
                        supAPrincipal,
                        new CreateAssetTransferRequest(chairId, TransferMode.PERMANENT, deptBId, locBId, null, null, "Rollback xfer"),
                        "req-rb-xfer"));

        // Scenario 2: Split-phase stock allocation rolls back Level 14 batch header, m05_code_sequence, Level 15 ledger, bucket balance, & audit
        assertThrows(RuntimeException.class, () ->
                localAlloc.allocateQuantityStock(
                        managerPrincipal,
                        new AllocateStockRequest("BAT-RB-STK", centralPaperBucketId, deptCId, locBId, 15, "Rollback stock"),
                        "req-rb-stk"));
        failAudit.set(false);

        try (Connection conn = runtimeConnection()) {
            IndividualAssetRecord assetAfter = new IndividualAssetRepository().findById(conn, chairId).orElseThrow();
            assertEquals(AllocationState.ALLOCATED, assetAfter.allocationState());
            assertEquals(transfersBefore, countRows(conn, "SELECT COUNT(*) FROM asset_transfer"));
            assertEquals(0, countRows(conn, "SELECT COUNT(*) FROM bulk_allocation_batch WHERE batch_code = ?", "BAT-RB-STK"));
            assertEquals(0, countRows(conn, "SELECT COUNT(*) FROM quantity_stock_ledger WHERE request_id = ?", "req-rb-stk"));
            assertEquals(0, countRows(conn, "SELECT COUNT(*) FROM audit_log WHERE request_id IN ('req-rb-xfer','req-rb-stk')"));
            assertEquals(poolBefore, new QuantityStockRepository().findBucketRecordById(conn, centralPaperBucketId).orElseThrow().onHandQuantity());
        }
    }

    // --- 3.D: Deterministic Concurrency & Lock-Order Verification ---

    @Test
    void dispatchVsDestinationCustodianDeactivationSerializesDeterministicallyBothLockOrders() throws Exception {
        // Order A: Dispatch acquires Level-2 user lock first and pauses BEFORE Level 14; M01 deactivation waits on Level 2, dispatch commits DISPATCHED, M01 wakes up and fails 409!
        long asset1 = registerAndAllocateLaptopToDeptA("D1A");
        AuthenticatedPrincipal custD1A = createCustodian("D1A", deptBId);
        AssetTransferDto t1 = services.transferWorkflowService().createTransfer(
                custAPrincipal,
                new CreateAssetTransferRequest(asset1, TransferMode.PERMANENT, deptBId, locBId, custD1A.userId(), null, "Race D1A"),
                "req-d1a-c");
        approveAllThreeParties(t1.transferId(), managerPrincipal, supAPrincipal, supBPrincipal, t1.version());
        long approvedVer = services.transferWorkflowService().getTransferDetail(managerPrincipal, t1.transferId(), "req-d1a-g").transfer().version();

        CountDownLatch dispatchHoldsLevel2Lock = new CountDownLatch(1);
        CountDownLatch releaseDispatchCommit = new CountDownLatch(1);
        CountDownLatch deactEntered = new CountDownLatch(1);
        InventoryAssetLifecycleGateway pausingGateway = new InventoryAssetLifecycleGateway() {
            private final InventoryAssetLifecycleGateway delegate = services.inventoryAssetLifecycleGateway();

            @Override
            public List<IndividualAssetRecord> lockAssetsForUpdate(Connection c, List<Long> a) {
                return delegate.lockAssetsForUpdate(c, a);
            }

            @Override
            public List<IndividualAssetRecord> lockActiveLocationsAndAssetsForUpdate(Connection c, List<Long> l, List<Long> a) {
                return delegate.lockActiveLocationsAndAssetsForUpdate(c, l, a);
            }

            @Override
            public List<IndividualAssetRecord> lockDependenciesAndAssetsForUpdate(Connection c, AssetLockRequest r) {
                return delegate.lockDependenciesAndAssetsForUpdate(c, r);
            }

            @Override
            public TypedAssetLockResult lockDependenciesAndTypesForUpdate(Connection c, TypedAssetLockRequest r) {
                TypedAssetLockResult result = delegate.lockDependenciesAndTypesForUpdate(c, r);
                dispatchHoldsLevel2Lock.countDown();
                try {
                    assertTrue(releaseDispatchCommit.await(15, TimeUnit.SECONDS));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return result;
            }

            @Override
            public IndividualAssetRecord updateAssetState(Connection c, AssetStateMutation m) {
                return delegate.updateAssetState(c, m);
            }
        };

        TransferWorkflowService pausingDispatchService = new TransferWorkflowService(
                services.transactionManager(), new M05CodeSequenceRepository(), new AssetTransferRepository(),
                new MovementHistoryRepository(), pausingGateway,
                new UserRoleRepository(), new UserMembershipRepository(),
                services.authorizationService(), services.auditWriter(), fixedClock, runtimeConfig.institutionalTimezone());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<AssetTransferDetailDto> dispFuture = pool.submit(() ->
                    pausingDispatchService.dispatchTransfer(
                            supAPrincipal, t1.transferId(), new DispatchTransferRequest("Paused disp", approvedVer), "req-d1a-disp"));
            assertTrue(dispatchHoldsLevel2Lock.await(10, TimeUnit.SECONDS));

            Future<ApiException> deactFuture = pool.submit(() -> {
                deactEntered.countDown();
                return assertThrows(ApiException.class, () ->
                        services.accountLifecycleService().deactivateUser(
                                adminPrincipal, custD1A.userId(), "Concurrent deact", "req-d1a-deact"));
            });

            assertTrue(deactEntered.await(10, TimeUnit.SECONDS));
            // Prove deactivateUser blocks on MySQL Level-2 lock while dispatch pauses, then release dispatch cleanly
            Thread.sleep(100);
            assertFalse(deactFuture.isDone(), "deactivateUser must block on Level-2 user_account lock held by dispatch");
            releaseDispatchCommit.countDown();

            AssetTransferDetailDto committed = dispFuture.get(15, TimeUnit.SECONDS);
            ApiException deactEx = deactFuture.get(15, TimeUnit.SECONDS);
            assertEquals(TransferStatus.DISPATCHED, committed.transfer().status());
            assertEquals(409, deactEx.getHttpStatus());
            assertEquals(AccountStatus.ACTIVE, loadUserStatus(custD1A.userId()));
        } finally {
            pool.shutdownNow();
        }

        // Order B: Deactivation commits first -> Dispatch fails 409, transfer remains APPROVED
        long asset2 = registerAndAllocateLaptopToDeptA("D1B");
        AuthenticatedPrincipal custD1B = createCustodian("D1B", deptBId);
        AssetTransferDto t2 = services.transferWorkflowService().createTransfer(
                custAPrincipal,
                new CreateAssetTransferRequest(asset2, TransferMode.PERMANENT, deptBId, locBId, custD1B.userId(), null, "Race D1B"),
                "req-d1b-c");
        approveAllThreeParties(t2.transferId(), managerPrincipal, supAPrincipal, supBPrincipal, t2.version());
        long ver2 = services.transferWorkflowService().getTransferDetail(managerPrincipal, t2.transferId(), "req-d1b-g").transfer().version();

        services.accountLifecycleService().deactivateUser(adminPrincipal, custD1B.userId(), "Deact wins", "req-d1b-deact");
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.transferWorkflowService().dispatchTransfer(
                        supAPrincipal, t2.transferId(), new DispatchTransferRequest("Stale disp", ver2), "req-d1b-disp")).getHttpStatus());
        assertEquals(TransferStatus.APPROVED, services.transferWorkflowService().getTransferDetail(managerPrincipal, t2.transferId(), "req-d1b-chk").transfer().status());
    }

    @Test
    void membershipRemovalVsCustodyAndTransferSerializesSafely() throws Exception {
        long assetId = registerAndAllocateLaptopToDeptA("MEMRACE");
        AuthenticatedPrincipal cust = createCustodian("MEMR", Set.of(deptAId, deptBId));

        services.inventoryMovementService().assignOrUpdateCustodian(
                supAPrincipal, assetId, new AssignAssetCustodianRequest(cust.userId(), "Assign dual cust"), "req-mr-assign");

        // Active custodian holding allocated asset in deptA blocks deptA membership removal -> 409 CONFLICT
        assertEquals(409, assertThrows(ApiException.class, () ->
                services.userAccountService().replaceDepartments(
                        adminPrincipal, cust.userId(), new UpdateDepartmentsRequest(Set.of(deptBId), "Remove A"), "req-mr-rem-a")).getHttpStatus());

        // Racing replaceDepartments(deptA only) vs assignOrUpdateCustodian(replace back to custA) serializes without invalid custodian assignment
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Throwable> f1 = pool.submit(runCapturing(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                services.userAccountService().replaceDepartments(
                        adminPrincipal, cust.userId(), new UpdateDepartmentsRequest(Set.of(deptBId), "Concurrent drop A"), "req-mr-race1");
                return null;
            }));
            Future<Throwable> f2 = pool.submit(runCapturing(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                services.inventoryMovementService().assignOrUpdateCustodian(
                        supAPrincipal, assetId, new AssignAssetCustodianRequest(custAPrincipal.userId(), "Reassign A"), "req-mr-race2");
                return null;
            }));
            f1.get(15, TimeUnit.SECONDS);
            f2.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        // Invariant: whatever custodian is stored MUST still have active membership in the asset's responsible department
        try (Connection conn = runtimeConnection()) {
            IndividualAssetRecord rec = new IndividualAssetRepository().findById(conn, assetId).orElseThrow();
            assertNotNull(rec.individualCustodianUserId());
            assertTrue(new UserMembershipRepository().findActiveDepartmentIds(conn, rec.individualCustodianUserId())
                    .contains(rec.responsibleDepartmentId()));
        }
    }

    @Test
    void concurrentStockTransfersSerializeSharedBucketsWithoutLostUpdatesOrDrift() throws Exception {
        long srcBucket = services.allocationService().allocateQuantityStock(
                managerPrincipal, new AllocateStockRequest(null, centralPaperBucketId, deptAId, locAId, 30, "Race pool"),
                "req-stkrace-init").movement().destinationBucket().bucketId();

        int threads = 4;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<Boolean>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    try {
                        services.inventoryMovementService().transferStock(
                                managerPrincipal,
                                new StockTransferRequest(srcBucket, deptBId, locB2Id, 10, "Concurrent xfer " + idx),
                                "req-stkrace-" + idx);
                        return true;
                    } catch (ApiException ex) {
                        if (ex.getHttpStatus() == 409) {
                            return false;
                        }
                        throw ex;
                    }
                }));
            }
            int successes = 0;
            for (Future<Boolean> f : futures) {
                if (f.get(15, TimeUnit.SECONDS)) {
                    successes++;
                }
            }
            assertEquals(3, successes);
        } finally {
            pool.shutdownNow();
        }

        try (Connection conn = runtimeConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT on_hand_quantity FROM quantity_stock_bucket WHERE bucket_id = ?")) {
                ps.setLong(1, srcBucket);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1));
                }
            }
            assertEquals(6, countRows(conn, "SELECT COUNT(*) FROM quantity_stock_ledger WHERE request_id LIKE 'req-stkrace-%' AND request_id <> 'req-stkrace-init'"));
        }
    }

    @Test
    void concurrentApprovalAndVersionRacesCommitOnlyOneValidTransition() throws Exception {
        long chairId = registerAndAllocateChairToDeptA("VERRACE");
        AssetTransferDto t = services.transferWorkflowService().createTransfer(
                custAPrincipal,
                new CreateAssetTransferRequest(chairId, TransferMode.PERMANENT, deptBId, locBId, null, null, "Ver race"),
                "req-vr-c");

        // Race two ASSET_MANAGER approval attempts at version 0
        AuthenticatedPrincipal mgr2 = toPrincipal(services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5-MGRV", "s5mgrv", "s5mgrv@dbu.edu.et", "Manager Ver",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), InventoryScopeDto.institutionWide()),
                "req-vr-mgr2"));

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> f1 = pool.submit(raceVersionOp(barrier, () ->
                    services.transferWorkflowService().approveTransfer(
                            managerPrincipal, t.transferId(),
                            new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "M1", t.version()), "req-vr-m1")));
            Future<Boolean> f2 = pool.submit(raceVersionOp(barrier, () ->
                    services.transferWorkflowService().approveTransfer(
                            mgr2, t.transferId(),
                            new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "M2", t.version()), "req-vr-m2")));
            int wins = (f1.get(15, TimeUnit.SECONDS) ? 1 : 0) + (f2.get(15, TimeUnit.SECONDS) ? 1 : 0);
            assertEquals(1, wins);
        } finally {
            pool.shutdownNow();
        }

        // Complete approvals then race cancel vs dispatch at same APPROVED version
        services.transferWorkflowService().approveTransfer(
                supAPrincipal, t.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "SA", t.version()), "req-vr-sa");
        AssetTransferDetailDto approved = services.transferWorkflowService().approveTransfer(
                supBPrincipal, t.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "SB", t.version()), "req-vr-sb");
        long appVer = approved.transfer().version();

        CyclicBarrier barrier2 = new CyclicBarrier(2);
        ExecutorService pool2 = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> cancelWins = pool2.submit(raceVersionOp(barrier2, () ->
                    services.transferWorkflowService().cancelTransfer(
                            supAPrincipal, t.transferId(), new CancelTransferRequest("Cancel", appVer), "req-vr-cancel")));
            Future<Boolean> dispWins = pool2.submit(raceVersionOp(barrier2, () ->
                    services.transferWorkflowService().dispatchTransfer(
                            managerPrincipal, t.transferId(), new DispatchTransferRequest("Dispatch", appVer), "req-vr-disp")));
            int wins = (cancelWins.get(15, TimeUnit.SECONDS) ? 1 : 0) + (dispWins.get(15, TimeUnit.SECONDS) ? 1 : 0);
            assertEquals(1, wins);
        } finally {
            pool2.shutdownNow();
        }

        try (Connection conn = runtimeConnection()) {
            assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM asset_transfer_approval WHERE transfer_id = ? AND required_party = 'ASSET_MANAGER'", t.transferId()));
        }
    }

    @Test
    void overlappingMultiDependencyAllocationsInReversedAssetOrderCompleteDeadlockFree() throws Exception {
        RegisterIndividualAssetsResponse reg = services.inventoryRegistrationService().registerIndividualAssets(
                managerPrincipal,
                new RegisterIndividualAssetsRequest(acqId, chairLineId, chairTypeId, List.of(
                        new RegisterIndividualAssetItemRequest(nextTag("REV-A"), "SN-REVA", locPoolId, AssetCondition.NEW),
                        new RegisterIndividualAssetItemRequest(nextTag("REV-B"), "SN-REVB", locPoolId, AssetCondition.NEW)
                )),
                "req-rev-reg");
        long aId = reg.assets().get(0).assetId();
        long bId = reg.assets().get(1).assetId();

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> forward = pool.submit(raceVersionOp(barrier, () ->
                    services.allocationService().allocateIndividualAssets(
                            managerPrincipal,
                            new AllocateIndividualAssetsRequest(null, deptAId, locAId, null, "Forward", List.of(aId, bId)),
                            "req-rev-fwd")));
            Future<Boolean> reverse = pool.submit(raceVersionOp(barrier, () ->
                    services.allocationService().allocateIndividualAssets(
                            managerPrincipal,
                            new AllocateIndividualAssetsRequest(null, deptBId, locBId, null, "Reverse", List.of(bId, aId)),
                            "req-rev-back")));
            int wins = (forward.get(15, TimeUnit.SECONDS) ? 1 : 0) + (reverse.get(15, TimeUnit.SECONDS) ? 1 : 0);
            assertEquals(1, wins);
        } finally {
            pool.shutdownNow();
        }
    }

    // --- Test Fixture & DB Inspection Helpers ---

    private static long registerAndAllocateLaptopToDeptA(String prefix) {
        String tag = nextTag("LAP-" + prefix);
        long assetId = services.inventoryRegistrationService().registerIndividualAssets(
                managerPrincipal,
                new RegisterIndividualAssetsRequest(acqId, laptopLineId, laptopTypeId,
                        List.of(new RegisterIndividualAssetItemRequest(tag, "SN-" + tag, locPoolId, AssetCondition.NEW))),
                "req-reg-" + prefix).assets().get(0).assetId();
        services.allocationService().allocateIndividualAssets(
                managerPrincipal,
                new AllocateIndividualAssetsRequest(null, deptAId, locAId, custAPrincipal.userId(), "Init alloc " + prefix, List.of(assetId)),
                "req-alloc-" + prefix);
        return assetId;
    }

    private static long registerAndAllocateChairToDeptA(String prefix) {
        String tag = nextTag("CHR-" + prefix);
        long assetId = services.inventoryRegistrationService().registerIndividualAssets(
                managerPrincipal,
                new RegisterIndividualAssetsRequest(acqId, chairLineId, chairTypeId,
                        List.of(new RegisterIndividualAssetItemRequest(tag, "SN-" + tag, locPoolId, AssetCondition.NEW))),
                "req-creg-" + prefix).assets().get(0).assetId();
        services.allocationService().allocateIndividualAssets(
                managerPrincipal,
                new AllocateIndividualAssetsRequest(null, deptAId, locAId, null, "Init chair " + prefix, List.of(assetId)),
                "req-calloc-" + prefix);
        return assetId;
    }

    private static AuthenticatedPrincipal createCustodian(String suffix, long deptId) {
        return createCustodian(suffix, Set.of(deptId));
    }

    private static AuthenticatedPrincipal createCustodian(String suffix, Set<Long> depts) {
        String code = suffix.toLowerCase();
        UserSummaryDto user = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5-" + suffix, "s5" + code, "s5" + code + "@dbu.edu.et", "Custodian " + suffix,
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_CUSTODIAN), depts, null),
                "req-cust-" + suffix);
        return toPrincipal(user);
    }

    private static void approveAllThreeParties(
            long transferId,
            AuthenticatedPrincipal mgr,
            AuthenticatedPrincipal supSend,
            AuthenticatedPrincipal supRecv,
            long version
    ) {
        long ver = services.transferWorkflowService().approveTransfer(
                mgr, transferId,
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Mgr ok", version),
                "req-a-mgr-" + transferId).transfer().version();
        ver = services.transferWorkflowService().approveTransfer(
                supSend, transferId,
                new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "Send ok", ver),
                "req-a-send-" + transferId).transfer().version();
        services.transferWorkflowService().approveTransfer(
                supRecv, transferId,
                new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "Recv ok", ver),
                "req-a-recv-" + transferId);
    }

    private static Callable<Boolean> raceVersionOp(CyclicBarrier barrier, Callable<Object> action) {
        return () -> {
            barrier.await(10, TimeUnit.SECONDS);
            try {
                action.call();
                return true;
            } catch (ApiException ex) {
                if (ex.getHttpStatus() == 409) {
                    return false;
                }
                throw ex;
            }
        };
    }

    private static Callable<Throwable> runCapturing(Callable<Void> action) {
        return () -> {
            try {
                action.call();
                return null;
            } catch (Throwable ex) {
                return ex;
            }
        };
    }

    private static Connection runtimeConnection() throws SQLException {
        return runtimeDbManager.getDataSource().getConnection();
    }

    private static AccountStatus loadUserStatus(long userId) throws SQLException {
        try (Connection conn = runtimeConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT account_status FROM user_account WHERE user_id = ?")) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                return AccountStatus.valueOf(rs.getString(1));
            }
        }
    }

    private static long countRows(Connection conn, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                return rs.getLong(1);
            }
        }
    }

    private static String nextTag(String prefix) {
        return prefix + "-" + TAG_SEQ.incrementAndGet();
    }

    private static AuthenticatedPrincipal toPrincipal(UserSummaryDto user) {
        return new AuthenticatedPrincipal(
                0L, user.userId(), user.institutionalPersonId(), user.institutionalPersonId().toUpperCase(),
                user.username(), user.displayName(), user.authVersion(), user.roles(), user.affiliations(),
                user.departmentIds(), user.inventoryScope(),
                RolePermissionCatalog.capabilitiesForRoles(user.roles()), 30);
    }

    private static void dropAllTestTables(Statement stmt) throws SQLException {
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
