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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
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
