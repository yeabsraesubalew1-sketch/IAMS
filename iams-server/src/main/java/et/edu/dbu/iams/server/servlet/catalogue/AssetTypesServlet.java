package et.edu.dbu.iams.server.servlet.catalogue;

import et.edu.dbu.iams.contracts.ArchiveOrganizationRequest;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.AssetTypeListResponse;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateAssetTypeRequest;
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
 * Resource servlet routing {@code /api/v1/catalogue/types} and
 * {@code /api/v1/catalogue/types/{assetTypeId}/*}.
 */
public class AssetTypesServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            String search = req.getParameter("q");
            Long categoryId = parseOptionalPositiveId(req.getParameter("categoryId"), "categoryId");
            InventoryMode mode = parseInventoryMode(req.getParameter("inventoryMode"));
            Boolean borrowEligible = parseOptionalBoolean(req.getParameter("borrowEligible"), "borrowEligible");
            OrganizationStatus statusFilter = parseStatus(req.getParameter("status"));
            AssetTypeListResponse list = services.assetTypeService().listAssetTypes(
                    principal, search, categoryId, mode, borrowEligible, statusFilter, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, list);
            return;
        }

        if (segments.length == 1) {
            long assetTypeId = ServletSupport.parsePositiveId(segments[0], "assetTypeId");
            AssetTypeDto detail = services.assetTypeService().getAssetType(principal, assetTypeId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, detail);
            return;
        }

        if (isArchiveAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested asset type resource does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            CreateAssetTypeRequest payload = readJson(req, CreateAssetTypeRequest.class);
            AssetTypeDto created = services.assetTypeService().createAssetType(principal, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, created);
            return;
        }

        if (isArchiveAction(segments)) {
            long assetTypeId = ServletSupport.parsePositiveId(segments[0], "assetTypeId");
            ArchiveOrganizationRequest body = readOptionalJson(req, ArchiveOrganizationRequest.class);
            AssetTypeDto archived = services.assetTypeService().archiveAssetType(
                    principal, assetTypeId, body != null ? body.reason() : null, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, archived);
            return;
        }

        if (segments.length == 1) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested asset type endpoint does not exist.");
    }

    @Override
    protected void doPatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 1) {
            long assetTypeId = ServletSupport.parsePositiveId(segments[0], "assetTypeId");
            UpdateAssetTypeRequest payload = readJson(req, UpdateAssetTypeRequest.class);
            AssetTypeDto updated = services.assetTypeService()
                    .updateAssetType(principal, assetTypeId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, updated);
            return;
        }

        if (segments.length == 0 || isArchiveAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested asset type endpoint does not exist.");
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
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
        if (segments.length <= 1 || isArchiveAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested asset type endpoint does not exist.");
    }

    private static String[] extractSegments(HttpServletRequest req) {
        String rel = AuthenticationFilter.relativePath(req);
        if ("/api/v1/catalogue/types".equals(rel) || "/api/v1/catalogue/types/".equals(rel)) {
            return new String[0];
        }
        String prefix = "/api/v1/catalogue/types/";
        if (!rel.startsWith(prefix)) {
            throw ApiException.notFound("The requested asset type endpoint does not exist.");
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

    private static Long parseOptionalPositiveId(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return ServletSupport.parsePositiveId(raw.trim(), fieldName);
    }

    private static InventoryMode parseInventoryMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return InventoryMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Unknown inventoryMode: " + raw, Map.of("field", "inventoryMode"));
        }
    }

    private static Boolean parseOptionalBoolean(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(normalized)) {
            return Boolean.TRUE;
        }
        if ("false".equals(normalized)) {
            return Boolean.FALSE;
        }
        throw ApiException.validation("Invalid boolean value for " + fieldName + ": " + raw, Map.of("field", fieldName));
    }

    private static OrganizationStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OrganizationStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Unknown asset type status: " + raw, Map.of("field", "status"));
        }
    }
}
