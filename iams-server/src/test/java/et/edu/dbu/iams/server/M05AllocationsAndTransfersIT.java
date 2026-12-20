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
import et.edu.dbu.iams.contracts.AssetTransferListResponse;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.AssignAssetCustodianRequest;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.CancelTransferRequest;
import et.edu.dbu.iams.contracts.CloseTransferReturnRequest;
import et.edu.dbu.iams.contracts.ConvertTransferRequest;
import et.edu.dbu.iams.contracts.ConversionStatus;
import et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.CreateAssetTransferRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.DeactivateUserResponse;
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
import et.edu.dbu.iams.server.auth.PasswordHasher;
import et.edu.dbu.iams.server.auth.PasswordPolicyValidator;
import et.edu.dbu.iams.server.auth.SessionRepository;
import et.edu.dbu.iams.server.auth.SessionService;
import et.edu.dbu.iams.server.auth.SessionTokenGenerator;
import et.edu.dbu.iams.server.authorization.RolePermissionCatalog;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.MigrationRunner;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.ActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.DeactivationTransferGuard;
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
import et.edu.dbu.iams.server.inventory.IndividualAssetRepository;
import et.edu.dbu.iams.server.inventory.JdbcActiveCustodyQuery;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.movement.AllocationService;
import et.edu.dbu.iams.server.movement.AssetTransferRepository;
import et.edu.dbu.iams.server.movement.BulkAllocationRepository;
import et.edu.dbu.iams.server.movement.InventoryMovementService;
import et.edu.dbu.iams.server.movement.JdbcM05DeactivationTransferGuard;
import et.edu.dbu.iams.server.movement.M05CodeSequenceRepository;
import et.edu.dbu.iams.server.movement.MovementHistoryRepository;
import et.edu.dbu.iams.server.movement.TransferWorkflowService;
import et.edu.dbu.iams.server.user.AccountLifecycleService;
import et.edu.dbu.iams.server.user.SystemPolicyRepository;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserAccountService;
import et.edu.dbu.iams.server.user.UserAffiliationRepository;
import et.edu.dbu.iams.server.user.UserCredentialRepository;
import et.edu.dbu.iams.server.user.UserInventoryScopeRepository;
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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
        assertTrue(migrate.migrationsExecuted >= 8);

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

            @Override
            public IndividualAssetRecord updatePreLockedAssetState(Connection c, TypedAssetLockResult preLocked, AssetStateMutation m) {
                return delegate.updatePreLockedAssetState(c, preLocked, m);
            }

            @Override
            public IndividualAssetRecord releaseReservedAssetBySystem(Connection c, TypedAssetLockResult preLocked, long assetId, long systemUserId, Instant updatedAtUtc) {
                return delegate.releaseReservedAssetBySystem(c, preLocked, assetId, systemUserId, updatedAtUtc);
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

    // --- Consolidated Review Regression Tests (P1 Snapshot Approvals, P1 RETURNED Guard, P2 Overdue & assetId Filters) ---

    @Test
    void concurrentInitialAndConversionApprovalsObserveCommittedApprovalsUnderRepeatableRead() throws Exception {
        // 1. Concurrent initial approvals under pinned REPEATABLE READ snapshot
        long assetInit = registerAndAllocateLaptopToDeptA("CONCINIT");
        AssetTransferDto tInit = services.transferWorkflowService().createTransfer(
                custAPrincipal,
                new CreateAssetTransferRequest(assetInit, TransferMode.PERMANENT, deptBId, locBId, custBPrincipal.userId(), null, "Conc init"),
                "req-cinit-c");
        services.transferWorkflowService().approveTransfer(
                managerPrincipal, tInit.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Mgr ok", tInit.version()),
                "req-cinit-mgr");

        CountDownLatch bPinnedSnapshot = new CountDownLatch(1);
        CountDownLatch releaseB = new CountDownLatch(1);
        TransferWorkflowService pausingB = newTransferServiceWithLockHook(
                () -> {
                    bPinnedSnapshot.countDown();
                    try {
                        assertTrue(releaseB.await(15, TimeUnit.SECONDS));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                },
                null);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<AssetTransferDetailDto> futB = pool.submit(() -> pausingB.approveTransfer(
                    supBPrincipal, tInit.transferId(),
                    new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "Recv late", tInit.version()),
                    "req-cinit-recv"));
            assertTrue(bPinnedSnapshot.await(10, TimeUnit.SECONDS));
            // Thread A commits SENDING_DEPARTMENT while Thread B already pinned an earlier REPEATABLE READ snapshot
            services.transferWorkflowService().approveTransfer(
                    supAPrincipal, tInit.transferId(),
                    new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "Send first", tInit.version()),
                    "req-cinit-send");
            releaseB.countDown();

            AssetTransferDetailDto finalInit = futB.get(15, TimeUnit.SECONDS);
            assertEquals(TransferStatus.APPROVED, finalInit.transfer().status());
            assertEquals(1L, finalInit.transfer().version());
            assertEquals(3, finalInit.initialApprovals().size());

            try (Connection conn = runtimeConnection()) {
                assertEquals(3, countRows(conn, "SELECT COUNT(*) FROM asset_transfer_approval WHERE transfer_id = ? AND approval_phase = 'INITIAL_TRANSFER'", tInit.transferId()));
                assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM audit_log WHERE target_entity_type = 'ASSET_TRANSFER' AND target_entity_id = ? AND action_type = 'ASSET_TRANSFER_APPROVED'", String.valueOf(tInit.transferId())));
            }
        } finally {
            pool.shutdownNow();
        }

        // 2. Concurrent conversion approvals under pinned REPEATABLE READ snapshot
        long assetConv = registerAndAllocateLaptopToDeptA("CONCCONV");
        AssetTransferDto tConv = services.transferWorkflowService().createTransfer(
                custAPrincipal,
                new CreateAssetTransferRequest(assetConv, TransferMode.TEMPORARY, deptBId, locBId, custBPrincipal.userId(), LocalDate.now().plusDays(15), "Conc conv"),
                "req-cconv-c");
        approveAllThreeParties(tConv.transferId(), managerPrincipal, supAPrincipal, supBPrincipal, tConv.version());
        AssetTransferDetailDto convApp = services.transferWorkflowService().getTransferDetail(managerPrincipal, tConv.transferId(), "req-cconv-g");
        AssetTransferDetailDto convDisp = services.transferWorkflowService().dispatchTransfer(
                custAPrincipal, tConv.transferId(), new DispatchTransferRequest("Go", convApp.transfer().version()), "req-cconv-d");
        AssetTransferDetailDto convActive = services.transferWorkflowService().acceptTransfer(
                custBPrincipal, tConv.transferId(), new AcceptTransferRequest("Here", convDisp.transfer().version()), "req-cconv-a");
        AuthenticatedPrincipal supAConvReq = createSupervisor("CVREQ", Set.of(deptAId));
        AssetTransferDetailDto convPending = services.transferWorkflowService().requestConversion(
                supAConvReq, tConv.transferId(), new ConvertTransferRequest("Make permanent", convActive.transfer().version()), "req-cconv-req");
        AssetTransferDetailDto convMgr = services.transferWorkflowService().decideConversion(
                managerPrincipal, tConv.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Conv mgr", convPending.transfer().version()),
                "req-cconv-mgr");

        CountDownLatch convBPinned = new CountDownLatch(1);
        CountDownLatch releaseConvB = new CountDownLatch(1);
        TransferWorkflowService pausingConvB = newTransferServiceWithLockHook(
                () -> {
                    convBPinned.countDown();
                    try {
                        assertTrue(releaseConvB.await(15, TimeUnit.SECONDS));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                },
                null);

        ExecutorService pool2 = Executors.newFixedThreadPool(2);
        try {
            Future<AssetTransferDetailDto> futConvB = pool2.submit(() -> pausingConvB.decideConversion(
                    supBPrincipal, tConv.transferId(),
                    new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "Conv recv", convMgr.transfer().version()),
                    "req-cconv-recv"));
            assertTrue(convBPinned.await(10, TimeUnit.SECONDS));
            services.transferWorkflowService().decideConversion(
                    supAPrincipal, tConv.transferId(),
                    new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "Conv send", convMgr.transfer().version()),
                    "req-cconv-send");
            releaseConvB.countDown();

            AssetTransferDetailDto finalConv = futConvB.get(15, TimeUnit.SECONDS);
            assertEquals(ConversionStatus.APPROVED, finalConv.transfer().conversionStatus());
            assertEquals(TransferMode.PERMANENT, finalConv.transfer().transferMode());
            assertEquals(TransferStatus.COMPLETED, finalConv.transfer().status());
            assertEquals(3, finalConv.conversionApprovals().size());

            try (Connection conn = runtimeConnection()) {
                assertEquals(3, countRows(conn, "SELECT COUNT(*) FROM asset_transfer_approval WHERE transfer_id = ? AND approval_phase = 'PERMANENT_CONVERSION'", tConv.transferId()));
                assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM movement_and_custody_history WHERE transfer_id = ? AND event_type = 'TRANSFER_CONVERTED_PERMANENT'", tConv.transferId()));
                assertEquals(1, countRows(conn, "SELECT COUNT(*) FROM audit_log WHERE target_entity_type = 'ASSET_TRANSFER' AND target_entity_id = ? AND action_type = 'ASSET_TRANSFER_CONVERTED_PERMANENT'", String.valueOf(tConv.transferId())));
            }
        } finally {
            pool2.shutdownNow();
        }
    }

    @Test
    void deactivationGuardObservesCommittedApprovalsUnderConcurrencyAndProtectsReturnedTransfers() throws Exception {
        // Isolated departments for supervisor deactivation coverage
        long deptOwn = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("DEACT-OWN", "Deact Owning Dept"), "req-do-c").departmentId();
        long deptRec = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("DEACT-REC", "Deact Receiving Dept"), "req-dr-c").departmentId();
        long locOwn = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Deact Own Bldg", "LOC-DO", null), "req-lo-c").locationId();
        long locRec = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Deact Rec Bldg", "LOC-DR", null), "req-lr-c").locationId();

        AuthenticatedPrincipal supOwn1 = createSupervisor("DO1", Set.of(deptOwn));
        AuthenticatedPrincipal supOwn2 = createSupervisor("DO2", Set.of(deptOwn));
        AuthenticatedPrincipal supRecOnly = createSupervisor("DR1", Set.of(deptRec));
        AuthenticatedPrincipal custOwn = createCustodian("CDO1", Set.of(deptOwn));
        AuthenticatedPrincipal custRec = createCustodian("CDR1", Set.of(deptRec));

        // 1. Guard observes committed approval under pinned REPEATABLE READ snapshot
        long assetSnap = registerAndAllocateLaptopTo(deptOwn, locOwn, custOwn.userId(), "SNAPGD");
        AssetTransferDto tSnap = services.transferWorkflowService().createTransfer(
                custOwn,
                new CreateAssetTransferRequest(assetSnap, TransferMode.PERMANENT, deptRec, locRec, custRec.userId(), null, "Snap guard"),
                "req-sg-c");
        services.transferWorkflowService().approveTransfer(
                managerPrincipal, tSnap.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Mgr", tSnap.version()), "req-sg-m");
        services.transferWorkflowService().approveTransfer(
                supRecOnly, tSnap.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "Rec", tSnap.version()), "req-sg-r");

        // supOwn1 and supOwn2 both eligible; disable supOwn2 temporarily? Wait: with only supOwn1 remaining? Even better:
        // supOwn2 is ONLY alternative for SENDING_DEPARTMENT! While deactivateUser(supOwn1) pauses AFTER pinning its snapshot BEFORE guard runs,
        // supOwn2 approves SENDING_DEPARTMENT and commits; when deactivateUser(supOwn1) resumes without supOwn2 present? No:
        // Test with dual role/disqualification OR deactivate supOwn2 FIRST so supOwn1 is SOLE supervisor:
        // Thread 1 (deactivateUser supOwn1) pins snapshot while tSnap SENDING_DEPARTMENT is UNDECIDED and supOwn2 was just deactivated (wait -> supOwn2 approves FIRST? No, supOwn2 can't if deactivated; keep supOwn2 NOT a member yet? No: supOwn1 + supOwn2 exist, deactivate supOwn1 pauses AFTER pinning snapshot, meanwhile supOwn2 approves SENDING_DEPARTMENT AND transfers away? Even simpler: deactivateUser(supOwn1) runs while supOwn2 is NOT member of deptOwn yet -> wait: supOwn1 would block 409 UNLESS SENDING_DEPARTMENT got approved concurrently by supOwn1's coworker!).
        AuthenticatedPrincipal supOwn3Inelig = createSupervisor("DO3", Set.of(deptOwn));
        // Disqualify supOwn2 for tSnap by having supOwn2 already deactivated? Instead have supOwn2 approve RECEIVING? No, deptOwn has 1 transfer tSnap waiting on SENDING_DEPARTMENT:
        // Suppose supOwn1 is SOLE eligible supervisor because supOwn2 is a member of deptRec too and already decided RECEIVING? No, supRecOnly decided RECEIVING.
        // Have supOwn2 approve SENDING_DEPARTMENT concurrently AFTER Thread 1 pins its snapshot with supOwn3Inelig omitted!
        // Make supOwn2 NOT a supervisor of deptOwn? Then who approves SENDING_DEPARTMENT concurrently? supOwn2 HAS supervisor in deptOwn and approves SENDING_DEPARTMENT concurrently; we deactivate supOwn3Inelig AFTER supOwn2?
        // Better: wrap JdbcM05DeactivationTransferGuard in Test so BEFORE supOwn2 is added to deptOwn, supOwn1 is SOLE -> wait: governance_lock blocks replaceDepartments, NOT approveTransfer!
        // Even better: supOwn1 IS requester? No, custOwn is requester. Suppose supOwn2 is ALSO in deptOwn and approves SENDING_DEPARTMENT concurrently; BEFORE supOwn2 approves, deactivate supOwn1 if supOwn2 didn't exist -> wait: without supOwn2 who approves? M05 approveTransfer needs another active eligible supOwn2! If supOwn2 has NOT yet approved, then supOwn2 IS an alternative! Wait: how to make supOwn1 SOLE before concurrent approval? Use a second transfer tSnap2? Wait: if tSnap2 was REQUESTED by supOwn2, supOwn2 is disqualified for tSnap2 (SoD!), making supOwn1 SOLE for tSnap2. No one else can approve tSnap2 while supOwn2 is disqualified... EXCEPT if a temporary/existing approver?
        // Ah!! What if supOwn2 ALREADY decided RECEIVING_DEPARTMENT on tSnap (because supOwn2 has deptOwn AND deptRec) AND before Thread 1 pins its snapshot ONLY supOwn1 and supOwn2 exist, and wait: if supOwn2 is the ONLY coworker and ALREADY decided RECEIVING_DEPARTMENT, then supOwn1 is SOLE for SENDING_DEPARTMENT... until supOwn3 is NOT needed? Wait: can tSnap SENDING_DEPARTMENT be approved by supOwn2 if supOwn2 decided RECEIVING? No, uk_ata_transfer_phase_person forbids same person!
        // Look at when a supervisor deactivation guard IS saved by reading committed asset_transfer_approval FOR SHARE:
        // Scenario: supOwn1 is SOLE eligible supervisor for SENDING_DEPARTMENT of tSnap because supOwn2 was deactivated OR not yet there -> Wait: if `supOwn1` is deactivated concurrently with `supOwn2` (no, sequential) vs `supOwn2` approving `tSnap`:
        // What if `supOwn1` IS `supOwn1` AND `supOwn2` (who shares deptOwn) IS `SENDING_DEPARTMENT` approver: suppose `supRecOnly` did NOT decide yet, `supOwn2` had NOT decided yet -> supOwn1 + supOwn2 exist.
        // Wait: if `supOwn1` decided `RECEIVING_DEPARTMENT` concurrently? No! If `supOwn1` ALREADY had `deptRec` + `deptOwn`:
        // BEFORE concurrent commit: SENDING_DEPARTMENT is undecided, supOwn2 has NOT decided yet? Wait: `tSnap` needs SENDING_DEPARTMENT. If `supOwn1` holds `deptOwn`, AND concurrently **`approveTransfer(supOwn1`? No)** — concurrently `supOwn2` (in `deptOwn`) approves `SENDING_DEPARTMENT` while `supOwn1` was ONLY blocked if `supOwn2` wasn't in `deptOwn`! Wait: why would `supOwn1` EVER change from "blocked 409" to "permitted 200" via an `approveTransfer` commit?
        // Answer:
        // Step A: `tSnap` is `REQUESTED` (no SENDING_DEPARTMENT approval yet). `supOwn2` has `(deptOwn)` and `supOwn1` has `(deptOwn + deptRec)`.
        // Make `supOwn2` ineligible for `tSnap`? No, make `tSnap` ALSO involve `supOwn1` ONLY: e.g. `supOwn1` approved `RECEIVING_DEPARTMENT` concurrently!
        // If `supOwn1` approves `RECEIVING_DEPARTMENT` (concurrently or just before!), then in `asset_transfer_approval`, `supOwn1` is now a `decided_by_person_id` for phase `INITIAL_TRANSFER`!
        // Now suppose `supOwn1` is ALSO the ONLY supervisor in `deptOwn` (wait: if `supOwn1` already approved RECEIVING, `supOwn1` becomes INELIGIBLE for SENDING_DEPARTMENT -> guard would say `supOwn1` is NOT eligible -> does NOT block `supOwn1`!).
        // Wait: check what `JdbcM05DeactivationTransferGuard` did BEFORE our fix when `supOwn2` was removed/didn't exist and `supOwn1` concurrently decided `RECEIVING_DEPARTMENT` right before `deactivateUser(supOwn1)`:
        // BEFORE our fix: `deactivateUser(supOwn1)` ran `ActiveCustodyQuery` -> pinned `REPEATABLE READ` snapshot BEFORE `supOwn1` decided `RECEIVING_DEPARTMENT` -> then entered guard -> stale snapshot said `supOwn1` had NOT decided `RECEIVING_DEPARTMENT`, so guard falsely thought `supOwn1` was still eligible for `SENDING_DEPARTMENT` and FALSELY returned `409`!
        // WITH our fix (`asset_transfer_approval FOR SHARE`): `deactivateUser(supOwn1)` reads `asset_transfer_approval FOR SHARE`, sees `supOwn1`'s newly committed `RECEIVING_DEPARTMENT` approval, sees `supOwn1` is now disqualified for `SENDING_DEPARTMENT`, and PERMITS deactivation cleanly!
        services.transferWorkflowService().cancelTransfer(
                custOwn, tSnap.transferId(), new CancelTransferRequest("Reset for exact snapshot test", tSnap.version()), "req-sg-cancel");

        AuthenticatedPrincipal supDual = createSupervisor("DUAL", Set.of(deptOwn, deptRec));
        // Clean up tSnap setup using a fresh sole-supervisor dept `deptSolo`:
        long deptSolo = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("DEACT-SOLO", "Solo Dept"), "req-dsolo-c").departmentId();
        AuthenticatedPrincipal supSolo = createSupervisor("SOLO1", Set.of(deptSolo));
        AuthenticatedPrincipal supBridge = createSupervisor("BRDG1", Set.of(deptSolo, deptRec));
        AuthenticatedPrincipal custSolo = createCustodian("CSOLO1", Set.of(deptSolo));
        long assetSoloSnap = registerAndAllocateLaptopTo(deptSolo, locOwn, custSolo.userId(), "SOLOSNP");
        AssetTransferDto tSolo = services.transferWorkflowService().createTransfer(
                custSolo,
                new CreateAssetTransferRequest(assetSoloSnap, TransferMode.PERMANENT, deptRec, locRec, custRec.userId(), null, "Solo snap"),
                "req-solo-c");
        // Note: deptSolo has supSolo + supBridge. Initially supBridge can still approve SENDING_DEPARTMENT, so supSolo looks unblocked.
        // Start deactivateUser(supSolo): pause AFTER pinning REPEATABLE READ snapshot BEFORE Level 14 guard runs.
        // Concurrently supBridge (different user_id, no Level 2 contention!) approves RECEIVING_DEPARTMENT on tSolo and commits
        // (tSolo stays REQUESTED; now uk_ata_phase_person disqualifies supBridge from SENDING_DEPARTMENT, making supSolo SOLE eligible!).
        // When deactivateUser resumes into JdbcM05DeactivationTransferGuard, FOR SHARE observes supBridge's committed
        // RECEIVING_DEPARTMENT approval and blocks deactivateUser(supSolo) with 409 CONFLICT instead of stranding tSolo!
        CountDownLatch custodyPinnedSnapshot = new CountDownLatch(1);
        CountDownLatch releaseDeactGuard = new CountDownLatch(1);
        AccountLifecycleService snapshotPinnedLifecycle = newLifecycleServiceWithBeforeGuardHook(() -> {
            custodyPinnedSnapshot.countDown();
            try {
                assertTrue(releaseDeactGuard.await(15, TimeUnit.SECONDS));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Throwable> deactFut = pool.submit(runCapturing(() -> {
                snapshotPinnedLifecycle.deactivateUser(
                        adminPrincipal, supSolo.userId(), "Concurrent approval clearance", "req-solo-deact");
                return null;
            }));
            assertTrue(custodyPinnedSnapshot.await(10, TimeUnit.SECONDS));
            // Commit supBridge's RECEIVING_DEPARTMENT approval AFTER deactivateUser pinned its snapshot
            services.transferWorkflowService().approveTransfer(
                    supBridge, tSolo.transferId(),
                    new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "Recv by bridge", tSolo.version()),
                    "req-solo-recv");
            releaseDeactGuard.countDown();

            Throwable deactErr = deactFut.get(15, TimeUnit.SECONDS);
            ApiException apiErr = assertInstanceOf(ApiException.class, deactErr);
            assertEquals(409, apiErr.getHttpStatus());
            assertEquals(AccountStatus.ACTIVE, loadUserStatus(supSolo.userId()));
        } finally {
            pool.shutdownNow();
        }
        services.transferWorkflowService().cancelTransfer(
                managerPrincipal, tSolo.transferId(), new CancelTransferRequest("Cleanup solo", tSolo.version()), "req-solo-canc");

        // 2. RETURNED temporary transfer supervisor deactivation matrix:
        //    - Sole active supervisor in owning deptOwn blocked 409
        //    - Receiving dept supervisor (supRecOnly) NOT blocked by RETURNED
        //    - Second eligible supervisor supOwn2 in deptOwn allows deactivating supOwn1
        //    - Closing RETURNED -> COMPLETED unblocks remaining sole supervisor supOwn2
        //    - Concurrent closeTransferReturn vs deactivateUser (both orders)
        long assetRet = registerAndAllocateLaptopTo(deptOwn, locOwn, custOwn.userId(), "RETSUP");
        AssetTransferDto tRet = services.transferWorkflowService().createTransfer(
                custOwn,
                new CreateAssetTransferRequest(assetRet, TransferMode.TEMPORARY, deptRec, locRec, custRec.userId(), LocalDate.now().plusDays(10), "Ret guard"),
                "req-retg-c");
        approveAllThreeParties(tRet.transferId(), managerPrincipal, supOwn1, supRecOnly, tRet.version());
        AssetTransferDetailDto retApp = services.transferWorkflowService().getTransferDetail(managerPrincipal, tRet.transferId(), "req-retg-g");
        AssetTransferDetailDto retDisp = services.transferWorkflowService().dispatchTransfer(
                custOwn, tRet.transferId(), new DispatchTransferRequest("Go", retApp.transfer().version()), "req-retg-d");
        AssetTransferDetailDto retActive = services.transferWorkflowService().acceptTransfer(
                custRec, tRet.transferId(), new AcceptTransferRequest("Here", retDisp.transfer().version()), "req-retg-a");
        AssetTransferDetailDto retReturned = services.transferWorkflowService().returnTransfer(
                custRec, tRet.transferId(), new ReturnTransferRequest(locOwn, AssetCondition.GOOD, "Returned", retActive.transfer().version()), "req-retg-r");
        assertEquals(TransferStatus.RETURNED, retReturned.transfer().status());

        // Deactivate supOwn2 and supDual temporarily so supOwn1 is sole active supervisor in deptOwn
        services.accountLifecycleService().deactivateUser(adminPrincipal, supOwn2.userId(), "Step down 2", "req-sd-2");
        services.accountLifecycleService().deactivateUser(adminPrincipal, supDual.userId(), "Step down dual", "req-sd-d");
        services.accountLifecycleService().deactivateUser(adminPrincipal, supOwn3Inelig.userId(), "Step down 3", "req-sd-3");

        // Case 2a: Receiving-department supervisor supRecOnly is NOT blocked by RETURNED transfer
        DeactivateUserResponse recDeact = services.accountLifecycleService().deactivateUser(
                adminPrincipal, supRecOnly.userId(), "Receiving sup not owning RETURNED", "req-retg-recok");
        assertEquals(AccountStatus.DEACTIVATED, recDeact.user().accountStatus());

        // Case 2b: Sole active owning-department supervisor supOwn1 IS blocked 409 while transfer is RETURNED
        ApiException blockedSole = assertThrows(ApiException.class, () ->
                services.accountLifecycleService().deactivateUser(
                        adminPrincipal, supOwn1.userId(), "Sole owning sup blocked", "req-retg-block"));
        assertEquals(409, blockedSole.getHttpStatus());
        assertEquals(AccountStatus.ACTIVE, loadUserStatus(supOwn1.userId()));

        // Case 2c: Re-activating supOwn2 provides alternative -> supOwn1 deactivation now succeeds
        services.accountLifecycleService().activateUser(adminPrincipal, supOwn2.userId(), "Restore sup 2", "req-retg-act2");
        DeactivateUserResponse own1Deact = services.accountLifecycleService().deactivateUser(
                adminPrincipal, supOwn1.userId(), "Alternative exists", "req-retg-ok1");
        assertEquals(AccountStatus.DEACTIVATED, own1Deact.user().accountStatus());

        // Now supOwn2 is the remaining sole supervisor in deptOwn! Verify Order A (close holds Level 14 lock first ->
        // deact pins snapshot at Level 13, blocks on Level 14, wakes AFTER close commits COMPLETED -> deact succeeds!)
        CountDownLatch closeHoldsLevel14Lock = new CountDownLatch(1);
        CountDownLatch releaseCloseCommit = new CountDownLatch(1);
        CountDownLatch deactPinnedSnapshotAtLevel13 = new CountDownLatch(1);
        TransferWorkflowService pausingClose = newTransferServiceWithLockHook(
                null,
                () -> {
                    closeHoldsLevel14Lock.countDown();
                    try {
                        assertTrue(releaseCloseCommit.await(15, TimeUnit.SECONDS));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                });
        AccountLifecycleService snapshotWaitDeact = newLifecycleServiceWithBeforeGuardHook(deactPinnedSnapshotAtLevel13::countDown);

        ExecutorService pool3 = Executors.newFixedThreadPool(2);
        try {
            Future<AssetTransferDetailDto> closeFut = pool3.submit(() -> pausingClose.closeTransferReturn(
                    managerPrincipal, tRet.transferId(),
                    new CloseTransferReturnRequest("Verified", retReturned.transfer().version()), "req-retg-close"));
            assertTrue(closeHoldsLevel14Lock.await(10, TimeUnit.SECONDS));

            // supOwn2 deactivation pins snapshot at Level 13 before blocking behind closeFut's Level 14 lock
            Future<DeactivateUserResponse> deactOwn2Fut = pool3.submit(() -> snapshotWaitDeact.deactivateUser(
                    adminPrincipal, supOwn2.userId(), "Concurrent with close", "req-retg-concdeact"));
            assertTrue(deactPinnedSnapshotAtLevel13.await(10, TimeUnit.SECONDS));
            releaseCloseCommit.countDown();

            AssetTransferDetailDto closed = closeFut.get(15, TimeUnit.SECONDS);
            assertEquals(TransferStatus.COMPLETED, closed.transfer().status());
            DeactivateUserResponse own2Deact = deactOwn2Fut.get(15, TimeUnit.SECONDS);
            assertEquals(AccountStatus.DEACTIVATED, own2Deact.user().accountStatus());
        } finally {
            pool3.shutdownNow();
        }

        // Order B: deactivateUser acquires Level 14 transfer lock on a RETURNED transfer first -> fails with 409 CONFLICT,
        // and concurrent closeTransferReturn commits COMPLETED safely once the guard lock releases.
        services.accountLifecycleService().activateUser(adminPrincipal, supOwn2.userId(), "Reactivate sup2 Order B", "req-retb-act");
        long assetRetB = registerAndAllocateLaptopTo(deptOwn, locOwn, custOwn.userId(), "RETSUPB");
        AssetTransferDto tRetB = createApproveDispatchAccept(
                assetRetB, TransferMode.TEMPORARY, deptRec, locRec, custOwn, supOwn2,
                createSupervisor("RetRecB", Set.of(deptRec)), custRec, LocalDate.now().plusDays(12), "Order B return");
        AssetTransferDetailDto retBReturned = services.transferWorkflowService().returnTransfer(
                custRec, tRetB.transferId(), new ReturnTransferRequest(locOwn, AssetCondition.GOOD, "Returned B", tRetB.version()), "req-retb-ret");
        CountDownLatch deactHoldsLevel14Guard = new CountDownLatch(1);
        CountDownLatch releaseDeactGuardOrderB = new CountDownLatch(1);
        AccountLifecycleService guardPausingDeact = newLifecycleServiceWithGuardHook(() -> {
            deactHoldsLevel14Guard.countDown();
            try {
                assertTrue(releaseDeactGuardOrderB.await(15, TimeUnit.SECONDS));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        });
        ExecutorService pool4 = Executors.newFixedThreadPool(2);
        try {
            Future<Throwable> deactBlockedFut = pool4.submit(runCapturing(() -> {
                guardPausingDeact.deactivateUser(adminPrincipal, supOwn2.userId(), "Order B wins Level 14", "req-retb-deact");
                return null;
            }));
            assertTrue(deactHoldsLevel14Guard.await(10, TimeUnit.SECONDS));
            Future<AssetTransferDetailDto> closeAfterDeactFut = pool4.submit(() -> services.transferWorkflowService().closeTransferReturn(
                    managerPrincipal, tRetB.transferId(),
                    new CloseTransferReturnRequest("Verified B", retBReturned.transfer().version()), "req-retb-close"));
            releaseDeactGuardOrderB.countDown();

            Throwable deactErr = deactBlockedFut.get(15, TimeUnit.SECONDS);
            ApiException apiErr = assertInstanceOf(ApiException.class, deactErr);
            assertEquals(409, apiErr.getHttpStatus());
            assertEquals(AccountStatus.ACTIVE, loadUserStatus(supOwn2.userId()));
            AssetTransferDetailDto closedB = closeAfterDeactFut.get(15, TimeUnit.SECONDS);
            assertEquals(TransferStatus.COMPLETED, closedB.transfer().status());
        } finally {
            pool4.shutdownNow();
        }
    }

    @Test
    void overdueOnlyFilterMatchesActiveTemporaryOnlyAndAssetIdFilterEnforcesScopeAndPredicates() throws Exception {
        long deptO1 = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("OVD-1", "Overdue Src"), "req-ovd1-d").departmentId();
        long deptO2 = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("OVD-2", "Overdue Dst"), "req-ovd2-d").departmentId();
        long locO1 = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Ovd Src Bldg", "LOC-OV1", null), "req-ovl1").locationId();
        long locO2 = services.locationService().createLocation(
                adminPrincipal, new CreateLocationRequest(null, LocationType.BUILDING, "Ovd Dst Bldg", "LOC-OV2", null), "req-ovl2").locationId();

        AuthenticatedPrincipal supO1 = createSupervisor("OVS1", Set.of(deptO1));
        AuthenticatedPrincipal supO2 = createSupervisor("OVS2", Set.of(deptO2));
        AuthenticatedPrincipal custO1 = createCustodian("OVC1", Set.of(deptO1));
        AuthenticatedPrincipal custO2 = createCustodian("OVC2", Set.of(deptO2));

        // Relative dates anchored to Africa/Addis_Ababa today so the test never drifts with wall-clock time
        ZoneId addis = ZoneId.of("Africa/Addis_Ababa");
        LocalDate baseDay = LocalDate.now(addis);
        LocalDate dueOverdue = baseDay.plusDays(1);
        LocalDate evalToday = baseDay.plusDays(2);
        LocalDate dueFuture = baseDay.plusDays(7);

        long aOverdue = registerAndAllocateLaptopTo(deptO1, locO1, custO1.userId(), "OVD-ACT");
        long aToday = registerAndAllocateLaptopTo(deptO1, locO1, custO1.userId(), "OVD-BND");
        long aFuture = registerAndAllocateLaptopTo(deptO1, locO1, custO1.userId(), "OVD-FUT");
        long aRetPast = registerAndAllocateLaptopTo(deptO1, locO1, custO1.userId(), "OVD-RET");
        long aPerm = registerAndAllocateLaptopTo(deptO1, locO1, custO1.userId(), "OVD-PRM");

        AssetTransferDto tOverdue = createApproveDispatchAccept(aOverdue, TransferMode.TEMPORARY, deptO2, locO2,
                custO1, supO1, supO2, custO2, dueOverdue, "Overdue active");
        AssetTransferDto tToday = createApproveDispatchAccept(aToday, TransferMode.TEMPORARY, deptO2, locO2,
                custO1, supO1, supO2, custO2, evalToday, "Boundary today");
        AssetTransferDto tFuture = createApproveDispatchAccept(aFuture, TransferMode.TEMPORARY, deptO2, locO2,
                custO1, supO1, supO2, custO2, dueFuture, "Future active");
        AssetTransferDto tRet = createApproveDispatchAccept(aRetPast, TransferMode.TEMPORARY, deptO2, locO2,
                custO1, supO1, supO2, custO2, dueOverdue, "Returned past");
        services.transferWorkflowService().returnTransfer(
                custO2, tRet.transferId(), new ReturnTransferRequest(locO1, AssetCondition.GOOD, "Returned", tRet.version()), "req-ovret");
        AssetTransferDto tPerm = createApproveDispatchAccept(aPerm, TransferMode.PERMANENT, deptO2, locO2,
                custO1, supO1, supO2, custO2, null, "Permanent xfer");

        // Evaluate at evalToday 00:30+03:00 (Africa/Addis_Ababa is evalToday while UTC is still evalToday-1!)
        Instant addisEvalInstant = evalToday.atTime(0, 30).atZone(addis).toInstant();
        Clock addisDec20Clock = Clock.fixed(addisEvalInstant, addis);
        TransferWorkflowService asOfDec20 = new TransferWorkflowService(
                services.transactionManager(), new M05CodeSequenceRepository(), new AssetTransferRepository(),
                new MovementHistoryRepository(), services.inventoryAssetLifecycleGateway(),
                new UserRoleRepository(), new UserMembershipRepository(), services.authorizationService(),
                services.auditWriter(), addisDec20Clock, addis);

        // 1. overdueOnly=true: ONLY ACTIVE temporary with expectedReturnDate < 2026-12-20 (excludes boundary today, future, RETURNED past-due, and PERMANENT)
        AssetTransferListResponse ovdOnly = asOfDec20.listTransfers(
                managerPrincipal, null, null, null, true, deptO1, deptO2, 0, 50, "req-list-ovd");
        assertEquals(1L, ovdOnly.totalElements());
        assertEquals(1, ovdOnly.transfers().size());
        assertEquals(tOverdue.transferId(), ovdOnly.transfers().get(0).transferId());
        assertTrue(ovdOnly.transfers().get(0).isOverdue());

        // 2. Verify full list without overdueOnly has all 5 and accurate per-row isOverdue flags
        AssetTransferListResponse allFive = asOfDec20.listTransfers(
                managerPrincipal, null, null, null, false, deptO1, deptO2, 0, 50, "req-list-all5");
        assertEquals(5L, allFive.totalElements());
        assertFalse(allFive.transfers().stream().filter(t -> t.transferId() == tToday.transferId()).findFirst().orElseThrow().isOverdue());
        assertFalse(allFive.transfers().stream().filter(t -> t.transferId() == tFuture.transferId()).findFirst().orElseThrow().isOverdue());
        assertFalse(allFive.transfers().stream().filter(t -> t.transferId() == tRet.transferId()).findFirst().orElseThrow().isOverdue());
        assertFalse(allFive.transfers().stream().filter(t -> t.transferId() == tPerm.transferId()).findFirst().orElseThrow().isOverdue());

        // 3. assetId filter: matching asset, non-matching asset, combined filters, unauthorized scope, & backward-compatible omission
        AssetTransferListResponse byAsset = asOfDec20.listTransfers(
                managerPrincipal, aRetPast, null, null, false, null, null, 0, 50, "req-list-asset");
        assertEquals(1L, byAsset.totalElements());
        assertEquals(tRet.transferId(), byAsset.transfers().get(0).transferId());

        AssetTransferListResponse noMatch = asOfDec20.listTransfers(
                managerPrincipal, 999_999_999L, null, null, false, null, null, 0, 50, "req-list-none");
        assertEquals(0L, noMatch.totalElements());
        assertTrue(noMatch.transfers().isEmpty());

        AssetTransferListResponse combined = asOfDec20.listTransfers(
                managerPrincipal, aOverdue, TransferStatus.ACTIVE, TransferMode.TEMPORARY, true, deptO1, deptO2, 0, 50, "req-list-comb");
        assertEquals(1L, combined.totalElements());

        // Dept C supervisor querying with assetId belonging to (deptO1 -> deptO2) cannot bypass collection scoping -> 0 rows
        AuthenticatedPrincipal supDeptC = createSupervisor("OVC_UNAUTH", Set.of(deptCId));
        AssetTransferListResponse outOfScope = asOfDec20.listTransfers(
                supDeptC, aOverdue, null, null, false, null, null, 0, 50, "req-list-unauth");
        assertEquals(0L, outOfScope.totalElements());
        assertTrue(outOfScope.transfers().isEmpty());

        // Legacy 9-arg overload omitting assetId behaves identically
        AssetTransferListResponse omitted = asOfDec20.listTransfers(
                managerPrincipal, null, null, false, deptO1, deptO2, 0, 50, "req-list-legacy");
        assertEquals(5L, omitted.totalElements());
    }

    // --- Additional Determinism & Isolation Fixture Helpers ---

    private static AuthenticatedPrincipal createSupervisor(String suffix, Set<Long> depts) {
        String code = suffix.toLowerCase();
        UserSummaryDto user = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest("DBU-S5S-" + suffix, "s5sup" + code, "s5sup" + code + "@dbu.edu.et", "Supervisor " + suffix,
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), depts, null),
                "req-sup-" + suffix);
        return toPrincipal(user);
    }

    private static long registerAndAllocateLaptopTo(long deptId, long locId, long custodianUserId, String prefix) {
        String tag = nextTag("LAP-" + prefix);
        long assetId = services.inventoryRegistrationService().registerIndividualAssets(
                managerPrincipal,
                new RegisterIndividualAssetsRequest(acqId, laptopLineId, laptopTypeId,
                        List.of(new RegisterIndividualAssetItemRequest(tag, "SN-" + tag, locPoolId, AssetCondition.NEW))),
                "req-reg-" + prefix).assets().get(0).assetId();
        services.allocationService().allocateIndividualAssets(
                managerPrincipal,
                new AllocateIndividualAssetsRequest(null, deptId, locId, custodianUserId, "Init alloc " + prefix, List.of(assetId)),
                "req-alloc-" + prefix);
        return assetId;
    }

    private static AssetTransferDto createApproveDispatchAccept(
            long assetId,
            TransferMode mode,
            long destDeptId,
            long destLocId,
            AuthenticatedPrincipal requesterCust,
            AuthenticatedPrincipal supSend,
            AuthenticatedPrincipal supRecv,
            AuthenticatedPrincipal destCust,
            LocalDate expectedReturn,
            String reason
    ) {
        AssetTransferDto created = services.transferWorkflowService().createTransfer(
                requesterCust,
                new CreateAssetTransferRequest(assetId, mode, destDeptId, destLocId, destCust.userId(), expectedReturn, reason),
                "req-cad-" + assetId);
        approveAllThreeParties(created.transferId(), managerPrincipal, supSend, supRecv, created.version());
        AssetTransferDetailDto app = services.transferWorkflowService().getTransferDetail(managerPrincipal, created.transferId(), "req-cadg-" + assetId);
        AssetTransferDetailDto disp = services.transferWorkflowService().dispatchTransfer(
                requesterCust, created.transferId(), new DispatchTransferRequest("Go", app.transfer().version()), "req-cadd-" + assetId);
        AssetTransferDetailDto acc = services.transferWorkflowService().acceptTransfer(
                destCust, created.transferId(), new AcceptTransferRequest("Here", disp.transfer().version()), "req-cada-" + assetId);
        return acc.transfer();
    }

    private static TransferWorkflowService newTransferServiceWithLockHook(
            Runnable beforeParentLockHook,
            Runnable afterAssetStateHook
    ) {
        InventoryAssetLifecycleGateway hookedGateway = new InventoryAssetLifecycleGateway() {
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
                if (beforeParentLockHook != null) {
                    beforeParentLockHook.run();
                }
                return delegate.lockDependenciesAndTypesForUpdate(c, r);
            }

            @Override
            public IndividualAssetRecord updateAssetState(Connection c, AssetStateMutation m) {
                IndividualAssetRecord res = delegate.updateAssetState(c, m);
                if (afterAssetStateHook != null) {
                    afterAssetStateHook.run();
                }
                return res;
            }

            @Override
            public IndividualAssetRecord updatePreLockedAssetState(Connection c, TypedAssetLockResult preLocked, AssetStateMutation m) {
                IndividualAssetRecord res = delegate.updatePreLockedAssetState(c, preLocked, m);
                if (afterAssetStateHook != null) {
                    afterAssetStateHook.run();
                }
                return res;
            }

            @Override
            public IndividualAssetRecord releaseReservedAssetBySystem(Connection c, TypedAssetLockResult preLocked, long assetId, long systemUserId, Instant updatedAtUtc) {
                return delegate.releaseReservedAssetBySystem(c, preLocked, assetId, systemUserId, updatedAtUtc);
            }
        };
        return new TransferWorkflowService(
                services.transactionManager(), new M05CodeSequenceRepository(), new AssetTransferRepository(),
                new MovementHistoryRepository(), hookedGateway,
                new UserRoleRepository(), new UserMembershipRepository(),
                services.authorizationService(), services.auditWriter(), fixedClock, runtimeConfig.institutionalTimezone());
    }

    private static AccountLifecycleService newLifecycleServiceWithBeforeGuardHook(Runnable beforeGuardHook) {
        return newLifecycleServiceWithHooks(beforeGuardHook, null);
    }

    private static AccountLifecycleService newLifecycleServiceWithGuardHook(Runnable afterGuardHook) {
        return newLifecycleServiceWithHooks(null, afterGuardHook);
    }

    private static AccountLifecycleService newLifecycleServiceWithHooks(
            Runnable beforeGuardHook,
            Runnable afterGuardHook
    ) {
        ActiveCustodyQuery hookedCustody = new JdbcActiveCustodyQuery();
        DeactivationTransferGuard hookedGuard = (conn, check) -> {
            if (beforeGuardHook != null) {
                beforeGuardHook.run();
            }
            DeactivationTransferGuard.DeactivationTransferBlocks result =
                    new JdbcM05DeactivationTransferGuard().lockAndEvaluateTransferBlocks(conn, check);
            if (afterGuardHook != null) {
                afterGuardHook.run();
            }
            return result;
        };
        UserAccountRepository accRepo = new UserAccountRepository();
        UserCredentialRepository credRepo = new UserCredentialRepository();
        UserAffiliationRepository affRepo = new UserAffiliationRepository();
        UserRoleRepository roleRepo = new UserRoleRepository();
        UserMembershipRepository memRepo = new UserMembershipRepository();
        return new AccountLifecycleService(
                services.transactionManager(), accRepo, credRepo, affRepo, roleRepo, memRepo,
                services.userAccountService(), new JdbcDepartmentDirectory(),
                hookedCustody, hookedGuard,
                new FailClosedOpenWorkflowAssignmentGateway(), new FailClosedEscalationQueueGateway(),
                services.sessionService(), new PasswordHasher(), new PasswordPolicyValidator(runtimeConfig.passwordMinLength()),
                services.authorizationService(), services.auditWriter(), fixedClock);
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
