package et.edu.dbu.iams.server.servlet.inventory;

import et.edu.dbu.iams.contracts.AcceptTransferRequest;
import et.edu.dbu.iams.contracts.AssetTransferDetailDto;
import et.edu.dbu.iams.contracts.AssetTransferDto;
import et.edu.dbu.iams.contracts.AssetTransferListResponse;
import et.edu.dbu.iams.contracts.CancelTransferRequest;
import et.edu.dbu.iams.contracts.CloseTransferReturnRequest;
import et.edu.dbu.iams.contracts.ConvertTransferRequest;
import et.edu.dbu.iams.contracts.CreateAssetTransferRequest;
import et.edu.dbu.iams.contracts.DispatchTransferRequest;
import et.edu.dbu.iams.contracts.ReturnTransferRequest;
import et.edu.dbu.iams.contracts.TransferDecisionRequest;
import et.edu.dbu.iams.contracts.TransferMode;
import et.edu.dbu.iams.contracts.TransferStatus;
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
import java.util.Set;

/**
 * Resource servlet routing {@code /api/v1/inventory/transfers},
 * {@code /api/v1/inventory/transfers/{transferId}}, and transfer lifecycle action endpoints.
 */
public class AssetTransfersServlet extends BaseApiServlet {

    private static final Set<String> POST_ACTION_SEGMENTS = Set.of(
            "approve",
            "reject",
            "cancel",
            "dispatch",
            "accept",
            "return",
            "close-return",
            "convert-to-permanent",
            "conversion-decisions"
    );

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = InventoryServletParams.extractSegments(req, "/api/v1/inventory/transfers");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            Long assetId = InventoryServletParams.parseOptionalPositiveId(req.getParameter("assetId"), "assetId");
            TransferStatus status = parseEnum(req.getParameter("status"), TransferStatus.class, "status");
            TransferMode transferMode = parseEnum(req.getParameter("transferMode"), TransferMode.class, "transferMode");
            boolean overdueOnly = InventoryServletParams.parseOptionalBoolean(
                    req.getParameter("overdueOnly"), "overdueOnly");
            Long sourceDepartmentId = InventoryServletParams.parseOptionalPositiveId(
                    req.getParameter("sourceDepartmentId"), "sourceDepartmentId");
            Long destinationDepartmentId = InventoryServletParams.parseOptionalPositiveId(
                    req.getParameter("destinationDepartmentId"), "destinationDepartmentId");
            Integer page = InventoryServletParams.parseOptionalInt(req.getParameter("page"), "page");
            Integer size = InventoryServletParams.parseOptionalInt(req.getParameter("size"), "size");

            AssetTransferListResponse result = services.transferWorkflowService().listTransfers(
                    principal,
                    assetId,
                    status,
                    transferMode,
                    overdueOnly,
                    sourceDepartmentId,
                    destinationDepartmentId,
                    page,
                    size,
                    requestId(req)
            );
            writeJson(resp, HttpServletResponse.SC_OK, result);
            return;
        }

        if (segments.length == 1) {
            long transferId = ServletSupport.parsePositiveId(segments[0], "transferId");
            AssetTransferDetailDto detail = services.transferWorkflowService()
                    .getTransferDetail(principal, transferId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, detail);
            return;
        }

        if (segments.length == 2 && POST_ACTION_SEGMENTS.contains(segments[1])) {
            ServletSupport.parsePositiveId(segments[0], "transferId");
            writeMethodNotAllowed(req, resp);
            return;
        }

        throw ApiException.notFound("The requested transfer resource does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = InventoryServletParams.extractSegments(req, "/api/v1/inventory/transfers");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            CreateAssetTransferRequest payload = readJson(req, CreateAssetTransferRequest.class);
            AssetTransferDto created = services.transferWorkflowService()
                    .createTransfer(principal, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, created);
            return;
        }

        if (segments.length == 1) {
            ServletSupport.parsePositiveId(segments[0], "transferId");
            writeMethodNotAllowed(req, resp);
            return;
        }

        if (segments.length == 2) {
            long transferId = ServletSupport.parsePositiveId(segments[0], "transferId");
            String action = segments[1];
            switch (action) {
                case "approve" -> {
                    TransferDecisionRequest payload = readJson(req, TransferDecisionRequest.class);
                    AssetTransferDetailDto updated = services.transferWorkflowService()
                            .approveTransfer(principal, transferId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                }
                case "reject" -> {
                    TransferDecisionRequest payload = readJson(req, TransferDecisionRequest.class);
                    AssetTransferDetailDto updated = services.transferWorkflowService()
                            .rejectTransfer(principal, transferId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                }
                case "cancel" -> {
                    CancelTransferRequest payload = readJson(req, CancelTransferRequest.class);
                    AssetTransferDetailDto updated = services.transferWorkflowService()
                            .cancelTransfer(principal, transferId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                }
                case "dispatch" -> {
                    DispatchTransferRequest payload = readOptionalJson(req, DispatchTransferRequest.class);
                    AssetTransferDetailDto updated = services.transferWorkflowService()
                            .dispatchTransfer(principal, transferId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                }
                case "accept" -> {
                    AcceptTransferRequest payload = readOptionalJson(req, AcceptTransferRequest.class);
                    AssetTransferDetailDto updated = services.transferWorkflowService()
                            .acceptTransfer(principal, transferId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                }
                case "return" -> {
                    ReturnTransferRequest payload = readJson(req, ReturnTransferRequest.class);
                    AssetTransferDetailDto updated = services.transferWorkflowService()
                            .returnTransfer(principal, transferId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                }
                case "close-return" -> {
                    CloseTransferReturnRequest payload = readOptionalJson(req, CloseTransferReturnRequest.class);
                    AssetTransferDetailDto updated = services.transferWorkflowService()
                            .closeTransferReturn(principal, transferId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                }
                case "convert-to-permanent" -> {
                    ConvertTransferRequest payload = readOptionalJson(req, ConvertTransferRequest.class);
                    AssetTransferDetailDto updated = services.transferWorkflowService()
                            .requestConversion(principal, transferId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                }
                case "conversion-decisions" -> {
                    TransferDecisionRequest payload = readJson(req, TransferDecisionRequest.class);
                    AssetTransferDetailDto updated = services.transferWorkflowService()
                            .decideConversion(principal, transferId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                }
                default -> throw ApiException.notFound("The requested transfer action does not exist.");
            }
            return;
        }

        throw ApiException.notFound("The requested transfer resource does not exist.");
    }

    private static <E extends Enum<E>> E parseEnum(String raw, Class<E> enumType, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Invalid " + field + " value.", Map.of("field", field, "value", raw));
        }
    }
}
