package et.edu.dbu.iams.server;

import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.CancelReservationRequest;
import et.edu.dbu.iams.contracts.CancelUnfulfilledRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.CreateProvisionFulfillmentRequest;
import et.edu.dbu.iams.contracts.CreateProvisionRequest;
import et.edu.dbu.iams.contracts.CreateProvisionReservationRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.ExpireDueReservationsResponse;
import et.edu.dbu.iams.contracts.ExtendReservationRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.ProposedTypeResolutionAction;
import et.edu.dbu.iams.contracts.ProposedTypeStatus;
import et.edu.dbu.iams.contracts.ProvisionApprovalState;
import et.edu.dbu.iams.contracts.ProvisionDecision;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentResultDto;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentState;
import et.edu.dbu.iams.contracts.ProvisionLineKind;
import et.edu.dbu.iams.contracts.ProvisionRequestDetailDto;
import et.edu.dbu.iams.contracts.ProvisionRequestLineDto;
import et.edu.dbu.iams.contracts.ProvisionRequestLineInput;
import et.edu.dbu.iams.contracts.ProvisionReservationDetailDto;
import et.edu.dbu.iams.contracts.ProvisionReservationKind;
import et.edu.dbu.iams.contracts.ProvisionReservationState;
import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetItemRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.ResolveProposedTypeRequest;
import et.edu.dbu.iams.contracts.SetProvisionPriorityRequest;
import et.edu.dbu.iams.contracts.Stage1DecisionRequest;
import et.edu.dbu.iams.contracts.Stage2DecisionRequest;
import et.edu.dbu.iams.contracts.UpdateCategoryProvisionPolicyRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.contracts.VersionOnlyActionRequest;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.RolePermissionCatalog;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.MigrationRunner;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
import et.edu.dbu.iams.server.inventory.IndividualAssetRepository;
import et.edu.dbu.iams.server.inventory.QuantityStockBucketRecord;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end MySQL 8.0 integration tests for M06 Resource Provisioning & Fulfillment (V9).
 */
class M06ProvisioningAndFulfillmentIT {

    private static DatabaseManager runtimeDb;
    private static ServerServices services;
    private static AuthenticatedPrincipal admin;
    private static AuthenticatedPrincipal requester;
    private static AuthenticatedPrincipal supA;
    private static AuthenticatedPrincipal mgr;
    private static AuthenticatedPrincipal custA;
    private static AuthenticatedPrincipal samePersonAsReq;

    private static long deptAId;
    private static long locPoolId;
    private static long locDeptAId;
    private static long catId;
    private static long laptopTypeId;
    private static long paperTypeId;
    private static long acqId;
    private static long laptopLineId;
    private static long paperLineId;
    private static long paperBucketId;
    private static final AtomicInteger SEQ = new AtomicInteger(1);

    @BeforeAll
    static void init() throws Exception {
        String dbUrl = envOrProp("IAMS_IT_DB_URL", "iams.it.db.url",
                "jdbc:mysql://127.0.0.1:3306/iams_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8");
        String migUser = envOrProp("IAMS_IT_MIGRATION_USER", "iams.it.migration.user", "iams_migrator");
        String migPass = envOrProp("IAMS_IT_MIGRATION_PASSWORD", "iams.it.migration.password", null);
        String rtUser = envOrProp("IAMS_IT_RUNTIME_USER", "iams.it.runtime.user", "iams_runtime");
        String rtPass = envOrProp("IAMS_IT_RUNTIME_PASSWORD", "iams.it.runtime.password", null);
        if (migPass == null || rtPass == null) {
            throw new IllegalStateException("IAMS_IT_MIGRATION_PASSWORD and IAMS_IT_RUNTIME_PASSWORD are required.");
        }

        MigrationRunner.migrate(dbUrl, migUser, migPass);

        ServerConfig cfg = ServerConfig.fromSources(
                Map.of(
                        "IAMS_DB_URL", dbUrl,
                        "IAMS_DB_USER", rtUser,
                        "IAMS_DB_PASSWORD", rtPass
                ),
                new java.util.Properties(),
                new java.util.Properties()
        );
        runtimeDb = DatabaseManager.initialize(cfg);
        services = ServerServices.createDefault(cfg, runtimeDb);

        String tag = String.valueOf(System.currentTimeMillis() % 1_000_000);
        // Ensure admin principal via bootstrap or creating/finding an existing admin user
        admin = ensureBootstrapAdmin(tag);

        DepartmentDto deptA = services.departmentService().createDepartment(
                admin, new CreateDepartmentRequest("M06DA-" + tag, "M06 CS Dept " + tag), reqId());
        deptAId = deptA.departmentId();

        LocationDto pool = services.locationService().createLocation(
                admin, new CreateLocationRequest(null, LocationType.STORAGE_AREA, "M06-Pool-" + tag, "MP-" + tag, null), reqId());
        locPoolId = pool.locationId();
        LocationDto deptRoom = services.locationService().createLocation(
                admin, new CreateLocationRequest(null, LocationType.BUILDING, "M06-RoomA-" + tag, "MR-" + tag, null), reqId());
        locDeptAId = deptRoom.locationId();

        requester = createUser("m06req" + tag, "M06P-REQ-" + tag, Set.of(OperationalRoleCode.REQUESTER), Set.of(deptAId), null);
        supA = createUser("m06sup" + tag, "M06P-SUP-" + tag, Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(deptAId), null);
        mgr = createUser("m06mgr" + tag, "M06P-MGR-" + tag,
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.INSTITUTION_WIDE, Set.of(), Set.of()));
        custA = createUser("m06cust" + tag, "M06P-CUST-" + tag, Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(deptAId), null);
        samePersonAsReq = principalFor(requester.userId(), requester.institutionalPersonId(),
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR, OperationalRoleCode.ASSET_MANAGER), Set.of(deptAId));

        AssetCategoryDto cat = services.assetCategoryService().createCategory(
                mgr, new CreateAssetCategoryRequest("M06CAT-" + tag, "M06 Computing " + tag, "M06 test category"), reqId());
        catId = cat.categoryId();
        AssetTypeDto laptop = services.assetTypeService().createAssetType(
                mgr, new CreateAssetTypeRequest(catId, "M06LT-" + tag, "M06 Laptop " + tag, "Dell", "Lat-" + tag, "Laptop",
                        InventoryMode.INDIVIDUALLY_TRACKED, true, true), reqId());
        laptopTypeId = laptop.assetTypeId();
        AssetTypeDto paper = services.assetTypeService().createAssetType(
                mgr, new CreateAssetTypeRequest(catId, "M06PP-" + tag, "M06 Paper " + tag, "PaperCo", "A4-" + tag, "Ream",
                        InventoryMode.QUANTITY_TRACKED, false, false), reqId());
        paperTypeId = paper.assetTypeId();

        AcquisitionDetailDto acq = services.acquisitionService().createAcquisition(
                mgr, new CreateAcquisitionRequest(
                        null, AcquisitionType.PURCHASE, LocalDate.now(), "M06 Vendor", "IT test",
                        List.of(
                                new CreateAcquisitionLineRequest(laptopTypeId, new BigDecimal("50000.00"), "ETB", 10, 10, LocalDate.now(), "D1", null, null, null),
                                new CreateAcquisitionLineRequest(paperTypeId, new BigDecimal("350.00"), "ETB", 50, 50, LocalDate.now(), "D2", null, null, null)
                        )), reqId());
        acqId = acq.acquisitionId();
        laptopLineId = acq.lines().get(0).acquisitionLineId();
        paperLineId = acq.lines().get(1).acquisitionLineId();

        var receipt = services.inventoryRegistrationService().recordStockReceipt(
                mgr, new RecordStockReceiptRequest(acqId, paperLineId, paperTypeId, locPoolId, 50), reqId());
        paperBucketId = receipt.bucket().bucketId();
    }

    @AfterAll
    static void tearDown() {
        if (runtimeDb != null) {
            runtimeDb.close();
        }
    }

    @Test
    void fullThreePersonSodProposalGatePriorityAndAcquisitionLink() {
        String tag = String.valueOf(SEQ.getAndIncrement());
        // Draft with 1 catalogue line + 1 proposed line
        ProvisionRequestDetailDto draft = services.provisionRequestService().createDraft(
                requester, new CreateProvisionRequest(deptAId, "Lab Expansion " + tag, "Need units", null, List.of(
                        new ProvisionRequestLineInput(null, ProvisionLineKind.CATALOGUE_TYPE, laptopTypeId,
                                null, null, null, null, null, null, 2, "Laptops"),
                        new ProvisionRequestLineInput(null, ProvisionLineKind.PROPOSED_TYPE, null,
                                catId, "M06 Proposed Projector " + tag, "Epson", "X" + tag,
                                InventoryMode.INDIVIDUALLY_TRACKED, "HD", 3, "Proposed")
                )), reqId());
        assertEquals(ProvisionApprovalState.DRAFT, draft.summary().approvalState());
        // Verify FR-PRV-09 historical cost estimate populated on catalogue line
        assertNotNull(draft.lines().get(0).historicalCostEstimate());
        assertEquals("Historical Estimate (Non-Accounting)", draft.lines().get(0).historicalCostEstimate().label());

        ProvisionRequestDetailDto submitted = services.provisionRequestService().submit(
                requester, draft.summary().requestId(), new VersionOnlyActionRequest(draft.summary().version(), "Submit"), reqId());
        assertEquals(ProvisionApprovalState.DEPARTMENT_REVIEW, submitted.summary().approvalState());

        // Same Person ID cannot perform Stage 1 (403)
        ApiException s1Sod = assertThrows(ApiException.class, () ->
                services.provisionRequestService().decideStage1(samePersonAsReq, submitted.summary().requestId(),
                        new Stage1DecisionRequest(submitted.summary().version(), ProvisionDecision.APPROVE, null), reqId()));
        assertEquals(403, s1Sod.getHttpStatus());

        ProvisionRequestDetailDto afterS1 = services.provisionRequestService().decideStage1(
                supA, submitted.summary().requestId(),
                new Stage1DecisionRequest(submitted.summary().version(), ProvisionDecision.APPROVE, "Dept approved"), reqId());
        assertEquals(ProvisionApprovalState.ASSET_REVIEW, afterS1.summary().approvalState());

        // FR-PRV-03: Stage 2 blocked while proposed type is PENDING_REVIEW
        ApiException propGate = assertThrows(ApiException.class, () ->
                services.provisionRequestService().decideStage2(mgr, afterS1.summary().requestId(),
                        new Stage2DecisionRequest(afterS1.summary().version(), ProvisionDecision.APPROVE, null, List.of()), reqId()));
        assertEquals(409, propGate.getHttpStatus());

        // Resolve proposed type by creating a new catalogue AssetType atomically
        ProvisionRequestLineDto propLine = afterS1.lines().get(1);
        ProvisionRequestDetailDto afterProp = services.provisionRequestService().resolveProposal(
                mgr, afterS1.summary().requestId(), propLine.provisionRequestLineId(),
                new ResolveProposedTypeRequest(afterS1.summary().version(),
                        ProposedTypeResolutionAction.CREATE_NEW_TYPE, "Added to catalogue", null,
                        new CreateAssetTypeRequest(catId, null, propLine.proposedTypeName(), "Epson",
                                "X" + tag, "HD projector", InventoryMode.INDIVIDUALLY_TRACKED, true, false)), reqId());
        assertEquals(ProposedTypeStatus.CREATED_NEW_TYPE, afterProp.lines().get(1).proposedTypeStatus());
        long createdTypeId = afterProp.lines().get(1).assetTypeId();

        // FR-PRV-05 priority rank
        ProvisionRequestDetailDto prioritized = services.provisionRequestService().setPriority(
                mgr, afterProp.summary().requestId(),
                new SetProvisionPriorityRequest(afterProp.summary().version(), 1, "Top semester priority"), reqId());
        assertEquals(1, prioritized.summary().priorityRank());

        // Stage 2 partial approval
        ProvisionRequestDetailDto approved = services.provisionRequestService().decideStage2(
                mgr, prioritized.summary().requestId(),
                new Stage2DecisionRequest(prioritized.summary().version(), ProvisionDecision.PARTIAL_APPROVE, "Approve 2+2",
                        List.of(
                                new Stage2DecisionRequest.Stage2LineDecision(prioritized.lines().get(0).provisionRequestLineId(), 2),
                                new Stage2DecisionRequest.Stage2LineDecision(prioritized.lines().get(1).provisionRequestLineId(), 2)
                        )), reqId());
        assertEquals(ProvisionApprovalState.PARTIALLY_APPROVED, approved.summary().approvalState());

        // Live M03 acquisition line link validation (fk_acq_line_prov_req_line + lock order 4->5->6->15c->15d->7)
        AcquisitionDetailDto linkedAcq = services.acquisitionService().createAcquisition(
                mgr, new CreateAcquisitionRequest(null, AcquisitionType.PURCHASE, LocalDate.now(),
                        "Projector Supplier", "Linked to M06",
                        List.of(new CreateAcquisitionLineRequest(
                                createdTypeId, new BigDecimal("25000.00"), "ETB", 2, 2,
                                LocalDate.now(), "DL-1", null,
                                approved.lines().get(1).provisionRequestLineId(), "Fulfill req"))), reqId());
        assertEquals(approved.lines().get(1).provisionRequestLineId(),
                linkedAcq.lines().get(0).originatingProvisionRequestLineId());
    }

    @Test
    void stockReservationExtensionsPartialFulfillmentExpiryIdempotencyAndCancel() throws Exception {
        // Category override: default 5 days, max 2 extensions of 3 days
        services.provisionPolicyService().updateCategoryOverride(
                admin, catId, new UpdateCategoryProvisionPolicyRequest(5, 2, 3), reqId());

        ProvisionRequestDetailDto req = createApprovedStockRequest(10);
        long lineId = req.lines().get(0).provisionRequestLineId();

        // Reserve 5 reams
        ProvisionReservationDetailDto res = services.provisionReservationService().createReservation(
                mgr, req.summary().requestId(), lineId,
                new CreateProvisionReservationRequest(req.summary().version(), ProvisionReservationKind.QUANTITY_STOCK,
                        List.of(), paperBucketId, 5, null), reqId());
        assertEquals(ProvisionReservationState.ACTIVE, res.summary().state());
        assertEquals(5, res.summary().reservedQuantity());

        // 2 extensions succeed; 3rd rejected (409)
        ProvisionReservationDetailDto ext1 = services.provisionReservationService().extendReservation(
                mgr, res.summary().reservationId(),
                new ExtendReservationRequest(res.summary().version(), 3, "Pickup delayed"), reqId());
        ProvisionReservationDetailDto ext2 = services.provisionReservationService().extendReservation(
                mgr, ext1.summary().reservationId(),
                new ExtendReservationRequest(ext1.summary().version(), 3, "Still waiting"), reqId());
        assertEquals(2, ext2.summary().extensionCount());
        ApiException ext3Err = assertThrows(ApiException.class, () ->
                services.provisionReservationService().extendReservation(
                        mgr, ext2.summary().reservationId(),
                        new ExtendReservationRequest(ext2.summary().version(), 3, "Too many"), reqId()));
        assertEquals(409, ext3Err.getHttpStatus());

        // Fulfill 2 of 5 reserved reams
        ProvisionFulfillmentResultDto ful = services.provisionReservationService().fulfillLine(
                mgr, req.summary().requestId(), lineId,
                new CreateProvisionFulfillmentRequest(req.summary().version(), res.summary().reservationId(),
                        ext2.summary().version(), ProvisionReservationKind.QUANTITY_STOCK, locDeptAId, null,
                        List.of(), paperBucketId, 2, null, "Partial pickup"), reqId());
        assertEquals(2, ful.updatedLine().fulfilledQuantity());
        assertEquals(3, ful.updatedLine().reservedQuantity());

        // Backdate expiry in DB (as migrator/test setup) and run 2 CONCURRENT expiry sweeps
        try (Connection c = java.sql.DriverManager.getConnection(
                envOrProp("IAMS_IT_DB_URL", "iams.it.db.url",
                        "jdbc:mysql://127.0.0.1:3306/iams_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"),
                envOrProp("IAMS_IT_MIGRATION_USER", "iams.it.migration.user", "iams_migrator"),
                envOrProp("IAMS_IT_MIGRATION_PASSWORD", "iams.it.migration.password", null));
             PreparedStatement ps = c.prepareStatement(
                     "UPDATE provision_reservation SET expires_at_utc = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 HOUR) WHERE reservation_id = ?")) {
            ps.setLong(1, res.summary().reservationId());
            ps.executeUpdate();
        }
        CyclicBarrier expBarrier = new CyclicBarrier(2);
        ExecutorService expPool = Executors.newFixedThreadPool(2);
        ExpireDueReservationsResponse run1;
        ExpireDueReservationsResponse run2;
        try {
            Future<ExpireDueReservationsResponse> ef1 = expPool.submit(() -> {
                expBarrier.await(10, TimeUnit.SECONDS);
                return services.provisionReservationService().expireDueReservations(100, reqId());
            });
            Future<ExpireDueReservationsResponse> ef2 = expPool.submit(() -> {
                expBarrier.await(10, TimeUnit.SECONDS);
                return services.provisionReservationService().expireDueReservations(100, reqId());
            });
            run1 = ef1.get(15, TimeUnit.SECONDS);
            run2 = ef2.get(15, TimeUnit.SECONDS);
        } finally {
            expPool.shutdownNow();
        }
        ExpireDueReservationsResponse run3 = services.provisionReservationService().expireDueReservations(100, reqId());
        assertEquals(1, run1.expiredCount() + run2.expiredCount(),
                "Concurrent expiry sweeps must release the reservation exactly once.");
        assertEquals(3, run1.releasedUnitsTotal() + run2.releasedUnitsTotal(),
                "Concurrent expiry sweeps must release exactly 3 unfulfilled units total.");
        assertEquals(0, run3.expiredCount());

        // Verify approval state untouched & fulfilled=2 preserved & audit uses actor_type='SYSTEM'
        ProvisionRequestDetailDto afterExp = services.provisionRequestService().getRequestDetail(
                mgr, req.summary().requestId(), reqId());
        assertEquals(ProvisionApprovalState.APPROVED, afterExp.summary().approvalState());
        assertEquals(2, afterExp.lines().get(0).fulfilledQuantity());
        assertEquals(0, afterExp.lines().get(0).reservedQuantity());

        try (Connection c = runtimeDb.getDataSource().getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT actor_type FROM audit_log WHERE action_type = 'PROVISION_RESERVATION_EXPIRED' AND target_entity_id = ?")) {
            ps.setString(1, String.valueOf(res.summary().reservationId()));
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("SYSTEM", rs.getString("actor_type"));
            }
        }

        // Cancel remaining 8 unfulfilled units -> PARTIALLY_CANCELLED while Approval State stays APPROVED!
        ProvisionRequestDetailDto afterCancel = services.provisionRequestService().cancelUnfulfilledQuantities(
                mgr, afterExp.summary().requestId(),
                new CancelUnfulfilledRequest(afterExp.summary().version(), "No longer needed",
                        List.of(new CancelUnfulfilledRequest.LineCancellationInput(lineId, 8))), reqId());
        assertEquals(ProvisionApprovalState.APPROVED, afterCancel.summary().approvalState());
        assertEquals(ProvisionFulfillmentState.PARTIALLY_CANCELLED, afterCancel.summary().fulfillmentState());
        assertEquals(0, afterCancel.lines().get(0).remainingQuantity());
    }

    @Test
    void concurrentIndividualAssetReservationAllowsSingleWinner() throws Exception {
        String tag = "M06-CON-" + (System.currentTimeMillis() % 1_000_000) + "-" + SEQ.getAndIncrement();
        var reg = services.inventoryRegistrationService().registerIndividualAssets(
                mgr, new RegisterIndividualAssetsRequest(acqId, laptopLineId, laptopTypeId,
                        List.of(new RegisterIndividualAssetItemRequest(tag, "SN-" + tag, locPoolId, AssetCondition.NEW))), reqId());
        long assetId = reg.assets().get(0).assetId();

        ProvisionRequestDetailDto r1 = createApprovedLaptopRequest(1);
        ProvisionRequestDetailDto r2 = createApprovedLaptopRequest(1);

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> f1 = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    services.provisionReservationService().createReservation(
                            mgr, r1.summary().requestId(), r1.lines().get(0).provisionRequestLineId(),
                            new CreateProvisionReservationRequest(r1.summary().version(),
                                    ProvisionReservationKind.INDIVIDUAL_ASSETS, List.of(assetId), null, null, null), reqId());
                    return 201;
                } catch (ApiException ex) {
                    return ex.getHttpStatus();
                }
            });
            Future<Integer> f2 = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    services.provisionReservationService().createReservation(
                            mgr, r2.summary().requestId(), r2.lines().get(0).provisionRequestLineId(),
                            new CreateProvisionReservationRequest(r2.summary().version(),
                                    ProvisionReservationKind.INDIVIDUAL_ASSETS, List.of(assetId), null, null, null), reqId());
                    return 201;
                } catch (ApiException ex) {
                    return ex.getHttpStatus();
                }
            });
            int s1 = f1.get(15, TimeUnit.SECONDS);
            int s2 = f2.get(15, TimeUnit.SECONDS);
            assertTrue((s1 == 201 && s2 == 409) || (s1 == 409 && s2 == 201),
                    "Expected one 201 winner and one 409 conflict, got: " + s1 + ", " + s2);
        } finally {
            pool.shutdownNow();
        }
    }

    private ProvisionRequestDetailDto createApprovedStockRequest(int qty) {
        ProvisionRequestDetailDto d = services.provisionRequestService().createDraft(
                requester, new CreateProvisionRequest(deptAId, "Paper Req " + SEQ.getAndIncrement(), "Office supplies", null,
                        List.of(new ProvisionRequestLineInput(null, ProvisionLineKind.CATALOGUE_TYPE, paperTypeId,
                                null, null, null, null, null, null, qty, null))), reqId());
        d = services.provisionRequestService().submit(requester, d.summary().requestId(), new VersionOnlyActionRequest(d.summary().version()), reqId());
        d = services.provisionRequestService().decideStage1(supA, d.summary().requestId(),
                new Stage1DecisionRequest(d.summary().version(), ProvisionDecision.APPROVE, "OK"), reqId());
        return services.provisionRequestService().decideStage2(mgr, d.summary().requestId(),
                new Stage2DecisionRequest(d.summary().version(), ProvisionDecision.APPROVE, "OK", List.of()), reqId());
    }

    private ProvisionRequestDetailDto createApprovedLaptopRequest(int qty) {
        ProvisionRequestDetailDto d = services.provisionRequestService().createDraft(
                requester, new CreateProvisionRequest(deptAId, "Laptop Req " + SEQ.getAndIncrement(), "Lab use", null,
                        List.of(new ProvisionRequestLineInput(null, ProvisionLineKind.CATALOGUE_TYPE, laptopTypeId,
                                null, null, null, null, null, null, qty, null))), reqId());
        d = services.provisionRequestService().submit(requester, d.summary().requestId(), new VersionOnlyActionRequest(d.summary().version()), reqId());
        d = services.provisionRequestService().decideStage1(supA, d.summary().requestId(),
                new Stage1DecisionRequest(d.summary().version(), ProvisionDecision.APPROVE, "OK"), reqId());
        return services.provisionRequestService().decideStage2(mgr, d.summary().requestId(),
                new Stage2DecisionRequest(d.summary().version(), ProvisionDecision.APPROVE, "OK", List.of()), reqId());
    }

    private static AuthenticatedPrincipal ensureBootstrapAdmin(String tag) throws Exception {
        if (services.bootstrapService().isBootstrapAvailable()) {
            String token = services.bootstrapService().issueChallenge().rawChallenge();
            UserSummaryDto created = services.bootstrapService().bootstrapInitialAdmin(
                    new et.edu.dbu.iams.contracts.BootstrapAdminRequest(
                            "ADMIN-IT-" + tag, "m06admin" + tag, "m06admin" + tag + "@dbu.edu.et",
                            "M06 Admin", "StrongPass!2026"), token, true, reqId());
            return principalFor(created.userId(), created.institutionalPersonId(),
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), Set.of());
        }
        try (Connection c = runtimeDb.getDataSource().getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT u.user_id, u.institutional_person_id_canonical, u.username, u.display_name "
                             + "FROM user_account u JOIN user_role_assignment ura ON ura.user_id = u.user_id AND ura.revoked_at_utc IS NULL "
                             + "JOIN operational_role r ON r.role_id = ura.role_id AND r.role_code = 'INSTITUTIONAL_ADMINISTRATOR' "
                             + "WHERE u.account_status = 'ACTIVE' LIMIT 1");
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                throw new IllegalStateException("No active admin found in iams_test.");
            }
            return new AuthenticatedPrincipal(
                    0L, rs.getLong(1), rs.getString(2), rs.getString(2),
                    rs.getString(3), rs.getString(4), 1L,
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                    Set.of(AffiliationCode.EMPLOYEE), Set.of(), null,
                    RolePermissionCatalog.capabilitiesForRoles(Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR)),
                    30);
        }
    }

    private static AuthenticatedPrincipal createUser(
            String username, String personId, Set<OperationalRoleCode> roles,
            Set<Long> depts, InventoryScopeDto scope
    ) {
        UserSummaryDto u = services.userAccountService().createUser(
                admin, new CreateUserRequest(personId, username, username + "@dbu.edu.et",
                        "User " + username, "StrongPass!2026",
                        Set.of(AffiliationCode.EMPLOYEE), roles, depts, scope), reqId());
        return new AuthenticatedPrincipal(
                0L, u.userId(), u.institutionalPersonId(), u.institutionalPersonId().toUpperCase(),
                u.username(), u.displayName(), 1L,
                roles, Set.of(AffiliationCode.EMPLOYEE), depts, scope,
                RolePermissionCatalog.capabilitiesForRoles(roles), 30);
    }

    private static AuthenticatedPrincipal principalFor(
            long userId, String personId, Set<OperationalRoleCode> roles, Set<Long> depts
    ) {
        return new AuthenticatedPrincipal(
                0L, userId, personId, personId.toUpperCase(), "u" + userId, "User " + userId, 1L,
                roles, Set.of(AffiliationCode.EMPLOYEE), depts,
                roles.contains(OperationalRoleCode.ASSET_MANAGER)
                        ? new InventoryScopeDto(InventoryScopeMode.INSTITUTION_WIDE, Set.of(), Set.of()) : null,
                RolePermissionCatalog.capabilitiesForRoles(roles), 30);
    }

    private static String reqId() {
        return "m06-it-" + UUID.randomUUID();
    }

    private static String envOrProp(String env, String prop, String fallback) {
        String v = System.getProperty(prop);
        if (v != null && !v.isBlank()) return v;
        v = System.getenv(env);
        return (v != null && !v.isBlank()) ? v : fallback;
    }
}
