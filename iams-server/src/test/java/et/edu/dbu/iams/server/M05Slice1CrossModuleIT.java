package et.edu.dbu.iams.server;

import et.edu.dbu.iams.contracts.AccountLifecycleRequest;
import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ArchiveOrganizationRequest;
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
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.RecordDeliveryRequest;
import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetItemRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.contracts.UpdateAssetTypeRequest;
import et.edu.dbu.iams.contracts.UpdateDepartmentsRequest;
import et.edu.dbu.iams.contracts.UpdateRolesRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.RolePermissionCatalog;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.MigrationRunner;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.ActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.DeactivationTransferGuard;
import et.edu.dbu.iams.server.integration.DispatchedTransferCustodyQuery;
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.JdbcAssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.integration.OpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
import et.edu.dbu.iams.server.inventory.IndividualAssetRepository;
import et.edu.dbu.iams.server.inventory.JdbcActiveCustodyQuery;
import et.edu.dbu.iams.server.inventory.JdbcAssetTypeInventoryReferenceQuery;
import et.edu.dbu.iams.server.inventory.JdbcInventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.inventory.JdbcLocationInventoryReferenceQuery;
import et.edu.dbu.iams.server.inventory.JdbcM04DepartmentCustodyReferenceQuery;
import et.edu.dbu.iams.server.inventory.JdbcM04DepartmentInventoryReferenceQuery;
import et.edu.dbu.iams.server.inventory.JdbcM04MandatoryCustodianChangeGuardQuery;
import et.edu.dbu.iams.server.inventory.QuantityStockBucketRecord;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.json.JsonCodec;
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
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real MySQL 8.0+ Slice 1 cross-module integration and concurrency verification:
 * - M01 replaceDepartments custody guard & governance_lock serialization
 * - M01 DispatchedTransferCustodyQuery blocking deactivation & ASSET_CUSTODIAN role removal
 * - M01 supervisor 409 blocking vs preserved Technician/Inspector 503 escalation
 * - M02 DepartmentService.archiveDepartment guard
 * - M03 OD-M05-P01 mandatory_custodian false -> true guard
 * - M04 TypedAssetLockRequest + lockDependenciesAndTypesForUpdate (with drift rollback)
 * - M04 split-phase preparePairedMovement / recordPreparedPairedMovement & unchanged M04 legacy path
 */
class M05Slice1CrossModuleIT {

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

    private static long deptAId;
    private static long deptBId;
    private static long deptEmptyId;
    private static long loc1Id;
    private static long loc2Id;
    private static long catId;
    private static long laptopTypeId;
    private static long paperTypeId;
    private static long custodianUserId;
    private static long allocatedAssetId;
    private static long centralPaperBucketId;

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
        fixedClock = Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneId.of("Africa/Addis_Ababa"));
        services = ServerServices.createDefault(runtimeConfig, runtimeDbManager);

        String bootChallenge = services.bootstrapService().issueChallenge().rawChallenge();
        UserSummaryDto adminUser = services.bootstrapService().bootstrapInitialAdmin(
                new BootstrapAdminRequest(
                        "DBU-S1-ADM",
                        "s1admin",
                        "s1admin@dbu.edu.et",
                        "Slice1 Admin",
                        "StrongPass#2026"
                ),
                bootChallenge,
                true,
                "req-s1-boot"
        );
        adminPrincipal = toPrincipal(adminUser);

        DepartmentDto deptA = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("CS-S1", "Computer Science"), "req-s1-da");
        DepartmentDto deptB = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("EE-S1", "Electrical Engineering"), "req-s1-db");
        DepartmentDto deptEmpty = services.departmentService().createDepartment(
                adminPrincipal, new CreateDepartmentRequest("ARC-S1", "Archive Dept"), "req-s1-dc");
        deptAId = deptA.departmentId();
        deptBId = deptB.departmentId();
        deptEmptyId = deptEmpty.departmentId();

        LocationDto loc1 = services.locationService().createLocation(
                adminPrincipal,
                new CreateLocationRequest(null, LocationType.BUILDING, "Main Store", "LOC-S1-1", null),
                "req-s1-l1");
        LocationDto loc2 = services.locationService().createLocation(
                adminPrincipal,
                new CreateLocationRequest(null, LocationType.BUILDING, "CS Lab", "LOC-S1-2", null),
                "req-s1-l2");
        loc1Id = loc1.locationId();
        loc2Id = loc2.locationId();

        UserSummaryDto manager = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest(
                        "DBU-S1-MGR", "s1mgr", "s1mgr@dbu.edu.et", "Slice1 Manager",
                        "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_MANAGER),
                        Set.of(),
                        InventoryScopeDto.institutionWide()
                ),
                "req-s1-mgr"
        );
        managerPrincipal = toPrincipal(manager);

        UserSummaryDto custodian = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest(
                        "DBU-S1-CUST", "s1cust", "s1cust@dbu.edu.et", "Slice1 Custodian",
                        "StrongPass#2026",
                        Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_CUSTODIAN),
                        Set.of(deptAId, deptBId),
                        null
                ),
                "req-s1-cust"
        );
        custodianUserId = custodian.userId();

        AssetCategoryDto cat = services.assetCategoryService().createCategory(
                managerPrincipal, new CreateAssetCategoryRequest("IT-S1", "IT Equipment", "Slice 1"), "req-s1-cat");
        catId = cat.categoryId();

        AssetTypeDto laptopType = services.assetTypeService().createAssetType(
                managerPrincipal,
                new CreateAssetTypeRequest(catId, "LAP-S1", "Laptop", "Dell", "Lat55", null,
                        InventoryMode.INDIVIDUALLY_TRACKED, true, false),
                "req-s1-t1");
        laptopTypeId = laptopType.assetTypeId();

        AssetTypeDto paperType = services.assetTypeService().createAssetType(
                managerPrincipal,
                new CreateAssetTypeRequest(catId, "PAP-S1", "A4 Paper", null, null, null,
                        InventoryMode.QUANTITY_TRACKED, false, false),
                "req-s1-t2");
        paperTypeId = paperType.assetTypeId();

        AcquisitionDetailDto acq = services.acquisitionService().createAcquisition(
                managerPrincipal,
                new CreateAcquisitionRequest(
                        null,
                        AcquisitionType.PURCHASE,
                        LocalDate.of(2026, 12, 1),
                        "Vendor",
                        null,
                        List.of(
                                new CreateAcquisitionLineRequest(
                                        laptopTypeId, new BigDecimal("1000.00"), "ETB", 2, 0,
                                        null, null, null, null, "Laptop"),
                                new CreateAcquisitionLineRequest(
                                        paperTypeId, new BigDecimal("10.00"), "ETB", 25, 0,
                                        null, null, null, null, "Paper")
                        )
                ),
                "req-s1-acq"
        );
        long laptopLineId = acq.lines().stream()
                .filter(l -> l.assetTypeId() == laptopTypeId).findFirst().orElseThrow().acquisitionLineId();
        long paperLineId = acq.lines().stream()
                .filter(l -> l.assetTypeId() == paperTypeId).findFirst().orElseThrow().acquisitionLineId();

        services.acquisitionService().recordDelivery(
                managerPrincipal,
                acq.acquisitionId(),
                laptopLineId,
                new RecordDeliveryRequest(LocalDate.of(2026, 12, 2), 2, "DN-1", "Delivered"),
                "req-s1-del1"
        );
        services.acquisitionService().recordDelivery(
                managerPrincipal,
                acq.acquisitionId(),
                paperLineId,
                new RecordDeliveryRequest(LocalDate.of(2026, 12, 2), 25, "DN-2", "Delivered"),
                "req-s1-del2"
        );

        RegisterIndividualAssetsResponse regResp = services.inventoryRegistrationService().registerIndividualAssets(
                managerPrincipal,
                new RegisterIndividualAssetsRequest(
                        acq.acquisitionId(),
                        laptopLineId,
                        laptopTypeId,
                        List.of(new RegisterIndividualAssetItemRequest(
                                "DBU-S1-001", "SN-S1-001", loc1Id, AssetCondition.NEW))
                ),
                "req-s1-reg1"
        );
        allocatedAssetId = regResp.assets().get(0).assetId();

        var receiptResp = services.inventoryRegistrationService().recordStockReceipt(
                managerPrincipal,
                new RecordStockReceiptRequest(acq.acquisitionId(), paperLineId, paperTypeId, loc1Id, 15),
                "req-s1-rec1"
        );
        centralPaperBucketId = receiptResp.bucket().bucketId();

        // Allocate asset into Dept A with custodianUserId holding active individual custody
        services.transactionManager().executeVoid(conn ->
                services.inventoryAssetLifecycleGateway().updateAssetState(
                        conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                allocatedAssetId,
                                OperationalState.IN_SERVICE,
                                AssetCondition.GOOD,
                                AllocationState.ALLOCATED,
                                false,
                                null,
                                deptAId,
                                custodianUserId,
                                loc2Id,
                                VerificationState.PENDING,
                                null,
                                null,
                                managerPrincipal.userId(),
                                fixedClock.instant()
                        )
                ));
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
    void membershipCustodyGuardBlocksDependentDeptAndPermitsIndependentDeptUnderGovernanceLock() throws Exception {
        // Removing Dept B while holding Dept A custody -> succeeds (200)
        UserSummaryDto afterRemovingB = services.userAccountService().replaceDepartments(
                adminPrincipal, custodianUserId,
                new UpdateDepartmentsRequest(Set.of(deptAId), "Leave CS only"), "req-s1-rep1");
        assertEquals(Set.of(deptAId), afterRemovingB.departmentIds());

        // Attempting to remove Dept A while holding active custody in Dept A -> 409 CONFLICT
        ApiException conflict = assertThrows(ApiException.class, () ->
                services.userAccountService().replaceDepartments(
                        adminPrincipal, custodianUserId,
                        new UpdateDepartmentsRequest(Set.of(deptBId), "Move dept"), "req-s1-rep2"));
        assertEquals(409, conflict.getHttpStatus());
        assertEquals(List.of("DBU-S1-001"), conflict.getDetails().get("currentCustodyTags"));

        // Restore Dept B for subsequent tests
        services.userAccountService().replaceDepartments(
                adminPrincipal, custodianUserId,
                new UpdateDepartmentsRequest(Set.of(deptAId, deptBId), "Restore both"), "req-s1-rep3");

        // Concurrent governance_lock test: deactivateUser holds governance_lock while replaceDepartments waits cleanly
        CountDownLatch insideCustodyQuery = new CountDownLatch(1);
        CountDownLatch releaseDeactivate = new CountDownLatch(1);
        ActiveCustodyQuery gatedCustody = (conn, uid) -> {
            insideCustodyQuery.countDown();
            try {
                assertTrue(releaseDeactivate.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new JdbcActiveCustodyQuery().findAndLockActiveCustodyTags(conn, uid);
        };
        ServerServices gatedServices = ServerServices.create(
                runtimeConfig, runtimeDbManager, new JdbcDepartmentDirectory(), new JdbcAssetCategoryDirectory(),
                gatedCustody, new JdbcM04DepartmentCustodyReferenceQuery(),
                (conn, uid) -> List.of(),
                (conn, check) -> DeactivationTransferGuard.DeactivationTransferBlocks.none(),
                (conn, uid, roles) -> List.of(),
                new FailClosedEscalationQueueGateway(),
                new JdbcAssetTypeInventoryReferenceQuery(),
                new et.edu.dbu.iams.server.integration.FailClosedProvisionRequestLineDirectory(),
                new JdbcLocationInventoryReferenceQuery(),
                new JdbcM04DepartmentInventoryReferenceQuery(),
                new JdbcM04MandatoryCustodianChangeGuardQuery(),
                fixedClock
        );

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> deactFuture = pool.submit(() -> {
                try {
                    gatedServices.accountLifecycleService().deactivateUser(
                            adminPrincipal, custodianUserId, "Deactivate test", "req-race-d");
                    return 200;
                } catch (ApiException ex) {
                    return ex.getHttpStatus();
                }
            });
            assertTrue(insideCustodyQuery.await(10, TimeUnit.SECONDS));
            Future<UserSummaryDto> replaceFuture = pool.submit(() ->
                    gatedServices.userAccountService().replaceDepartments(
                            adminPrincipal, custodianUserId,
                            new UpdateDepartmentsRequest(Set.of(deptAId), "Drop B concurrently"), "req-race-r"));
            Thread.sleep(100);
            assertFalse(replaceFuture.isDone(), "replaceDepartments must serialize behind governance_lock");
            releaseDeactivate.countDown();

            assertEquals(409, deactFuture.get(10, TimeUnit.SECONDS));
            assertEquals(Set.of(deptAId), replaceFuture.get(10, TimeUnit.SECONDS).departmentIds());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void dispatchedCustodianAndSupervisor409GuardsAndPreservedTechnician503WorkCorrectly() {
        UserSummaryDto supUser = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest(
                        "DBU-S1-SUP", "s1sup", "s1sup@dbu.edu.et", "Slice1 Supervisor",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(deptAId), null
                ),
                "req-s1-sup"
        );
        UserSummaryDto techUser = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest(
                        "DBU-S1-TECH", "s1tech", "s1tech@dbu.edu.et", "Slice1 Tech",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.TECHNICIAN), Set.of(), null
                ),
                "req-s1-tech"
        );
        UserSummaryDto dispTarget = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest(
                        "DBU-S1-DISP", "s1disp", "s1disp@dbu.edu.et", "Slice1 Dispatched",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_CUSTODIAN, OperationalRoleCode.REQUESTER),
                        Set.of(deptBId), null
                ),
                "req-s1-disp"
        );

        DispatchedTransferCustodyQuery activeDispatch = (conn, uid) ->
                uid == dispTarget.userId() ? List.of("TRF-2026-0001") : List.of();
        DeactivationTransferGuard deactivationGuard = (conn, check) -> {
            List<String> disp = (check.checkDispatchedDestinationCustody() && check.targetUserId() == dispTarget.userId())
                    ? List.of("TRF-2026-0001") : List.of();
            List<String> sup = (check.checkSupervisorResponsibilities() && check.targetUserId() == supUser.userId())
                    ? List.of("TRF-2026-0009") : List.of();
            return new DeactivationTransferGuard.DeactivationTransferBlocks(disp, sup);
        };
        OpenWorkflowAssignmentGateway escalationOnlyGateway = (conn, uid, affectedRoles) -> List.of("MNT-99");

        ServerServices wired = ServerServices.create(
                runtimeConfig, runtimeDbManager, new JdbcDepartmentDirectory(), new JdbcAssetCategoryDirectory(),
                new JdbcActiveCustodyQuery(), new JdbcM04DepartmentCustodyReferenceQuery(),
                activeDispatch,
                deactivationGuard,
                escalationOnlyGateway,
                new FailClosedEscalationQueueGateway(),
                new JdbcAssetTypeInventoryReferenceQuery(),
                new et.edu.dbu.iams.server.integration.FailClosedProvisionRequestLineDirectory(),
                new JdbcLocationInventoryReferenceQuery(),
                new JdbcM04DepartmentInventoryReferenceQuery(),
                new JdbcM04MandatoryCustodianChangeGuardQuery(),
                fixedClock
        );

        // 1. Dispatched destination custodian blocks deactivation (409) & ASSET_CUSTODIAN revoke/replace (409)
        ApiException deactDisp = assertThrows(ApiException.class, () ->
                wired.accountLifecycleService().deactivateUser(
                        adminPrincipal, dispTarget.userId(), "Cannot deactivate", "req-s1-dd"));
        assertEquals(409, deactDisp.getHttpStatus());
        assertEquals(List.of("TRF-2026-0001"), deactDisp.getDetails().get("transferCodes"));

        ApiException revokeCust = assertThrows(ApiException.class, () ->
                wired.userAccountService().revokeRole(
                        adminPrincipal, dispTarget.userId(), OperationalRoleCode.ASSET_CUSTODIAN, "Revoke", "req-s1-rc"));
        assertEquals(409, revokeCust.getHttpStatus());
        assertEquals(List.of("TRF-2026-0001"), revokeCust.getDetails().get("transferCodes"));

        ApiException replaceCust = assertThrows(ApiException.class, () ->
                wired.userAccountService().replaceRoles(
                        adminPrincipal, dispTarget.userId(),
                        new UpdateRolesRequest(Set.of(OperationalRoleCode.REQUESTER), "Replace"), "req-s1-rp"));
        assertEquals(409, replaceCust.getHttpStatus());

        // Unrelated role revocation (REQUESTER) is unaffected!
        UserSummaryDto afterRevokeReq = wired.userAccountService().revokeRole(
                adminPrincipal, dispTarget.userId(), OperationalRoleCode.REQUESTER, "Drop requester", "req-s1-rq");
        assertEquals(Set.of(OperationalRoleCode.ASSET_CUSTODIAN), afterRevokeReq.roles());

        // 2. Sole Supervisor Category C blocks 409 CONFLICT (never 503 escalation)
        ApiException supBlocked = assertThrows(ApiException.class, () ->
                wired.accountLifecycleService().deactivateUser(
                        adminPrincipal, supUser.userId(), "Leave", "req-s1-supblk"));
        assertEquals(409, supBlocked.getHttpStatus());
        assertEquals(List.of("TRF-2026-0009"), supBlocked.getDetails().get("transferCodes"));

        // 3. Technician preserves 503 fail-closed EscalationQueueGateway behavior
        ApiException techBlocked = assertThrows(ApiException.class, () ->
                wired.accountLifecycleService().deactivateUser(
                        adminPrincipal, techUser.userId(), "Leave", "req-s1-techblk"));
        assertEquals(503, techBlocked.getHttpStatus());
    }

    @Test
    void combinedDeactivationChecksLockDispatchedAndSupervisorTransferRowsInGloballyAscendingOrder() throws Exception {
        UserSummaryDto dualUser = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest(
                        "DBU-S1-DUAL", "s1dual", "s1dual@dbu.edu.et", "Dual Custody And Supervisor",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_CUSTODIAN, OperationalRoleCode.DEPARTMENT_SUPERVISOR),
                        Set.of(deptAId), null
                ),
                "req-s1-dual"
        );

        try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
             Statement stmt = migConn.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS it_tx_probe");
            stmt.execute("""
                    CREATE TABLE it_tx_probe (
                        transfer_id BIGINT NOT NULL PRIMARY KEY,
                        transfer_code VARCHAR(64) NOT NULL,
                        status VARCHAR(24) NOT NULL,
                        destination_custodian_user_id BIGINT NULL,
                        pending_dept_id BIGINT NULL
                    ) ENGINE=InnoDB
                    """);
            // Row 50 matches ONLY Supervisor guard; Row 100 matches ONLY Dispatched Custodian guard.
            stmt.executeUpdate("INSERT INTO it_tx_probe VALUES (50, 'TRF-2026-0050', 'REQUESTED', NULL, " + deptAId + ")");
            stmt.executeUpdate("INSERT INTO it_tx_probe VALUES (100, 'TRF-2026-0100', 'DISPATCHED', "
                    + dualUser.userId() + ", NULL)");
        }

        ServerConfig migProbeConfig = ServerConfig.fromSources(
                Map.of(
                        "IAMS_DB_URL", dbUrl,
                        "IAMS_DB_USER", migrationUser,
                        "IAMS_DB_PASSWORD", migrationPassword
                ),
                new Properties(),
                new Properties()
        );
        DatabaseManager migProbeDbManager = DatabaseManager.initialize(migProbeConfig);

        List<Long> observedSqlLockOrder = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        CountDownLatch enteredLevel14Query = new CountDownLatch(1);
        DeactivationTransferGuard combinedAscendingProbeGuard = (conn, check) -> {
            assertTrue(check.checkDispatchedDestinationCustody());
            assertTrue(check.checkSupervisorResponsibilities());
            assertEquals(Set.of(deptAId), check.targetUserDepartmentIds());
            enteredLevel14Query.countDown();
            String sql = """
                    SELECT transfer_id, transfer_code, status, destination_custodian_user_id, pending_dept_id
                    FROM it_tx_probe
                    WHERE (? = 1 AND status = 'DISPATCHED' AND destination_custodian_user_id = ?)
                       OR (? = 1 AND status = 'REQUESTED' AND pending_dept_id = ?)
                    ORDER BY transfer_id ASC
                    FOR UPDATE
                    """;
            List<String> dispatched = new java.util.ArrayList<>();
            List<String> supervisor = new java.util.ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, check.checkDispatchedDestinationCustody() ? 1 : 0);
                ps.setLong(2, check.targetUserId());
                ps.setInt(3, check.checkSupervisorResponsibilities() ? 1 : 0);
                ps.setLong(4, check.targetUserDepartmentIds().iterator().next());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long id = rs.getLong("transfer_id");
                        String code = rs.getString("transfer_code");
                        String status = rs.getString("status");
                        observedSqlLockOrder.add(id);
                        if ("DISPATCHED".equals(status)) {
                            dispatched.add(code);
                        } else if ("REQUESTED".equals(status)) {
                            supervisor.add(code);
                        }
                    }
                }
            } catch (SQLException ex) {
                throw new RuntimeException(ex);
            }
            return new DeactivationTransferGuard.DeactivationTransferBlocks(dispatched, supervisor);
        };

        ServerServices probeServices = ServerServices.create(
                migProbeConfig, migProbeDbManager, new JdbcDepartmentDirectory(), new JdbcAssetCategoryDirectory(),
                new JdbcActiveCustodyQuery(), new JdbcM04DepartmentCustodyReferenceQuery(),
                (conn, uid) -> List.of(),
                combinedAscendingProbeGuard,
                new FailClosedOpenWorkflowAssignmentGateway(),
                new FailClosedEscalationQueueGateway(),
                new JdbcAssetTypeInventoryReferenceQuery(),
                new et.edu.dbu.iams.server.integration.FailClosedProvisionRequestLineDirectory(),
                new JdbcLocationInventoryReferenceQuery(),
                new JdbcM04DepartmentInventoryReferenceQuery(),
                new JdbcM04MandatoryCustodianChangeGuardQuery(),
                fixedClock
        );

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // Case A: Holder locks ONLY higher transfer_id=100 (Dispatched).
            // Combined deactivateUser must ALREADY acquire row 50 (Supervisor) before blocking on 100.
            try (Connection holderConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
                 Connection probeConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword)) {
                holderConn.setAutoCommit(false);
                try (PreparedStatement lock100 = holderConn.prepareStatement(
                        "SELECT transfer_id FROM it_tx_probe WHERE transfer_id = 100 FOR UPDATE")) {
                    try (ResultSet rs = lock100.executeQuery()) {
                        assertTrue(rs.next());
                    }
                }

                Future<Integer> deactA = pool.submit(() -> {
                    try {
                        probeServices.accountLifecycleService().deactivateUser(
                                adminPrincipal, dualUser.userId(), "Lock order A", "req-s1-ord-a");
                        return 200;
                    } catch (ApiException ex) {
                        return ex.getHttpStatus();
                    }
                });

                assertTrue(enteredLevel14Query.await(10, TimeUnit.SECONDS));
                // Confirm deterministically via FOR UPDATE NOWAIT that row 50 is already X-locked by Thread A
                boolean row50LockedByDeact = false;
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (System.nanoTime() < deadline && !row50LockedByDeact) {
                    try (Statement nowaitStmt = probeConn.createStatement()) {
                        probeConn.setAutoCommit(false);
                        nowaitStmt.executeQuery(
                                "SELECT transfer_id FROM it_tx_probe WHERE transfer_id = 50 FOR UPDATE NOWAIT").close();
                        probeConn.rollback();
                        Thread.onSpinWait();
                    } catch (SQLException lockEx) {
                        probeConn.rollback();
                        row50LockedByDeact = true;
                    }
                }
                assertTrue(row50LockedByDeact,
                        "Expected deactivateUser to lock lower transfer_id=50 before waiting on transfer_id=100");
                assertFalse(deactA.isDone());
                holderConn.rollback();
                assertEquals(409, deactA.get(10, TimeUnit.SECONDS));
            }

            // Assert globally ascending lock sequence [50, 100] (NEVER 100 -> 50)
            assertEquals(List.of(50L, 100L), observedSqlLockOrder);

            // Case B: Holder locks ONLY lower transfer_id=50 (Supervisor).
            // Combined deactivateUser blocks on 50 and MUST NOT hold 100 prematurely.
            CountDownLatch enteredSecondRun = new CountDownLatch(1);
            observedSqlLockOrder.clear();
            DeactivationTransferGuard secondRunGuard = (conn, check) -> {
                enteredSecondRun.countDown();
                return combinedAscendingProbeGuard.lockAndEvaluateTransferBlocks(conn, check);
            };
            ServerServices secondProbeServices = ServerServices.create(
                    migProbeConfig, migProbeDbManager, new JdbcDepartmentDirectory(), new JdbcAssetCategoryDirectory(),
                    new JdbcActiveCustodyQuery(), new JdbcM04DepartmentCustodyReferenceQuery(),
                    (conn, uid) -> List.of(),
                    secondRunGuard,
                    new FailClosedOpenWorkflowAssignmentGateway(),
                    new FailClosedEscalationQueueGateway(),
                    new JdbcAssetTypeInventoryReferenceQuery(),
                    new et.edu.dbu.iams.server.integration.FailClosedProvisionRequestLineDirectory(),
                    new JdbcLocationInventoryReferenceQuery(),
                    new JdbcM04DepartmentInventoryReferenceQuery(),
                    new JdbcM04MandatoryCustodianChangeGuardQuery(),
                    fixedClock
            );

            try (Connection holderConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
                 Connection probeConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword)) {
                holderConn.setAutoCommit(false);
                try (PreparedStatement lock50 = holderConn.prepareStatement(
                        "SELECT transfer_id FROM it_tx_probe WHERE transfer_id = 50 FOR UPDATE")) {
                    try (ResultSet rs = lock50.executeQuery()) {
                        assertTrue(rs.next());
                    }
                }

                Future<Integer> deactB = pool.submit(() -> {
                    try {
                        secondProbeServices.accountLifecycleService().deactivateUser(
                                adminPrincipal, dualUser.userId(), "Lock order B", "req-s1-ord-b");
                        return 200;
                    } catch (ApiException ex) {
                        return ex.getHttpStatus();
                    }
                });

                assertTrue(enteredSecondRun.await(10, TimeUnit.SECONDS));
                // Wait briefly until Thread A has reached Level 14 (i.e. holding governance_lock -> blocked on 50)
                // Row 100 MUST still be completely unlocked (FOR UPDATE NOWAIT succeeds!)
                probeConn.setAutoCommit(false);
                try (Statement nowait100 = probeConn.createStatement();
                     ResultSet rs100 = nowait100.executeQuery(
                             "SELECT transfer_id FROM it_tx_probe WHERE transfer_id = 100 FOR UPDATE NOWAIT")) {
                    assertTrue(rs100.next());
                }
                probeConn.rollback();
                assertFalse(deactB.isDone());
                holderConn.rollback();
                assertEquals(409, deactB.get(10, TimeUnit.SECONDS));
                assertEquals(List.of(50L, 100L), observedSqlLockOrder);
            }
        } finally {
            pool.shutdownNow();
            migProbeDbManager.close();
            try (Connection migConn = DriverManager.getConnection(dbUrl, migrationUser, migrationPassword);
                 Statement cleanupStmt = migConn.createStatement()) {
                cleanupStmt.execute("DROP TABLE IF EXISTS it_tx_probe");
            }
        }
    }

    @Test
    void departmentArchiveGuardAndOdM05P01MandatoryCustodianGuardEnforceConflicts() throws Exception {
        // M02 Archive Guard: Dept A has active individual asset -> 409; Dept Empty -> 200
        ApiException archA = assertThrows(ApiException.class, () ->
                services.departmentService().archiveDepartment(
                        adminPrincipal, deptAId, "Try archive active dept", "req-s1-aa"));
        assertEquals(409, archA.getHttpStatus());

        DepartmentDto archivedEmpty = services.departmentService().archiveDepartment(
                adminPrincipal, deptEmptyId, "Safe archive empty dept", "req-s1-ae");
        assertEquals(OrganizationStatus.ARCHIVED, archivedEmpty.status());

        // M03 OD-M05-P01 Guard: clear custodian on allocated asset, verify false->true fails 409, unrelated update ok
        services.transactionManager().executeVoid(conn ->
                services.inventoryAssetLifecycleGateway().updateAssetState(
                        conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                allocatedAssetId, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                AllocationState.ALLOCATED, false, null, deptAId, null,
                                loc2Id, VerificationState.PENDING, null, null,
                                managerPrincipal.userId(), fixedClock.instant()
                        )
                ));

        UpdateAssetTypeRequest enableMandatoryCustodian = JsonCodec.mapper().readValue(
                "{\"mandatoryCustodian\":true}", UpdateAssetTypeRequest.class);
        UpdateAssetTypeRequest updateDescriptionOnly = JsonCodec.mapper().readValue(
                "{\"description\":\"Updated description\"}", UpdateAssetTypeRequest.class);

        ApiException p01Blocked = assertThrows(ApiException.class, () ->
                services.assetTypeService().updateAssetType(
                        managerPrincipal, laptopTypeId, enableMandatoryCustodian, "req-s1-p01-blk"));
        assertEquals(409, p01Blocked.getHttpStatus());

        // Unrelated update on the same asset type still succeeds
        AssetTypeDto descUpdated = services.assetTypeService().updateAssetType(
                managerPrincipal, laptopTypeId, updateDescriptionOnly, "req-s1-p01-rel");
        assertEquals("Updated description", descUpdated.description());

        // Assign custodian -> mandatory_custodian false -> true succeeds (200)
        services.transactionManager().executeVoid(conn ->
                services.inventoryAssetLifecycleGateway().updateAssetState(
                        conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                allocatedAssetId, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                AllocationState.ALLOCATED, false, null, deptAId, custodianUserId,
                                loc2Id, VerificationState.PENDING, null, null,
                                managerPrincipal.userId(), fixedClock.instant()
                        )
                ));

        AssetTypeDto p01Ok = services.assetTypeService().updateAssetType(
                managerPrincipal, laptopTypeId, enableMandatoryCustodian, "req-s1-p01-ok");
        assertTrue(p01Ok.mandatoryCustodian());
    }

    @Test
    void typedAssetLockingAndSplitPhaseStockMovementPreserveOrderAndRollbackOnDriftOrErrors() throws Exception {
        // 1. TypedAssetLockRequest acquires 2 -> 3 -> 4 -> 10 -> 11 -> 13 and returns locked metadata
        InventoryAssetLifecycleGateway.TypedAssetLockResult lockResult =
                services.transactionManager().executeInTransaction(conn ->
                        services.inventoryAssetLifecycleGateway().lockDependenciesAndTypesForUpdate(
                                conn,
                                new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                        List.of(managerPrincipal.userId()),
                                        List.of(),
                                        List.of(custodianUserId),
                                        List.of(),
                                        List.of(laptopTypeId),
                                        List.of(loc1Id, loc2Id),
                                        List.of(deptBId, deptAId),
                                        List.of(allocatedAssetId)
                                )
                        ));
        assertEquals(1, lockResult.assets().size());
        assertTrue(lockResult.categories().containsKey(catId));
        assertTrue(lockResult.assetTypes().containsKey(laptopTypeId));
        assertEquals(OrganizationStatus.ACTIVE, lockResult.departments().get(deptBId).status());

        // Archived target department fails cleanly at Level 11 -> 409 CONFLICT
        ApiException archivedDeptLock = assertThrows(ApiException.class, () ->
                services.transactionManager().executeInTransaction(conn ->
                        services.inventoryAssetLifecycleGateway().lockDependenciesAndTypesForUpdate(
                                conn,
                                new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                        List.of(managerPrincipal.userId()),
                                        List.of(), List.of(), List.of(), List.of(),
                                        List.of(), List.of(deptEmptyId), List.of(allocatedAssetId)
                                )
                        )));
        assertEquals(409, archivedDeptLock.getHttpStatus());

        // 2. Split-phase stock movement: creates missing destination bucket in Phase 1 & posts ledger in Phase 2
        services.transactionManager().executeVoid(conn -> {
            StockLedgerGateway.PreparedPairedMovement prepared = services.stockLedgerGateway().preparePairedMovement(
                    conn,
                    new StockLedgerGateway.PreparePairedMovementCommand(
                            centralPaperBucketId,
                            loc2Id,
                            deptBId,
                            StockMovementType.ALLOCATION,
                            5,
                            null,
                            "Allocate 5 reams",
                            managerPrincipal,
                            fixedClock.instant()
                    )
            );
            assertTrue(prepared.destinationCreated());
            assertEquals(catId, prepared.categoryId());
            assertEquals(paperTypeId, prepared.assetTypeId());

            StockLedgerGateway.PairedMovementResult res = services.stockLedgerGateway().recordPreparedPairedMovement(
                    conn, prepared, null, "SLICE1_ALLOC", "1", "req-s1-split1");
            assertEquals(-5, res.sourceEntry().quantityDelta());
            assertEquals(5, res.destinationEntry().quantityDelta());

            // Single-use enforcement rejects reuse in the same transaction
            assertThrows(IllegalStateException.class, () ->
                    services.stockLedgerGateway().recordPreparedPairedMovement(
                            conn, prepared, null, "SLICE1_ALLOC", "2", "req-s1-split-reuse"));
        });

        // Verify projections in MySQL: Central bucket = 10, Dept B bucket = 5
        QuantityStockRepository stockRepo = new QuantityStockRepository();
        services.transactionManager().executeVoid(conn -> {
            QuantityStockBucketRecord src = stockRepo.findBucketRecordById(conn, centralPaperBucketId).orElseThrow();
            QuantityStockBucketRecord dst = stockRepo.findBucketByIdentity(conn, paperTypeId, loc2Id, deptBId).orElseThrow();
            assertEquals(10, src.onHandQuantity());
            assertEquals(5, dst.onHandQuantity());
            stockRepo.verifyProjectionMatchesLedger(conn, src);
            stockRepo.verifyProjectionMatchesLedger(conn, dst);
        });

        // 3. Unchanged M04 recordSingleBucketMovement & recordPairedMovement continue functioning identically
        QuantityStockBucketRecord deptBBucket = services.transactionManager().executeInTransaction(conn ->
                stockRepo.findBucketByIdentity(conn, paperTypeId, loc2Id, deptBId).orElseThrow());
        var singleAdj = services.transactionManager().executeInTransaction(conn ->
                services.stockLedgerGateway().recordSingleBucketMovement(
                        conn,
                        new StockLedgerGateway.SingleBucketMovementCommand(
                                centralPaperBucketId, StockMovementType.ADJUSTMENT, 2, 0, null,
                                "RECOUNT", "Recount adjustment", null, null, "STOCK_BUCKET",
                                String.valueOf(centralPaperBucketId), managerPrincipal, "req-s1-legacy1",
                                fixedClock.instant()
                        )
                ));
        assertEquals(2, singleAdj.quantityDelta());

        var legacyPaired = services.transactionManager().executeInTransaction(conn ->
                services.stockLedgerGateway().recordPairedMovement(
                        conn,
                        new StockLedgerGateway.PairedMovementCommand(
                                centralPaperBucketId, deptBBucket.bucketId(), StockMovementType.TRANSFER,
                                2, null, "LEGACY_PAIR", "1", null, "Transfer test",
                                managerPrincipal, "req-s1-legacy2", fixedClock.instant()
                        )
                ));
        assertEquals(-2, legacyPaired.sourceEntry().quantityDelta());
        assertEquals(2, legacyPaired.destinationEntry().quantityDelta());

        // 4. Phase 1 rejects archived destination department (409) & rolls back created bucket cleanly
        ApiException splitArchived = assertThrows(ApiException.class, () ->
                services.transactionManager().executeVoid(conn ->
                        services.stockLedgerGateway().preparePairedMovement(
                                conn,
                                new StockLedgerGateway.PreparePairedMovementCommand(
                                        centralPaperBucketId, loc2Id, deptEmptyId, StockMovementType.ALLOCATION,
                                        1, null, null, managerPrincipal, fixedClock.instant()
                                )
                        )));
        assertEquals(409, splitArchived.getHttpStatus());
        boolean emptyAfterArchive = services.transactionManager().executeInTransaction(conn ->
                stockRepo.findBucketByIdentity(conn, paperTypeId, loc2Id, deptEmptyId).isEmpty());
        assertTrue(emptyAfterArchive);

        // 5. Deterministic pre-read-vs-locked drift abort in TypedAssetLockRequest + inactive actor 403
        CountDownLatch preReadDone = new CountDownLatch(1);
        CountDownLatch concurrentUpdateCommitted = new CountDownLatch(1);
        IndividualAssetRepository driftHookRepo = new IndividualAssetRepository() {
            @Override
            public List<TypedAssetLockHints> findTypedLockHintsByAssetIds(Connection conn, List<Long> assetIds) {
                List<TypedAssetLockHints> hints = super.findTypedLockHintsByAssetIds(conn, assetIds);
                preReadDone.countDown();
                try {
                    assertTrue(concurrentUpdateCommitted.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return hints;
            }
        };
        InventoryAssetLifecycleGateway driftGateway = new JdbcInventoryAssetLifecycleGateway(driftHookRepo);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> updater = pool.submit(() -> {
                try {
                    assertTrue(preReadDone.await(10, TimeUnit.SECONDS));
                    services.transactionManager().executeVoid(conn ->
                            services.inventoryAssetLifecycleGateway().updateAssetState(
                                    conn,
                                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                                            allocatedAssetId, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                            AllocationState.ALLOCATED, false, null, deptAId, custodianUserId,
                                            loc1Id, VerificationState.PENDING, null, null,
                                            managerPrincipal.userId(), fixedClock.instant()
                                    )
                            ));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    concurrentUpdateCommitted.countDown();
                }
            });

            ApiException driftConflict = assertThrows(ApiException.class, () ->
                    services.transactionManager().executeInTransaction(conn ->
                            driftGateway.lockDependenciesAndTypesForUpdate(
                                    conn,
                                    new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                            List.of(managerPrincipal.userId()),
                                            List.of(), List.of(), List.of(), List.of(),
                                            List.of(), List.of(), List.of(allocatedAssetId)
                                    )
                            )));
            assertEquals(409, driftConflict.getHttpStatus());
            updater.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        // Restore loc2Id on allocatedAssetId & test deactivated acting user 403
        services.transactionManager().executeVoid(conn ->
                services.inventoryAssetLifecycleGateway().updateAssetState(
                        conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                allocatedAssetId, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                                AllocationState.ALLOCATED, false, null, deptAId, custodianUserId,
                                loc2Id, VerificationState.PENDING, null, null,
                                managerPrincipal.userId(), fixedClock.instant()
                        )
                ));
        UserSummaryDto tempActor = services.userAccountService().createUser(
                adminPrincipal,
                new CreateUserRequest(
                        "DBU-S1-INACT", "s1inact", "s1inact@dbu.edu.et", "Inactive Actor",
                        "StrongPass#2026", Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), InventoryScopeDto.institutionWide()
                ),
                "req-s1-inact"
        );
        services.accountLifecycleService().deactivateUser(
                adminPrincipal, tempActor.userId(), "Deactivate actor", "req-s1-deact");
        ApiException inactiveActorEx = assertThrows(ApiException.class, () ->
                services.transactionManager().executeInTransaction(conn ->
                        services.inventoryAssetLifecycleGateway().lockDependenciesAndTypesForUpdate(
                                conn,
                                new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                        List.of(tempActor.userId()),
                                        List.of(), List.of(), List.of(), List.of(),
                                        List.of(), List.of(), List.of(allocatedAssetId)
                                )
                        )));
        assertEquals(403, inactiveActorEx.getHttpStatus());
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
