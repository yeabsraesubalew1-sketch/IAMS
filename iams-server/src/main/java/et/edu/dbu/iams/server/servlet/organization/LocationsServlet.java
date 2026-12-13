package et.edu.dbu.iams.server.servlet.organization;

import et.edu.dbu.iams.contracts.ArchiveOrganizationRequest;
import et.edu.dbu.iams.contracts.AssignLocationCustodianRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.LocationCustodianDto;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationListResponse;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateLocationRequest;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;

/**
 * Resource servlet routing {@code /api/v1/locations} and {@code /api/v1/locations/{locationId}/*}.
 */
public class LocationsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            String search = req.getParameter("q");
            String parentParam = req.getParameter("parentLocationId");
            Long parentLocationId = (parentParam != null && !parentParam.isBlank())
                    ? ServletSupport.parsePositiveId(parentParam.trim(), "parentLocationId")
                    : null;
            boolean rootOnly = parseBoolean(req.getParameter("rootOnly"), "rootOnly");
            LocationType typeFilter = parseLocationType(req.getParameter("locationType"));
            OrganizationStatus statusFilter = parseStatus(req.getParameter("status"));

            LocationListResponse list = services.locationService().listLocations(
                    principal, search, parentLocationId, rootOnly, typeFilter, statusFilter, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, list);
            return;
        }

        if (segments.length == 1) {
            long locationId = ServletSupport.parsePositiveId(segments[0], "locationId");
            LocationDto detail = services.locationService().getLocation(principal, locationId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, detail);
            return;
        }

        if (isCustodianAction(segments)) {
            long locationId = ServletSupport.parsePositiveId(segments[0], "locationId");
            LocationCustodianDto dto = services.locationService().getLocationCustodian(
                    principal, locationId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, dto);
            return;
        }
        if (isArchiveAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested location resource does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            CreateLocationRequest payload = readJson(req, CreateLocationRequest.class);
            LocationDto created = services.locationService().createLocation(principal, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, created);
            return;
        }

        if (isArchiveAction(segments)) {
            long locationId = ServletSupport.parsePositiveId(segments[0], "locationId");
            ArchiveOrganizationRequest body = readOptionalJson(req, ArchiveOrganizationRequest.class);
            LocationDto archived = services.locationService().archiveLocation(
                    principal, locationId, body != null ? body.reason() : null, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, archived);
            return;
        }

        if (segments.length == 1 || isCustodianAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested location endpoint does not exist.");
    }

    @Override
    protected void doPatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 1) {
            long locationId = ServletSupport.parsePositiveId(segments[0], "locationId");
            UpdateLocationRequest payload = readJson(req, UpdateLocationRequest.class);
            LocationDto updated = services.locationService()
                    .updateLocation(principal, locationId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, updated);
            return;
        }

        if (segments.length == 0 || isArchiveAction(segments) || isCustodianAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested location endpoint does not exist.");
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (isCustodianAction(segments)) {
            long locationId = ServletSupport.parsePositiveId(segments[0], "locationId");
            AssignLocationCustodianRequest payload = readJson(req, AssignLocationCustodianRequest.class);
            LocationCustodianDto updated = services.locationService()
                    .assignLocationCustodian(principal, locationId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, updated);
            return;
        }
        rejectKnownPathMethod(req, resp);
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        rejectKnownPathMethod(req, resp);
    }

    private void rejectKnownPathMethod(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServletSupport.requireServices(req);
        ServletSupport.requirePrincipal(req);
        if (segments.length <= 1 || isArchiveAction(segments) || isCustodianAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested location endpoint does not exist.");
    }

    private static String[] extractSegments(HttpServletRequest req) {
        String rel = AuthenticationFilter.relativePath(req);
        if ("/api/v1/locations".equals(rel) || "/api/v1/locations/".equals(rel)) {
            return new String[0];
        }
        String prefix = "/api/v1/locations/";
        if (!rel.startsWith(prefix)) {
            throw ApiException.notFound("The requested location endpoint does not exist.");
        }
        String tail = rel.substring(prefix.length());
        while (tail.endsWith("/")) {
            tail = tail.substring(0, tail.length() - 1);
        }
        if (tail.isEmpty()) {
            return new String[0];
        }
        return tail.split("/");
    }

    private static boolean isArchiveAction(String[] segments) {
        return segments.length == 2 && "archive".equals(segments[1]);
    }

    private static boolean isCustodianAction(String[] segments) {
        return segments.length == 2 && "custodian".equals(segments[1]);
    }

    private static boolean parseBoolean(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(normalized)) {
            return true;
        }
        if ("false".equals(normalized)) {
            return false;
        }
        throw ApiException.validation(fieldName + " must be 'true' or 'false'.", Map.of("field", fieldName));
    }

    private static LocationType parseLocationType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocationType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Unknown locationType: " + raw, Map.of("field", "locationType"));
        }
    }

    private static OrganizationStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OrganizationStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Unknown location status: " + raw, Map.of("field", "status"));
        }
    }
}
