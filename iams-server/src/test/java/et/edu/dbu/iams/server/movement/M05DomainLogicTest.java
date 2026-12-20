package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.AcceptTransferRequest;
import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.AllocateIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.AllocateIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.AllocateStockRequest;
import et.edu.dbu.iams.contracts.AllocateStockResponse;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApprovalDecision;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.AssetTransferDetailDto;
import et.edu.dbu.iams.contracts.AssetTransferDto;
import et.edu.dbu.iams.contracts.CancelTransferRequest;
import et.edu.dbu.iams.contracts.CloseTransferReturnRequest;
import et.edu.dbu.iams.contracts.ConvertTransferRequest;
import et.edu.dbu.iams.contracts.CreateAssetTransferRequest;
import et.edu.dbu.iams.contracts.DispatchTransferRequest;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.PairedStockMovementResponse;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.ReturnTransferRequest;
import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.contracts.StockTransferRequest;
import et.edu.dbu.iams.contracts.TransferApprovalParty;
import et.edu.dbu.iams.contracts.TransferDecisionRequest;
import et.edu.dbu.iams.contracts.TransferMode;
import et.edu.dbu.iams.contracts.TransferStatus;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.authorization.AuthorizationDenialRecorder;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.catalogue.AssetCategoryRecord;
import et.edu.dbu.iams.server.catalogue.AssetCategoryRepository;
import et.edu.dbu.iams.server.catalogue.AssetTypeRecord;
import et.edu.dbu.iams.server.catalogue.AssetTypeRepository;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
import et.edu.dbu.iams.server.inventory.IndividualAssetRepository;
import et.edu.dbu.iams.server.inventory.JdbcStockLedgerGateway;
import et.edu.dbu.iams.server.inventory.QuantityStockBucketRecord;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.inventory.StockLedgerEntryRecord;
import et.edu.dbu.iams.server.organization.DepartmentRecord;
import et.edu.dbu.iams.server.organization.DepartmentRepository;
import et.edu.dbu.iams.server.organization.LocationRecord;
import et.edu.dbu.iams.server.organization.LocationRepository;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Focused M05 domain-logic unit tests covering dual-boundary authorization, atomic batch rollback,
 * split-phase stock call ordering, duplicate batch conflict semantics, 3-party SoD, no cancel
 * post-dispatch, optimistic locking, two-step temporary return with custody restoration/failure
 * auditing, and temporary-to-permanent conversion.
 */
class M05DomainLogicTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-17T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneId.of("Africa/Addis_Ababa"));
    private static final ZoneId TZ = ZoneId.of("Africa/Addis_Ababa");

    @Test
    void dualBoundaryAuthorizationRejectsMissingCategoryOrDestinationScope() {
        TestHarness h = new TestHarness();
        h.seedCategory(10L, "IT");
        h.seedAssetType(100L, 10L, false, InventoryMode.INDIVIDUALLY_TRACKED);
        h.seedDepartment(20L, "CS");
        h.seedDepartment(21L, "PHYS");
        h.seedLocation(30L, "Pool Room");
        h.seedLocation(31L, "CS Lab");
        h.seedAsset(1L, "TAG-001", 100L, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                AllocationState.UNALLOCATED, false, null, null, 30L);

        // Restricted Asset Manager has department 20 but lacks category 10 -> 403 FORBIDDEN
        AuthenticatedPrincipal wrongCategory = principal(500L, "P-500", Set.of(OperationalRoleCode.ASSET_MANAGER),
                InventoryScopeMode.RESTRICTED, Set.of(20L), Set.of(99L));

        ApiException catDenied = assertThrows(ApiException.class, () ->
                h.allocationService.allocateIndividualAssets(
                        wrongCategory,
                        new AllocateIndividualAssetsRequest(
                                null, 20L, 31L, null, "Batch 1", List.of(1L)),
                        "req-1"
                ));
        assertEquals(403, catDenied.getHttpStatus());
        assertEquals(1, h.rollbackCount.get());
        assertTrue(h.batches.isEmpty());
        assertTrue(h.history.isEmpty());

        // Restricted Asset Manager has category 10 but lacks destination department 20 -> 403 FORBIDDEN
        AuthenticatedPrincipal wrongDept = principal(501L, "P-501", Set.of(OperationalRoleCode.ASSET_MANAGER),
                InventoryScopeMode.RESTRICTED, Set.of(21L), Set.of(10L));

        ApiException deptDenied = assertThrows(ApiException.class, () ->
                h.allocationService.allocateIndividualAssets(
                        wrongDept,
                        new AllocateIndividualAssetsRequest(
                                null, 20L, 31L, null, "Batch 1", List.of(1L)),
                        "req-2"
                ));
        assertEquals(403, deptDenied.getHttpStatus());

        // Paired stock transfer requires source department, category, and destination department scope
        h.seedAssetType(101L, 10L, false, InventoryMode.QUANTITY_TRACKED);
        h.seedBucket(70L, 101L, 30L, 20L, 25);
        h.seedBucket(71L, 101L, 31L, 21L, 0);
        AuthenticatedPrincipal missingDestScope = principal(502L, "P-502", Set.of(OperationalRoleCode.ASSET_MANAGER),
                InventoryScopeMode.RESTRICTED, Set.of(20L), Set.of(10L));
        int batchesBefore = h.batches.size();
        ApiException stockDenied = assertThrows(ApiException.class, () ->
                h.movementService.transferStock(
                        missingDestScope,
                        new StockTransferRequest(70L, 21L, 31L, 5, "Transfer cable"),
                        "req-3"
                ));
        assertEquals(403, stockDenied.getHttpStatus());
        assertEquals(batchesBefore, h.batches.size());
        assertTrue(h.history.isEmpty());
    }

    @Test
    void bulkAllocationAtomicallyRollsBackAndListsConflictingTagsAndRejectsDuplicateBatchCode() {
        TestHarness h = new TestHarness();
        h.seedCategory(10L, "IT");
        h.seedAssetType(100L, 10L, true, InventoryMode.INDIVIDUALLY_TRACKED);
        h.seedDepartment(20L, "CS");
        h.seedLocation(30L, "Central Store");
        h.seedLocation(31L, "Lab 1");
        h.seedUser(60L, "P-60", AccountStatus.ACTIVE, Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(20L));
        h.seedAsset(1L, "DBU-PC-01", 100L, OperationalState.IN_SERVICE, AssetCondition.NEW,
                AllocationState.UNALLOCATED, false, null, null, 30L);
        h.seedAsset(2L, "DBU-PC-02", 100L, OperationalState.UNDER_MAINTENANCE, AssetCondition.GOOD,
                AllocationState.UNALLOCATED, false, null, null, 30L);
        h.seedAsset(3L, "DBU-PC-03", 100L, OperationalState.IN_SERVICE, AssetCondition.NEW,
                AllocationState.UNALLOCATED, false, null, null, 30L);
        h.openTransferAssetIds.add(3L);

        AuthenticatedPrincipal admin = wideAssetManager(900L, "P-900");

        // Mandatory custodian missing -> 400 VALIDATION_ERROR
        ApiException mandatoryMissing = assertThrows(ApiException.class, () ->
                h.allocationService.allocateIndividualAssets(
                        admin,
                        new AllocateIndividualAssetsRequest(null, 20L, 31L, null, "Lab", List.of(1L)),
                        "req-mand"
                ));
        assertEquals(400, mandatoryMissing.getHttpStatus());
        assertEquals(ApiErrorCodes.VALIDATION_ERROR, mandatoryMissing.getErrorCode());

        // Atomic failure across batch -> 409 with conflicting asset IDs/tags, zero updates or history inserts
        ApiException batchConflict = assertThrows(ApiException.class, () ->
                h.allocationService.allocateIndividualAssets(
                        admin,
                        new AllocateIndividualAssetsRequest(null, 20L, 31L, 60L, "Lab", List.of(1L, 2L, 3L)),
                        "req-batch-fail"
                ));
        assertEquals(409, batchConflict.getHttpStatus());
        assertEquals(ApiErrorCodes.CONFLICT, batchConflict.getErrorCode());
        assertEquals(2, batchConflict.getDetails().get("offendingAssetCount"));
        assertEquals(List.of("DBU-PC-02", "DBU-PC-03"), batchConflict.getDetails().get("offendingAssetTags"));
        assertEquals(AllocationState.UNALLOCATED, h.assets.get(1L).allocationState());
        assertTrue(h.history.isEmpty());
        assertTrue(h.audits.isEmpty());
        assertEquals(0, h.commitCount.get());

        // Clean 1-asset batch succeeds, then duplicate batchCode throws 409 instead of idempotent replay
        AllocateIndividualAssetsResponse ok = h.allocationService.allocateIndividualAssets(
                admin,
                new AllocateIndividualAssetsRequest("BATCH-2026-0001", 20L, 31L, 60L, "Lab PC", List.of(1L)),
                "req-batch-ok"
        );
        assertEquals(1, ok.allocatedAssets().size());
        assertEquals("BATCH-2026-0001", ok.batch().batchCode());
        assertEquals(AllocationState.ALLOCATED, h.assets.get(1L).allocationState());
        assertEquals(1, h.commitCount.get());

        int commitsBeforeDup = h.commitCount.get();
        int auditsBeforeDup = h.audits.size();
        ApiException duplicateCode = assertThrows(ApiException.class, () ->
                h.allocationService.allocateIndividualAssets(
                        admin,
                        new AllocateIndividualAssetsRequest("BATCH-2026-0001", 20L, 31L, 60L, "Replay", List.of(1L)),
                        "req-batch-dup"
                ));
        assertEquals(409, duplicateCode.getHttpStatus());
        assertEquals(commitsBeforeDup, h.commitCount.get());
        assertEquals(auditsBeforeDup, h.audits.size());
    }

    @Test
    void stockAllocationPreservesSplitPhaseOrderBeforeBatchHeaderInsert() {
        TestHarness h = new TestHarness();
        h.seedCategory(10L, "IT");
        h.seedAssetType(101L, 10L, false, InventoryMode.QUANTITY_TRACKED);
        h.seedDepartment(20L, "CS");
        h.seedLocation(30L, "Central Pool");
        h.seedLocation(31L, "CS Store");
        h.seedBucket(70L, 101L, 30L, null, 50);
        h.seedBucket(71L, 101L, 31L, 20L, 0);

        AuthenticatedPrincipal manager = wideAssetManager(901L, "P-901");
        AllocateStockResponse response = h.allocationService.allocateQuantityStock(
                manager,
                new AllocateStockRequest(null, 70L, 20L, 31L, 15, "Allocate cables"),
                "req-stock-1"
        );
        assertEquals(15, response.batch().totalQuantity());
        assertEquals(List.of(
                        "preparePairedMovement",
                        "insertBatch",
                        "recordPreparedPairedMovement",
                        "audit:STOCK_ALLOCATED_FROM_CENTRAL_POOL"
                ),
                h.callSequence
        );
        assertEquals(1, h.commitCount.get());
    }

    @Test
    void transferWorkflowEnforcesSodVersionGuardsNoCancelPostDispatchReturnRestorationAndConversion() {
        TestHarness h = new TestHarness();
        h.seedCategory(10L, "IT");
        h.seedAssetType(100L, 10L, true, InventoryMode.INDIVIDUALLY_TRACKED);
        h.seedDepartment(20L, "CS");
        h.seedDepartment(21L, "PHYS");
        h.seedLocation(30L, "CS Lab");
        h.seedLocation(31L, "PHYS Lab");
        h.seedLocation(32L, "CS Return Room");

        h.seedUser(50L, "P-SRC-CUST", AccountStatus.ACTIVE,
                Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(20L));
        h.seedUser(51L, "P-DST-CUST", AccountStatus.ACTIVE,
                Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(21L));
        h.seedUser(202L, "P-DEPT", AccountStatus.ACTIVE,
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(20L));
        h.seedUser(203L, "P-RECV", AccountStatus.ACTIVE,
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(21L));
        h.seedAsset(1L, "DBU-OSC-01", 100L, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                AllocationState.ALLOCATED, false, 20L, 50L, 30L);

        AuthenticatedPrincipal requester = principal(200L, "P-REQ",
                Set.of(OperationalRoleCode.ASSET_MANAGER), InventoryScopeMode.INSTITUTION_WIDE, Set.of(), Set.of());
        AuthenticatedPrincipal approverMgr = principal(201L, "P-MGR",
                Set.of(OperationalRoleCode.ASSET_MANAGER), InventoryScopeMode.INSTITUTION_WIDE, Set.of(), Set.of());
        AuthenticatedPrincipal approverSendingDept = principal(202L, "P-DEPT",
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), InventoryScopeMode.RESTRICTED, Set.of(20L), Set.of());
        AuthenticatedPrincipal approverReceivingDept = principal(203L, "P-RECV",
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), InventoryScopeMode.RESTRICTED, Set.of(21L), Set.of());

        // Self-transfer rejected 409 CONFLICT
        assertEquals(409, assertThrows(ApiException.class, () -> h.transferService.createTransfer(
                requester,
                new CreateAssetTransferRequest(
                        1L, TransferMode.TEMPORARY, 20L, 31L, 51L,
                        LocalDate.of(2027, 1, 15), "Need scope"),
                "req-self"
        )).getHttpStatus());

        // Mandatory custodian missing -> 400
        assertEquals(400, assertThrows(ApiException.class, () -> h.transferService.createTransfer(
                requester,
                new CreateAssetTransferRequest(
                        1L, TransferMode.TEMPORARY, 21L, 31L, null,
                        LocalDate.of(2027, 1, 15), "Missing custodian"),
                "req-nocust"
        )).getHttpStatus());

        // Valid TEMPORARY transfer created
        AssetTransferDto created = h.transferService.createTransfer(
                requester,
                new CreateAssetTransferRequest(
                        1L, TransferMode.TEMPORARY, 21L, 31L, 51L,
                        LocalDate.of(2027, 1, 15), "Joint lab project"),
                "req-create"
        );
        assertEquals(TransferStatus.REQUESTED, created.status());

        // Requester SoD blocks self-approval -> 403
        assertEquals(403, assertThrows(ApiException.class, () -> h.transferService.approveTransfer(
                requester, created.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Self ok", 0L),
                "req-sod"
        )).getHttpStatus());

        // Optimistic lock mismatch -> 409
        assertEquals(409, assertThrows(ApiException.class, () -> h.transferService.approveTransfer(
                approverMgr, created.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Wrong ver", 99L),
                "req-ver"
        )).getHttpStatus());

        // 3 distinct party approvals move REQUESTED -> APPROVED
        AssetTransferDetailDto a1 = h.transferService.approveTransfer(
                approverMgr, created.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Mgr ok", 0L), "req-a1");
        assertEquals(TransferStatus.REQUESTED, a1.transfer().status());

        // Duplicate ASSET_MANAGER party -> 409
        assertEquals(409, assertThrows(ApiException.class, () -> h.transferService.approveTransfer(
                approverMgr, created.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "Dup", 0L), "req-dup-party"
        )).getHttpStatus());

        AssetTransferDetailDto a2 = h.transferService.approveTransfer(
                approverSendingDept, created.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "Send ok", 0L), "req-a2");
        assertEquals(TransferStatus.REQUESTED, a2.transfer().status());

        AssetTransferDetailDto a3 = h.transferService.approveTransfer(
                approverReceivingDept, created.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "Recv ok", 0L), "req-a3");
        assertEquals(TransferStatus.APPROVED, a3.transfer().status());

        // Dispatch -> DISPATCHED, then cancelTransfer post-dispatch rejected 409
        AssetTransferDetailDto dispatched = h.transferService.dispatchTransfer(
                requester, created.transferId(),
                new DispatchTransferRequest("Handed over", a3.transfer().version()), "req-disp");
        assertEquals(TransferStatus.DISPATCHED, dispatched.transfer().status());

        assertEquals(409, assertThrows(ApiException.class, () -> h.transferService.cancelTransfer(
                requester, created.transferId(),
                new CancelTransferRequest("Too late", dispatched.transfer().version()), "req-cancel-late"
        )).getHttpStatus());

        // Accept temporary -> ACTIVE (owning responsible_department_id stays source dept 20!)
        AssetTransferDetailDto active = h.transferService.acceptTransfer(
                requester, created.transferId(),
                new AcceptTransferRequest("Received", dispatched.transfer().version()), "req-acc");
        assertEquals(TransferStatus.ACTIVE, active.transfer().status());
        assertEquals(20L, h.assets.get(1L).responsibleDepartmentId());
        assertEquals(51L, h.assets.get(1L).individualCustodianUserId());

        // Deactivate original source custodian before physical return -> custodian clears to NULL + failure audit
        h.users.put(50L, deactivatedUser(50L, "P-SRC-CUST"));
        AssetTransferDetailDto returned = h.transferService.returnTransfer(
                requester, created.transferId(),
                new ReturnTransferRequest(32L, AssetCondition.GOOD, "Returned cleanly", active.transfer().version()),
                "req-ret"
        );
        assertEquals(TransferStatus.RETURNED, returned.transfer().status());
        assertNull(h.assets.get(1L).individualCustodianUserId());
        assertEquals(32L, h.assets.get(1L).locationId());
        assertTrue(h.audits.stream().anyMatch(e -> "ASSET_CUSTODIAN_RESTORATION_FAILED".equals(e.actionType())));

        // Step 2 closeReturn -> COMPLETED
        AssetTransferDetailDto closed = h.transferService.closeTransferReturn(
                requester, created.transferId(),
                new CloseTransferReturnRequest("Verified", returned.transfer().version()),
                "req-close"
        );
        assertEquals(TransferStatus.COMPLETED, closed.transfer().status());

        // Second temporary transfer tests successful custody restoration AND permanent conversion
        h.users.put(50L, activeUser(50L, "P-SRC-CUST"));
        h.assets.put(1L, new IndividualAssetRecord(
                1L, "DBU-OSC-01", "DBU-OSC-01", null, 100L, 1L,
                OperationalState.IN_SERVICE, AssetCondition.GOOD, AllocationState.ALLOCATED,
                false, null, 20L, 50L, 32L, VerificationState.VERIFIED, FIXED_NOW, null,
                1L, 1L, FIXED_NOW, FIXED_NOW));
        AssetTransferDto t2 = h.transferService.createTransfer(
                requester,
                new CreateAssetTransferRequest(
                        1L, TransferMode.TEMPORARY, 21L, 31L, 51L,
                        LocalDate.of(2027, 2, 1), "Borrow #2"),
                "req-c2"
        );
        h.transferService.approveTransfer(approverMgr, t2.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "ok", 0L), "req-c2-a1");
        h.transferService.approveTransfer(approverSendingDept, t2.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "ok", 0L), "req-c2-a2");
        AssetTransferDetailDto t2App = h.transferService.approveTransfer(approverReceivingDept, t2.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "ok", 0L), "req-c2-a3");
        AssetTransferDetailDto t2Disp = h.transferService.dispatchTransfer(
                requester, t2.transferId(), new DispatchTransferRequest("dispatch", t2App.transfer().version()), "req-c2-d");
        AssetTransferDetailDto t2Active = h.transferService.acceptTransfer(
                requester, t2.transferId(), new AcceptTransferRequest("accept", t2Disp.transfer().version()), "req-c2-acc");

        AssetTransferDetailDto convReq = h.transferService.requestConversion(
                requester, t2.transferId(),
                new ConvertTransferRequest("Permanent lab transfer", t2Active.transfer().version()), "req-conv-req");
        AssetTransferDetailDto conv1 = h.transferService.decideConversion(
                approverMgr, t2.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "c1", convReq.transfer().version()), "req-cv1");
        AssetTransferDetailDto conv2 = h.transferService.decideConversion(
                approverSendingDept, t2.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "c2", conv1.transfer().version()), "req-cv2");
        AssetTransferDetailDto conv3 = h.transferService.decideConversion(
                approverReceivingDept, t2.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "c3", conv2.transfer().version()), "req-cv3");
        assertEquals(TransferStatus.COMPLETED, conv3.transfer().status());
        assertEquals(TransferMode.PERMANENT, conv3.transfer().transferMode());
        assertEquals(TransferMode.TEMPORARY, conv3.transfer().originalTransferMode());
        assertEquals(21L, h.assets.get(1L).responsibleDepartmentId());
    }

    @Test
    void multiCategoryBatchDetailRequiresAllBatchCategoriesAndTargetDepartmentScope() {
        TestHarness h = new TestHarness();
        h.seedCategory(10L, "IT");
        h.seedCategory(11L, "FURN");
        h.seedAssetType(100L, 10L, false, InventoryMode.INDIVIDUALLY_TRACKED);
        h.seedAssetType(102L, 11L, false, InventoryMode.INDIVIDUALLY_TRACKED);
        h.seedDepartment(20L, "CS");
        h.seedDepartment(21L, "PHYS");
        h.seedLocation(30L, "Central Store");
        h.seedLocation(31L, "CS Lab");
        h.seedUser(60L, "P-CUST-60", AccountStatus.ACTIVE,
                Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(20L));
        h.seedAsset(1L, "TAG-IT-1", 100L, OperationalState.IN_SERVICE, AssetCondition.NEW,
                AllocationState.UNALLOCATED, false, null, null, 30L);
        h.seedAsset(2L, "TAG-FURN-1", 102L, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                AllocationState.UNALLOCATED, false, null, null, 30L);

        AuthenticatedPrincipal wideMgr = wideAssetManager(900L, "P-900");
        AllocateIndividualAssetsResponse created = h.allocationService.allocateIndividualAssets(
                wideMgr,
                new AllocateIndividualAssetsRequest("BATCH-MULTI-1", 20L, 31L, 60L, "Multi-category setup", List.of(1L, 2L)),
                "req-multi"
        );
        long batchId = created.batch().batchId();
        h.batchCategories.put(batchId, Set.of(10L, 11L));

        // 1. Caller authorized for all batch categories retrieves detail cleanly
        AuthenticatedPrincipal allCatsMgr = principal(910L, "P-910", Set.of(OperationalRoleCode.ASSET_MANAGER),
                InventoryScopeMode.RESTRICTED, Set.of(), Set.of(10L, 11L));
        assertEquals(batchId, h.allocationService.getBatchDetail(allCatsMgr, batchId, "req-all-cats").batch().batchId());

        // Assigned custodian, dept 20 supervisor, and Institutional Admin retain read access
        AuthenticatedPrincipal assignedCustodian = principal(60L, "P-CUST-60",
                Set.of(OperationalRoleCode.ASSET_CUSTODIAN), InventoryScopeMode.INSTITUTION_WIDE, Set.of(20L), Set.of());
        AuthenticatedPrincipal dept20Sup = principal(911L, "P-911",
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), InventoryScopeMode.RESTRICTED, Set.of(20L), Set.of());
        AuthenticatedPrincipal admin = principal(912L, "P-912",
                Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), InventoryScopeMode.INSTITUTION_WIDE, Set.of(), Set.of());
        assertEquals(batchId, h.allocationService.getBatchDetail(assignedCustodian, batchId, "req-cust").batch().batchId());
        assertEquals(batchId, h.allocationService.getBatchDetail(dept20Sup, batchId, "req-sup20").batch().batchId());
        assertEquals(batchId, h.allocationService.getBatchDetail(admin, batchId, "req-adm").batch().batchId());

        // 2. Caller authorized for only one category in a multi-category batch is denied 403
        AuthenticatedPrincipal oneCatMgr = principal(913L, "P-913", Set.of(OperationalRoleCode.ASSET_MANAGER),
                InventoryScopeMode.RESTRICTED, Set.of(), Set.of(10L));
        assertEquals(403, assertThrows(ApiException.class, () ->
                h.allocationService.getBatchDetail(oneCatMgr, batchId, "req-one-cat")).getHttpStatus());

        // 3. Caller lacking target department scope (and category scope) is denied 403
        AuthenticatedPrincipal otherDeptSup = principal(914L, "P-914",
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), InventoryScopeMode.RESTRICTED, Set.of(21L), Set.of());
        AuthenticatedPrincipal otherDeptMgr = principal(915L, "P-915",
                Set.of(OperationalRoleCode.ASSET_MANAGER), InventoryScopeMode.RESTRICTED, Set.of(21L), Set.of());
        assertEquals(403, assertThrows(ApiException.class, () ->
                h.allocationService.getBatchDetail(otherDeptSup, batchId, "req-sup21")).getHttpStatus());
        assertEquals(403, assertThrows(ApiException.class, () ->
                h.allocationService.getBatchDetail(otherDeptMgr, batchId, "req-mgr21")).getHttpStatus());
    }

    @Test
    void cancelTransferRoutesRequesterThroughAuthorizationServiceAndPreservesRoleUnion() {
        TestHarness h = new TestHarness();
        h.seedCategory(10L, "IT");
        h.seedAssetType(100L, 10L, false, InventoryMode.INDIVIDUALLY_TRACKED);
        h.seedDepartment(20L, "CS");
        h.seedDepartment(21L, "PHYS");
        h.seedLocation(30L, "CS Room");
        h.seedLocation(31L, "PHYS Room");
        h.seedUser(50L, "P-50", AccountStatus.ACTIVE, Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(20L));
        h.seedUser(202L, "P-SUP20", AccountStatus.ACTIVE, Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(20L));
        h.seedUser(203L, "P-SUP21", AccountStatus.ACTIVE, Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(21L));
        h.seedAsset(1L, "AST-CANCEL-1", 100L, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                AllocationState.ALLOCATED, false, 20L, 50L, 30L);

        AuthenticatedPrincipal validRequester = principal(50L, "P-50",
                Set.of(OperationalRoleCode.ASSET_CUSTODIAN), InventoryScopeMode.INSTITUTION_WIDE, Set.of(20L), Set.of());
        AuthenticatedPrincipal outOfScopeRequester = principal(50L, "P-50",
                Set.of(OperationalRoleCode.ASSET_CUSTODIAN), InventoryScopeMode.INSTITUTION_WIDE, Set.of(21L), Set.of());
        AuthenticatedPrincipal sup20 = principal(202L, "P-SUP20",
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), InventoryScopeMode.RESTRICTED, Set.of(20L), Set.of());
        AuthenticatedPrincipal sup21 = principal(203L, "P-SUP21",
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), InventoryScopeMode.RESTRICTED, Set.of(21L), Set.of());
        AuthenticatedPrincipal scopedMgr = principal(300L, "P-MGR",
                Set.of(OperationalRoleCode.ASSET_MANAGER), InventoryScopeMode.RESTRICTED, Set.of(20L, 21L), Set.of(10L));

        // 1. Original requester with valid current source-department scope can cancel pre-dispatch
        AssetTransferDto t1 = h.transferService.createTransfer(validRequester,
                new CreateAssetTransferRequest(1L, TransferMode.PERMANENT, 21L, 31L, null, null, "Move 1"), "req-c1");
        AssetTransferDetailDto c1 = h.transferService.cancelTransfer(validRequester, t1.transferId(),
                new CancelTransferRequest("No longer needed", 0L), "req-cancel-1");
        assertEquals(TransferStatus.CANCELLED, c1.transfer().status());
        assertEquals(AllocationState.ALLOCATED, h.assets.get(1L).allocationState());

        // 2. Original requester whose source-department scope is no longer valid is denied 403 + audited denial
        AssetTransferDto t2 = h.transferService.createTransfer(validRequester,
                new CreateAssetTransferRequest(1L, TransferMode.PERMANENT, 21L, 31L, null, null, "Move 2"), "req-c2");
        int auditsBefore = h.audits.size();
        ApiException denied = assertThrows(ApiException.class, () ->
                h.transferService.cancelTransfer(outOfScopeRequester, t2.transferId(),
                        new CancelTransferRequest("Stale membership", 0L), "req-cancel-denied"));
        assertEquals(403, denied.getHttpStatus());
        assertEquals(M05WorkflowEnums.TransferStatus.REQUESTED, h.transfers.get(t2.transferId()).status());
        assertTrue(h.audits.size() > auditsBefore);
        assertEquals("AUTHORIZATION_DENIED", h.audits.get(h.audits.size() - 1).actionType());

        // 3. Eligible sending supervisor cancels cleanly; Asset Manager cancels cleanly; dispatch blocks cancel
        AssetTransferDetailDto c2 = h.transferService.cancelTransfer(sup20, t2.transferId(),
                new CancelTransferRequest("Sup cancel", 0L), "req-cancel-sup");
        assertEquals(TransferStatus.CANCELLED, c2.transfer().status());

        AssetTransferDto t3 = h.transferService.createTransfer(validRequester,
                new CreateAssetTransferRequest(1L, TransferMode.PERMANENT, 21L, 31L, null, null, "Move 3"), "req-c3");
        AssetTransferDetailDto c3 = h.transferService.cancelTransfer(scopedMgr, t3.transferId(),
                new CancelTransferRequest("Mgr cancel", 0L), "req-cancel-mgr");
        assertEquals(TransferStatus.CANCELLED, c3.transfer().status());

        // 4. Approve + dispatch blocks cancellation even for authorized actors (409)
        AssetTransferDto t4 = h.transferService.createTransfer(validRequester,
                new CreateAssetTransferRequest(1L, TransferMode.PERMANENT, 21L, 31L, null, null, "Move 4"), "req-c4");
        h.transferService.approveTransfer(scopedMgr, t4.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "ok", 0L), "req-t4-1");
        h.transferService.approveTransfer(sup20, t4.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "ok", 0L), "req-t4-2");
        AssetTransferDetailDto t4App = h.transferService.approveTransfer(sup21, t4.transferId(),
                new TransferDecisionRequest(TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE, "ok", 0L), "req-t4-3");
        AssetTransferDetailDto t4Disp = h.transferService.dispatchTransfer(sup20, t4.transferId(),
                new DispatchTransferRequest("Go", t4App.transfer().version()), "req-t4-disp");
        assertEquals(409, assertThrows(ApiException.class, () ->
                h.transferService.cancelTransfer(validRequester, t4.transferId(),
                        new CancelTransferRequest("Too late", t4Disp.transfer().version()), "req-t4-late")).getHttpStatus());
    }

    @Test
    void transferListEnforcesCollectionScopeWhenBothDepartmentFiltersAreProvided() {
        TestHarness h = new TestHarness();
        h.seedCategory(10L, "IT");
        h.seedAssetType(100L, 10L, false, InventoryMode.INDIVIDUALLY_TRACKED);
        h.seedDepartment(20L, "CS");
        h.seedDepartment(21L, "PHYS");
        h.seedDepartment(30L, "BIO");
        h.seedLocation(30L, "L20");
        h.seedLocation(31L, "L21");
        h.seedLocation(32L, "L30");
        h.seedAsset(1L, "TAG-20", 100L, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                AllocationState.ALLOCATED, false, 20L, null, 30L);
        h.seedAsset(2L, "TAG-30", 100L, OperationalState.IN_SERVICE, AssetCondition.GOOD,
                AllocationState.ALLOCATED, false, 30L, null, 32L);

        AuthenticatedPrincipal wideMgr = wideAssetManager(900L, "P-MGR-WIDE");
        AuthenticatedPrincipal admin = principal(999L, "P-ADM",
                Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), InventoryScopeMode.INSTITUTION_WIDE, Set.of(), Set.of());
        AuthenticatedPrincipal sup20 = principal(202L, "P-SUP20",
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), InventoryScopeMode.RESTRICTED, Set.of(20L), Set.of());
        AuthenticatedPrincipal sup21 = principal(203L, "P-SUP21",
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), InventoryScopeMode.RESTRICTED, Set.of(21L), Set.of());
        AuthenticatedPrincipal sup30 = principal(204L, "P-SUP30",
                Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), InventoryScopeMode.RESTRICTED, Set.of(30L), Set.of());
        AuthenticatedPrincipal cust = principal(50L, "P-CUST",
                Set.of(OperationalRoleCode.ASSET_CUSTODIAN), InventoryScopeMode.INSTITUTION_WIDE, Set.of(20L), Set.of());

        AssetTransferDto t20To21 = h.transferService.createTransfer(wideMgr,
                new CreateAssetTransferRequest(1L, TransferMode.PERMANENT, 21L, 31L, null, null, "20->21"), "req-l1");
        AssetTransferDto t30To21 = h.transferService.createTransfer(wideMgr,
                new CreateAssetTransferRequest(2L, TransferMode.PERMANENT, 21L, 31L, null, null, "30->21"), "req-l2");

        // 1. Sending-department supervisor with both filters
        var sendView = h.transferService.listTransfers(sup20, null, null, false, 20L, 21L, 0, 20, "req-v1");
        assertEquals(List.of(t20To21.transferId()),
                sendView.transfers().stream().map(AssetTransferDto::transferId).toList());

        // 2. Receiving-department supervisor with both filters
        var recvView = h.transferService.listTransfers(sup21, null, null, false, 20L, 21L, 0, 20, "req-v2");
        assertEquals(List.of(t20To21.transferId()),
                recvView.transfers().stream().map(AssetTransferDto::transferId).toList());

        // 3. Caller authorized for neither side -> 403 FORBIDDEN (also custodian cannot filter by department)
        assertEquals(403, assertThrows(ApiException.class, () ->
                h.transferService.listTransfers(sup30, null, null, false, 20L, 21L, 0, 20, "req-v3")).getHttpStatus());
        assertEquals(403, assertThrows(ApiException.class, () ->
                h.transferService.listTransfers(cust, null, null, false, 20L, 21L, 0, 20, "req-v3c")).getHttpStatus());

        // 4. Caller authorized for one side (dept 30) cannot see unrelated transfers (20->21) even when querying destination 21
        var sup30ByDestOnly = h.transferService.listTransfers(sup30, null, null, false, 30L, 21L, 0, 20, "req-v4");
        assertEquals(List.of(t30To21.transferId()),
                sup30ByDestOnly.transfers().stream().map(AssetTransferDto::transferId).toList());
        assertEquals(403, assertThrows(ApiException.class, () ->
                h.transferService.listTransfers(sup30, null, null, false, null, 21L, 0, 20, "req-v4b")).getHttpStatus());
        assertEquals(2, h.transferService.listTransfers(admin, null, null, false, null, 21L, 0, 20, "req-adm").transfers().size());
    }

    @Test
    void quantityStockAllocationLockOrderAcquiresLevel15StrictlyAfterLevel14BatchInsert() {
        TestHarness h = new TestHarness();
        h.seedCategory(10L, "IT");
        h.seedAssetType(101L, 10L, false, InventoryMode.QUANTITY_TRACKED);
        h.seedDepartment(20L, "CS");
        h.seedLocation(30L, "Central Pool");
        h.seedLocation(31L, "CS Store");
        h.seedUser(901L, "P-901", AccountStatus.ACTIVE, Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of());
        h.seedBucket(70L, 101L, 30L, null, 50);
        h.seedBucket(71L, 101L, 31L, 20L, 0);

        List<String> lockLog = new ArrayList<>();
        TransactionManager txManager = new TransactionManager(h.buildRecordingDataSource());
        AuditWriter auditWriter = (conn, ev) -> {
            lockLog.add("L17:audit:" + ev.actionType());
            h.audits.add(ev);
        };
        AuthorizationService auth = new AuthorizationService(new AuthorizationDenialRecorder(txManager, auditWriter));

        QuantityStockRepository instrumentedStockRepo = new QuantityStockRepository() {
            @Override
            public Optional<QuantityStockBucketRecord> findBucketRecordById(Connection c, long id) {
                lockLog.add("preRead:bucket:" + id);
                return Optional.ofNullable(h.buckets.get(id));
            }

            @Override
            public Optional<QuantityStockBucketRecord> findBucketByIdentity(
                    Connection c, long typeId, long locId, Long deptId) {
                lockLog.add("preRead:bucketIdentity:" + locId + ":" + deptId);
                return h.buckets.values().stream()
                        .filter(b -> b.assetTypeId() == typeId && b.locationId() == locId
                                && Objects.equals(b.responsibleDepartmentId(), deptId))
                        .findFirst();
            }

            @Override
            public Map<Long, QuantityStockBucketRecord> lockBucketsByIdsAscendingForUpdate(
                    Connection c, List<Long> ids) {
                List<Long> sorted = ids.stream().distinct().sorted().toList();
                lockLog.add("L12:bucket:" + sorted);
                Map<Long, QuantityStockBucketRecord> out = new LinkedHashMap<>();
                for (Long id : sorted) {
                    if (h.buckets.containsKey(id)) {
                        out.put(id, h.buckets.get(id));
                    }
                }
                return out;
            }

            @Override
            public void verifyProjectionMatchesLedger(Connection c, QuantityStockBucketRecord lockedBucket) {
                lockLog.add("L15:verifyProjectionMatchesLedger:" + lockedBucket.bucketId());
            }

            @Override
            public StockLedgerEntryRecord applyLockedBucketMovement(
                    Connection connection, QuantityStockBucketRecord lockedBucket, StockMovementType movementType,
                    int quantityDelta, int reservedDelta, Long acquisitionLineId, String reasonCode, String reasonText,
                    Long discrepancyReferenceId, Long bulkAllocationBatchId, String referenceEntityType,
                    String referenceEntityId, long actedByUserId, String actedByPersonId, String requestId,
                    Instant occurredAtUtc) {
                lockLog.add("L15:applyLockedBucketMovement:" + lockedBucket.bucketId() + ":batch=" + bulkAllocationBatchId);
                lockLog.add("L15:verifyProjectionMatchesLedgerExpected:" + lockedBucket.bucketId());
                QuantityStockBucketRecord updated = new QuantityStockBucketRecord(
                        lockedBucket.bucketId(), lockedBucket.assetTypeId(), lockedBucket.locationId(),
                        lockedBucket.responsibleDepartmentId(), lockedBucket.departmentScopeKey(),
                        lockedBucket.onHandQuantity() + quantityDelta,
                        lockedBucket.reservedQuantity() + reservedDelta,
                        lockedBucket.verificationState(), lockedBucket.lastVerifiedAtUtc(),
                        lockedBucket.createdAtUtc(), occurredAtUtc);
                h.buckets.put(lockedBucket.bucketId(), updated);
                return new StockLedgerEntryRecord(
                        h.seq.incrementAndGet(), lockedBucket.bucketId(), movementType,
                        quantityDelta, reservedDelta, acquisitionLineId, reasonCode, reasonText,
                        discrepancyReferenceId, bulkAllocationBatchId, referenceEntityType,
                        referenceEntityId, actedByUserId, actedByPersonId, requestId, occurredAtUtc);
            }

            @Override
            public Optional<QuantityStockBucketDto> findBucketDtoById(Connection c, long id) {
                QuantityStockBucketRecord b = h.buckets.get(id);
                return b == null ? Optional.empty() : Optional.of(new QuantityStockBucketDto(
                        b.bucketId(), b.assetTypeId(), "Cable", 10L, "IT", b.locationId(), "Loc",
                        b.responsibleDepartmentId(), null, b.onHandQuantity(), b.reservedQuantity(),
                        b.availableQuantity(), b.verificationState(), b.lastVerifiedAtUtc(),
                        b.createdAtUtc(), b.updatedAtUtc()));
            }
        };

        JdbcStockLedgerGateway realStockGateway = new JdbcStockLedgerGateway(
                instrumentedStockRepo,
                new LocationRepository() {
                    @Override
                    public Optional<LocationRecord> lockByIdForUpdate(Connection c, long id) {
                        lockLog.add("L10:location:" + id);
                        return Optional.ofNullable(h.locations.get(id));
                    }
                },
                new UserAccountRepository() {
                    @Override
                    public Optional<UserAccountRecord> lockByIdForUpdate(Connection c, long id) {
                        lockLog.add("L2:user_account:" + id);
                        return Optional.ofNullable(h.users.get(id));
                    }
                },
                new AssetCategoryRepository() {
                    @Override
                    public Map<Long, AssetCategoryRecord> lockByIdsAscendingForUpdate(
                            Connection c, java.util.Collection<Long> ids) {
                        List<Long> sorted = ids.stream().sorted().toList();
                        lockLog.add("L3:asset_category:" + sorted);
                        Map<Long, AssetCategoryRecord> out = new LinkedHashMap<>();
                        sorted.forEach(id -> {
                            if (h.categories.containsKey(id)) out.put(id, h.categories.get(id));
                        });
                        return out;
                    }
                },
                new AssetTypeRepository() {
                    @Override
                    public Optional<AssetTypeRecord> findById(Connection c, long id) {
                        lockLog.add("preRead:asset_type:" + id);
                        return Optional.ofNullable(h.assetTypes.get(id));
                    }

                    @Override
                    public Map<Long, AssetTypeRecord> lockByIdsAscendingForUpdate(
                            Connection c, java.util.Collection<Long> ids) {
                        List<Long> sorted = ids.stream().sorted().toList();
                        lockLog.add("L4:asset_type:" + sorted);
                        Map<Long, AssetTypeRecord> out = new LinkedHashMap<>();
                        sorted.forEach(id -> {
                            if (h.assetTypes.containsKey(id)) out.put(id, h.assetTypes.get(id));
                        });
                        return out;
                    }
                },
                new DepartmentRepository() {
                    @Override
                    public Optional<DepartmentRecord> lockByIdForUpdate(Connection c, long id) {
                        lockLog.add("L11:department:" + id);
                        return Optional.ofNullable(h.departments.get(id));
                    }
                }
        );

        M05CodeSequenceRepository seqRepo = new M05CodeSequenceRepository() {
            @Override
            public String nextCode(Connection c, SequenceKind kind, int year) {
                lockLog.add("L14:m05_code_sequence");
                return "BAT-2026-000777";
            }
        };
        BulkAllocationRepository batchRepo = new BulkAllocationRepository() {
            @Override
            public BulkAllocationRecord insertBatch(
                    Connection c, String code, M05WorkflowEnums.BulkBatchKind kind, long deptId, long locId,
                    Long custId, int count, int qty, String reason, long uid, String pid, String reqId, Instant ts) {
                lockLog.add("L14:bulk_allocation_batch:777");
                return new BulkAllocationRecord(777L, code, kind, deptId, locId, custId,
                        count, qty, "COMPLETED", reason, uid, pid, reqId, ts);
            }
        };

        AllocationService realAllocWithRealGateway = new AllocationService(
                txManager, seqRepo, batchRepo, new MovementHistoryRepository(),
                new IndividualAssetRepository(), instrumentedStockRepo,
                h.assetGatewayRef, realStockGateway, new UserRoleRepository(), new UserMembershipRepository(),
                auth, auditWriter, FIXED_CLOCK, TZ);

        AuthenticatedPrincipal manager = wideAssetManager(901L, "P-901");
        AllocateStockResponse response = realAllocWithRealGateway.allocateQuantityStock(
                manager,
                new AllocateStockRequest(null, 70L, 20L, 31L, 15, "Strict lock order"),
                "req-lock-order"
        );

        assertEquals(777L, response.batch().batchId());
        assertEquals(Long.valueOf(777L), response.movement().sourceLedgerEntry().bulkAllocationBatchId());
        assertEquals(Long.valueOf(777L), response.movement().destinationLedgerEntry().bulkAllocationBatchId());
        assertEquals(35, h.buckets.get(70L).onHandQuantity());
        assertEquals(15, h.buckets.get(71L).onHandQuantity());
        assertEquals(1, h.commitCount.get());

        int idxL12 = lockLog.indexOf("L12:bucket:[70, 71]");
        int idxSeq = lockLog.indexOf("L14:m05_code_sequence");
        int idxL14 = lockLog.indexOf("L14:bulk_allocation_batch:777");
        int idxL15Src = lockLog.indexOf("L15:applyLockedBucketMovement:70:batch=777");
        int idxL15Dst = lockLog.indexOf("L15:applyLockedBucketMovement:71:batch=777");
        int idxAudit = lockLog.indexOf("L17:audit:STOCK_ALLOCATED_FROM_CENTRAL_POOL");

        assertTrue(idxL12 > 0 && idxSeq > idxL12 && idxL14 > idxSeq
                        && idxL15Src > idxL14 && idxL15Dst > idxL15Src && idxAudit > idxL15Dst,
                "Unexpected lock sequence: " + lockLog);
        assertTrue(lockLog.stream().noneMatch(s -> s.startsWith("L15:verifyProjectionMatchesLedger:")),
                "Phase 1 preparePairedMovement must NOT acquire Level 15 FOR SHARE before Level 14: " + lockLog);
        // Zero L1..L12 calls after Level 14 batch header insert
        List<String> afterL14 = lockLog.subList(idxL14 + 1, lockLog.size());
        assertTrue(afterL14.stream().noneMatch(s -> s.matches("^(L2|L3|L4|L10|L11|L12):.*")),
                "No Level 1..12 locks permitted after Level 14: " + afterL14);
    }

    private static AuthenticatedPrincipal wideAssetManager(long userId, String personId) {
        return principal(userId, personId, Set.of(OperationalRoleCode.ASSET_MANAGER),
                InventoryScopeMode.INSTITUTION_WIDE, Set.of(), Set.of());
    }

    private static AuthenticatedPrincipal principal(
            long userId,
            String personId,
            Set<OperationalRoleCode> roles,
            InventoryScopeMode mode,
            Set<Long> depts,
            Set<Long> cats
    ) {
        return new AuthenticatedPrincipal(
                1000L + userId, userId, personId, personId, "user" + userId, "User " + userId, 1L,
                roles, Set.of(AffiliationCode.EMPLOYEE), depts,
                new InventoryScopeDto(mode, depts, cats), Set.of(), 30
        );
    }

    private static UserAccountRecord activeUser(long userId, String personId) {
        return new UserAccountRecord(userId, personId, personId, "u" + userId, "u" + userId,
                "u" + userId + "@dbu.edu.et", "u" + userId + "@dbu.edu.et", "User " + userId,
                AccountStatus.ACTIVE, 1L, FIXED_NOW, FIXED_NOW);
    }

    private static UserAccountRecord deactivatedUser(long userId, String personId) {
        return new UserAccountRecord(userId, personId, personId, "u" + userId, "u" + userId,
                "u" + userId + "@dbu.edu.et", "u" + userId + "@dbu.edu.et", "User " + userId,
                AccountStatus.DEACTIVATED, 2L, FIXED_NOW, FIXED_NOW);
    }

    private static final class TestHarness {
        final AtomicInteger commitCount = new AtomicInteger();
        final AtomicInteger rollbackCount = new AtomicInteger();
        final AtomicLong seq = new AtomicLong(100);
        final List<String> callSequence = new ArrayList<>();
        final List<AuditEvent> audits = new ArrayList<>();
        final Set<Long> openTransferAssetIds = new LinkedHashSet<>();
        final Map<Long, Set<Long>> batchCategories = new LinkedHashMap<>();

        final Map<Long, AssetCategoryRecord> categories = new LinkedHashMap<>();
        final Map<Long, AssetTypeRecord> assetTypes = new LinkedHashMap<>();
        final Map<Long, DepartmentRecord> departments = new LinkedHashMap<>();
        final Map<Long, LocationRecord> locations = new LinkedHashMap<>();
        final Map<Long, UserAccountRecord> users = new LinkedHashMap<>();
        final Map<Long, Set<OperationalRoleCode>> rolesByUser = new LinkedHashMap<>();
        final Map<Long, Set<Long>> deptsByUser = new LinkedHashMap<>();
        final Map<Long, IndividualAssetRecord> assets = new LinkedHashMap<>();
        final Map<Long, QuantityStockBucketRecord> buckets = new LinkedHashMap<>();
        final Map<Long, BulkAllocationRecord> batches = new LinkedHashMap<>();
        final Map<String, Long> batchCodes = new LinkedHashMap<>();
        final Map<Long, AssetTransferRecord> transfers = new LinkedHashMap<>();
        final Map<Long, List<AssetTransferApprovalRecord>> approvals = new LinkedHashMap<>();
        final List<MovementHistoryRecord> history = new ArrayList<>();

        final AllocationService allocationService;
        final InventoryMovementService movementService;
        final TransferWorkflowService transferService;
        final InventoryAssetLifecycleGateway assetGatewayRef;

        TestHarness() {
            DataSource ds = buildRecordingDataSource();
            TransactionManager txManager = new TransactionManager(ds);
            AuditWriter auditWriter = (conn, event) -> {
                callSequence.add("audit:" + event.actionType());
                audits.add(event);
            };
            AuthorizationDenialRecorder denialRecorder = new AuthorizationDenialRecorder(txManager, auditWriter);
            AuthorizationService authorizationService = new AuthorizationService(denialRecorder);

            M05CodeSequenceRepository codeRepo = new M05CodeSequenceRepository() {
                @Override
                public String nextCode(Connection connection, SequenceKind kind, int sequenceYear) {
                    long id = seq.incrementAndGet();
                    return kind.prefix() + "-" + sequenceYear + "-" + String.format("%06d", id);
                }
            };

            BulkAllocationRepository batchRepo = new BulkAllocationRepository() {
                @Override
                public BulkAllocationRecord insertBatch(
                        Connection connection, String batchCode, M05WorkflowEnums.BulkBatchKind batchKind,
                        long targetDepartmentId, long targetLocationId, Long targetCustodianUserId,
                        int itemCount, int totalQuantity, String reason, long actedByUserId,
                        String actedByPersonId, String requestId, Instant createdAtUtc) {
                    callSequence.add("insertBatch");
                    if (batchCodes.containsKey(batchCode)) {
                        throw new ApiException(409, ApiErrorCodes.CONFLICT,
                                "Bulk allocation batch code already exists: " + batchCode,
                                Map.of("batchCode", batchCode));
                    }
                    long id = seq.incrementAndGet();
                    BulkAllocationRecord rec = new BulkAllocationRecord(
                            id, batchCode, batchKind, targetDepartmentId, targetLocationId,
                            targetCustodianUserId, itemCount, totalQuantity, "COMPLETED", reason,
                            actedByUserId, actedByPersonId, requestId, createdAtUtc);
                    batches.put(id, rec);
                    batchCodes.put(batchCode, id);
                    return rec;
                }

                @Override
                public List<BulkAllocationItemRecord> insertItems(
                        Connection connection, long batchId, List<NewBatchItem> items) {
                    List<BulkAllocationItemRecord> out = new ArrayList<>();
                    for (NewBatchItem i : items) {
                        out.add(new BulkAllocationItemRecord(
                                seq.incrementAndGet(), batchId, i.itemOrder(), i.assetId(),
                                i.sourceLocationId(), i.targetLocationId(), i.assignedCustodianUserId()));
                    }
                    return out;
                }

                @Override
                public Optional<BulkAllocationRecord> findBatchById(Connection connection, long batchId) {
                    return Optional.ofNullable(batches.get(batchId));
                }

                @Override
                public List<BulkAllocationItemRecord> findItemsByBatchId(Connection connection, long batchId) {
                    return List.of();
                }
            };

            MovementHistoryRepository historyRepo = new MovementHistoryRepository() {
                @Override
                public MovementHistoryRecord insert(
                        Connection connection, M05WorkflowEnums.InventoryMovementEventType eventType,
                        long assetId, Long bulkAllocationBatchId, Long transferId,
                        Long fromDepartmentId, Long toDepartmentId, long fromLocationId, long toLocationId,
                        Long fromCustodianUserId, Long toCustodianUserId,
                        AllocationState fromAllocationState, AllocationState toAllocationState,
                        AssetCondition assetConditionAtEvent, String reason, long actedByUserId,
                        String actedByPersonId, String requestId, Instant occurredAtUtc) {
                    MovementHistoryRecord rec = new MovementHistoryRecord(
                            seq.incrementAndGet(), eventType, assetId, bulkAllocationBatchId, transferId,
                            fromDepartmentId, toDepartmentId, fromLocationId, toLocationId,
                            fromCustodianUserId, toCustodianUserId, fromAllocationState, toAllocationState,
                            assetConditionAtEvent, reason, actedByUserId, actedByPersonId, requestId, occurredAtUtc);
                    history.add(rec);
                    return rec;
                }
            };

            AssetTransferRepository transferRepo = new AssetTransferRepository() {
                @Override
                public AssetTransferRecord insertRequested(
                        Connection connection, String transferCode, M05WorkflowEnums.TransferMode transferMode,
                        long assetId, long sourceDepartmentId, long destinationDepartmentId,
                        long sourceLocationId, long destinationLocationId, Long sourceCustodianUserId,
                        Long destinationCustodianUserId, LocalDate expectedReturnDate,
                        long requestedByUserId, String requestedByPersonId, String requestReason, Instant requestedAtUtc) {
                    long id = seq.incrementAndGet();
                    AssetTransferRecord rec = new AssetTransferRecord(
                            id, transferCode, transferMode, transferMode, assetId,
                            M05WorkflowEnums.TransferStatus.REQUESTED,
                            sourceDepartmentId, destinationDepartmentId, sourceLocationId, destinationLocationId,
                            sourceCustodianUserId, destinationCustodianUserId, expectedReturnDate,
                            null, null, null, M05WorkflowEnums.ConversionStatus.NONE,
                            null, null, null, null,
                            requestedByUserId, requestedByPersonId, requestReason, requestedAtUtc,
                            null, null, null, null, null, null, null, null, null, null, 0L, requestedAtUtc);
                    transfers.put(id, rec);
                    approvals.put(id, new ArrayList<>());
                    return rec;
                }

                @Override
                public AssetTransferApprovalRecord insertApproval(
                        Connection connection, long transferId, M05WorkflowEnums.TransferApprovalPhase phase,
                        M05WorkflowEnums.TransferApprovalParty party, M05WorkflowEnums.ApprovalDecision decision,
                        long decidedByUserId, String decidedByPersonId, String decisionNotes,
                        String requestId, Instant decidedAtUtc) {
                    AssetTransferApprovalRecord rec = new AssetTransferApprovalRecord(
                            seq.incrementAndGet(), transferId, phase, party, decision,
                            decidedByUserId, decidedByPersonId, decisionNotes, requestId, decidedAtUtc);
                    approvals.computeIfAbsent(transferId, k -> new ArrayList<>()).add(rec);
                    return rec;
                }

                @Override
                public Optional<AssetTransferRecord> findById(Connection connection, long transferId) {
                    return Optional.ofNullable(transfers.get(transferId));
                }

                @Override
                public Optional<AssetTransferRecord> lockByIdForUpdate(Connection connection, long transferId) {
                    return Optional.ofNullable(transfers.get(transferId));
                }

                @Override
                public List<AssetTransferApprovalRecord> findApprovals(
                        Connection connection, long transferId, M05WorkflowEnums.TransferApprovalPhase phase) {
                    return approvals.getOrDefault(transferId, List.of()).stream()
                            .filter(a -> a.approvalPhase() == phase)
                            .toList();
                }

                @Override
                public List<AssetTransferApprovalRecord> findApprovalsForShare(
                        Connection connection, long transferId, M05WorkflowEnums.TransferApprovalPhase phase) {
                    return findApprovals(connection, transferId, phase);
                }

                @Override
                public AssetTransferRecord markCancelled(Connection c, long id, long v, String reason, Instant ts) {
                    AssetTransferRecord cur = checkVer(id, v);
                    AssetTransferRecord next = new AssetTransferRecord(
                            cur.transferId(), cur.transferCode(), cur.transferMode(), cur.originalTransferMode(),
                            cur.assetId(), M05WorkflowEnums.TransferStatus.CANCELLED, cur.sourceDepartmentId(),
                            cur.destinationDepartmentId(), cur.sourceLocationId(), cur.destinationLocationId(),
                            cur.sourceCustodianUserId(), cur.destinationCustodianUserId(), cur.expectedReturnDate(),
                            cur.returnLocationId(), cur.returnCondition(), cur.returnNotes(), cur.conversionStatus(),
                            cur.conversionRequestedByUserId(), cur.conversionRequestedByPersonId(),
                            cur.conversionRequestedAtUtc(), cur.conversionReason(), cur.requestedByUserId(),
                            cur.requestedByPersonId(), cur.requestReason(), cur.requestedAtUtc(),
                            cur.approvedAtUtc(), cur.dispatchedByUserId(), cur.dispatchedAtUtc(), cur.acceptedByUserId(),
                            cur.acceptedAtUtc(), cur.returnedByUserId(), cur.returnedAtUtc(),
                            cur.completedByUserId(), cur.completedAtUtc(), reason, v + 1, ts);
                    transfers.put(id, next);
                    return next;
                }

                @Override
                public List<AssetTransferRecord> listTransfers(
                        Connection c, InventoryCollectionScope scope, Long assetIdFilter,
                        M05WorkflowEnums.TransferStatus statusFilter,
                        M05WorkflowEnums.TransferMode modeFilter, Long srcDept, Long dstDept,
                        LocalDate overdueCutoff, long offset, int limit) {
                    return transfers.values().stream()
                            .filter(t -> {
                                if (scope.unrestrictedGlobal()) {
                                    return true;
                                }
                                boolean deptMatch = !scope.allowedDepartmentIds().isEmpty()
                                        && (scope.allowedDepartmentIds().contains(t.sourceDepartmentId())
                                        || scope.allowedDepartmentIds().contains(t.destinationDepartmentId()));
                                boolean userMatch = scope.assignedUserId() != null
                                        && (Objects.equals(t.sourceCustodianUserId(), scope.assignedUserId())
                                        || Objects.equals(t.destinationCustodianUserId(), scope.assignedUserId()));
                                return deptMatch || userMatch;
                            })
                            .filter(t -> assetIdFilter == null || t.assetId() == assetIdFilter)
                            .filter(t -> statusFilter == null || t.status() == statusFilter)
                            .filter(t -> modeFilter == null || t.transferMode() == modeFilter)
                            .filter(t -> srcDept == null || t.sourceDepartmentId() == srcDept)
                            .filter(t -> dstDept == null || t.destinationDepartmentId() == dstDept)
                            .filter(t -> overdueCutoff == null || (
                                    t.status() == M05WorkflowEnums.TransferStatus.ACTIVE
                                    && t.transferMode() == M05WorkflowEnums.TransferMode.TEMPORARY
                                    && t.expectedReturnDate() != null
                                    && t.expectedReturnDate().isBefore(overdueCutoff)))
                            .toList();
                }

                @Override
                public AssetTransferRecord markApproved(Connection c, long id, long v, Instant ts) {
                    AssetTransferRecord cur = checkVer(id, v);
                    AssetTransferRecord next = new AssetTransferRecord(
                            cur.transferId(), cur.transferCode(), cur.transferMode(), cur.originalTransferMode(),
                            cur.assetId(), M05WorkflowEnums.TransferStatus.APPROVED, cur.sourceDepartmentId(),
                            cur.destinationDepartmentId(), cur.sourceLocationId(), cur.destinationLocationId(),
                            cur.sourceCustodianUserId(), cur.destinationCustodianUserId(), cur.expectedReturnDate(),
                            cur.returnLocationId(), cur.returnCondition(), cur.returnNotes(), cur.conversionStatus(),
                            cur.conversionRequestedByUserId(), cur.conversionRequestedByPersonId(),
                            cur.conversionRequestedAtUtc(), cur.conversionReason(), cur.requestedByUserId(),
                            cur.requestedByPersonId(), cur.requestReason(), cur.requestedAtUtc(),
                            ts, cur.dispatchedByUserId(), cur.dispatchedAtUtc(), cur.acceptedByUserId(),
                            cur.acceptedAtUtc(), cur.returnedByUserId(), cur.returnedAtUtc(),
                            cur.completedByUserId(), cur.completedAtUtc(), cur.closedReason(), v + 1, ts);
                    transfers.put(id, next);
                    return next;
                }

                @Override
                public AssetTransferRecord markDispatched(Connection c, long id, long v, long u, Instant ts) {
                    AssetTransferRecord cur = checkVer(id, v);
                    AssetTransferRecord next = new AssetTransferRecord(
                            cur.transferId(), cur.transferCode(), cur.transferMode(), cur.originalTransferMode(),
                            cur.assetId(), M05WorkflowEnums.TransferStatus.DISPATCHED, cur.sourceDepartmentId(),
                            cur.destinationDepartmentId(), cur.sourceLocationId(), cur.destinationLocationId(),
                            cur.sourceCustodianUserId(), cur.destinationCustodianUserId(), cur.expectedReturnDate(),
                            cur.returnLocationId(), cur.returnCondition(), cur.returnNotes(), cur.conversionStatus(),
                            cur.conversionRequestedByUserId(), cur.conversionRequestedByPersonId(),
                            cur.conversionRequestedAtUtc(), cur.conversionReason(), cur.requestedByUserId(),
                            cur.requestedByPersonId(), cur.requestReason(), cur.requestedAtUtc(),
                            cur.approvedAtUtc(), u, ts, cur.acceptedByUserId(),
                            cur.acceptedAtUtc(), cur.returnedByUserId(), cur.returnedAtUtc(),
                            cur.completedByUserId(), cur.completedAtUtc(), cur.closedReason(), v + 1, ts);
                    transfers.put(id, next);
                    return next;
                }

                @Override
                public AssetTransferRecord markAcceptedTemporary(Connection c, long id, long v, long u, Instant ts) {
                    AssetTransferRecord cur = checkVer(id, v);
                    AssetTransferRecord next = new AssetTransferRecord(
                            cur.transferId(), cur.transferCode(), cur.transferMode(), cur.originalTransferMode(),
                            cur.assetId(), M05WorkflowEnums.TransferStatus.ACTIVE, cur.sourceDepartmentId(),
                            cur.destinationDepartmentId(), cur.sourceLocationId(), cur.destinationLocationId(),
                            cur.sourceCustodianUserId(), cur.destinationCustodianUserId(), cur.expectedReturnDate(),
                            cur.returnLocationId(), cur.returnCondition(), cur.returnNotes(), cur.conversionStatus(),
                            cur.conversionRequestedByUserId(), cur.conversionRequestedByPersonId(),
                            cur.conversionRequestedAtUtc(), cur.conversionReason(), cur.requestedByUserId(),
                            cur.requestedByPersonId(), cur.requestReason(), cur.requestedAtUtc(),
                            cur.approvedAtUtc(), cur.dispatchedByUserId(), cur.dispatchedAtUtc(), u, ts,
                            cur.returnedByUserId(), cur.returnedAtUtc(),
                            cur.completedByUserId(), cur.completedAtUtc(), cur.closedReason(), v + 1, ts);
                    transfers.put(id, next);
                    return next;
                }

                @Override
                public AssetTransferRecord markReturned(Connection c, long id, long v, long rl,
                        AssetCondition cond, String notes, long u, Instant ts) {
                    AssetTransferRecord cur = checkVer(id, v);
                    AssetTransferRecord next = new AssetTransferRecord(
                            cur.transferId(), cur.transferCode(), cur.transferMode(), cur.originalTransferMode(),
                            cur.assetId(), M05WorkflowEnums.TransferStatus.RETURNED, cur.sourceDepartmentId(),
                            cur.destinationDepartmentId(), cur.sourceLocationId(), cur.destinationLocationId(),
                            cur.sourceCustodianUserId(), cur.destinationCustodianUserId(), cur.expectedReturnDate(),
                            rl, cond, notes, cur.conversionStatus(),
                            cur.conversionRequestedByUserId(), cur.conversionRequestedByPersonId(),
                            cur.conversionRequestedAtUtc(), cur.conversionReason(), cur.requestedByUserId(),
                            cur.requestedByPersonId(), cur.requestReason(), cur.requestedAtUtc(),
                            cur.approvedAtUtc(), cur.dispatchedByUserId(), cur.dispatchedAtUtc(),
                            cur.acceptedByUserId(), cur.acceptedAtUtc(), u, ts,
                            cur.completedByUserId(), cur.completedAtUtc(), cur.closedReason(), v + 1, ts);
                    transfers.put(id, next);
                    return next;
                }

                @Override
                public AssetTransferRecord markCompletedReturn(Connection c, long id, long v, long u, Instant ts, String reason) {
                    AssetTransferRecord cur = checkVer(id, v);
                    AssetTransferRecord next = new AssetTransferRecord(
                            cur.transferId(), cur.transferCode(), cur.transferMode(), cur.originalTransferMode(),
                            cur.assetId(), M05WorkflowEnums.TransferStatus.COMPLETED, cur.sourceDepartmentId(),
                            cur.destinationDepartmentId(), cur.sourceLocationId(), cur.destinationLocationId(),
                            cur.sourceCustodianUserId(), cur.destinationCustodianUserId(), cur.expectedReturnDate(),
                            cur.returnLocationId(), cur.returnCondition(), cur.returnNotes(), cur.conversionStatus(),
                            cur.conversionRequestedByUserId(), cur.conversionRequestedByPersonId(),
                            cur.conversionRequestedAtUtc(), cur.conversionReason(), cur.requestedByUserId(),
                            cur.requestedByPersonId(), cur.requestReason(), cur.requestedAtUtc(),
                            cur.approvedAtUtc(), cur.dispatchedByUserId(), cur.dispatchedAtUtc(),
                            cur.acceptedByUserId(), cur.acceptedAtUtc(), cur.returnedByUserId(),
                            cur.returnedAtUtc(), u, ts, reason, v + 1, ts);
                    transfers.put(id, next);
                    return next;
                }

                @Override
                public AssetTransferRecord markConversionRequested(
                        Connection c, long id, long v, long u, String person, Instant ts, String reason) {
                    AssetTransferRecord cur = checkVer(id, v);
                    AssetTransferRecord next = new AssetTransferRecord(
                            cur.transferId(), cur.transferCode(), cur.transferMode(), cur.originalTransferMode(),
                            cur.assetId(), cur.status(), cur.sourceDepartmentId(),
                            cur.destinationDepartmentId(), cur.sourceLocationId(), cur.destinationLocationId(),
                            cur.sourceCustodianUserId(), cur.destinationCustodianUserId(), cur.expectedReturnDate(),
                            cur.returnLocationId(), cur.returnCondition(), cur.returnNotes(),
                            M05WorkflowEnums.ConversionStatus.PENDING, u, person, ts, reason,
                            cur.requestedByUserId(), cur.requestedByPersonId(), cur.requestReason(),
                            cur.requestedAtUtc(), cur.approvedAtUtc(), cur.dispatchedByUserId(),
                            cur.dispatchedAtUtc(), cur.acceptedByUserId(), cur.acceptedAtUtc(),
                            cur.returnedByUserId(), cur.returnedAtUtc(), cur.completedByUserId(),
                            cur.completedAtUtc(), cur.closedReason(), v + 1, ts);
                    transfers.put(id, next);
                    return next;
                }

                @Override
                public AssetTransferRecord markConvertedPermanent(Connection c, long id, long v, long u, Instant ts) {
                    AssetTransferRecord cur = checkVer(id, v);
                    AssetTransferRecord next = new AssetTransferRecord(
                            cur.transferId(), cur.transferCode(), M05WorkflowEnums.TransferMode.PERMANENT,
                            cur.originalTransferMode(), cur.assetId(), M05WorkflowEnums.TransferStatus.COMPLETED,
                            cur.sourceDepartmentId(), cur.destinationDepartmentId(), cur.sourceLocationId(),
                            cur.destinationLocationId(), cur.sourceCustodianUserId(), cur.destinationCustodianUserId(),
                            cur.expectedReturnDate(), cur.returnLocationId(), cur.returnCondition(), cur.returnNotes(),
                            M05WorkflowEnums.ConversionStatus.APPROVED, cur.conversionRequestedByUserId(),
                            cur.conversionRequestedByPersonId(), cur.conversionRequestedAtUtc(), cur.conversionReason(),
                            cur.requestedByUserId(), cur.requestedByPersonId(), cur.requestReason(),
                            cur.requestedAtUtc(), cur.approvedAtUtc(), cur.dispatchedByUserId(),
                            cur.dispatchedAtUtc(), cur.acceptedByUserId(), cur.acceptedAtUtc(),
                            cur.returnedByUserId(), cur.returnedAtUtc(), u, ts, cur.closedReason(), v + 1, ts);
                    transfers.put(id, next);
                    return next;
                }

                private AssetTransferRecord checkVer(long id, long v) {
                    AssetTransferRecord cur = transfers.get(id);
                    if (cur == null || cur.version() != v) {
                        throw new ApiException(409, ApiErrorCodes.CONFLICT, "Concurrent transfer modification.", Map.of());
                    }
                    return cur;
                }
            };

            InventoryAssetLifecycleGateway assetGateway = new InventoryAssetLifecycleGateway() {
                @Override
                public List<IndividualAssetRecord> lockAssetsForUpdate(Connection connection, List<Long> assetIds) {
                    return List.of();
                }

                @Override
                public List<IndividualAssetRecord> lockActiveLocationsAndAssetsForUpdate(
                        Connection connection, List<Long> locationIds, List<Long> assetIds) {
                    return List.of();
                }

                @Override
                public List<IndividualAssetRecord> lockDependenciesAndAssetsForUpdate(
                        Connection connection, AssetLockRequest request) {
                    return List.of();
                }

                @Override
                public TypedAssetLockResult lockDependenciesAndTypesForUpdate(
                        Connection connection, TypedAssetLockRequest request) {
                    Map<Long, UserAccountRecord> lockedUsers = new LinkedHashMap<>();
                    for (Long uid : request.actingUserIds()) {
                        UserAccountRecord u = users.getOrDefault(uid, activeUser(uid, "P-" + uid));
                        if (u.accountStatus() != AccountStatus.ACTIVE) {
                            throw ApiException.forbidden("Actor is not ACTIVE.");
                        }
                        lockedUsers.put(uid, u);
                    }
                    for (Long uid : request.userIds()) {
                        lockedUsers.putIfAbsent(uid, users.getOrDefault(uid, activeUser(uid, "P-" + uid)));
                    }
                    for (Long uid : request.targetCustodianUserIds()) {
                        UserAccountRecord u = users.get(uid);
                        if (u == null) {
                            throw ApiException.validation("Target custodian not found.", Map.of());
                        }
                        if (u.accountStatus() != AccountStatus.ACTIVE) {
                            throw ApiException.conflict("Target custodian is not ACTIVE.");
                        }
                        lockedUsers.put(uid, u);
                    }
                    List<IndividualAssetRecord> lockedAssets = new ArrayList<>();
                    Map<Long, AssetTypeRecord> lockedTypes = new LinkedHashMap<>();
                    Map<Long, AssetCategoryRecord> lockedCats = new LinkedHashMap<>();
                    for (Long aid : request.assetIds()) {
                        IndividualAssetRecord a = assets.get(aid);
                        if (a == null) {
                            throw ApiException.notFound("Asset not found.");
                        }
                        lockedAssets.add(a);
                        AssetTypeRecord t = assetTypes.get(a.assetTypeId());
                        if (t != null) {
                            lockedTypes.put(t.assetTypeId(), t);
                            AssetCategoryRecord c = categories.get(t.categoryId());
                            if (c != null) {
                                lockedCats.put(c.categoryId(), c);
                            }
                        }
                    }
                    Map<Long, LocationRecord> lockedLocs = new LinkedHashMap<>();
                    for (Long lid : request.targetLocationIds()) {
                        LocationRecord l = locations.get(lid);
                        if (l == null) {
                            throw ApiException.notFound("Location not found.");
                        }
                        lockedLocs.put(lid, l);
                    }
                    Map<Long, DepartmentRecord> lockedDepts = new LinkedHashMap<>();
                    for (Long did : request.targetDepartmentIds()) {
                        DepartmentRecord d = departments.get(did);
                        if (d == null) {
                            throw ApiException.notFound("Department not found.");
                        }
                        lockedDepts.put(did, d);
                    }
                    return new TypedAssetLockResult(
                            lockedAssets, lockedCats, lockedTypes, lockedUsers, lockedLocs, lockedDepts);
                }

                @Override
                public IndividualAssetRecord updateAssetState(Connection connection, AssetStateMutation mutation) {
                    IndividualAssetRecord cur = assets.get(mutation.assetId());
                    IndividualAssetRecord updated = new IndividualAssetRecord(
                            cur.assetId(), cur.assetTag(), cur.assetTagCanonical(), cur.serialNumber(),
                            cur.assetTypeId(), cur.acquisitionLineId(), mutation.operationalState(),
                            mutation.condition(), mutation.allocationState(), mutation.reviewerHoldActive(),
                            mutation.reviewerHoldReason(), mutation.responsibleDepartmentId(),
                            mutation.individualCustodianUserId(), mutation.locationId(),
                            mutation.verificationState(), mutation.lastVerifiedAtUtc(),
                            mutation.retiredAtUtc(), cur.createdByUserId(), mutation.updatedByUserId(),
                            cur.createdAtUtc(), mutation.updatedAtUtc());
                    assets.put(cur.assetId(), updated);
                    return updated;
                }

                @Override
                public IndividualAssetRecord updatePreLockedAssetState(
                        Connection connection, TypedAssetLockResult preLocked, AssetStateMutation mutation) {
                    return updateAssetState(connection, mutation);
                }

                @Override
                public IndividualAssetRecord releaseReservedAssetBySystem(
                        Connection connection, TypedAssetLockResult preLocked, long assetId,
                        long systemUserId, Instant updatedAtUtc) {
                    throw new UnsupportedOperationException();
                }
            };

            StockLedgerGateway stockGateway = new StockLedgerGateway() {
                @Override
                public StockLedgerEntryDto recordSingleBucketMovement(Connection connection, SingleBucketMovementCommand command) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public PairedMovementResult recordPairedMovement(Connection connection, PairedMovementCommand command) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public PreparedPairedMovement preparePairedMovement(
                        Connection connection, PreparePairedMovementCommand command) {
                    callSequence.add("preparePairedMovement");
                    QuantityStockBucketRecord src = buckets.get(command.sourceBucketId());
                    QuantityStockBucketRecord dst = buckets.values().stream()
                            .filter(b -> b.locationId() == command.destinationLocationId()
                                    && Objects.equals(b.responsibleDepartmentId(), command.destinationDepartmentId()))
                            .findFirst()
                            .orElseThrow();
                    long catId = assetTypes.get(src.assetTypeId()).categoryId();
                    return new PreparedPairedMovement(
                            connection, catId, src.assetTypeId(), src, dst, false,
                            command.movementType(), command.quantity(), command.reasonCode(),
                            command.reasonText(), command.actor(), command.occurredAtUtc());
                }

                @Override
                public PairedMovementResult recordPreparedPairedMovement(
                        Connection connection, PreparedPairedMovement prepared, Long bulkAllocationBatchId,
                        String referenceEntityType, String referenceEntityId, String requestId) {
                    callSequence.add("recordPreparedPairedMovement");
                    StockLedgerEntryDto e1 = new StockLedgerEntryDto(
                            seq.incrementAndGet(), prepared.sourceBucket().bucketId(), prepared.movementType(),
                            -prepared.quantity(), 0, null, prepared.reasonCode(), prepared.reasonText(),
                            null, bulkAllocationBatchId, referenceEntityType, referenceEntityId,
                            prepared.actor().userId(), prepared.actor().institutionalPersonId(), requestId,
                            prepared.occurredAtUtc());
                    StockLedgerEntryDto e2 = new StockLedgerEntryDto(
                            seq.incrementAndGet(), prepared.destinationBucket().bucketId(), prepared.movementType(),
                            prepared.quantity(), 0, null, prepared.reasonCode(), prepared.reasonText(),
                            null, bulkAllocationBatchId, referenceEntityType, referenceEntityId,
                            prepared.actor().userId(), prepared.actor().institutionalPersonId(), requestId,
                            prepared.occurredAtUtc());
                    return new PairedMovementResult(e1, e2);
                }

                @Override
                public PreparedReservationChange prepareReservationChange(
                        Connection connection, PrepareReservationCommand command) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public StockLedgerEntryDto recordPreparedReservationChange(
                        Connection connection, PreparedReservationChange prepared,
                        String referenceEntityType, String referenceEntityId, String reasonText, String requestId) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public PreparedPairedMovement prepareReservedFulfillmentPairedMovement(
                        Connection connection, PreparePairedMovementCommand command) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public PairedMovementResult recordPreparedReservedFulfillment(
                        Connection connection, PreparedPairedMovement prepared,
                        long bulkAllocationBatchId, String reservationCode, String batchCode, String requestId) {
                    throw new UnsupportedOperationException();
                }
            };

            UserRoleRepository roleRepo = new UserRoleRepository() {
                @Override
                public Set<OperationalRoleCode> findActiveRoles(Connection connection, long userId) {
                    return rolesByUser.getOrDefault(userId, Set.of());
                }
            };
            UserMembershipRepository membershipRepo = new UserMembershipRepository() {
                @Override
                public Set<Long> findActiveDepartmentIds(Connection connection, long userId) {
                    return deptsByUser.getOrDefault(userId, Set.of());
                }
            };

            IndividualAssetRepository assetRepo = new IndividualAssetRepository() {
                @Override
                public Optional<IndividualAssetRecord> findById(Connection connection, long assetId) {
                    return Optional.ofNullable(assets.get(assetId));
                }

                @Override
                public Optional<IndividualAssetDto> findDtoById(Connection connection, long assetId) {
                    IndividualAssetRecord a = assets.get(assetId);
                    if (a == null) {
                        return Optional.empty();
                    }
                    AssetTypeRecord t = assetTypes.get(a.assetTypeId());
                    long catId = t != null ? t.categoryId() : 0L;
                    String deptName = a.responsibleDepartmentId() != null && departments.containsKey(a.responsibleDepartmentId())
                            ? departments.get(a.responsibleDepartmentId()).name() : null;
                    String custName = a.individualCustodianUserId() != null && users.containsKey(a.individualCustodianUserId())
                            ? users.get(a.individualCustodianUserId()).displayName() : null;
                    String locName = locations.containsKey(a.locationId()) ? locations.get(a.locationId()).name() : "Loc";
                    return Optional.of(new IndividualAssetDto(
                            a.assetId(), a.assetTag(), a.assetTagCanonical(), a.serialNumber(),
                            a.assetTypeId(), t != null ? t.name() : "Type",
                            catId, "Category",
                            t != null && t.borrowEligible(),
                            t != null && t.mandatoryCustodian(),
                            a.acquisitionLineId(), 1L, "ACQ-1",
                            a.operationalState(), a.condition(), a.allocationState(),
                            a.reviewerHoldActive(), a.reviewerHoldReason(),
                            a.responsibleDepartmentId(), deptName,
                            a.individualCustodianUserId(), custName,
                            a.locationId(), locName,
                            a.verificationState(), a.lastVerifiedAtUtc(), a.retiredAtUtc(),
                            null, a.createdByUserId(), a.updatedByUserId(),
                            a.createdAtUtc(), a.updatedAtUtc()));
                }
            };
            QuantityStockRepository stockRepo = new QuantityStockRepository() {
                @Override
                public Optional<QuantityStockBucketRecord> findBucketRecordById(Connection connection, long bucketId) {
                    return Optional.ofNullable(buckets.get(bucketId));
                }

                @Override
                public Optional<QuantityStockBucketDto> findBucketDtoById(Connection connection, long bucketId) {
                    QuantityStockBucketRecord b = buckets.get(bucketId);
                    if (b == null) {
                        return Optional.empty();
                    }
                    AssetTypeRecord at = assetTypes.get(b.assetTypeId());
                    long catId = at != null ? at.categoryId() : 0L;
                    String deptName = b.responsibleDepartmentId() != null && departments.containsKey(b.responsibleDepartmentId())
                            ? departments.get(b.responsibleDepartmentId()).name() : null;
                    String locName = locations.containsKey(b.locationId())
                            ? locations.get(b.locationId()).name() : "Loc";
                    return Optional.of(new QuantityStockBucketDto(
                            b.bucketId(), b.assetTypeId(), at != null ? at.name() : "Type",
                            catId, "Category", b.locationId(), locName,
                            b.responsibleDepartmentId(), deptName,
                            b.onHandQuantity(), b.reservedQuantity(), b.availableQuantity(),
                            b.verificationState(), b.lastVerifiedAtUtc(), b.createdAtUtc(), b.updatedAtUtc()));
                }
            };

            this.assetGatewayRef = assetGateway;
            this.allocationService = new AllocationService(
                    txManager, codeRepo, batchRepo, historyRepo, assetRepo, stockRepo,
                    assetGateway, stockGateway, roleRepo, membershipRepo, authorizationService,
                    auditWriter, FIXED_CLOCK, TZ);
            this.movementService = new InventoryMovementService(
                    txManager, historyRepo, assetRepo, stockRepo, assetGateway, stockGateway,
                    roleRepo, membershipRepo, authorizationService, auditWriter, FIXED_CLOCK);
            this.transferService = new TransferWorkflowService(
                    txManager, codeRepo, transferRepo, historyRepo, assetGateway,
                    roleRepo, membershipRepo, authorizationService, auditWriter, FIXED_CLOCK, TZ);
        }

        void seedCategory(long id, String code) {
            categories.put(id, new AssetCategoryRecord(
                    id, code, code, code, code, code, OrganizationStatus.ACTIVE, 1, 1, 1L, 1L, FIXED_NOW, FIXED_NOW));
        }

        void seedAssetType(long id, long catId, boolean mandatoryCustodian, InventoryMode mode) {
            assetTypes.put(id, new AssetTypeRecord(
                    id, catId, "IT", "TYPE-" + id, "TYPE-" + id, "Type " + id, "TYPE " + id,
                    "DBU", "DBU", "M1", "M1", "Desc", mode, true, FIXED_NOW, true, mandatoryCustodian,
                    OrganizationStatus.ACTIVE, 1L, 1L, FIXED_NOW, FIXED_NOW));
        }

        void seedDepartment(long id, String code) {
            departments.put(id, new DepartmentRecord(
                    id, code, "Department " + code, OrganizationStatus.ACTIVE, FIXED_NOW, FIXED_NOW));
        }

        void seedLocation(long id, String name) {
            locations.put(id, new LocationRecord(
                    id, null, LocationType.ROOM, name, "LOC-" + id, name,
                    OrganizationStatus.ACTIVE, FIXED_NOW, FIXED_NOW));
        }

        void seedUser(long id, String personId, AccountStatus status,
                      Set<OperationalRoleCode> roles, Set<Long> depts) {
            users.put(id, new UserAccountRecord(
                    id, personId, personId, "user" + id, "user" + id,
                    "user" + id + "@dbu.edu.et", "user" + id + "@dbu.edu.et", "User " + id,
                    status, 1L, FIXED_NOW, FIXED_NOW));
            rolesByUser.put(id, roles);
            deptsByUser.put(id, depts);
        }

        void seedAsset(long id, String tag, long typeId, OperationalState op, AssetCondition cond,
                       AllocationState alloc, boolean hold, Long deptId, Long custId, long locId) {
            assets.put(id, new IndividualAssetRecord(
                    id, tag, tag.toUpperCase(), "SN-" + id, typeId, 1L, op, cond, alloc,
                    hold, null, deptId, custId, locId, VerificationState.VERIFIED,
                    FIXED_NOW, null, 1L, 1L, FIXED_NOW, FIXED_NOW));
        }

        void seedBucket(long id, long typeId, long locId, Long deptId, int onHand) {
            buckets.put(id, new QuantityStockBucketRecord(
                    id, typeId, locId, deptId, deptId == null ? 0L : deptId,
                    onHand, 0, VerificationState.VERIFIED, FIXED_NOW, FIXED_NOW, FIXED_NOW));
        }

        private DataSource buildRecordingDataSource() {
            return (DataSource) Proxy.newProxyInstance(
                    M05DomainLogicTest.class.getClassLoader(),
                    new Class<?>[]{DataSource.class},
                    (proxy, method, args) -> {
                        if ("getConnection".equals(method.getName())) {
                            final boolean[] autoCommit = {true};
                            return Proxy.newProxyInstance(
                                    M05DomainLogicTest.class.getClassLoader(),
                                    new Class<?>[]{Connection.class},
                                    (cp, cm, ca) -> switch (cm.getName()) {
                                        case "getAutoCommit" -> autoCommit[0];
                                        case "setAutoCommit" -> {
                                            autoCommit[0] = (Boolean) ca[0];
                                            yield null;
                                        }
                                        case "isClosed" -> false;
                                        case "commit" -> {
                                            commitCount.incrementAndGet();
                                            yield null;
                                        }
                                        case "rollback" -> {
                                            rollbackCount.incrementAndGet();
                                            yield null;
                                        }
                                        case "close" -> null;
                                        case "prepareStatement" -> buildStubStatement((String) ca[0]);
                                        default -> null;
                                    }
                            );
                        }
                        throw new UnsupportedOperationException(method.getName());
                    }
            );
        }

        private PreparedStatement buildStubStatement(String sql) {
            boolean openTransferQuery = sql != null && sql.contains("FROM asset_transfer") && sql.contains("FOR UPDATE");
            boolean supervisorQuery = sql != null && sql.contains("ua.institutional_person_id") && sql.contains("DEPARTMENT_SUPERVISOR");
            boolean batchCatsQuery = sql != null && sql.contains("SELECT DISTINCT at.category_id") && sql.contains("bi.batch_id = ?");
            final Long[] boundLong = {null};
            return (PreparedStatement) Proxy.newProxyInstance(
                    M05DomainLogicTest.class.getClassLoader(),
                    new Class<?>[]{PreparedStatement.class},
                    (sp, sm, sa) -> switch (sm.getName()) {
                        case "setLong" -> {
                            if (sa != null && sa.length >= 2 && ((Integer) sa[0]) == 1) {
                                boundLong[0] = (Long) sa[1];
                            }
                            yield null;
                        }
                        case "executeQuery" -> {
                            if (openTransferQuery) {
                                yield buildStubResultSet(new ArrayList<>(openTransferAssetIds), List.of());
                            }
                            if (batchCatsQuery && boundLong[0] != null) {
                                yield buildStubResultSet(new ArrayList<>(batchCategories.getOrDefault(boundLong[0], Set.of())), List.of());
                            }
                            if (supervisorQuery && boundLong[0] != null) {
                                long deptId = boundLong[0];
                                List<String> activeSupervisors = users.values().stream()
                                        .filter(u -> u.accountStatus() == AccountStatus.ACTIVE)
                                        .filter(u -> rolesByUser.getOrDefault(u.userId(), Set.of())
                                                .contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR))
                                        .filter(u -> deptsByUser.getOrDefault(u.userId(), Set.of()).contains(deptId))
                                        .map(UserAccountRecord::institutionalPersonId)
                                        .toList();
                                yield buildStubResultSet(List.of(), activeSupervisors);
                            }
                            yield buildStubResultSet(List.of(), List.of());
                        }
                        case "executeUpdate" -> 1;
                        case "close", "setInt", "setString", "setNull" -> null;
                        default -> null;
                    }
            );
        }

        private static ResultSet buildStubResultSet(List<Long> longColumnValues, List<String> stringColumnValues) {
            final int[] index = {-1};
            int size = Math.max(longColumnValues.size(), stringColumnValues.size());
            return (ResultSet) Proxy.newProxyInstance(
                    M05DomainLogicTest.class.getClassLoader(),
                    new Class<?>[]{ResultSet.class},
                    (rp, rm, ra) -> switch (rm.getName()) {
                        case "next" -> {
                            index[0]++;
                            yield index[0] < size;
                        }
                        case "getLong" -> longColumnValues.get(index[0]);
                        case "getString" -> stringColumnValues.get(index[0]);
                        case "getInt" -> 0;
                        case "getObject", "getTimestamp", "getDate" -> null;
                        case "wasNull" -> true;
                        case "close" -> null;
                        default -> null;
                    }
            );
        }
    }
}
