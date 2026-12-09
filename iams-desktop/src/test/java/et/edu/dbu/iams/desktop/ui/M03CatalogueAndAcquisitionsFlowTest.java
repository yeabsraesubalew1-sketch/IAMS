package et.edu.dbu.iams.desktop.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import et.edu.dbu.iams.contracts.AcquisitionDeliveryDto;
import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionLineDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryListResponse;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.ApiError;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetCategoryListResponse;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.AssetTypeListResponse;
import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.CorrectionNoteDto;
import et.edu.dbu.iams.contracts.CorrectionNoteListResponse;
import et.edu.dbu.iams.contracts.CorrectionStatus;
import et.edu.dbu.iams.contracts.CorrectionType;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateLineCorrectionRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.RecordDeliveryRequest;
import et.edu.dbu.iams.contracts.SessionInfoResponse;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.desktop.IamsDesktopApp;
import et.edu.dbu.iams.desktop.config.DesktopConfig;
import et.edu.dbu.iams.desktop.http.ApiClientException;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.application.Platform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless JavaFX + HTTP smoke test covering M03 Desktop Catalogue and Acquisitions UI flows,
 * capability gating, QUANTITY_TRACKED UI flag rules, inventoryModeLocked badge, Opening Inventory,
 * partial deliveries, corrections, Admin approval queue, and structured error handling.
 */
class M03CatalogueAndAcquisitionsFlowTest {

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
    void catalogueAndAcquisitionsViewsEnforceUiPoliciesAndExecuteAsyncHttpWorkflows() throws Exception {
        Map<Long, AssetCategoryDto> categories = new LinkedHashMap<>();
        Map<Long, AssetTypeDto> assetTypes = new LinkedHashMap<>();
        Map<Long, AcquisitionDetailDto> acquisitions = new LinkedHashMap<>();
        Map<Long, CorrectionNoteDto> corrections = new LinkedHashMap<>();
        AtomicLong catSeq = new AtomicLong(1);
        AtomicLong typeSeq = new AtomicLong(10);
        AtomicLong acqSeq = new AtomicLong(100);
        AtomicLong lineSeq = new AtomicLong(200);
        AtomicLong delivSeq = new AtomicLong(300);
        AtomicLong corrSeq = new AtomicLong(400);
        Instant now = Instant.parse("2026-12-09T12:00:00Z");

        // Pre-seed one locked AssetType to verify locked badge & disabled dropdown
        AssetCategoryDto preCat = new AssetCategoryDto(
                catSeq.getAndIncrement(), "LAB", "Lab Equipment", "Lab gear",
                OrganizationStatus.ACTIVE, 1, 1, now, now);
        categories.put(preCat.categoryId(), preCat);
        AssetTypeDto lockedType = new AssetTypeDto(
                typeSeq.getAndIncrement(), preCat.categoryId(), preCat.name(), "MIC", "Microscope",
                null, null, null, InventoryMode.INDIVIDUALLY_TRACKED, true, true, true,
                OrganizationStatus.ACTIVE, now, now);
        assetTypes.put(lockedType.assetTypeId(), lockedType);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/api/v1/auth/login", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean asAdmin = body.contains("admin");
            ex.getResponseHeaders().add("Set-Cookie", "IAMS_SESSION=m03-sess; Path=/api/v1; HttpOnly");
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-login");
            SessionInfoResponse info = asAdmin
                    ? new SessionInfoResponse(
                    1L, "DBU-ADM-1", "admin", "System Admin",
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                    Set.of(AffiliationCode.EMPLOYEE), Set.of(), null,
                    Set.of(CapabilityCode.ASSET_CATALOGUE_READ, CapabilityCode.ACQUISITION_COST_CORRECTION_APPROVE),
                    30)
                    : new SessionInfoResponse(
                    2L, "DBU-MGR-2", "assetmgr", "Asset Manager",
                    Set.of(OperationalRoleCode.ASSET_MANAGER),
                    Set.of(AffiliationCode.EMPLOYEE), Set.of(), null,
                    Set.of(CapabilityCode.ASSET_CATALOGUE_READ, CapabilityCode.ASSET_CATALOGUE_MANAGE),
                    30);
            writeJson(ex, 200, MAPPER.writeValueAsString(info));
        });

        server.createContext("/api/v1/catalogue/categories", ex -> {
            String method = ex.getRequestMethod();
            if ("GET".equals(method)) {
                writeJson(ex, 200, MAPPER.writeValueAsString(
                        new AssetCategoryListResponse(List.copyOf(categories.values()))));
                return;
            }
            if ("POST".equals(method)) {
                CreateAssetCategoryRequest req = MAPPER.readValue(
                        ex.getRequestBody(), CreateAssetCategoryRequest.class);
                long id = catSeq.getAndIncrement();
                AssetCategoryDto created = new AssetCategoryDto(
                        id, req.code(), req.name(), req.description(), OrganizationStatus.ACTIVE, 0, 0, now, now);
                categories.put(id, created);
                writeJson(ex, 201, MAPPER.writeValueAsString(created));
                return;
            }
            writeJson(ex, 405, "{}");
        });

        server.createContext("/api/v1/catalogue/types", ex -> {
            String method = ex.getRequestMethod();
            if ("GET".equals(method)) {
                writeJson(ex, 200, MAPPER.writeValueAsString(
                        new AssetTypeListResponse(List.copyOf(assetTypes.values()))));
                return;
            }
            if ("POST".equals(method)) {
                CreateAssetTypeRequest req = MAPPER.readValue(ex.getRequestBody(), CreateAssetTypeRequest.class);
                if (req.inventoryMode() == InventoryMode.QUANTITY_TRACKED
                        && (req.borrowEligible() || req.mandatoryCustodian())) {
                    writeJson(ex, 400, MAPPER.writeValueAsString(new ApiErrorResponse(
                            new ApiError(ApiErrorCodes.VALIDATION_ERROR,
                                    "QUANTITY_TRACKED cannot enable borrowEligible or mandatoryCustodian",
                                    "req-err", Map.of()))));
                    return;
                }
                AssetCategoryDto cat = categories.get(req.categoryId());
                long id = typeSeq.getAndIncrement();
                AssetTypeDto created = new AssetTypeDto(
                        id, req.categoryId(), cat.name(), req.code(), req.name(),
                        req.manufacturer(), req.model(), req.description(),
                        req.inventoryMode(), false, req.borrowEligible(), req.mandatoryCustodian(),
                        OrganizationStatus.ACTIVE, now, now);
                assetTypes.put(id, created);
                writeJson(ex, 201, MAPPER.writeValueAsString(created));
                return;
            }
            writeJson(ex, 405, "{}");
        });

        server.createContext("/api/v1/acquisitions", ex -> {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if ("/api/v1/acquisitions".equals(path)) {
                if ("GET".equals(method)) {
                    List<AcquisitionSummaryDto> summaries = acquisitions.values().stream()
                            .map(d -> new AcquisitionSummaryDto(
                                    d.acquisitionId(), d.acquisitionCode(), d.acquisitionType(),
                                    d.originalAcquisitionDate(), d.effectiveAcquisitionDate(),
                                    d.sourceDetails(), d.notes(), d.lines().size(), null,
                                    d.lines().stream().mapToInt(AcquisitionLineDto::cumulativeReceivedQuantity).sum(),
                                    d.lines().stream().mapToInt(AcquisitionLineDto::cumulativeRegisteredQuantity).sum(),
                                    (int) d.correctionNotes().stream()
                                            .filter(c -> c.correctionStatus() == CorrectionStatus.PENDING_APPROVAL)
                                            .count(),
                                    d.createdByUserId(), d.createdByDisplayName(), d.createdAtUtc(), d.updatedAtUtc()))
                            .toList();
                    writeJson(ex, 200, MAPPER.writeValueAsString(new AcquisitionSummaryListResponse(summaries)));
                    return;
                }
                if ("POST".equals(method)) {
                    CreateAcquisitionRequest req = MAPPER.readValue(
                            ex.getRequestBody(), CreateAcquisitionRequest.class);
                    long acqId = acqSeq.getAndIncrement();
                    String code = req.acquisitionCode() != null && !req.acquisitionCode().isBlank()
                            ? req.acquisitionCode() : "ACQ-2026-0001";
                    List<AcquisitionLineDto> lines = new ArrayList<>();
                    int lineNum = 1;
                    for (var rl : req.lines()) {
                        long lId = lineSeq.getAndIncrement();
                        AssetTypeDto t = assetTypes.get(rl.assetTypeId());
                        int initRecv = rl.initialReceivedQuantity() != null ? rl.initialReceivedQuantity() : 0;
                        List<AcquisitionDeliveryDto> dels = initRecv > 0
                                ? List.of(new AcquisitionDeliveryDto(
                                delivSeq.getAndIncrement(), lId, 1,
                                rl.initialDeliveryDate() != null ? rl.initialDeliveryDate() : req.acquisitionDate(),
                                initRecv, rl.initialDeliveryReference(), rl.initialDeliveryNotes(),
                                2L, "Asset Manager", now))
                                : List.of();
                        lines.add(new AcquisitionLineDto(
                                lId, acqId, lineNum++, t.assetTypeId(), t.name(), t.categoryId(), t.categoryName(),
                                t.inventoryMode(), rl.unitCost(), rl.currency(), rl.unitCost(), rl.currency(),
                                rl.expectedQuantity(), initRecv, 0, initRecv,
                                rl.expectedQuantity() != null && initRecv > rl.expectedQuantity(),
                                rl.originatingProvisionRequestLineId(), rl.lineNotes(), now, now, dels));
                    }
                    AcquisitionDetailDto created = new AcquisitionDetailDto(
                            acqId, code, req.acquisitionType(), req.acquisitionDate(), req.acquisitionDate(),
                            req.sourceDetails(), req.notes(), 2L, "Asset Manager", now, now, lines, List.of());
                    acquisitions.put(acqId, created);
                    writeJson(ex, 201, MAPPER.writeValueAsString(created));
                    return;
                }
            } else if (path.matches("/api/v1/acquisitions/\\d+")) {
                long id = Long.parseLong(path.substring("/api/v1/acquisitions/".length()));
                writeJson(ex, 200, MAPPER.writeValueAsString(acquisitions.get(id)));
                return;
            } else if (path.matches("/api/v1/acquisitions/\\d+/lines/\\d+/deliveries")) {
                String[] parts = path.split("/");
                long acqId = Long.parseLong(parts[4]);
                long lineId = Long.parseLong(parts[6]);
                RecordDeliveryRequest req = MAPPER.readValue(ex.getRequestBody(), RecordDeliveryRequest.class);
                AcquisitionDetailDto detail = acquisitions.get(acqId);
                List<AcquisitionLineDto> newLines = new ArrayList<>();
                AcquisitionLineDto updatedLine = null;
                for (AcquisitionLineDto l : detail.lines()) {
                    if (l.acquisitionLineId() == lineId) {
                        List<AcquisitionDeliveryDto> newDels = new ArrayList<>(l.deliveries());
                        newDels.add(new AcquisitionDeliveryDto(
                                delivSeq.getAndIncrement(), lineId, newDels.size() + 1,
                                req.deliveryDate(), req.quantityReceived(), req.deliveryReference(),
                                req.notes(), 2L, "Asset Manager", now));
                        int newRecv = l.cumulativeReceivedQuantity() + req.quantityReceived();
                        updatedLine = new AcquisitionLineDto(
                                l.acquisitionLineId(), acqId, l.lineNumber(), l.assetTypeId(), l.assetTypeName(),
                                l.categoryId(), l.categoryName(), l.inventoryMode(),
                                l.originalUnitCost(), l.originalCurrency(), l.effectiveUnitCost(), l.effectiveCurrency(),
                                l.expectedQuantity(), newRecv, l.cumulativeRegisteredQuantity(),
                                newRecv - l.cumulativeRegisteredQuantity(),
                                l.expectedQuantity() != null && newRecv > l.expectedQuantity(),
                                l.originatingProvisionRequestLineId(), l.lineNotes(), l.createdAtUtc(), now, newDels);
                        newLines.add(updatedLine);
                    } else {
                        newLines.add(l);
                    }
                }
                acquisitions.put(acqId, new AcquisitionDetailDto(
                        detail.acquisitionId(), detail.acquisitionCode(), detail.acquisitionType(),
                        detail.originalAcquisitionDate(), detail.effectiveAcquisitionDate(),
                        detail.sourceDetails(), detail.notes(), detail.createdByUserId(), detail.createdByDisplayName(),
                        detail.createdAtUtc(), now, newLines, detail.correctionNotes()));
                writeJson(ex, 201, MAPPER.writeValueAsString(updatedLine));
                return;
            } else if (path.matches("/api/v1/acquisitions/\\d+/lines/\\d+/corrections")) {
                String[] parts = path.split("/");
                long acqId = Long.parseLong(parts[4]);
                long lineId = Long.parseLong(parts[6]);
                CreateLineCorrectionRequest req = MAPPER.readValue(
                        ex.getRequestBody(), CreateLineCorrectionRequest.class);
                AcquisitionDetailDto detail = acquisitions.get(acqId);
                AcquisitionLineDto line = detail.lines().stream()
                        .filter(l -> l.acquisitionLineId() == lineId).findFirst().orElseThrow();
                if (req.correctionType() == CorrectionType.RECEIVED_QUANTITY_CORRECTION
                        && req.newCumulativeReceivedQuantity() < 0) {
                    writeJson(ex, 409, MAPPER.writeValueAsString(new ApiErrorResponse(
                            new ApiError(ApiErrorCodes.CONFLICT, "Ceiling violation", "req-ceil", Map.of()))));
                    return;
                }
                long noteId = corrSeq.getAndIncrement();
                CorrectionNoteDto note = new CorrectionNoteDto(
                        noteId, "CORR-" + acqId + "-001", acqId, detail.acquisitionCode(),
                        lineId, line.lineNumber(), req.correctionType(),
                        req.correctionType() == CorrectionType.COST_CORRECTION
                                ? CorrectionStatus.PENDING_APPROVAL : CorrectionStatus.APPLIED,
                        req.correctionType() == CorrectionType.COST_CORRECTION,
                        line.effectiveUnitCost(), req.newUnitCost(),
                        line.effectiveCurrency(), req.newCurrency(),
                        null, req.newCumulativeReceivedQuantity(),
                        null, null, req.reason(),
                        2L, "Asset Manager", "DBU-MGR-2", now,
                        null, null, null, null, null, null);
                corrections.put(noteId, note);
                writeJson(ex, 201, MAPPER.writeValueAsString(note));
                return;
            }
            writeJson(ex, 404, "{}");
        });

        server.createContext("/api/v1/acquisition-corrections", ex -> {
            String path = ex.getRequestURI().getPath();
            if ("/api/v1/acquisition-corrections".equals(path)) {
                writeJson(ex, 200, MAPPER.writeValueAsString(
                        new CorrectionNoteListResponse(List.copyOf(corrections.values()))));
                return;
            }
            if (path.endsWith("/approve")) {
                long noteId = Long.parseLong(path.split("/")[4]);
                CorrectionNoteDto existing = corrections.get(noteId);
                CorrectionNoteDto approved = new CorrectionNoteDto(
                        existing.correctionNoteId(), existing.noteCode(), existing.acquisitionId(),
                        existing.acquisitionCode(), existing.acquisitionLineId(), existing.lineNumber(),
                        existing.correctionType(), CorrectionStatus.APPLIED, true,
                        existing.beforeUnitCost(), existing.afterUnitCost(),
                        existing.beforeCurrency(), existing.afterCurrency(),
                        null, null, null, null, existing.reason(),
                        existing.submittedByUserId(), existing.submittedByDisplayName(), existing.submittedByPersonId(),
                        existing.submittedAtUtc(),
                        1L, "System Admin", "DBU-ADM-1", now, "Verified", now);
                corrections.put(noteId, approved);
                writeJson(ex, 200, MAPPER.writeValueAsString(approved));
                return;
            }
            writeJson(ex, 404, "{}");
        });

        server.start();

        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(5), Duration.ofSeconds(5));
        IamsHttpClient client = new IamsHttpClient(config);

        AtomicReference<MainShellController> controllerRef = new AtomicReference<>();
        runOnFxAndWait(() -> {
            try {
                MainShellController controller = IamsDesktopApp.loadShell(config, client).controller();
                controllerRef.set(controller);
            } catch (IOException ex) {
                throw new java.io.UncheckedIOException(ex);
            }
        });
        MainShellController controller = controllerRef.get();

        // 1. Login as Asset Manager: Catalogue & Acquisitions visible and manageable; Cost Approval disabled
        controller.loginAsync("assetmgr", "ManagerPass#2026").get(5, TimeUnit.SECONDS);
        runOnFxAndWait(() -> {
            assertTrue(controller.getNavigationItems().stream()
                    .anyMatch(n -> MainShellController.NAV_CATALOGUE_ID.equals(n.id())));
            assertTrue(controller.getNavigationItems().stream()
                    .anyMatch(n -> MainShellController.NAV_ACQUISITIONS_ID.equals(n.id())));
            assertTrue(controller.getCatalogueViewPane().isManageEnabled());
            assertTrue(controller.getAcquisitionsViewPane().isManageEnabled());
            assertFalse(controller.getAcquisitionsViewPane().isApproveCostCorrectionsEnabled());
        });

        // 2. CatalogueViewPane: verify QUANTITY_TRACKED auto-disables flags & locked AssetType disables mode box
        CatalogueViewPane catPane = controller.getCatalogueViewPane();
        catPane.refreshAllAsync().get(5, TimeUnit.SECONDS);
        runOnFxAndWait(() -> {
            assertEquals(1, catPane.getCategoryTable().getItems().size());
            assertEquals(1, catPane.getTypeTable().getItems().size());
            catPane.populateTypeEditor(lockedType);
            assertEquals("MODE: LOCKED", catPane.getModeLockBadgeText());
            assertTrue(catPane.getInventoryModeBox().isDisabled());

            catPane.resetTypeForm();
            catPane.getBorrowEligibleCheck().setSelected(true);
            catPane.getMandatoryCustodianCheck().setSelected(true);
            catPane.getInventoryModeBox().setValue(InventoryMode.QUANTITY_TRACKED);
            assertFalse(catPane.getBorrowEligibleCheck().isSelected());
            assertFalse(catPane.getMandatoryCustodianCheck().isSelected());
            assertTrue(catPane.getBorrowEligibleCheck().isDisabled());
            assertTrue(catPane.getMandatoryCustodianCheck().isDisabled());
        });

        // Create Category & optional-manufacturer/model AssetType over HTTP
        AssetCategoryDto compCat = catPane.saveCategoryAsync("COMP", "Computing", "IT gear").get(5, TimeUnit.SECONDS);
        AssetTypeDto markerType = catPane.saveAssetTypeAsync(
                compCat.categoryId(), "MRK", "Whiteboard Marker", null, null,
                "Generic bulk item", InventoryMode.QUANTITY_TRACKED, false, false).get(5, TimeUnit.SECONDS);
        assertNull(markerType.manufacturer());
        assertNull(markerType.model());

        // Verify structured error from server on invalid QUANTITY_TRACKED request
        CompletionException badQty = assertThrows(CompletionException.class,
                () -> client.createAssetType(new CreateAssetTypeRequest(
                        compCat.categoryId(), "BAD", "Invalid", null, null, null,
                        InventoryMode.QUANTITY_TRACKED, true, false)).join());
        assertTrue(badQty.getCause() instanceof ApiClientException);
        assertEquals(400, ((ApiClientException) badQty.getCause()).getStatusCode());

        // 3. AcquisitionsViewPane: create Opening Inventory with blank code, record historical partial delivery
        AcquisitionsViewPane acqPane = controller.getAcquisitionsViewPane();
        AcquisitionDetailDto createdAcq = acqPane.createAcquisitionAsync(new CreateAcquisitionRequest(
                null,
                AcquisitionType.OPENING_INVENTORY,
                LocalDate.of(2026, 12, 1),
                "Physical Opening Count 2026",
                "Initial stock",
                List.of(new et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest(
                        markerType.assetTypeId(),
                        new BigDecimal("25.00"),
                        "ETB",
                        10,
                        6,
                        LocalDate.of(2026, 11, 20),
                        "OPEN-01",
                        "Historical batch",
                        null,
                        "Line 1"
                ))
        )).get(5, TimeUnit.SECONDS);
        assertEquals("ACQ-2026-0001", createdAcq.acquisitionCode());
        long lineId = createdAcq.lines().get(0).acquisitionLineId();

        AcquisitionLineDto overLine = acqPane.recordDeliveryAsync(
                createdAcq.acquisitionId(),
                lineId,
                new RecordDeliveryRequest(LocalDate.of(2026, 11, 28), 6, "GRN-02", "Extra arrived")
        ).get(5, TimeUnit.SECONDS);
        assertTrue(overLine.overExpected());
        assertEquals(12, overLine.cumulativeReceivedQuantity());

        // Submit pending COST_CORRECTION as Asset Manager
        CorrectionNoteDto pendingCost = acqPane.submitLineCorrectionAsync(
                createdAcq.acquisitionId(),
                lineId,
                new CreateLineCorrectionRequest(
                        CorrectionType.COST_CORRECTION, new BigDecimal("30.00"), "ETB", null, "Supplier invoice")
        ).get(5, TimeUnit.SECONDS);
        assertEquals(CorrectionStatus.PENDING_APPROVAL, pendingCost.correctionStatus());

        // 4. Switch to Institutional Administrator: Approval queue enabled, Manager edit controls disabled
        controller.loginAsync("admin", "AdminPass#2026").get(5, TimeUnit.SECONDS);
        runOnFxAndWait(() -> {
            assertFalse(controller.getCatalogueViewPane().isManageEnabled());
            assertFalse(controller.getAcquisitionsViewPane().isManageEnabled());
            assertTrue(controller.getAcquisitionsViewPane().isApproveCostCorrectionsEnabled());
        });

        CorrectionNoteDto approved = acqPane.approveCostCorrectionAsync(
                pendingCost.correctionNoteId(), "Verified invoice").get(5, TimeUnit.SECONDS);
        assertEquals(CorrectionStatus.APPLIED, approved.correctionStatus());
    }

    private static void writeJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
        exchange.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-test");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void runOnFxAndWait(Runnable action) throws Exception {
        if (Platform.isFxApplicationThread()) {
            action.run();
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Platform.runLater(() -> {
            try {
                action.run();
            } catch (Throwable t) {
                failure.set(t);
            } finally {
                latch.countDown();
            }
        });
        assertTrue(latch.await(10, TimeUnit.SECONDS), "Timed out waiting for FX application thread");
        if (failure.get() != null) {
            if (failure.get() instanceof Exception ex) {
                throw ex;
            }
            throw new RuntimeException(failure.get());
        }
    }
}
