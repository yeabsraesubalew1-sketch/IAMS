package et.edu.dbu.iams.desktop.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import et.edu.dbu.iams.contracts.*;
import et.edu.dbu.iams.desktop.IamsDesktopApp;
import et.edu.dbu.iams.desktop.config.DesktopConfig;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.application.Platform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless JavaFX + HTTP integration flow tests covering M05 Slice 6:
 * navigation capability gating, individual/stock allocation UI, atomic failure visibility,
 * asset location/custody/history movements, quantity-stock paired movements, full permanent and
 * temporary transfer lifecycles, rejection and conversion workflows, expectedVersion propagation,
 * server-authoritative {@code isOverdue}, 400/401/403/404/409/500 UI handling, loading/duplicate-submit guards,
 * and 401 session expiration transition.
 */
class M05WorkflowsFlowTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private HttpServer server;

    @BeforeAll
    static void initFx() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        try {
            Platform.startup(latch::countDown);
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (IllegalStateException ignored) {
        }
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void navigationAllocationsMovementsStockAndDuplicateSubmissionGuardWorkEndToEnd() throws Exception {
        Instant now = Instant.parse("2026-12-18T08:00:00Z");
        CountDownLatch releaseSlowAlloc = new CountDownLatch(1);
        CountDownLatch allocEnteredBackend = new CountDownLatch(1);
        AtomicBoolean holdNextAlloc = new AtomicBoolean(false);
        AtomicInteger allocPostCount = new AtomicInteger();
        AtomicBoolean nextBatchStock = new AtomicBoolean(false);
        AtomicReference<String> modeTrigger = new AtomicReference<>("OK");

        BulkAllocationBatchSummaryDto indBatch = new BulkAllocationBatchSummaryDto(
                10L, "BAT-IND-10", BulkBatchKind.INDIVIDUAL_ASSETS, 2L, "CS", 5L, "Lab A",
                8L, "Cust A", 2, 2, "COMPLETED", "Lab setup", 2L, "MGR1", "r-a1", now);
        BulkAllocationBatchSummaryDto stkBatch = new BulkAllocationBatchSummaryDto(
                11L, "BAT-STK-11", BulkBatchKind.QUANTITY_STOCK, 2L, "CS", 5L, "Lab A",
                null, null, 1, 25, "COMPLETED", "Stock", 2L, "MGR1", "r-s1", now);

        IndividualAssetDto asset = assetDto(101L, "AST-101", "Lab A", "Cust A", now);
        IndividualAssetDto movedAsset = assetDto(101L, "AST-101", "Lab B", "Cust B", now);
        QuantityStockBucketDto poolBucket = new QuantityStockBucketDto(
                1L, 7L, "Paper", 2L, "Supplies", 1L, "Central Pool", null, null,
                75, 0, 75, VerificationState.VERIFIED, null, now, now);
        QuantityStockBucketDto deptBucket = new QuantityStockBucketDto(
                2L, 7L, "Paper", 2L, "Supplies", 5L, "Lab A", 2L, "CS",
                25, 0, 25, VerificationState.VERIFIED, null, now, now);
        StockLedgerEntryDto leOut = new StockLedgerEntryDto(
                301L, 1L, StockMovementType.ALLOCATION, -25, 0, null, "ALLOCATION", "Alloc out", null, 11L, "BULK_ALLOCATION_BATCH", "11", 2L, "MGR1", "r", now);
        StockLedgerEntryDto leIn = new StockLedgerEntryDto(
                302L, 2L, StockMovementType.ALLOCATION, 25, 0, null, "ALLOCATION", "Alloc in", null, 11L, "BULK_ALLOCATION_BATCH", "11", 2L, "MGR1", "r", now);
        MovementHistoryDto mv = new MovementHistoryDto(
                501L, InventoryMovementEventType.LOCATION_MOVE, 101L, "AST-101", null, null,
                2L, "CS", 2L, "CS", 5L, "Lab A", 6L, "Lab B", 8L, "Cust A", 9L, "Cust B",
                AllocationState.ALLOCATED, AllocationState.ALLOCATED, AssetCondition.GOOD,
                "Reorg", 2L, "MGR1", "r-m1", now);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/api/v1/auth/login", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean asCust = body.contains("custodian");
            SessionInfoResponse info = asCust
                    ? new SessionInfoResponse(8L, "CUST-8", "custodian", "Custodian User",
                            Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(AffiliationCode.EMPLOYEE),
                            Set.of(2L), null,
                            Set.of(CapabilityCode.ALLOCATION_READ, CapabilityCode.TRANSFER_REQUEST, CapabilityCode.TRANSFER_HANDOVER), 30)
                    : new SessionInfoResponse(2L, "MGR-2", "manager", "Asset Manager",
                            Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(AffiliationCode.EMPLOYEE),
                            Set.of(), InventoryScopeDto.institutionWide(),
                            Set.of(CapabilityCode.ALLOCATION_READ, CapabilityCode.ALLOCATION_MANAGE,
                                    CapabilityCode.ASSET_MOVEMENT_MANAGE, CapabilityCode.INDIVIDUAL_CUSTODY_MANAGE,
                                    CapabilityCode.TRANSFER_REQUEST, CapabilityCode.TRANSFER_APPROVE), 30);
            writeJson(ex, 200, info);
        });

        server.createContext("/api/v1/inventory/allocations", ex -> {
            String p = ex.getRequestURI().getPath();
            if ("GET".equals(ex.getRequestMethod()) && p.endsWith("/10")) {
                writeJson(ex, 200, new BulkAllocationBatchDetailDto(
                        indBatch,
                        List.of(new BulkAllocationBatchItemDto(1L, 10L, 1, 101L, "AST-101", 1L, "Pool", 5L, "Lab A", 8L, "Cust A")),
                        List.of()));
                return;
            }
            if ("GET".equals(ex.getRequestMethod()) && p.endsWith("/11")) {
                writeJson(ex, 200, new BulkAllocationBatchDetailDto(stkBatch, List.of(), List.of(leOut, leIn)));
                return;
            }
            if ("GET".equals(ex.getRequestMethod())) {
                List<BulkAllocationBatchSummaryDto> rows = nextBatchStock.get() ? List.of(indBatch, stkBatch) : List.of(indBatch);
                writeJson(ex, 200, new BulkAllocationBatchListResponse(rows, 0, 50, rows.size(), 1));
                return;
            }
            allocPostCount.incrementAndGet();
            if ("FAIL_409".equals(modeTrigger.get())) {
                writeJson(ex, 409, ApiErrorResponse.of(
                        ApiErrorCodes.CONFLICT, "One or more selected assets are ineligible.", "req-bat-409",
                        Map.of("conflictingAssetIds", List.of(102L))));
                return;
            }
            if (holdNextAlloc.getAndSet(false)) {
                allocEnteredBackend.countDown();
                try {
                    assertTrue(releaseSlowAlloc.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            writeJson(ex, 201, new AllocateIndividualAssetsResponse(indBatch, List.of(asset)));
        });

        server.createContext("/api/v1/inventory/stock-allocations", ex -> {
            nextBatchStock.set(true);
            writeJson(ex, 201, new AllocateStockResponse(
                    stkBatch, new PairedStockMovementResponse(true, poolBucket, deptBucket, leOut, leIn)));
        });
        server.createContext("/api/v1/inventory/stock-buckets", ex -> {
            if ("GET".equals(ex.getRequestMethod())) {
                writeJson(ex, 200, new QuantityStockBucketListResponse(List.of(poolBucket, deptBucket), 0, 50, 2, 1));
            } else {
                writeJson(ex, 200, new PairedStockMovementResponse(false, poolBucket, deptBucket, leOut, leIn));
            }
        });
        server.createContext("/api/v1/inventory/stock-transfers", ex -> {
            if ("FAIL_400".equals(modeTrigger.get())) {
                writeJson(ex, 400, ApiErrorResponse.of(ApiErrorCodes.VALIDATION_ERROR, "Quantity must be positive.", "req-stk-400", Map.of("field", "quantity")));
            } else if ("FAIL_403".equals(modeTrigger.get())) {
                writeJson(ex, 403, ApiErrorResponse.of(ApiErrorCodes.FORBIDDEN, "Missing destination scope.", "req-stk-403", null));
            } else if ("FAIL_404".equals(modeTrigger.get())) {
                writeJson(ex, 404, ApiErrorResponse.of(ApiErrorCodes.NOT_FOUND, "Bucket missing.", "req-stk-404", null));
            } else if ("FAIL_500".equals(modeTrigger.get())) {
                writeJson(ex, 500, ApiErrorResponse.of(ApiErrorCodes.INTERNAL_SERVER_ERROR, "Unexpected fault.\n\tat SecretImpl.java:42", "req-stk-500", null));
            } else {
                writeJson(ex, 201, new PairedStockMovementResponse(false, poolBucket, deptBucket, leOut, leIn));
            }
        });
        server.createContext("/api/v1/inventory/stock-returns", ex ->
                writeJson(ex, 201, new PairedStockMovementResponse(false, deptBucket, poolBucket, leIn, leOut)));
        server.createContext("/api/v1/inventory/assets", ex -> {
            String p = ex.getRequestURI().getPath();
            if ("GET".equals(ex.getRequestMethod()) && p.endsWith("/movements")) {
                writeJson(ex, 200, new MovementHistoryListResponse(List.of(mv), 0, 50, 1, 1));
            } else if ("GET".equals(ex.getRequestMethod())) {
                writeJson(ex, 200, new IndividualAssetListResponse(List.of(asset), 0, 50, 1, 1));
            } else if ("HOLD_409".equals(modeTrigger.get())) {
                writeJson(ex, 409, ApiErrorResponse.of(ApiErrorCodes.CONFLICT, "Reviewer hold is active.", "req-hold-409", null));
            } else {
                writeJson(ex, 200, new AssetMovementResultDto(movedAsset, mv));
            }
        });
        server.createContext("/api/v1/inventory/movements", ex ->
                writeJson(ex, 200, new MovementHistoryListResponse(List.of(mv), 0, 50, 1, 1)));
        server.createContext("/api/v1/inventory/transfers", ex ->
                writeJson(ex, 200, new AssetTransferListResponse(List.of(), 0, 50, 0, 1)));
        server.start();

        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(2), Duration.ofSeconds(5));
        IamsHttpClient httpClient = new IamsHttpClient(config);
        IamsDesktopApp.LoadedShell loaded = runOnFxAndWait(() -> IamsDesktopApp.loadShell(config, httpClient));
        MainShellController shell = loaded.controller();

        // 1. Login as CUSTODIAN -> M05 nav tabs appear, management sections hidden
        runOnFxAndWait(() -> shell.loginAsync("custodian", "pass")).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertTrue(shell.getNavigationItems().stream().anyMatch(i -> MainShellController.NAV_ALLOCATIONS_ID.equals(i.id())));
        assertTrue(shell.getNavigationItems().stream().anyMatch(i -> MainShellController.NAV_MOVEMENTS_ID.equals(i.id())));
        assertTrue(shell.getNavigationItems().stream().anyMatch(i -> MainShellController.NAV_TRANSFERS_ID.equals(i.id())));
        assertFalse(runOnFxAndWait(() -> shell.getAllocationsViewPane().isManageSectionVisible()));

        // 2. Login as ASSET_MANAGER -> management sections enabled, select Allocations & test slow duplicate-submit prevention
        runOnFxAndWait(() -> shell.loginAsync("manager", "pass")).get(5, TimeUnit.SECONDS);
        waitForFx();
        AllocationsViewPane allocPane = shell.getAllocationsViewPane();
        assertTrue(runOnFxAndWait(allocPane::isManageSectionVisible));
        runFxVoid(() -> shell.selectNavigationItem(MainShellController.NAV_ALLOCATIONS_ID));
        runOnFxAndWait(allocPane::refreshBatchesAsync).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertEquals(1, runOnFxAndWait(() -> allocPane.getBatchSummaries().size()));

        holdNextAlloc.set(true);
        CompletableFuture<AllocateIndividualAssetsResponse> first = runOnFxAndWait(() -> allocPane.submitIndividualAllocation(
                new AllocateIndividualAssetsRequest("BAT-IND-10", 2L, 5L, 8L, "Setup", List.of(101L))));
        assertTrue(allocEnteredBackend.await(5, TimeUnit.SECONDS));
        waitForFx();
        // While in flight: loading indicator active, submit buttons disabled, duplicate submit ignored
        assertTrue(runOnFxAndWait(shell::isLoadingIndicatorVisible));
        assertTrue(runOnFxAndWait(allocPane::isMutationButtonsDisabled));
        AllocateIndividualAssetsResponse dupIgnored = runOnFxAndWait(() -> allocPane.submitIndividualAllocation(
                new AllocateIndividualAssetsRequest("BAT-IND-10", 2L, 5L, 8L, "Dup", List.of(101L)))).get(2, TimeUnit.SECONDS);
        assertNull(dupIgnored);
        assertEquals(1, allocPostCount.get());

        releaseSlowAlloc.countDown();
        assertNotNull(first.get(5, TimeUnit.SECONDS));
        waitForFx();
        assertFalse(runOnFxAndWait(allocPane::isMutationButtonsDisabled));

        // 3. Stock allocation -> batch detail clearly separates ledgerEntries vs items
        assertNotNull(runOnFxAndWait(() -> allocPane.submitStockAllocation(
                new AllocateStockRequest("BAT-STK-11", 1L, 2L, 5L, 25, "Stock"))).get(5, TimeUnit.SECONDS));
        runOnFxAndWait(allocPane::refreshBatchesAsync).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertEquals(2, runOnFxAndWait(() -> allocPane.getBatchSummaries().size()));
        runOnFxAndWait(() -> allocPane.loadBatchDetailAsync(11L)).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertEquals(0, runOnFxAndWait(() -> allocPane.getBatchItemRows().size()));
        assertEquals(2, runOnFxAndWait(() -> allocPane.getBatchLedgerRows().size()));

        // Atomic 409 failure clearly explains no partial allocation + exposes Refresh button
        modeTrigger.set("FAIL_409");
        runOnFxAndWait(() -> allocPane.submitIndividualAllocation(
                new AllocateIndividualAssetsRequest(null, 2L, 5L, null, "Bad", List.of(101L, 102L)))).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertTrue(runOnFxAndWait(allocPane::isConflictRefreshVisible));
        assertTrue(runOnFxAndWait(allocPane::getBatchDetailSummaryText).contains("aborted atomically"));
        modeTrigger.set("OK");

        // 4. Movements & Stock pane: location move, custodian update, movement history, stock moves, and 400/403/404/409/500 errors
        MovementsViewPane movPane = shell.getMovementsViewPane();
        runFxVoid(() -> shell.selectNavigationItem(MainShellController.NAV_MOVEMENTS_ID));
        runOnFxAndWait(movPane::refreshAllAsync).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertNotNull(runOnFxAndWait(() -> movPane.submitMoveAssetLocation(101L, new MoveAssetLocationRequest(6L, "Reorg"))).get(5, TimeUnit.SECONDS));
        waitForFx();
        assertTrue(runOnFxAndWait(movPane::getSelectedAssetSummaryText).contains("Lab B"));
        assertNotNull(runOnFxAndWait(() -> movPane.submitUpdateCustodian(101L, new AssignAssetCustodianRequest(9L, "Hand"))).get(5, TimeUnit.SECONDS));
        waitForFx();
        assertEquals(1, runOnFxAndWait(() -> movPane.getMovementRows().size()));

        assertNotNull(runOnFxAndWait(() -> movPane.submitStockLocationMove(1L, new MoveStockLocationRequest(5L, 5, "Move"))).get(5, TimeUnit.SECONDS));
        waitForFx();
        assertTrue(runOnFxAndWait(movPane::getStockResultText).contains("onHand=75"));
        assertNotNull(runOnFxAndWait(() -> movPane.submitStockReturn(new StockReturnRequest(2L, 1L, 5, "Return"))).get(5, TimeUnit.SECONDS));
        waitForFx();

        // Reviewer hold 409 conflict on asset move
        modeTrigger.set("HOLD_409");
        runOnFxAndWait(() -> movPane.submitMoveAssetLocation(101L, new MoveAssetLocationRequest(6L, "Held"))).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertTrue(runOnFxAndWait(movPane::isConflictRefreshVisible));
        assertTrue(runOnFxAndWait(movPane::getFeedbackText).contains("409"));

        // Verify 400, 403, 404, 500 error formatting without stack traces
        modeTrigger.set("FAIL_400");
        runOnFxAndWait(() -> movPane.submitStockTransfer(new StockTransferRequest(1L, 2L, 5L, 1, "Bad"))).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertTrue(runOnFxAndWait(movPane::getFeedbackText).contains("Validation error (400)"));

        modeTrigger.set("FAIL_403");
        runOnFxAndWait(() -> movPane.submitStockTransfer(new StockTransferRequest(1L, 2L, 5L, 1, "Deny"))).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertTrue(runOnFxAndWait(movPane::getFeedbackText).contains("Insufficient permission or scope (403)"));

        modeTrigger.set("FAIL_404");
        runOnFxAndWait(() -> movPane.submitStockTransfer(new StockTransferRequest(1L, 2L, 5L, 1, "Miss"))).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertTrue(runOnFxAndWait(movPane::getFeedbackText).contains("Resource unavailable (404)"));

        modeTrigger.set("FAIL_500");
        runOnFxAndWait(() -> movPane.submitStockTransfer(new StockTransferRequest(1L, 2L, 5L, 1, "Err"))).get(5, TimeUnit.SECONDS);
        waitForFx();
        String err500 = runOnFxAndWait(movPane::getFeedbackText);
        assertTrue(err500.contains("Server error (500)"));
        assertTrue(err500.contains("req-stk-500"));
        assertFalse(err500.contains("SecretImpl.java"));
    }

    @Test
    void transferLifecyclesVersionPropagationOverdueAndSessionExpiryWorkCorrectly() throws Exception {
        Instant now = Instant.parse("2026-12-18T08:00:00Z");
        AtomicLong capturedVersion = new AtomicLong(-1);
        AtomicBoolean return401OnTransfers = new AtomicBoolean(false);
        AtomicReference<AssetTransferDto> currentXfer = new AtomicReference<>();
        AtomicReference<AssetTransferDetailDto> currentDetail = new AtomicReference<>();

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/api/v1/auth/login", ex -> writeJson(ex, 200,
                new SessionInfoResponse(2L, "MGR-2", "manager", "Asset Manager",
                        Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(), InventoryScopeDto.institutionWide(),
                        Set.of(CapabilityCode.ALLOCATION_READ, CapabilityCode.ALLOCATION_MANAGE,
                                CapabilityCode.TRANSFER_REQUEST, CapabilityCode.TRANSFER_APPROVE, CapabilityCode.TRANSFER_HANDOVER), 30)));

        server.createContext("/api/v1/inventory/transfers", ex -> {
            if (return401OnTransfers.get()) {
                writeJson(ex, 401, ApiErrorResponse.of(ApiErrorCodes.UNAUTHORIZED, "Session timed out.", "r-401", null));
                return;
            }
            String path = ex.getRequestURI().getPath();
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

            if ("GET".equals(ex.getRequestMethod()) && path.endsWith("/transfers")) {
                List<AssetTransferDto> list = currentXfer.get() == null ? List.of() : List.of(currentXfer.get());
                writeJson(ex, 200, new AssetTransferListResponse(list, 0, 50, list.size(), 1));
                return;
            }
            if ("GET".equals(ex.getRequestMethod())) {
                writeJson(ex, 200, currentDetail.get());
                return;
            }
            if ("POST".equals(ex.getRequestMethod()) && path.endsWith("/transfers")) {
                CreateAssetTransferRequest req = MAPPER.readValue(body, CreateAssetTransferRequest.class);
                AssetTransferDto created = xfer(
                        req.transferMode() == TransferMode.PERMANENT ? 1L : 2L,
                        req.transferMode(), TransferStatus.REQUESTED, ConversionStatus.NONE,
                        req.expectedReturnDate(), false, 0L, now);
                currentXfer.set(created);
                currentDetail.set(detail(created, null, null, List.of(), List.of()));
                writeJson(ex, 201, created);
                return;
            }
            if (path.endsWith("/approve")) {
                TransferDecisionRequest dec = MAPPER.readValue(body, TransferDecisionRequest.class);
                capturedVersion.set(dec.expectedVersion());
                AssetTransferDto next = advance(currentXfer.get(), TransferStatus.APPROVED, ConversionStatus.NONE, false, now);
                currentXfer.set(next);
                currentDetail.set(detail(next, null, null,
                        List.of(new AssetTransferApprovalDto(1L, next.transferId(), TransferApprovalPhase.INITIAL_TRANSFER,
                                dec.requiredParty(), ApprovalDecision.APPROVE, 2L, "MGR-2", dec.notes(), "r", now)),
                        List.of()));
                writeJson(ex, 200, currentDetail.get());
            } else if (path.endsWith("/reject")) {
                TransferDecisionRequest dec = MAPPER.readValue(body, TransferDecisionRequest.class);
                capturedVersion.set(dec.expectedVersion());
                AssetTransferDto next = advance(currentXfer.get(), TransferStatus.REJECTED, ConversionStatus.NONE, false, now);
                currentXfer.set(next);
                currentDetail.set(detail(next, null, null,
                        List.of(new AssetTransferApprovalDto(2L, next.transferId(), TransferApprovalPhase.INITIAL_TRANSFER,
                                dec.requiredParty(), ApprovalDecision.REJECT, 2L, "MGR-2", dec.notes(), "r", now)),
                        List.of()));
                writeJson(ex, 200, currentDetail.get());
            } else if (path.endsWith("/dispatch")) {
                DispatchTransferRequest req = MAPPER.readValue(body, DispatchTransferRequest.class);
                capturedVersion.set(req.expectedVersion());
                AssetTransferDto next = advance(currentXfer.get(), TransferStatus.DISPATCHED, ConversionStatus.NONE, false, now);
                currentXfer.set(next);
                currentDetail.set(detail(next, null, null, currentDetail.get().initialApprovals(), List.of()));
                writeJson(ex, 200, currentDetail.get());
            } else if (path.endsWith("/accept")) {
                AcceptTransferRequest req = MAPPER.readValue(body, AcceptTransferRequest.class);
                capturedVersion.set(req.expectedVersion());
                AssetTransferDto cur = currentXfer.get();
                boolean temp = cur.transferMode() == TransferMode.TEMPORARY;
                // Deliberately set server isOverdue=true even though expectedReturnDate is far in future (2099-01-01)
                AssetTransferDto next = advance(cur, temp ? TransferStatus.ACTIVE : TransferStatus.COMPLETED, ConversionStatus.NONE, temp, now);
                currentXfer.set(next);
                currentDetail.set(detail(next, null, null, currentDetail.get().initialApprovals(), List.of()));
                writeJson(ex, 200, currentDetail.get());
            } else if (path.endsWith("/convert-to-permanent")) {
                ConvertTransferRequest req = MAPPER.readValue(body, ConvertTransferRequest.class);
                capturedVersion.set(req.expectedVersion());
                AssetTransferDto next = advance(currentXfer.get(), TransferStatus.ACTIVE, ConversionStatus.PENDING, true, now);
                currentXfer.set(next);
                currentDetail.set(detail(next, null, null, currentDetail.get().initialApprovals(), List.of()));
                writeJson(ex, 200, currentDetail.get());
            } else if (path.endsWith("/conversion-decisions")) {
                TransferDecisionRequest dec = MAPPER.readValue(body, TransferDecisionRequest.class);
                capturedVersion.set(dec.expectedVersion());
                AssetTransferDto cur = currentXfer.get();
                AssetTransferDto next = new AssetTransferDto(
                        cur.transferId(), cur.transferCode(), TransferMode.PERMANENT, cur.originalTransferMode(),
                        cur.assetId(), cur.assetTag(), TransferStatus.COMPLETED, cur.sourceDepartmentId(), cur.sourceDepartmentName(),
                        cur.destinationDepartmentId(), cur.destinationDepartmentName(), cur.sourceLocationId(), cur.sourceLocationName(),
                        cur.destinationLocationId(), cur.destinationLocationName(), cur.sourceCustodianUserId(), cur.sourceCustodianName(),
                        cur.destinationCustodianUserId(), cur.destinationCustodianName(), cur.expectedReturnDate(), false,
                        ConversionStatus.APPROVED, cur.requestedByUserId(), cur.requestedByPersonId(), cur.requestReason(),
                        now, now, now, now, null, now, cur.version() + 1, now);
                currentXfer.set(next);
                currentDetail.set(detail(next, null, null, currentDetail.get().initialApprovals(),
                        List.of(new AssetTransferApprovalDto(3L, next.transferId(), TransferApprovalPhase.PERMANENT_CONVERSION,
                                dec.requiredParty(), ApprovalDecision.APPROVE, 2L, "MGR-2", dec.notes(), "r", now))));
                writeJson(ex, 200, currentDetail.get());
            } else if (path.endsWith("/return")) {
                ReturnTransferRequest req = MAPPER.readValue(body, ReturnTransferRequest.class);
                capturedVersion.set(req.expectedVersion());
                AssetTransferDto next = advance(currentXfer.get(), TransferStatus.RETURNED, ConversionStatus.NONE, false, now);
                currentXfer.set(next);
                currentDetail.set(detail(next, req.returnCondition(), req.returnNotes(), currentDetail.get().initialApprovals(), List.of()));
                writeJson(ex, 200, currentDetail.get());
            } else if (path.endsWith("/close-return")) {
                CloseTransferReturnRequest req = MAPPER.readValue(body, CloseTransferReturnRequest.class);
                capturedVersion.set(req.expectedVersion());
                AssetTransferDto next = advance(currentXfer.get(), TransferStatus.COMPLETED, ConversionStatus.NONE, false, now);
                currentXfer.set(next);
                currentDetail.set(detail(next, AssetCondition.GOOD, "ret", currentDetail.get().initialApprovals(), List.of()));
                writeJson(ex, 200, currentDetail.get());
            }
        });
        server.start();

        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(2), Duration.ofSeconds(5));
        IamsHttpClient httpClient = new IamsHttpClient(config);
        IamsDesktopApp.LoadedShell loaded = runOnFxAndWait(() -> IamsDesktopApp.loadShell(config, httpClient));
        MainShellController shell = loaded.controller();

        runOnFxAndWait(() -> shell.loginAsync("manager", "pass")).get(5, TimeUnit.SECONDS);
        waitForFx();
        runFxVoid(() -> shell.selectNavigationItem(MainShellController.NAV_TRANSFERS_ID));
        TransfersViewPane pane = shell.getTransfersViewPane();
        runOnFxAndWait(pane::refreshTransfersAsync).get(5, TimeUnit.SECONDS);
        waitForFx();

        // 1. Permanent transfer lifecycle + version propagation (0 -> 1 -> 2 -> 3)
        AssetTransferDto permCreated = runOnFxAndWait(() -> pane.submitCreateTransfer(new CreateAssetTransferRequest(
                101L, TransferMode.PERMANENT, 3L, 9L, 12L, null, "Permanent"))).get(5, TimeUnit.SECONDS);
        runOnFxAndWait(() -> pane.loadTransferDetailAsync(permCreated.transferId())).get(5, TimeUnit.SECONDS);
        waitForFx();
        runFxVoid(() -> pane.getActionPartyBox().setValue(TransferApprovalParty.ASSET_MANAGER));
        runFxVoid(() -> pane.getActionNotesField().setText("ok"));
        assertEquals(TransferStatus.APPROVED, runOnFxAndWait(pane::submitApproveSelected).get(5, TimeUnit.SECONDS).transfer().status());
        assertEquals(0L, capturedVersion.get());
        waitForFx();
        assertEquals(TransferStatus.DISPATCHED, runOnFxAndWait(pane::submitDispatchSelected).get(5, TimeUnit.SECONDS).transfer().status());
        assertEquals(1L, capturedVersion.get());
        waitForFx();
        assertEquals(TransferStatus.COMPLETED, runOnFxAndWait(pane::submitAcceptSelected).get(5, TimeUnit.SECONDS).transfer().status());
        assertEquals(2L, capturedVersion.get());

        // 2. Temporary transfer rejection workflow
        AssetTransferDto rejCreated = runOnFxAndWait(() -> pane.submitCreateTransfer(new CreateAssetTransferRequest(
                101L, TransferMode.TEMPORARY, 3L, 9L, 12L, LocalDate.of(2099, 1, 1), "Reject loan"))).get(5, TimeUnit.SECONDS);
        runOnFxAndWait(() -> pane.loadTransferDetailAsync(rejCreated.transferId())).get(5, TimeUnit.SECONDS);
        waitForFx();
        runFxVoid(() -> pane.getActionNotesField().setText("Not needed"));
        assertEquals(TransferStatus.REJECTED, runOnFxAndWait(pane::submitRejectSelected).get(5, TimeUnit.SECONDS).transfer().status());

        // 3. Temporary transfer -> ACTIVE -> server-provided isOverdue (future date still shows OVERDUE from server!) -> return -> close-return
        AssetTransferDto tempCreated = runOnFxAndWait(() -> pane.submitCreateTransfer(new CreateAssetTransferRequest(
                101L, TransferMode.TEMPORARY, 3L, 9L, 12L, LocalDate.of(2099, 1, 1), "Temp loan"))).get(5, TimeUnit.SECONDS);
        runOnFxAndWait(() -> pane.loadTransferDetailAsync(tempCreated.transferId())).get(5, TimeUnit.SECONDS);
        waitForFx();
        runOnFxAndWait(pane::submitApproveSelected).get(5, TimeUnit.SECONDS);
        waitForFx();
        runOnFxAndWait(pane::submitDispatchSelected).get(5, TimeUnit.SECONDS);
        waitForFx();
        AssetTransferDetailDto activeTemp = runOnFxAndWait(pane::submitAcceptSelected).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertTrue(activeTemp.transfer().isOverdue());
        assertTrue(runOnFxAndWait(pane::getDetailSummaryText).contains("OVERDUE (server)"));

        runFxVoid(() -> {
            pane.getReturnLocationIdField().setText("5");
            pane.getReturnConditionBox().setValue(AssetCondition.GOOD);
            pane.getActionNotesField().setText("Returned cleanly");
        });
        assertEquals(TransferStatus.RETURNED, runOnFxAndWait(pane::submitReturnSelected).get(5, TimeUnit.SECONDS).transfer().status());
        waitForFx();
        assertEquals(TransferStatus.COMPLETED, runOnFxAndWait(pane::submitCloseReturnSelected).get(5, TimeUnit.SECONDS).transfer().status());

        // 4. Temporary-to-Permanent conversion workflow
        AssetTransferDto convCreated = runOnFxAndWait(() -> pane.submitCreateTransfer(new CreateAssetTransferRequest(
                101L, TransferMode.TEMPORARY, 3L, 9L, 12L, LocalDate.of(2099, 1, 1), "Convert loan"))).get(5, TimeUnit.SECONDS);
        runOnFxAndWait(() -> pane.loadTransferDetailAsync(convCreated.transferId())).get(5, TimeUnit.SECONDS);
        waitForFx();
        runOnFxAndWait(pane::submitApproveSelected).get(5, TimeUnit.SECONDS);
        waitForFx();
        runOnFxAndWait(pane::submitDispatchSelected).get(5, TimeUnit.SECONDS);
        waitForFx();
        runOnFxAndWait(pane::submitAcceptSelected).get(5, TimeUnit.SECONDS);
        waitForFx();
        runFxVoid(() -> pane.getActionNotesField().setText("Make permanent"));
        assertEquals(ConversionStatus.PENDING,
                runOnFxAndWait(pane::submitRequestConversionSelected).get(5, TimeUnit.SECONDS).transfer().conversionStatus());
        waitForFx();
        AssetTransferDetailDto converted = runOnFxAndWait(() ->
                pane.submitConversionDecisionSelected(ApprovalDecision.APPROVE)).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertEquals(ConversionStatus.APPROVED, converted.transfer().conversionStatus());
        assertEquals(TransferMode.PERMANENT, converted.transfer().transferMode());

        // 5. Session expiration (401) transitions shell back to unauthenticated login view
        return401OnTransfers.set(true);
        runOnFxAndWait(pane::refreshTransfersAsync).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertNull(shell.getCurrentSession());
        assertEquals(MainShellController.NAV_ACCESS_ID, runOnFxAndWait(shell::getSelectedNavigationId));
    }

    @Test
    void staleDetailAndMutationResponsesDoNotOverwriteNewSelectionAndAssetIdFilterWorks() throws Exception {
        Instant now = Instant.parse("2026-12-18T08:00:00Z");
        CountDownLatch slowAEntered = new CountDownLatch(1);
        CountDownLatch releaseSlowA = new CountDownLatch(1);
        CountDownLatch slowErrEntered = new CountDownLatch(1);
        CountDownLatch releaseSlowErr = new CountDownLatch(1);
        CountDownLatch mutAEntered = new CountDownLatch(1);
        CountDownLatch releaseMutA = new CountDownLatch(1);
        AtomicBoolean triggerErrorOnSlowA = new AtomicBoolean(false);
        AtomicReference<String> capturedQuery = new AtomicReference<>();

        AssetTransferDto dtoA = xfer(1L, TransferMode.PERMANENT, TransferStatus.REQUESTED, ConversionStatus.NONE, null, false, 0L, now);
        AssetTransferDto dtoAUpdated = advance(dtoA, TransferStatus.APPROVED, ConversionStatus.NONE, false, now);
        AssetTransferDto dtoB = xfer(2L, TransferMode.TEMPORARY, TransferStatus.ACTIVE, ConversionStatus.NONE, LocalDate.of(2026, 12, 30), true, 3L, now);
        AssetTransferDetailDto detailA = detail(dtoA, null, null, List.of(), List.of());
        AssetTransferDetailDto detailAUpdated = detail(dtoAUpdated, null, null, List.of(
                new AssetTransferApprovalDto(10L, 1L, TransferApprovalPhase.INITIAL_TRANSFER,
                        TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, 2L, "MGR-2", "late A", "r", now)), List.of());
        AssetTransferDetailDto detailB = detail(dtoB, null, null, List.of(
                new AssetTransferApprovalDto(20L, 2L, TransferApprovalPhase.INITIAL_TRANSFER,
                        TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, 3L, "SUP-A", "B init", "r", now)), List.of());

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        java.util.concurrent.ExecutorService httpPool = java.util.concurrent.Executors.newFixedThreadPool(4);
        server.setExecutor(httpPool);
        int port = server.getAddress().getPort();

        server.createContext("/api/v1/auth/login", ex -> writeJson(ex, 200,
                new SessionInfoResponse(2L, "MGR-2", "manager", "Asset Manager",
                        Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(AffiliationCode.EMPLOYEE),
                        Set.of(), InventoryScopeDto.institutionWide(),
                        Set.of(CapabilityCode.ALLOCATION_READ, CapabilityCode.ALLOCATION_MANAGE,
                                CapabilityCode.TRANSFER_REQUEST, CapabilityCode.TRANSFER_APPROVE, CapabilityCode.TRANSFER_HANDOVER), 30)));

        server.createContext("/api/v1/inventory/transfers", ex -> {
            String path = ex.getRequestURI().getPath();
            String query = ex.getRequestURI().getQuery();
            if ("GET".equals(ex.getRequestMethod()) && path.endsWith("/transfers")) {
                capturedQuery.set(query != null ? query : "");
                List<AssetTransferDto> rows = (query != null && query.contains("assetId=101"))
                        ? List.of(dtoB)
                        : List.of(dtoA, dtoB);
                writeJson(ex, 200, new AssetTransferListResponse(rows, 0, 50, rows.size(), 1));
            } else if ("GET".equals(ex.getRequestMethod()) && path.endsWith("/1")) {
                if (triggerErrorOnSlowA.get()) {
                    slowErrEntered.countDown();
                    try {
                        assertTrue(releaseSlowErr.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                    writeJson(ex, 500, ApiErrorResponse.of(ApiErrorCodes.INTERNAL_SERVER_ERROR, "Late stale failure", "r-late-err", null));
                } else {
                    slowAEntered.countDown();
                    try {
                        assertTrue(releaseSlowA.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                    writeJson(ex, 200, detailA);
                }
            } else if ("GET".equals(ex.getRequestMethod()) && path.endsWith("/2")) {
                writeJson(ex, 200, detailB);
            } else if ("POST".equals(ex.getRequestMethod()) && path.endsWith("/1/approve")) {
                mutAEntered.countDown();
                try {
                    assertTrue(releaseMutA.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                writeJson(ex, 200, detailAUpdated);
            }
        });
        server.start();

        try {
            DesktopConfig config = new DesktopConfig(
                    URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(2), Duration.ofSeconds(5));
            IamsHttpClient httpClient = new IamsHttpClient(config);
            IamsDesktopApp.LoadedShell loaded = runOnFxAndWait(() -> IamsDesktopApp.loadShell(config, httpClient));
            MainShellController shell = loaded.controller();

            runOnFxAndWait(() -> shell.loginAsync("manager", "pass")).get(5, TimeUnit.SECONDS);
            waitForFx();
            runFxVoid(() -> shell.selectNavigationItem(MainShellController.NAV_TRANSFERS_ID));
            TransfersViewPane pane = shell.getTransfersViewPane();
            runOnFxAndWait(pane::refreshTransfersAsync).get(5, TimeUnit.SECONDS);
            waitForFx();

            // Case 1: Select A (slow), immediately select B (fast); B completes first, A resolves late -> B must remain displayed
            CompletableFuture<Void> loadAFuture = runOnFxAndWait(() -> pane.loadTransferDetailAsync(1L));
            assertTrue(slowAEntered.await(5, TimeUnit.SECONDS));
            runOnFxAndWait(() -> pane.loadTransferDetailAsync(2L)).get(5, TimeUnit.SECONDS);
            waitForFx();
            assertEquals(2L, pane.getSelectedTransferDetail().transfer().transferId());
            releaseSlowA.countDown();
            loadAFuture.get(5, TimeUnit.SECONDS);
            waitForFx();
            assertEquals(2L, pane.getSelectedTransferDetail().transfer().transferId());
            assertTrue(runOnFxAndWait(pane::getDetailSummaryText).contains("Transfer #2"));

            // Case 1b: Stale error response for A must NOT clear B or overwrite feedback with error
            triggerErrorOnSlowA.set(true);
            CompletableFuture<Void> errAFuture = runOnFxAndWait(() -> pane.loadTransferDetailAsync(1L));
            assertTrue(slowErrEntered.await(5, TimeUnit.SECONDS));
            runOnFxAndWait(() -> pane.loadTransferDetailAsync(2L)).get(5, TimeUnit.SECONDS);
            waitForFx();
            releaseSlowErr.countDown();
            errAFuture.get(5, TimeUnit.SECONDS);
            waitForFx();
            assertEquals(2L, pane.getSelectedTransferDetail().transfer().transferId());
            assertFalse(runOnFxAndWait(pane::getFeedbackText).contains("Late stale failure"));

            // Case 2: Select A normally, start slow approve on A, switch selection to B while A mutation is in flight, release A -> B stays displayed
            triggerErrorOnSlowA.set(false);
            releaseSlowA.countDown();
            // Load A quickly with released latch
            runOnFxAndWait(() -> pane.loadTransferDetailAsync(1L)).get(5, TimeUnit.SECONDS);
            waitForFx();
            assertEquals(1L, pane.getSelectedTransferDetail().transfer().transferId());
            CompletableFuture<AssetTransferDetailDto> approveAFut = runOnFxAndWait(pane::submitApproveSelected);
            assertTrue(mutAEntered.await(5, TimeUnit.SECONDS));
            runOnFxAndWait(() -> pane.loadTransferDetailAsync(2L)).get(5, TimeUnit.SECONDS);
            waitForFx();
            releaseMutA.countDown();
            approveAFut.get(5, TimeUnit.SECONDS);
            waitForFx();
            assertEquals(2L, pane.getSelectedTransferDetail().transfer().transferId());
            assertEquals(1, runOnFxAndWait(() -> pane.getInitialApprovalRows().size()));
            assertEquals("SUP-A", runOnFxAndWait(() -> pane.getInitialApprovalRows().get(0).decidedByPersonId()));

            // Case 3: assetId filter field sends ?assetId=101 cleanly and refreshes matching list
            runFxVoid(() -> pane.getFilterAssetIdField().setText("101"));
            runOnFxAndWait(pane::refreshTransfersAsync).get(5, TimeUnit.SECONDS);
            waitForFx();
            assertTrue(capturedQuery.get().contains("assetId=101"));
            assertEquals(1, runOnFxAndWait(() -> pane.getTransferRows().size()));
        } finally {
            httpPool.shutdownNow();
        }
    }

    private static IndividualAssetDto assetDto(long id, String tag, String locName, String custName, Instant now) {
        return new IndividualAssetDto(
                id, tag, tag, "SN-" + id, 1L, "Laptop", 1L, "IT", true, true, 1L, 1L, "ACQ-1",
                OperationalState.IN_SERVICE, AssetCondition.NEW, AllocationState.ALLOCATED,
                false, null, 2L, "CS", 8L, custName, 5L, locName, VerificationState.PENDING, null, null,
                new DerivedAvailabilityDto(AllocationEligibility.UNAVAILABLE,
                        BorrowingEligibility.AVAILABLE_DEPARTMENT_SCOPED, "Allocated", "Allowed"),
                2L, 2L, now, now);
    }

    private static AssetTransferDto xfer(
            long id, TransferMode mode, TransferStatus status, ConversionStatus conv,
            LocalDate expectedReturn, boolean overdue, long version, Instant now
    ) {
        return new AssetTransferDto(
                id, "XFER-" + id, mode, TransferMode.TEMPORARY, 101L, "AST-101",
                status, 2L, "CS", 3L, "EE", 5L, "Lab A", 9L, "Lab EE",
                8L, "Cust A", 12L, "Cust B", expectedReturn, overdue, conv,
                2L, "MGR-2", "Transfer", now, null, null, null, null, null, version, now);
    }

    private static AssetTransferDto advance(
            AssetTransferDto cur, TransferStatus status, ConversionStatus conv, boolean overdue, Instant now
    ) {
        return new AssetTransferDto(
                cur.transferId(), cur.transferCode(), cur.transferMode(), cur.originalTransferMode(),
                cur.assetId(), cur.assetTag(), status, cur.sourceDepartmentId(), cur.sourceDepartmentName(),
                cur.destinationDepartmentId(), cur.destinationDepartmentName(), cur.sourceLocationId(), cur.sourceLocationName(),
                cur.destinationLocationId(), cur.destinationLocationName(), cur.sourceCustodianUserId(), cur.sourceCustodianName(),
                cur.destinationCustodianUserId(), cur.destinationCustodianName(), cur.expectedReturnDate(), overdue,
                conv, cur.requestedByUserId(), cur.requestedByPersonId(), cur.requestReason(),
                now, now, now, now, null, null, cur.version() + 1, now);
    }

    private static AssetTransferDetailDto detail(
            AssetTransferDto dto, AssetCondition retCond, String retNotes,
            List<AssetTransferApprovalDto> initApp, List<AssetTransferApprovalDto> convApp
    ) {
        return new AssetTransferDetailDto(
                dto, retCond != null ? 5L : null, retCond != null ? "Lab A" : null, retCond, retNotes,
                null, null, null, null, 2L, 12L, null, null, null, initApp, convApp, List.of());
    }

    private static void writeJson(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = MAPPER.writeValueAsBytes(body);
        ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
        if (body instanceof ApiErrorResponse err) {
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, err.error().requestId());
        }
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void runFxVoid(Runnable action) throws Exception {
        runOnFxAndWait(() -> {
            action.run();
            return null;
        });
    }

    private static <T> T runOnFxAndWait(Callable<T> action) throws Exception {
        if (Platform.isFxApplicationThread()) {
            return action.call();
        }
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                result.set(action.call());
            } catch (Throwable ex) {
                failure.set(ex);
            } finally {
                latch.countDown();
            }
        });
        assertTrue(latch.await(10, TimeUnit.SECONDS), "FX action timed out");
        if (failure.get() != null) {
            throw new RuntimeException(failure.get());
        }
        return result.get();
    }

    private static void waitForFx() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        Platform.runLater(latch::countDown);
        assertTrue(latch.await(5, TimeUnit.SECONDS));
    }
}
