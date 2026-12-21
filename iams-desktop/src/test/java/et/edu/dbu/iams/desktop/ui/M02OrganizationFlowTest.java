package et.edu.dbu.iams.desktop.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.DepartmentListResponse;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationListResponse;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.SessionInfoResponse;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.contracts.UpdateDepartmentRequest;
import et.edu.dbu.iams.contracts.UpdateLocationRequest;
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
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies M02 desktop navigation, HTTP-only Department and Location views,
 * hierarchy browser tree construction, and conflict/validation error presentation.
 */
class M02OrganizationFlowTest {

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
    void organizationViewsExecuteDepartmentAndLocationCrudAndDisplayConflictsOverHttp() throws Exception {
        Map<Long, DepartmentDto> departments = new LinkedHashMap<>();
        AtomicLong deptSeq = new AtomicLong(1);
        Map<Long, LocationDto> locations = new LinkedHashMap<>();
        AtomicLong locSeq = new AtomicLong(10);

        Instant now = Instant.parse("2026-12-08T10:00:00Z");

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/api/v1/auth/login", ex -> {
            ex.getResponseHeaders().add("Set-Cookie", "IAMS_SESSION=org-sess-1; Path=/api/v1; HttpOnly");
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-login");
            SessionInfoResponse info = new SessionInfoResponse(
                    1L, "DBU-ADM-1", "admin", "System Admin",
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                    Set.of(AffiliationCode.EMPLOYEE),
                    Set.of(), null,
                    Set.of(CapabilityCode.ORG_POLICY_READ, CapabilityCode.ORG_POLICY_MANAGE),
                    30
            );
            writeJson(ex, 200, MAPPER.writeValueAsString(info));
        });

        server.createContext("/api/v1/departments", ex -> {
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-dept");
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if ("GET".equals(method) && "/api/v1/departments".equals(path)) {
                writeJson(ex, 200, MAPPER.writeValueAsString(new DepartmentListResponse(new ArrayList<>(departments.values()))));
                return;
            }
            if ("POST".equals(method) && "/api/v1/departments".equals(path)) {
                CreateDepartmentRequest req = MAPPER.readValue(ex.getRequestBody(), CreateDepartmentRequest.class);
                boolean dup = departments.values().stream().anyMatch(d -> d.code().equalsIgnoreCase(req.code()));
                if (dup) {
                    writeJson(ex, 409, "{\"error\":{\"code\":\"CONFLICT\",\"message\":\"A department with this code already exists.\",\"requestId\":\"req-dept\",\"details\":{}}}");
                    return;
                }
                long id = deptSeq.getAndIncrement();
                DepartmentDto dto = new DepartmentDto(id, req.code(), req.name(), OrganizationStatus.ACTIVE, now, now);
                departments.put(id, dto);
                writeJson(ex, 201, MAPPER.writeValueAsString(dto));
                return;
            }
            if ("PATCH".equals(method) && path.startsWith("/api/v1/departments/")) {
                long id = Long.parseLong(path.substring("/api/v1/departments/".length()));
                UpdateDepartmentRequest req = MAPPER.readValue(ex.getRequestBody(), UpdateDepartmentRequest.class);
                DepartmentDto updated = new DepartmentDto(id, req.code(), req.name(), OrganizationStatus.ACTIVE, now, now);
                departments.put(id, updated);
                writeJson(ex, 200, MAPPER.writeValueAsString(updated));
                return;
            }
            if ("POST".equals(method) && path.endsWith("/archive")) {
                String idPart = path.substring("/api/v1/departments/".length(), path.length() - "/archive".length());
                long id = Long.parseLong(idPart);
                DepartmentDto existing = departments.get(id);
                DepartmentDto archived = new DepartmentDto(id, existing.code(), existing.name(), OrganizationStatus.ARCHIVED, now, now);
                departments.put(id, archived);
                writeJson(ex, 200, MAPPER.writeValueAsString(archived));
                return;
            }
            writeJson(ex, 404, "{\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"Not found\",\"requestId\":\"req-dept\",\"details\":{}}}");
        });

        server.createContext("/api/v1/locations", ex -> {
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-loc");
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if ("GET".equals(method) && "/api/v1/locations".equals(path)) {
                List<LocationDto> sorted = locations.values().stream()
                        .sorted(Comparator.comparingInt(LocationDto::depth).thenComparingLong(LocationDto::locationId))
                        .toList();
                writeJson(ex, 200, MAPPER.writeValueAsString(new LocationListResponse(sorted)));
                return;
            }
            if ("POST".equals(method) && "/api/v1/locations".equals(path)) {
                CreateLocationRequest req = MAPPER.readValue(ex.getRequestBody(), CreateLocationRequest.class);
                long id = locSeq.getAndIncrement();
                LocationDto parent = req.parentLocationId() != null ? locations.get(req.parentLocationId()) : null;
                String hPath = parent != null ? parent.hierarchyPath() + " / " + req.name() : req.name();
                int depth = parent != null ? parent.depth() + 1 : 0;
                LocationDto dto = new LocationDto(
                        id, req.parentLocationId(), parent != null ? parent.name() : null,
                        req.locationType(), req.name(), req.code(), req.description(),
                        OrganizationStatus.ACTIVE, hPath, depth, 0, 0, now, now
                );
                locations.put(id, dto);
                writeJson(ex, 201, MAPPER.writeValueAsString(dto));
                return;
            }
            if ("PATCH".equals(method) && path.startsWith("/api/v1/locations/")) {
                long id = Long.parseLong(path.substring("/api/v1/locations/".length()));
                UpdateLocationRequest req = MAPPER.readValue(ex.getRequestBody(), UpdateLocationRequest.class);
                LocationDto parent = req.parentLocationId() != null ? locations.get(req.parentLocationId()) : null;
                String hPath = parent != null ? parent.hierarchyPath() + " / " + req.name() : req.name();
                int depth = parent != null ? parent.depth() + 1 : 0;
                LocationDto updated = new LocationDto(
                        id, req.parentLocationId(), parent != null ? parent.name() : null,
                        req.locationType(), req.name(), req.code(), req.description(),
                        OrganizationStatus.ACTIVE, hPath, depth, 0, 0, now, now
                );
                locations.put(id, updated);
                writeJson(ex, 200, MAPPER.writeValueAsString(updated));
                return;
            }
            if ("POST".equals(method) && path.endsWith("/archive")) {
                String idPart = path.substring("/api/v1/locations/".length(), path.length() - "/archive".length());
                long id = Long.parseLong(idPart);
                boolean hasActiveChildren = locations.values().stream()
                        .anyMatch(l -> Long.valueOf(id).equals(l.parentLocationId()) && l.status() == OrganizationStatus.ACTIVE);
                if (hasActiveChildren) {
                    writeJson(ex, 409, "{\"error\":{\"code\":\"CONFLICT\",\"message\":\"Cannot archive location while active descendant locations exist.\",\"requestId\":\"req-loc\",\"details\":{\"activeDescendantCount\":1}}}");
                    return;
                }
                LocationDto existing = locations.get(id);
                LocationDto archived = new LocationDto(
                        id, existing.parentLocationId(), existing.parentLocationName(),
                        existing.locationType(), existing.name(), existing.code(), existing.description(),
                        OrganizationStatus.ARCHIVED, existing.hierarchyPath(), existing.depth(), 0, 0, now, now
                );
                locations.put(id, archived);
                writeJson(ex, 200, MAPPER.writeValueAsString(archived));
                return;
            }
            writeJson(ex, 404, "{\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"Not found\",\"requestId\":\"req-loc\",\"details\":{}}}");
        });

        server.start();

        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(2), Duration.ofSeconds(5));
        IamsHttpClient client = new IamsHttpClient(config);

        var loaded = runOnFxAndWait(() -> IamsDesktopApp.loadShell(config, client));
        MainShellController controller = loaded.controller();

        runOnFxAndWait(() -> controller.loginAsync("admin", "StrongPassw0rd123")).get(5, TimeUnit.SECONDS);
        assertTrue(runOnFxAndWait(() -> controller.getNavigationItems().stream()
                .anyMatch(i -> MainShellController.NAV_DEPARTMENTS_ID.equals(i.id()))));
        assertTrue(runOnFxAndWait(() -> controller.getNavigationItems().stream()
                .anyMatch(i -> MainShellController.NAV_LOCATIONS_ID.equals(i.id()))));

        // Department UI flow
        DepartmentsViewPane deptPane = controller.getDepartmentsViewPane();
        DepartmentDto createdDept = runOnFxAndWait(() -> deptPane.createDepartmentAsync("CS", "Computer Science"))
                .get(5, TimeUnit.SECONDS);
        assertEquals("CS", createdDept.code());

        // Duplicate department triggers 409 and populates feedback
        CompletionException dupDeptEx = assertThrows(CompletionException.class,
                () -> runOnFxAndWait(() -> deptPane.createDepartmentAsync("CS", "Duplicate CS")).join());
        assertEquals(409, ((ApiClientException) dupDeptEx.getCause()).getStatusCode());
        Thread.sleep(100);
        assertTrue(runOnFxAndWait(deptPane::getFeedbackText).contains("already exists"));

        DepartmentDto updatedDept = runOnFxAndWait(() -> deptPane.updateDepartmentAsync(
                createdDept.departmentId(), "CS", "Computer Science & Engineering")).get(5, TimeUnit.SECONDS);
        assertEquals("Computer Science & Engineering", updatedDept.name());

        DepartmentDto archivedDept = runOnFxAndWait(() -> deptPane.archiveDepartmentAsync(
                createdDept.departmentId(), "Merged")).get(5, TimeUnit.SECONDS);
        assertEquals(OrganizationStatus.ARCHIVED, archivedDept.status());
        Thread.sleep(100);
        assertEquals(1, runOnFxAndWait(() -> deptPane.getDepartmentTable().getItems().size()));

        // Location hierarchy UI flow
        LocationsViewPane locPane = controller.getLocationsViewPane();
        LocationDto site = runOnFxAndWait(() -> locPane.createLocationAsync(
                null, LocationType.SITE, "Main Campus", "MAIN", "Primary site")).get(5, TimeUnit.SECONDS);
        LocationDto building = runOnFxAndWait(() -> locPane.createLocationAsync(
                site.locationId(), LocationType.BUILDING, "ICT Block", "ICT-B1", "Computing building"))
                .get(5, TimeUnit.SECONDS);
        Thread.sleep(150);

        // TreeView contains root site -> child building
        int rootChildren = runOnFxAndWait(() -> locPane.getLocationTreeView().getRoot().getChildren().size());
        int siteChildren = runOnFxAndWait(() -> locPane.getLocationTreeView().getRoot().getChildren().get(0).getChildren().size());
        assertEquals(1, rootChildren);
        assertEquals(1, siteChildren);
        assertTrue(runOnFxAndWait(locPane::getDetailsText).contains("Main Campus / ICT Block"));

        // Archiving site with active child returns 409 conflict and shows message
        CompletionException archiveBlockedEx = assertThrows(CompletionException.class,
                () -> runOnFxAndWait(() -> locPane.archiveLocationAsync(site.locationId(), "Close site")).join());
        assertEquals(409, ((ApiClientException) archiveBlockedEx.getCause()).getStatusCode());
        Thread.sleep(100);
        assertTrue(runOnFxAndWait(locPane::getFeedbackText).contains("active descendant"));

        // Reparent building to root, then archive site cleanly
        LocationDto reparented = runOnFxAndWait(() -> locPane.updateLocationAsync(
                building.locationId(), null, LocationType.BUILDING, "ICT Block", "ICT-B1", "Standalone"))
                .get(5, TimeUnit.SECONDS);
        assertEquals("ICT Block", reparented.hierarchyPath());

        LocationDto archivedSite = runOnFxAndWait(() -> locPane.archiveLocationAsync(site.locationId(), "Retired"))
                .get(5, TimeUnit.SECONDS);
        assertEquals(OrganizationStatus.ARCHIVED, archivedSite.status());
        assertFalse(runOnFxAndWait(locPane::getDetailsText).isBlank());

        // Read-only role (ORG_POLICY_READ without ORG_POLICY_MANAGE) gets navigation items with management hint disabled
        SessionInfoResponse readOnlySession = new SessionInfoResponse(
                2L, "DBU-REQ-1", "requester", "Requester",
                Set.of(OperationalRoleCode.REQUESTER),
                Set.of(AffiliationCode.EMPLOYEE),
                Set.of(1L), null,
                Set.of(CapabilityCode.ORG_POLICY_READ),
                30
        );
        assertFalse(runOnFxAndWait(() -> {
            deptPane.setManageEnabled(readOnlySession.capabilities().contains(CapabilityCode.ORG_POLICY_MANAGE));
            locPane.setManageEnabled(readOnlySession.capabilities().contains(CapabilityCode.ORG_POLICY_MANAGE));
            return deptPane.isManageEnabled() || locPane.isManageEnabled();
        }));
        assertTrue(runOnFxAndWait(() -> controller.getNavigationItems().stream()
                .anyMatch(i -> MainShellController.NAV_DEPARTMENTS_ID.equals(i.id()))));
    }

    @Test
    void filteredLocationEditingPreservesParentAndDistinguishesExplicitRootAndDirectoryFailure() throws Exception {
        Map<Long, LocationDto> locations = new LinkedHashMap<>();
        Instant now = Instant.parse("2026-12-09T12:00:00Z");

        LocationDto mainCampus = new LocationDto(
                1L, null, null, LocationType.SITE, "Main Campus", "MAIN", null,
                OrganizationStatus.ACTIVE, "Main Campus", 0, 1, 1, now, now);
        LocationDto southCampus = new LocationDto(
                2L, null, null, LocationType.SITE, "South Campus", "SOUTH", null,
                OrganizationStatus.ACTIVE, "South Campus", 0, 0, 0, now, now);
        LocationDto scienceBld = new LocationDto(
                3L, 1L, "Main Campus", LocationType.BUILDING, "Science Block", "SCI-B1", "Original desc",
                OrganizationStatus.ACTIVE, "Main Campus / Science Block", 1, 1, 1, now, now);
        LocationDto floor1 = new LocationDto(
                4L, 3L, "Science Block", LocationType.FLOOR, "Floor 1", "F1", null,
                OrganizationStatus.ACTIVE, "Main Campus / Science Block / Floor 1", 2, 1, 1, now, now);
        LocationDto room101 = new LocationDto(
                5L, 4L, "Floor 1", LocationType.ROOM, "Room 101", "R101", null,
                OrganizationStatus.ACTIVE, "Main Campus / Science Block / Floor 1 / Room 101", 3, 0, 0, now, now);

        locations.put(1L, mainCampus);
        locations.put(2L, southCampus);
        locations.put(3L, scienceBld);
        locations.put(4L, floor1);
        locations.put(5L, room101);

        List<String> capturedPatchBodies = new CopyOnWriteArrayList<>();
        AtomicBoolean failUnfilteredDirectory = new AtomicBoolean(false);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/api/v1/auth/login", ex -> {
            ex.getResponseHeaders().add("Set-Cookie", "IAMS_SESSION=org-sess-2; Path=/api/v1; HttpOnly");
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-login-2");
            SessionInfoResponse info = new SessionInfoResponse(
                    1L, "DBU-ADM-1", "admin", "System Admin",
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                    Set.of(AffiliationCode.EMPLOYEE),
                    Set.of(), null,
                    Set.of(CapabilityCode.ORG_POLICY_READ, CapabilityCode.ORG_POLICY_MANAGE),
                    30
            );
            writeJson(ex, 200, MAPPER.writeValueAsString(info));
        });

        server.createContext("/api/v1/locations", ex -> {
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-loc-2");
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();

            if ("GET".equals(method) && "/api/v1/locations".equals(path)) {
                Map<String, String> params = parseQueryParams(ex.getRequestURI().getRawQuery());
                boolean unfiltered = params.isEmpty();
                if (unfiltered && failUnfilteredDirectory.get()) {
                    writeJson(ex, 500, "{\"error\":{\"code\":\"INTERNAL_SERVER_ERROR\",\"message\":\"Directory unavailable\",\"requestId\":\"req-dir-fail\",\"details\":{}}}");
                    return;
                }
                String q = params.get("q");
                String typeParam = params.get("locationType");
                String statusParam = params.get("status");
                boolean rootOnly = "true".equalsIgnoreCase(params.get("rootOnly"));

                List<LocationDto> filtered = locations.values().stream()
                        .filter(l -> !rootOnly || l.parentLocationId() == null)
                        .filter(l -> typeParam == null || l.locationType().name().equals(typeParam))
                        .filter(l -> statusParam == null || l.status().name().equals(statusParam))
                        .filter(l -> q == null || l.name().toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT)))
                        .sorted(Comparator.comparingInt(LocationDto::depth).thenComparingLong(LocationDto::locationId))
                        .toList();
                writeJson(ex, 200, MAPPER.writeValueAsString(new LocationListResponse(filtered)));
                return;
            }

            if ("PATCH".equals(method) && path.startsWith("/api/v1/locations/")) {
                long id = Long.parseLong(path.substring("/api/v1/locations/".length()));
                String rawBody = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                capturedPatchBodies.add(rawBody);

                UpdateLocationRequest req = MAPPER.readValue(rawBody, UpdateLocationRequest.class);
                LocationDto existing = locations.get(id);
                Long nextParentId = req.isParentLocationIdPresent() ? req.parentLocationId() : existing.parentLocationId();
                LocationType nextType = req.isLocationTypePresent() ? req.locationType() : existing.locationType();
                String nextName = req.isNamePresent() ? req.name() : existing.name();
                String nextCode = req.isCodePresent() ? req.code() : existing.code();
                String nextDesc = req.isDescriptionPresent() ? req.description() : existing.description();

                LocationDto parent = nextParentId != null ? locations.get(nextParentId) : null;
                String hPath = parent != null ? parent.hierarchyPath() + " / " + nextName : nextName;
                int depth = parent != null ? parent.depth() + 1 : 0;
                LocationDto updated = new LocationDto(
                        id, nextParentId, parent != null ? parent.name() : null,
                        nextType, nextName, nextCode, nextDesc,
                        existing.status(), hPath, depth, existing.childCount(), existing.activeChildCount(), now, now
                );
                locations.put(id, updated);
                writeJson(ex, 200, MAPPER.writeValueAsString(updated));
                return;
            }

            writeJson(ex, 404, "{\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"Not found\",\"requestId\":\"req-loc-2\",\"details\":{}}}");
        });

        server.start();

        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(2), Duration.ofSeconds(5));
        IamsHttpClient client = new IamsHttpClient(config);

        var loaded = runOnFxAndWait(() -> IamsDesktopApp.loadShell(config, client));
        MainShellController controller = loaded.controller();
        runOnFxAndWait(() -> controller.loginAsync("admin", "StrongPassw0rd123")).get(5, TimeUnit.SECONDS);

        LocationsViewPane locPane = controller.getLocationsViewPane();

        // 1 & 4. Search filter hides Main Campus, yet editing Science Block resolves Main Campus and name-only save omits parentLocationId
        runOnFxAndWait(() -> {
            locPane.setFilters("Science Block", null, null, false);
            return null;
        });
        runOnFxAndWait(locPane::refreshLocationsAsync).get(5, TimeUnit.SECONDS);
        Thread.sleep(80);
        assertEquals(1, runOnFxAndWait(() -> locPane.getLocationTreeView().getRoot().getChildren().size()));
        assertTrue(runOnFxAndWait(() -> locPane.selectLocationInTree(3L)));
        assertFalse(runOnFxAndWait(locPane::isParentResolutionBlocked));
        assertEquals(1L, runOnFxAndWait(() -> locPane.getParentInputBox().getValue().locationId()));

        runOnFxAndWait(() -> {
            locPane.getNameField().setText("Science Block Renamed");
            return null;
        });
        LocationDto afterNameEdit = runOnFxAndWait(locPane::saveEditorChangesAsync).get(5, TimeUnit.SECONDS);
        assertEquals(1L, afterNameEdit.parentLocationId());
        assertEquals(1L, locations.get(3L).parentLocationId());
        assertFalse(capturedPatchBodies.get(0).contains("parentLocationId"));

        // 2. LocationType filter (BUILDING) hides SITE parents, yet parent dropdown preserves Main Campus
        runOnFxAndWait(() -> {
            locPane.setFilters(null, LocationType.BUILDING, null, false);
            return null;
        });
        runOnFxAndWait(locPane::refreshLocationsAsync).get(5, TimeUnit.SECONDS);
        Thread.sleep(80);
        assertTrue(runOnFxAndWait(() -> locPane.selectLocationInTree(3L)));
        assertEquals(1L, runOnFxAndWait(() -> locPane.getParentInputBox().getValue().locationId()));

        // 3. LocationType filter (ROOM) hides Floor 1, yet editing Room 101 resolves Floor 1
        runOnFxAndWait(() -> {
            locPane.setFilters(null, LocationType.ROOM, null, false);
            return null;
        });
        runOnFxAndWait(locPane::refreshLocationsAsync).get(5, TimeUnit.SECONDS);
        Thread.sleep(80);
        assertTrue(runOnFxAndWait(() -> locPane.selectLocationInTree(5L)));
        assertEquals(4L, runOnFxAndWait(() -> locPane.getParentInputBox().getValue().locationId()));
        runOnFxAndWait(() -> {
            locPane.getNameField().setText("Room 101-A");
            return null;
        });
        LocationDto roomUpdated = runOnFxAndWait(locPane::saveEditorChangesAsync).get(5, TimeUnit.SECONDS);
        assertEquals(4L, roomUpdated.parentLocationId());
        assertEquals(4L, locations.get(5L).parentLocationId());

        // 5. Explicitly changing Science Block's parent to South Campus (2L)
        runOnFxAndWait(() -> {
            locPane.setFilters(null, LocationType.BUILDING, null, false);
            return null;
        });
        runOnFxAndWait(locPane::refreshLocationsAsync).get(5, TimeUnit.SECONDS);
        Thread.sleep(80);
        assertTrue(runOnFxAndWait(() -> locPane.selectLocationInTree(3L)));
        runOnFxAndWait(() -> {
            for (LocationsViewPane.ParentOption opt : locPane.getParentInputBox().getItems()) {
                if (Objects.equals(opt.locationId(), 2L)) {
                    locPane.getParentInputBox().setValue(opt);
                    break;
                }
            }
            return null;
        });
        LocationDto reparented = runOnFxAndWait(locPane::saveEditorChangesAsync).get(5, TimeUnit.SECONDS);
        assertEquals(2L, reparented.parentLocationId());
        assertEquals(2L, locations.get(3L).parentLocationId());
        assertTrue(capturedPatchBodies.get(2).contains("\"parentLocationId\":2"));

        // 6. Explicitly detaching Building to Root sends explicit "parentLocationId":null
        Thread.sleep(80);
        runOnFxAndWait(() -> {
            locPane.getParentInputBox().setValue(LocationsViewPane.ParentOption.root());
            return null;
        });
        LocationDto detached = runOnFxAndWait(locPane::saveEditorChangesAsync).get(5, TimeUnit.SECONDS);
        assertNull(detached.parentLocationId());
        assertNull(locations.get(3L).parentLocationId());
        assertTrue(capturedPatchBodies.get(3).contains("\"parentLocationId\":null"));

        // 7. Failure to load unfiltered directory blocks saving and does NOT fall back to root for Room 101 (parent 4L)
        failUnfilteredDirectory.set(true);
        runOnFxAndWait(() -> {
            locPane.setFilters(null, LocationType.ROOM, null, false);
            return null;
        });
        runOnFxAndWait(locPane::refreshLocationsAsync).get(5, TimeUnit.SECONDS);
        Thread.sleep(80);
        assertTrue(runOnFxAndWait(() -> locPane.selectLocationInTree(5L)));
        assertTrue(runOnFxAndWait(locPane::isParentResolutionBlocked));
        assertTrue(runOnFxAndWait(() -> locPane.getSaveButton().isDisabled()));
        assertNull(runOnFxAndWait(() -> locPane.getParentInputBox().getValue()));
        assertTrue(runOnFxAndWait(locPane::getFeedbackText).contains("prevent silently detaching"));

        int patchCountBeforeBlocked = capturedPatchBodies.size();
        assertThrows(CompletionException.class,
                () -> runOnFxAndWait(locPane::saveEditorChangesAsync).join());
        assertEquals(patchCountBeforeBlocked, capturedPatchBodies.size());
        assertEquals(4L, locations.get(5L).parentLocationId());
    }

    @Test
    void parentLocationDropdownFiltersToLegalParentsBySelectedType() throws Exception {
        Instant now = Instant.parse("2026-12-09T12:00:00Z");
        List<LocationDto> all = List.of(
                new LocationDto(1L, null, null, LocationType.SITE, "Main Campus", "MAIN", null,
                        OrganizationStatus.ACTIVE, "Main Campus", 0, 1, 1, now, now),
                new LocationDto(2L, 1L, "Main Campus", LocationType.BUILDING, "Block A", "BLK-A", null,
                        OrganizationStatus.ACTIVE, "Main Campus / Block A", 1, 1, 1, now, now),
                new LocationDto(3L, 2L, "Block A", LocationType.FLOOR, "Floor 1", "F1", null,
                        OrganizationStatus.ACTIVE, "Main Campus / Block A / Floor 1", 2, 1, 1, now, now),
                new LocationDto(4L, 3L, "Floor 1", LocationType.ROOM, "Room 101", "R101", null,
                        OrganizationStatus.ACTIVE, "Main Campus / Block A / Floor 1 / Room 101", 3, 0, 0, now, now),
                new LocationDto(5L, null, null, LocationType.SITE, "Old Campus", "OLD", null,
                        OrganizationStatus.ARCHIVED, "Old Campus", 0, 0, 0, now, now)
        );

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.createContext("/api/v1/auth/login", ex -> {
            ex.getResponseHeaders().add("Set-Cookie", "IAMS_SESSION=org-sess-3; Path=/api/v1; HttpOnly");
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-login-3");
            SessionInfoResponse info = new SessionInfoResponse(
                    1L, "DBU-ADM-1", "admin", "System Admin",
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                    Set.of(AffiliationCode.EMPLOYEE),
                    Set.of(), null,
                    Set.of(CapabilityCode.ORG_POLICY_READ, CapabilityCode.ORG_POLICY_MANAGE),
                    30
            );
            writeJson(ex, 200, MAPPER.writeValueAsString(info));
        });
        server.createContext("/api/v1/locations", ex -> {
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-loc-3");
            writeJson(ex, 200, MAPPER.writeValueAsString(new LocationListResponse(all)));
        });
        server.start();

        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(2), Duration.ofSeconds(5));
        IamsHttpClient client = new IamsHttpClient(config);
        var loaded = runOnFxAndWait(() -> IamsDesktopApp.loadShell(config, client));
        MainShellController controller = loaded.controller();
        runOnFxAndWait(() -> controller.loginAsync("admin", "StrongPassw0rd123")).get(5, TimeUnit.SECONDS);

        LocationsViewPane locPane = controller.getLocationsViewPane();
        runOnFxAndWait(locPane::refreshLocationsAsync).get(5, TimeUnit.SECONDS);

        // SITE -> Root only
        runOnFxAndWait(() -> { locPane.getTypeInputBox().setValue(LocationType.SITE); return null; });
        List<Long> siteParents = runOnFxAndWait(() -> locPane.getParentInputBox().getItems().stream()
                .map(LocationsViewPane.ParentOption::locationId).toList());
        assertEquals(java.util.Collections.singletonList(null), siteParents);

        // BUILDING -> Root + active SITE only (archived Old Campus excluded)
        runOnFxAndWait(() -> { locPane.getTypeInputBox().setValue(LocationType.BUILDING); return null; });
        List<Long> bldParents = runOnFxAndWait(() -> locPane.getParentInputBox().getItems().stream()
                .map(LocationsViewPane.ParentOption::locationId).toList());
        assertEquals(java.util.Arrays.asList(null, 1L), bldParents);

        // FLOOR -> BUILDING only (no Root)
        runOnFxAndWait(() -> { locPane.getTypeInputBox().setValue(LocationType.FLOOR); return null; });
        List<Long> flrParents = runOnFxAndWait(() -> locPane.getParentInputBox().getItems().stream()
                .map(LocationsViewPane.ParentOption::locationId).toList());
        assertEquals(List.of(2L), flrParents);
        assertEquals(2L, runOnFxAndWait(() -> locPane.getParentInputBox().getValue().locationId()));

        // ROOM -> BUILDING and FLOOR only (no Root)
        runOnFxAndWait(() -> { locPane.getTypeInputBox().setValue(LocationType.ROOM); return null; });
        List<Long> rmParents = runOnFxAndWait(() -> locPane.getParentInputBox().getItems().stream()
                .map(LocationsViewPane.ParentOption::locationId).toList());
        assertEquals(List.of(2L, 3L), rmParents);

        // STORAGE_AREA -> Root + active SITE, BUILDING, FLOOR
        runOnFxAndWait(() -> { locPane.getTypeInputBox().setValue(LocationType.STORAGE_AREA); return null; });
        List<Long> stParents = runOnFxAndWait(() -> locPane.getParentInputBox().getItems().stream()
                .map(LocationsViewPane.ParentOption::locationId).toList());
        assertEquals(java.util.Arrays.asList(null, 1L, 2L, 3L), stParents);

        // OTHER -> Root + active SITE, BUILDING, FLOOR, ROOM
        runOnFxAndWait(() -> { locPane.getTypeInputBox().setValue(LocationType.OTHER); return null; });
        List<Long> othParents = runOnFxAndWait(() -> locPane.getParentInputBox().getItems().stream()
                .map(LocationsViewPane.ParentOption::locationId).toList());
        assertEquals(java.util.Arrays.asList(null, 1L, 2L, 3L, 4L), othParents);
    }

    private static Map<String, String> parseQueryParams(String rawQuery) {
        Map<String, String> map = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return map;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                map.put(
                        URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8)
                );
            }
        }
        return map;
    }

    private static void writeJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static <T> T runOnFxAndWait(java.util.concurrent.Callable<T> action) throws Exception {
        if (Platform.isFxApplicationThread()) {
            return action.call();
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<T> res = new AtomicReference<>();
        AtomicReference<Throwable> err = new AtomicReference<>();
        Platform.runLater(() -> {
            try {
                res.set(action.call());
            } catch (Throwable t) {
                err.set(t);
            } finally {
                latch.countDown();
            }
        });
        assertTrue(latch.await(10, TimeUnit.SECONDS));
        if (err.get() != null) {
            throw err.get() instanceof Exception e ? e : new RuntimeException(err.get());
        }
        return res.get();
    }
}
