package et.edu.dbu.iams.server.servlet.catalogue;

import et.edu.dbu.iams.contracts.ArchiveOrganizationRequest;
import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetCategoryListResponse;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateAssetCategoryRequest;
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
 * Resource servlet routing {@code /api/v1/catalogue/categories} and
 * {@code /api/v1/catalogue/categories/{categoryId}/*}.
 */
public class CategoriesServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            String search = req.getParameter("q");
            OrganizationStatus statusFilter = parseStatus(req.getParameter("status"));
            AssetCategoryListResponse list = services.assetCategoryService()
                    .listCategories(principal, search, statusFilter, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, list);
            return;
        }

        if (segments.length == 1) {
            long categoryId = ServletSupport.parsePositiveId(segments[0], "categoryId");
            AssetCategoryDto detail = services.assetCategoryService()
                    .getCategory(principal, categoryId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, detail);
            return;
        }

        if (isArchiveAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested asset category resource does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            CreateAssetCategoryRequest payload = readJson(req, CreateAssetCategoryRequest.class);
            AssetCategoryDto created = services.assetCategoryService()
                    .createCategory(principal, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, created);
            return;
        }

        if (isArchiveAction(segments)) {
            long categoryId = ServletSupport.parsePositiveId(segments[0], "categoryId");
            ArchiveOrganizationRequest body = readOptionalJson(req, ArchiveOrganizationRequest.class);
            AssetCategoryDto archived = services.assetCategoryService().archiveCategory(
                    principal, categoryId, body != null ? body.reason() : null, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, archived);
            return;
        }

        if (segments.length == 1) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested asset category endpoint does not exist.");
    }

    @Override
    protected void doPatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 1) {
            long categoryId = ServletSupport.parsePositiveId(segments[0], "categoryId");
            UpdateAssetCategoryRequest payload = readJson(req, UpdateAssetCategoryRequest.class);
            AssetCategoryDto updated = services.assetCategoryService()
                    .updateCategory(principal, categoryId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, updated);
            return;
        }

        if (segments.length == 0 || isArchiveAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested asset category endpoint does not exist.");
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
        throw ApiException.notFound("The requested asset category endpoint does not exist.");
    }

    private static String[] extractSegments(HttpServletRequest req) {
        String rel = AuthenticationFilter.relativePath(req);
        if ("/api/v1/catalogue/categories".equals(rel) || "/api/v1/catalogue/categories/".equals(rel)) {
            return new String[0];
        }
        String prefix = "/api/v1/catalogue/categories/";
        if (!rel.startsWith(prefix)) {
            throw ApiException.notFound("The requested asset category endpoint does not exist.");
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

    private static OrganizationStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OrganizationStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Unknown category status: " + raw, Map.of("field", "status"));
        }
    }
}
