package et.edu.dbu.iams.server.servlet.inventory;

import et.edu.dbu.iams.contracts.AllocateStockRequest;
import et.edu.dbu.iams.contracts.AllocateStockResponse;
import et.edu.dbu.iams.contracts.PairedStockMovementResponse;
import et.edu.dbu.iams.contracts.StockReturnRequest;
import et.edu.dbu.iams.contracts.StockTransferRequest;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * Resource servlet routing M05 quantity-stock movement collection endpoints:
 * {@code /api/v1/inventory/stock-allocations}, {@code /api/v1/inventory/stock-transfers},
 * and {@code /api/v1/inventory/stock-returns}. General stock adjustments remain unimplemented
 * in M05 and fall through to 404.
 */
public class StockMovementsServlet extends BaseApiServlet {

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = normalize(AuthenticationFilter.relativePath(req));
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        switch (path) {
            case "/api/v1/inventory/stock-allocations" -> {
                AllocateStockRequest payload = readJson(req, AllocateStockRequest.class);
                AllocateStockResponse response = services.allocationService()
                        .allocateQuantityStock(principal, payload, requestId(req));
                writeJson(resp, HttpServletResponse.SC_CREATED, response);
            }
            case "/api/v1/inventory/stock-transfers" -> {
                StockTransferRequest payload = readJson(req, StockTransferRequest.class);
                PairedStockMovementResponse response = services.inventoryMovementService()
                        .transferStock(principal, payload, requestId(req));
                writeJson(resp, HttpServletResponse.SC_CREATED, response);
            }
            case "/api/v1/inventory/stock-returns" -> {
                StockReturnRequest payload = readJson(req, StockReturnRequest.class);
                PairedStockMovementResponse response = services.inventoryMovementService()
                        .returnStockToCentralPool(principal, payload, requestId(req));
                writeJson(resp, HttpServletResponse.SC_CREATED, response);
            }
            default -> throw ApiException.notFound("The requested quantity stock movement endpoint does not exist.");
        }
    }

    private static String normalize(String path) {
        if (path == null) {
            return "";
        }
        String normalized = path;
        while (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }
}
