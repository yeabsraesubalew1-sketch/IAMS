package et.edu.dbu.iams.server.servlet.inventory;

import et.edu.dbu.iams.contracts.AllocateIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.AllocateIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.BulkAllocationBatchDetailDto;
import et.edu.dbu.iams.contracts.BulkAllocationBatchListResponse;
import et.edu.dbu.iams.contracts.BulkBatchKind;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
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
 * Resource servlet routing {@code /api/v1/inventory/allocations} and
 * {@code /api/v1/inventory/allocations/{batchId}}.
 */
public class InventoryAllocationsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = InventoryServletParams.extractSegments(req, "/api/v1/inventory/allocations");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            Long targetDepartmentId = InventoryServletParams.parseOptionalPositiveId(
                    req.getParameter("targetDepartmentId"), "targetDepartmentId");
            BulkBatchKind batchKind = parseBatchKind(req.getParameter("batchKind"));
            Integer page = InventoryServletParams.parseOptionalInt(req.getParameter("page"), "page");
            Integer size = InventoryServletParams.parseOptionalInt(req.getParameter("size"), "size");
            BulkAllocationBatchListResponse result = services.allocationService().listBatches(
                    principal, targetDepartmentId, batchKind, page, size, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, result);
            return;
        }

        if (segments.length == 1) {
            long batchId = ServletSupport.parsePositiveId(segments[0], "batchId");
            BulkAllocationBatchDetailDto detail = services.allocationService().getBatchDetail(
                    principal, batchId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, detail);
            return;
        }

        throw ApiException.notFound("The requested allocation resource does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = InventoryServletParams.extractSegments(req, "/api/v1/inventory/allocations");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            AllocateIndividualAssetsRequest payload = readJson(req, AllocateIndividualAssetsRequest.class);
            AllocateIndividualAssetsResponse created = services.allocationService()
                    .allocateIndividualAssets(principal, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, created);
            return;
        }

        if (segments.length == 1) {
            ServletSupport.parsePositiveId(segments[0], "batchId");
            writeMethodNotAllowed(req, resp);
            return;
        }

        throw ApiException.notFound("The requested allocation resource does not exist.");
    }

    private static BulkBatchKind parseBatchKind(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return BulkBatchKind.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Invalid batchKind value.", Map.of("field", "batchKind", "value", raw));
        }
    }
}
