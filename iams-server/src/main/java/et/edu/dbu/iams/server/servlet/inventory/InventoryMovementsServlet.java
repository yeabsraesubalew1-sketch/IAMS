package et.edu.dbu.iams.server.servlet.inventory;

import et.edu.dbu.iams.contracts.InventoryMovementEventType;
import et.edu.dbu.iams.contracts.MovementHistoryListResponse;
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
 * Resource servlet routing {@code /api/v1/inventory/movements} scoped search.
 */
public class InventoryMovementsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = InventoryServletParams.extractSegments(req, "/api/v1/inventory/movements");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length != 0) {
            throw ApiException.notFound("The requested movement history resource does not exist.");
        }

        Long assetId = InventoryServletParams.parseOptionalPositiveId(req.getParameter("assetId"), "assetId");
        InventoryMovementEventType eventType = parseEventType(req.getParameter("eventType"));
        Long custodianUserId = InventoryServletParams.parseOptionalPositiveId(
                req.getParameter("custodianUserId"), "custodianUserId");
        Integer page = InventoryServletParams.parseOptionalInt(req.getParameter("page"), "page");
        Integer size = InventoryServletParams.parseOptionalInt(req.getParameter("size"), "size");

        MovementHistoryListResponse result = services.inventoryMovementService().searchMovements(
                principal, assetId, eventType, custodianUserId, page, size, requestId(req));
        writeJson(resp, HttpServletResponse.SC_OK, result);
    }

    private static InventoryMovementEventType parseEventType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return InventoryMovementEventType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Invalid eventType value.", Map.of("field", "eventType", "value", raw));
        }
    }
}
