package et.edu.dbu.iams.desktop.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.AllocationEligibility;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiError;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.BorrowingEligibility;
import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.DerivedAvailabilityDto;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.IndividualAssetListResponse;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.QuantityStockBucketListResponse;
import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RecordStockReceiptResponse;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetItemRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.SessionInfoResponse;
import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockLedgerListResponse;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.desktop.IamsDesktopApp;
import et.edu.dbu.iams.desktop.config.DesktopConfig;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless JavaFX + HTTP flow test covering M04 InventoryViewPane capability gating,
 * asynchronous asset/bucket/ledger queries, registration, stock receipts, and structured error display.
 */
class M04InventoryFlowTest {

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
    void inventoryViewEnforcesCapabilityGatingAndExecutesAsyncHttpWorkflows() throws Exception {
        List<IndividualAssetDto> assets = new ArrayList<>();
        List<QuantityStockBucketDto> buckets = new ArrayList<>();
        List<StockLedgerEntryDto> ledger = new ArrayList<>();
        AtomicLong assetSeq = new AtomicLong(1);
        AtomicLong bucketSeq = new AtomicLong(10);
        AtomicLong ledgerSeq = new AtomicLong(100);
        Instant now = Instant.parse("2026-12-14T10:00:00Z");

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/api/v1/auth/login", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean asCustodian = body.contains("custodian");
            ex.getResponseHeaders().add("Set-Cookie", "IAMS_SESSION=m04-sess; Path=/api/v1; HttpOnly");
            SessionInfoResponse info = asCustodian
                    ? new SessionInfoResponse(
                    5L, "DBU-CUST-5", "custodian", "Asset Custodian",
                    Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(AffiliationCode.EMPLOYEE),
                    Set.of(1L), null, Set.of(CapabilityCode.ALLOCATION_READ), 30)
                    : new SessionInfoResponse(
                    2L, "DBU-MGR-2", "assetmgr", "Asset Manager",
                    Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(AffiliationCode.EMPLOYEE),
                    Set.of(1L), null, Set.of(CapabilityCode.ALLOCATION_READ, CapabilityCode.ASSET_CATALOGUE_MANAGE),
                    30);
            writeJson(ex, 200, info);
        });

        server.createContext("/api/v1/inventory/assets", ex -> {
            if ("GET".equalsIgnoreCase(ex.getRequestMethod())) {
                writeJson(ex, 200, new IndividualAssetListResponse(assets, 0, 25, assets.size(), 1));
                return;
            }
            if ("POST".equalsIgnoreCase(ex.getRequestMethod())) {
                RegisterIndividualAssetsRequest req = MAPPER.readValue(
                        ex.getRequestBody(), RegisterIndividualAssetsRequest.class);
                for (RegisterIndividualAssetItemRequest item : req.items()) {
                    if ("DUPLICATE-TAG".equalsIgnoreCase(item.assetTag())) {
                        writeJson(ex, 409, ApiErrorResponse.of(
                                ApiErrorCodes.CONFLICT,
                                "Institutional asset tag already exists: DUPLICATE-TAG",
                                "req-dup",
                                Map.of("offendingAssetTag", "DUPLICATE-TAG")));
                        return;
                    }
                    assets.add(new IndividualAssetDto(
                            assetSeq.getAndIncrement(),
                            item.assetTag(),
                            item.assetTag().toUpperCase(),
                            item.serialNumber(),
                            req.assetTypeId(),
                            "Desktop Computer",
                            1L,
                            "Computing",
                            true,
                            true,
                            req.acquisitionLineId(),
                            req.acquisitionId(),
                            "ACQ-2026-0001",
                            OperationalState.IN_SERVICE,
                            item.condition() != null ? item.condition() : AssetCondition.NEW,
                            AllocationState.UNALLOCATED,
                            false,
                            null,
                            null,
                            null,
                            null,
                            null,
                            item.locationId(),
                            "Central Store",
                            VerificationState.PENDING,
                            null,
                            null,
                            new DerivedAvailabilityDto(
                                    AllocationEligibility.AVAILABLE,
                                    BorrowingEligibility.AVAILABLE_CENTRAL_POOL,
                                    "Available in Central Pool",
                                    "Available (Central Pool: Asset Manager approves)"
                            ),
                            2L, 2L, now, now
                    ));
                }
                writeJson(ex, 201, new RegisterIndividualAssetsResponse(
                        req.acquisitionId(), req.acquisitionLineId(), req.assetTypeId(),
                        10, assets.size(), 10 - assets.size(), assets));
            }
        });

        server.createContext("/api/v1/inventory/stock-receipts", ex -> {
            RecordStockReceiptRequest req = MAPPER.readValue(ex.getRequestBody(), RecordStockReceiptRequest.class);
            long bId = buckets.isEmpty() ? bucketSeq.getAndIncrement() : buckets.get(0).bucketId();
            int prevQty = buckets.isEmpty() ? 0 : buckets.get(0).onHandQuantity();
            int newQty = prevQty + req.quantityDelta();
            QuantityStockBucketDto bucket = new QuantityStockBucketDto(
                    bId, req.assetTypeId(), "Classroom Chair", 2L, "Furniture",
                    req.locationId(), "Central Store", null, null,
                    newQty, 0, newQty, VerificationState.PENDING, null, now, now);
            buckets.clear();
            buckets.add(bucket);
            StockLedgerEntryDto entry = new StockLedgerEntryDto(
                    ledgerSeq.getAndIncrement(), bId, StockMovementType.RECEIPT, req.quantityDelta(), 0,
                    req.acquisitionLineId(), null, null, null, null,
                    "ACQUISITION_LINE", String.valueOf(req.acquisitionLineId()),
                    2L, "DBU-MGR-2", "req-rcpt", now);
            ledger.add(0, entry);
            writeJson(ex, 201, new RecordStockReceiptResponse(
                    req.acquisitionId(), req.acquisitionLineId(), req.assetTypeId(),
                    50, newQty, 50 - newQty, prevQty == 0, bucket, entry));
        });

        server.createContext("/api/v1/inventory/stock-buckets", ex -> {
            String path = ex.getRequestURI().getPath();
            if (path.endsWith("/ledger")) {
                QuantityStockBucketDto bucket = buckets.isEmpty() ? null : buckets.get(0);
                writeJson(ex, 200, new StockLedgerListResponse(bucket, ledger, 0, 25, ledger.size(), 1));
            } else {
                writeJson(ex, 200, new QuantityStockBucketListResponse(buckets, 0, 25, buckets.size(), 1));
            }
        });

        server.start();

        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(3), Duration.ofSeconds(5));
        IamsHttpClient httpClient = new IamsHttpClient(config);

        FXMLLoader loader = new FXMLLoader(IamsDesktopApp.class.getResource("/et/edu/dbu/iams/desktop/ui/main-shell.fxml"));
        AtomicReference<MainShellController> controllerRef = new AtomicReference<>();
        runOnFxAndWait(() -> {
            try {
                loader.load();
                MainShellController ctrl = loader.getController();
                ctrl.initializeContext(config, httpClient);
                controllerRef.set(ctrl);
            } catch (IOException ex) {
                throw new RuntimeException(ex);
            }
        });
        MainShellController controller = controllerRef.get();

        // 1. Custodian without ASSET_CATALOGUE_MANAGE sees Inventory nav item but registration panel hidden
        controller.loginAsync("custodian", "Secret#123").get(5, TimeUnit.SECONDS);
        waitForFx();
        assertTrue(controller.getNavigationItems().stream()
                .anyMatch(item -> MainShellController.NAV_INVENTORY_ID.equals(item.id())));
        assertFalse(controller.getInventoryViewPane().isRegistrationSectionVisible());

        // 2. Asset Manager sees registration panel & executes registration + stock receipt + conflict feedback
        controller.loginAsync("assetmgr", "Secret#123").get(5, TimeUnit.SECONDS);
        waitForFx();
        InventoryViewPane pane = controller.getInventoryViewPane();
        assertTrue(pane.isRegistrationSectionVisible());

        pane.registerIndividualAssetsAsync(5L, 20L, 10L, List.of(
                new RegisterIndividualAssetItemRequest("AST-UI-001", "SN-UI-1", 7L, AssetCondition.NEW)
        )).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertEquals(1, pane.getAssetItems().size());
        assertEquals("AST-UI-001", pane.getAssetItems().get(0).assetTag());

        pane.recordStockReceiptAsync(5L, 21L, 11L, 7L, 25).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertEquals(1, pane.getBucketItems().size());
        assertEquals(25, pane.getBucketItems().get(0).onHandQuantity());
        assertEquals(1, pane.getLedgerItems().size());
        assertEquals(StockMovementType.RECEIPT, pane.getLedgerItems().get(0).movementType());

        // 3. Conflict error surfaces cleanly without raw stack trace
        pane.registerIndividualAssetsAsync(5L, 20L, 10L, List.of(
                new RegisterIndividualAssetItemRequest("DUPLICATE-TAG", null, 7L, AssetCondition.NEW)
        )).get(5, TimeUnit.SECONDS);
        waitForFx();
        assertTrue(pane.getFeedbackText().contains("DUPLICATE-TAG"));
        assertFalse(pane.getFeedbackText().contains("Exception"));
    }

    private static void writeJson(HttpExchange ex, int status, Object payload) throws IOException {
        byte[] bytes = MAPPER.writeValueAsBytes(payload);
        ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
        ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-test");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void runOnFxAndWait(Runnable runnable) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                runnable.run();
            } finally {
                latch.countDown();
            }
        });
        assertTrue(latch.await(10, TimeUnit.SECONDS));
    }

    private static void waitForFx() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            runOnFxAndWait(() -> {
            });
        }
    }
}
