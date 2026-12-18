package et.edu.dbu.iams.server.servlet.inventory;

import et.edu.dbu.iams.contracts.MoveStockLocationRequest;
import et.edu.dbu.iams.contracts.PairedStockMovementResponse;
import et.edu.dbu.iams.contracts.QuantityStockBucketListResponse;
import et.edu.dbu.iams.contracts.StockLedgerListResponse;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;

/**
 * Resource servlet routing {@code /api/v1/inventory/stock-buckets},
 * {@code /api/v1/inventory/stock-buckets/{bucketId}/ledger}, and
 * {@code /api/v1/inventory/stock-buckets/{bucketId}/location-move}.
 */
public class StockBucketsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = InventoryServletParams.extractSegments(req, "/api/v1/inventory/stock-buckets");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            Long departmentId = InventoryServletParams.parseOptionalPositiveId(req.getParameter("departmentId"), "departmentId");
            Long categoryId = InventoryServletParams.parseOptionalPositiveId(req.getParameter("categoryId"), "categoryId");
            Long assetTypeId = InventoryServletParams.parseOptionalPositiveId(req.getParameter("assetTypeId"), "assetTypeId");
            Long locationId = InventoryServletParams.parseOptionalPositiveId(req.getParameter("locationId"), "locationId");
            boolean centralPoolOnly = InventoryServletParams.parseOptionalBoolean(
                    req.getParameter("centralPoolOnly"), "centralPoolOnly");
            boolean nonZeroOnly = InventoryServletParams.parseOptionalBoolean(
                    req.getParameter("nonZeroOnly"), "nonZeroOnly");
            VerificationState verificationState = parseVerificationState(req.getParameter("verificationState"));
            Integer page = InventoryServletParams.parseOptionalInt(req.getParameter("page"), "page");
            Integer size = InventoryServletParams.parseOptionalInt(req.getParameter("size"), "size");

            QuantityStockRepository.BucketSearchCriteria criteria = new QuantityStockRepository.BucketSearchCriteria(
                    departmentId, categoryId, assetTypeId, locationId, centralPoolOnly, verificationState, nonZeroOnly
            );
            QuantityStockBucketListResponse response = services.inventoryQueryService().listStockBuckets(
                    principal, criteria, page, size, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, response);
            return;
        }

        if (segments.length == 2 && "ledger".equals(segments[1])) {
            long bucketId = ServletSupport.parsePositiveId(segments[0], "bucketId");
            StockMovementType movementType = parseMovementType(req.getParameter("movementType"));
            boolean sortAsc = parseSortDirection(req.getParameter("sortDir"));
            Integer page = InventoryServletParams.parseOptionalInt(req.getParameter("page"), "page");
            Integer size = InventoryServletParams.parseOptionalInt(req.getParameter("size"), "size");

            StockLedgerListResponse ledger = services.inventoryQueryService().getBucketLedger(
                    principal, bucketId, movementType, sortAsc, page, size, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, ledger);
            return;
        }

        if (segments.length == 2 && "location-move".equals(segments[1])) {
            ServletSupport.parsePositiveId(segments[0], "bucketId");
            writeMethodNotAllowed(req, resp);
            return;
        }

        throw ApiException.notFound("The requested quantity stock resource does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = InventoryServletParams.extractSegments(req, "/api/v1/inventory/stock-buckets");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 2 && "location-move".equals(segments[1])) {
            long bucketId = ServletSupport.parsePositiveId(segments[0], "bucketId");
            MoveStockLocationRequest payload = readJson(req, MoveStockLocationRequest.class);
            PairedStockMovementResponse moved = services.inventoryMovementService()
                    .moveStockLocation(principal, bucketId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, moved);
            return;
        }

        if (segments.length == 0 || (segments.length == 2 && "ledger".equals(segments[1]))) {
            if (segments.length == 2) {
                ServletSupport.parsePositiveId(segments[0], "bucketId");
            }
            writeMethodNotAllowed(req, resp);
            return;
        }

        throw ApiException.notFound("The requested quantity stock resource does not exist.");
    }

    private static VerificationState parseVerificationState(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return VerificationState.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Invalid verificationState value.", Map.of("field", "verificationState"));
        }
    }

    private static StockMovementType parseMovementType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return StockMovementType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Invalid movementType value.", Map.of("field", "movementType"));
        }
    }

    private static boolean parseSortDirection(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if ("ASC".equals(normalized)) {
            return true;
        }
        if ("DESC".equals(normalized)) {
            return false;
        }
        throw ApiException.validation("sortDir must be ASC or DESC.", Map.of("field", "sortDir"));
    }
}
