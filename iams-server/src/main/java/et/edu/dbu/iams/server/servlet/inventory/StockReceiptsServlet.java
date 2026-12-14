package et.edu.dbu.iams.server.servlet.inventory;

import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RecordStockReceiptResponse;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * Resource servlet routing {@code /api/v1/inventory/stock-receipts}.
 */
public class StockReceiptsServlet extends BaseApiServlet {

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = InventoryServletParams.extractSegments(req, "/api/v1/inventory/stock-receipts");
        if (segments.length != 0) {
            throw ApiException.notFound("The requested stock receipt resource does not exist.");
        }
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        RecordStockReceiptRequest payload = readJson(req, RecordStockReceiptRequest.class);
        RecordStockReceiptResponse response = services.inventoryRegistrationService()
                .recordStockReceipt(principal, payload, requestId(req));
        writeJson(resp, HttpServletResponse.SC_CREATED, response);
    }
}
