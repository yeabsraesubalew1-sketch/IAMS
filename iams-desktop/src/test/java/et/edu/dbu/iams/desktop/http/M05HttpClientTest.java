package et.edu.dbu.iams.desktop.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import et.edu.dbu.iams.contracts.*;
import et.edu.dbu.iams.desktop.config.DesktopConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests all M05 endpoint serialization, deserialization, query parameter construction,
 * {@code isOverdue} fidelity, and 400/401/403/404/409/5xx HTTP error handling in {@link IamsHttpClient}.
 */
class M05HttpClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private HttpServer server;
    private IamsHttpClient client;
    private final Instant now = Instant.parse("2026-12-18T08:00:00Z");

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        client = new IamsHttpClient(new DesktopConfig(
                URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(2), Duration.ofSeconds(5)));
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void serializesAndDeserializesAllocationsMovementsStockAndTransfers() throws Exception {
        AtomicReference<String> lastPath = new AtomicReference<>();

        BulkAllocationBatchSummaryDto indBatch = new BulkAllocationBatchSummaryDto(
                11L, "BAT-11", BulkBatchKind.INDIVIDUAL_ASSETS, 2L, "CS", 5L, "Lab A",
                8L, "Cust A", 1, 1, "COMPLETED", "Setup", 3L, "MGR1", "r1", now);
        IndividualAssetDto asset = sampleAsset(101L, "AST-101");
        QuantityStockBucketDto srcBucket = new QuantityStockBucketDto(
                1L, 7L, "Paper", 2L, "Supplies", 1L, "Central Pool", null, null,
                90, 0, 90, VerificationState.VERIFIED, null, now, now);
        QuantityStockBucketDto dstBucket = new QuantityStockBucketDto(
                2L, 7L, "Paper", 2L, "Supplies", 5L, "Lab A", 2L, "CS",
                10, 0, 10, VerificationState.VERIFIED, null, now, now);
        StockLedgerEntryDto le1 = new StockLedgerEntryDto(
                100L, 1L, StockMovementType.ALLOCATION, -10, 0, null, "ALLOCATION", "Alloc out", null, 11L, "BULK_ALLOCATION_BATCH", "11", 3L, "MGR1", "r", now);
        StockLedgerEntryDto le2 = new StockLedgerEntryDto(
                101L, 2L, StockMovementType.ALLOCATION, 10, 0, null, "ALLOCATION", "Alloc in", null, 11L, "BULK_ALLOCATION_BATCH", "11", 3L, "MGR1", "r", now);
        MovementHistoryDto mv = new MovementHistoryDto(
                50L, InventoryMovementEventType.LOCATION_MOVE, 101L, "AST-101", null, null,
                2L, "CS", 2L, "CS", 5L, "Lab A", 6L, "Lab B", 8L, "Cust A", 8L, "Cust A",
                AllocationState.ALLOCATED, AllocationState.ALLOCATED, AssetCondition.GOOD,
                "Reorg", 3L, "MGR1", "r-mv", now);

        AssetTransferDto xferDto = new AssetTransferDto(
                77L, "XFER-77", TransferMode.TEMPORARY, TransferMode.TEMPORARY, 101L, "AST-101",
                TransferStatus.ACTIVE, 2L, "CS", 3L, "EE", 5L, "Lab A", 9L, "Lab EE",
                8L, "Cust A", 12L, "Cust B", LocalDate.of(2099, 1, 1), true,
                ConversionStatus.PENDING, 3L, "REQ1", "Loan", now, now, now, now, null, null, 4L, now);
        AssetTransferDetailDto xferDetail = new AssetTransferDetailDto(
                xferDto, null, null, null, null, 3L, "REQ1", now, "Keep forever",
                3L, 12L, null, null, null,
                List.of(new AssetTransferApprovalDto(1L, 77L, TransferApprovalPhase.INITIAL_TRANSFER,
                        TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, 4L, "SUPA", "ok", "r", now)),
                List.of(),
                List.of(mv));

        server.createContext("/api/v1/inventory/allocations", ex -> {
            lastPath.set(ex.getRequestURI().toString());
            if ("GET".equals(ex.getRequestMethod()) && ex.getRequestURI().getPath().endsWith("/11")) {
                writeJson(ex, 200, new BulkAllocationBatchDetailDto(
                        indBatch,
                        List.of(new BulkAllocationBatchItemDto(1L, 11L, 1, 101L, "AST-101", 1L, "Pool", 5L, "Lab A", 8L, "Cust A")),
                        List.of()));
            } else if ("GET".equals(ex.getRequestMethod())) {
                writeJson(ex, 200, new BulkAllocationBatchListResponse(List.of(indBatch), 0, 25, 1, 1));
            } else {
                AllocateIndividualAssetsRequest req = MAPPER.readValue(ex.getRequestBody(), AllocateIndividualAssetsRequest.class);
                assertEquals("BAT-11", req.batchCode());
                writeJson(ex, 201, new AllocateIndividualAssetsResponse(indBatch, List.of(asset)));
            }
        });
        server.createContext("/api/v1/inventory/stock-allocations", ex ->
                writeJson(ex, 201, new AllocateStockResponse(indBatch, new PairedStockMovementResponse(true, srcBucket, dstBucket, le1, le2))));
        server.createContext("/api/v1/inventory/stock-transfers", ex ->
                writeJson(ex, 201, new PairedStockMovementResponse(false, srcBucket, dstBucket, le1, le2)));
        server.createContext("/api/v1/inventory/stock-returns", ex ->
                writeJson(ex, 201, new PairedStockMovementResponse(false, dstBucket, srcBucket, le2, le1)));
        server.createContext("/api/v1/inventory/stock-buckets", ex ->
                writeJson(ex, 200, new PairedStockMovementResponse(false, srcBucket, dstBucket, le1, le2)));
        server.createContext("/api/v1/inventory/assets/101", ex -> {
            if ("GET".equals(ex.getRequestMethod())) {
                writeJson(ex, 200, new MovementHistoryListResponse(List.of(mv), 0, 25, 1, 1));
            } else {
                writeJson(ex, 200, new AssetMovementResultDto(asset, mv));
            }
        });
        server.createContext("/api/v1/inventory/movements", ex -> {
            lastPath.set(ex.getRequestURI().toString());
            writeJson(ex, 200, new MovementHistoryListResponse(List.of(mv), 0, 25, 1, 1));
        });
        server.createContext("/api/v1/inventory/transfers", ex -> {
            lastPath.set(ex.getRequestURI().toString());
            String path = ex.getRequestURI().getPath();
            if ("GET".equals(ex.getRequestMethod()) && path.endsWith("/transfers")) {
                writeJson(ex, 200, new AssetTransferListResponse(List.of(xferDto), 0, 25, 1, 1));
            } else if ("POST".equals(ex.getRequestMethod()) && path.endsWith("/transfers")) {
                CreateAssetTransferRequest req = MAPPER.readValue(ex.getRequestBody(), CreateAssetTransferRequest.class);
                assertEquals(TransferMode.TEMPORARY, req.transferMode());
                writeJson(ex, 201, xferDto);
            } else {
                writeJson(ex, 200, xferDetail);
            }
        });
        server.start();

        AllocateIndividualAssetsResponse indRes = client.allocateIndividualAssets(
                new AllocateIndividualAssetsRequest("BAT-11", 2L, 5L, 8L, "Setup", List.of(101L))).get(5, TimeUnit.SECONDS);
        assertEquals(11L, indRes.batch().batchId());
        assertEquals(1, client.listAllocationBatches(2L, BulkBatchKind.INDIVIDUAL_ASSETS, 0, 25).get(5, TimeUnit.SECONDS).batches().size());
        assertTrue(lastPath.get().contains("targetDepartmentId=2"));
        assertTrue(lastPath.get().contains("batchKind=INDIVIDUAL_ASSETS"));
        assertEquals(1, client.getAllocationBatchDetail(11L).get(5, TimeUnit.SECONDS).items().size());

        assertEquals(90, client.allocateQuantityStock(new AllocateStockRequest(null, 1L, 2L, 5L, 10, "R")).get(5, TimeUnit.SECONDS).movement().sourceBucket().onHandQuantity());
        assertEquals(10, client.moveStockLocation(1L, new MoveStockLocationRequest(5L, 10, "R")).get(5, TimeUnit.SECONDS).destinationBucket().onHandQuantity());
        assertEquals(10, client.transferStock(new StockTransferRequest(1L, 2L, 5L, 10, "R")).get(5, TimeUnit.SECONDS).destinationBucket().onHandQuantity());
        assertEquals(90, client.returnStockToCentralPool(new StockReturnRequest(2L, 1L, 10, "R")).get(5, TimeUnit.SECONDS).destinationBucket().onHandQuantity());

        assertEquals(50L, client.moveAssetLocation(101L, new MoveAssetLocationRequest(6L, "Reorg")).get(5, TimeUnit.SECONDS).movement().historyId());
        assertEquals(50L, client.assignOrUpdateCustodian(101L, new AssignAssetCustodianRequest(8L, "Cust")).get(5, TimeUnit.SECONDS).movement().historyId());
        assertEquals(1, client.listAssetMovements(101L, 0, 25).get(5, TimeUnit.SECONDS).movements().size());
        assertEquals(1, client.searchMovements(101L, InventoryMovementEventType.LOCATION_MOVE, 8L, 0, 25).get(5, TimeUnit.SECONDS).movements().size());
        assertTrue(lastPath.get().contains("eventType=LOCATION_MOVE"));

        AssetTransferDto created = client.createTransfer(
                new CreateAssetTransferRequest(101L, TransferMode.TEMPORARY, 3L, 9L, 12L, LocalDate.of(2099, 1, 1), "Loan")).get(5, TimeUnit.SECONDS);
        assertTrue(created.isOverdue());
        assertEquals(1, client.listTransfers(101L, TransferStatus.ACTIVE, TransferMode.TEMPORARY, true, 2L, 3L, 0, 25).get(5, TimeUnit.SECONDS).transfers().size());
        assertTrue(lastPath.get().contains("assetId=101"));
        assertTrue(lastPath.get().contains("overdueOnly=true"));
        assertEquals(1, client.listTransfers(TransferStatus.ACTIVE, TransferMode.TEMPORARY, true, 2L, 3L, 0, 25).get(5, TimeUnit.SECONDS).transfers().size());
        assertFalse(lastPath.get().contains("assetId="));

        assertEquals(77L, client.getTransferDetail(77L).get(5, TimeUnit.SECONDS).transfer().transferId());
        assertEquals(4L, client.approveTransfer(77L, new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "ok", 4L)).get(5, TimeUnit.SECONDS).transfer().version());
        assertNotNull(client.rejectTransfer(77L, new TransferDecisionRequest(TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.REJECT, "no", 4L)).get(5, TimeUnit.SECONDS));
        assertNotNull(client.cancelTransfer(77L, new CancelTransferRequest("cancel", 4L)).get(5, TimeUnit.SECONDS));
        assertNotNull(client.dispatchTransfer(77L, new DispatchTransferRequest("go", 4L)).get(5, TimeUnit.SECONDS));
        assertNotNull(client.acceptTransfer(77L, new AcceptTransferRequest("acc", 4L)).get(5, TimeUnit.SECONDS));
        assertNotNull(client.returnTransfer(77L, new ReturnTransferRequest(5L, AssetCondition.GOOD, "ret", 4L)).get(5, TimeUnit.SECONDS));
        assertNotNull(client.closeTransferReturn(77L, new CloseTransferReturnRequest("close", 4L)).get(5, TimeUnit.SECONDS));
        assertNotNull(client.requestTransferConversion(77L, new ConvertTransferRequest("conv", 4L)).get(5, TimeUnit.SECONDS));
        assertNotNull(client.decideTransferConversion(77L, new TransferDecisionRequest(TransferApprovalParty.ASSET_MANAGER, ApprovalDecision.APPROVE, "ok", 4L)).get(5, TimeUnit.SECONDS));
    }

    @Test
    void handlesAllHttpErrorStatusesAndSessionExpiration() throws Exception {
        AtomicInteger unauthorizedCount = new AtomicInteger();
        client.setUnauthorizedListener(ex -> unauthorizedCount.incrementAndGet());

        server.createContext("/api/v1/inventory/s400", ex -> writeJson(ex, 400,
                ApiErrorResponse.of(ApiErrorCodes.VALIDATION_ERROR, "Invalid quantity.", "r400", Map.of("field", "quantity"))));
        server.createContext("/api/v1/inventory/s401", ex -> writeJson(ex, 401,
                ApiErrorResponse.of(ApiErrorCodes.UNAUTHORIZED, "Session expired.", "r401", null)));
        server.createContext("/api/v1/inventory/s403", ex -> writeJson(ex, 403,
                ApiErrorResponse.of(ApiErrorCodes.FORBIDDEN, "Missing department scope.", "r403", null)));
        server.createContext("/api/v1/inventory/s404", ex -> writeJson(ex, 404,
                ApiErrorResponse.of(ApiErrorCodes.NOT_FOUND, "Transfer not found.", "r404", null)));
        server.createContext("/api/v1/inventory/s409", ex -> writeJson(ex, 409,
                ApiErrorResponse.of(ApiErrorCodes.CONFLICT, "Stale version.", "r409", Map.of("expectedVersion", 2))));
        server.createContext("/api/v1/inventory/s500", ex -> writeJson(ex, 500,
                ApiErrorResponse.of(ApiErrorCodes.INTERNAL_SERVER_ERROR, "Internal database fault.", "r500", null)));
        server.start();

        assertEquals(400, assertStatus("/api/v1/inventory/s400", "r400").getStatusCode());
        assertEquals(401, assertStatus("/api/v1/inventory/s401", "r401").getStatusCode());
        assertEquals(1, unauthorizedCount.get());
        assertEquals(403, assertStatus("/api/v1/inventory/s403", "r403").getStatusCode());
        assertEquals(404, assertStatus("/api/v1/inventory/s404", "r404").getStatusCode());
        assertEquals(409, assertStatus("/api/v1/inventory/s409", "r409").getStatusCode());
        assertEquals(500, assertStatus("/api/v1/inventory/s500", "r500").getStatusCode());
    }

    private ApiClientException assertStatus(String path, String reqId) {
        CompletionException ce = assertThrows(CompletionException.class,
                () -> client.sendAsync("GET", path, null, String.class).join());
        assertTrue(ce.getCause() instanceof ApiClientException);
        ApiClientException ex = (ApiClientException) ce.getCause();
        assertEquals(reqId, ex.getRequestId());
        return ex;
    }

    private IndividualAssetDto sampleAsset(long id, String tag) {
        return new IndividualAssetDto(
                id, tag, tag, "SN-" + id, 1L, "Laptop", 1L, "IT", true, true, 1L, 1L, "ACQ-1",
                OperationalState.IN_SERVICE, AssetCondition.NEW, AllocationState.ALLOCATED,
                false, null, 2L, "CS", 8L, "Cust A", 5L, "Lab A", VerificationState.PENDING, null, null,
                new DerivedAvailabilityDto(AllocationEligibility.UNAVAILABLE,
                        BorrowingEligibility.AVAILABLE_DEPARTMENT_SCOPED, "Allocated", "Allowed"),
                1L, 1L, now, now);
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
}
