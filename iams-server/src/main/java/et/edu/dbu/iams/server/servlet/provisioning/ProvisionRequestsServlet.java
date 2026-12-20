package et.edu.dbu.iams.server.servlet.provisioning;

import et.edu.dbu.iams.contracts.CancelProvisionRequest;
import et.edu.dbu.iams.contracts.CancelUnfulfilledRequest;
import et.edu.dbu.iams.contracts.CreateProvisionFulfillmentRequest;
import et.edu.dbu.iams.contracts.CreateProvisionRequest;
import et.edu.dbu.iams.contracts.CreateProvisionReservationRequest;
import et.edu.dbu.iams.contracts.ProvisionApprovalState;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentResultDto;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentState;
import et.edu.dbu.iams.contracts.ProvisionRequestDetailDto;
import et.edu.dbu.iams.contracts.ProvisionRequestListResponse;
import et.edu.dbu.iams.contracts.ProvisionReservationDetailDto;
import et.edu.dbu.iams.contracts.ResolveProposedTypeRequest;
import et.edu.dbu.iams.contracts.SetProvisionPriorityRequest;
import et.edu.dbu.iams.contracts.Stage1DecisionRequest;
import et.edu.dbu.iams.contracts.Stage2DecisionRequest;
import et.edu.dbu.iams.contracts.UpdateProvisionRequest;
import et.edu.dbu.iams.contracts.VersionOnlyActionRequest;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

public class ProvisionRequestsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segs = segments(req, "/api/v1/provision-requests");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        if (segs.length == 0) {
            Long deptId = parseOptionalLong(req.getParameter("departmentId"), "departmentId");
            ProvisionApprovalState approvalState = parseOptionalEnum(req.getParameter("approvalState"), ProvisionApprovalState.class, "approvalState");
            ProvisionFulfillmentState fulfState = parseOptionalEnum(req.getParameter("fulfillmentState"), ProvisionFulfillmentState.class, "fulfillmentState");
            boolean pendingProp = Boolean.parseBoolean(req.getParameter("pendingProposalOnly"));
            boolean mineOnly = Boolean.parseBoolean(req.getParameter("mineOnly"));
            int page = parseOptionalInt(req.getParameter("page"), 0);
            int size = parseOptionalInt(req.getParameter("size"), 25);
            ProvisionRequestListResponse list = services.provisionRequestService().listRequests(
                    principal, deptId, approvalState, fulfState, pendingProp, mineOnly, req.getParameter("q"), page, size, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, list);
            return;
        }
        if (segs.length == 1) {
            long reqId = ServletSupport.parsePositiveId(segs[0], "requestId");
            ProvisionRequestDetailDto detail = services.provisionRequestService().getRequestDetail(principal, reqId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, detail);
            return;
        }
        throw ApiException.notFound("The requested provision request endpoint does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segs = segments(req, "/api/v1/provision-requests");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segs.length == 0) {
            CreateProvisionRequest body = readJson(req, CreateProvisionRequest.class);
            writeJson(resp, HttpServletResponse.SC_CREATED,
                    services.provisionRequestService().createDraft(principal, body, requestId(req)));
            return;
        }
        if (segs.length == 2) {
            long reqId = ServletSupport.parsePositiveId(segs[0], "requestId");
            switch (segs[1]) {
                case "submit" -> writeJson(resp, HttpServletResponse.SC_OK,
                        services.provisionRequestService().submit(principal, reqId, readJson(req, VersionOnlyActionRequest.class), requestId(req)));
                case "resubmit" -> writeJson(resp, HttpServletResponse.SC_OK,
                        services.provisionRequestService().resubmit(principal, reqId, readJson(req, VersionOnlyActionRequest.class), requestId(req)));
                case "stage1-decision" -> writeJson(resp, HttpServletResponse.SC_OK,
                        services.provisionRequestService().decideStage1(principal, reqId, readJson(req, Stage1DecisionRequest.class), requestId(req)));
                case "stage2-decision" -> writeJson(resp, HttpServletResponse.SC_OK,
                        services.provisionRequestService().decideStage2(principal, reqId, readJson(req, Stage2DecisionRequest.class), requestId(req)));
                case "priority" -> writeJson(resp, HttpServletResponse.SC_OK,
                        services.provisionRequestService().setPriority(principal, reqId, readJson(req, SetProvisionPriorityRequest.class), requestId(req)));
                case "copy-draft" -> writeJson(resp, HttpServletResponse.SC_CREATED,
                        services.provisionRequestService().copyFromRejected(principal, reqId, requestId(req)));
                case "cancel" -> writeJson(resp, HttpServletResponse.SC_OK,
                        services.provisionRequestService().cancelPreApproval(principal, reqId, readJson(req, CancelProvisionRequest.class), requestId(req)));
                case "cancel-unfulfilled" -> writeJson(resp, HttpServletResponse.SC_OK,
                        services.provisionRequestService().cancelUnfulfilledQuantities(principal, reqId, readJson(req, CancelUnfulfilledRequest.class), requestId(req)));
                default -> throw ApiException.notFound("The requested provision request action does not exist.");
            }
            return;
        }
        if (segs.length == 4 && "lines".equals(segs[1])) {
            long reqId = ServletSupport.parsePositiveId(segs[0], "requestId");
            long lineId = ServletSupport.parsePositiveId(segs[2], "lineId");
            switch (segs[3]) {
                case "resolve-proposal" -> writeJson(resp, HttpServletResponse.SC_OK,
                        services.provisionRequestService().resolveProposal(principal, reqId, lineId, readJson(req, ResolveProposedTypeRequest.class), requestId(req)));
                case "reservations" -> {
                    ProvisionReservationDetailDto res = services.provisionReservationService().createReservation(
                            principal, reqId, lineId, readJson(req, CreateProvisionReservationRequest.class), requestId(req));
                    writeJson(resp, HttpServletResponse.SC_CREATED, res);
                }
                case "fulfillments" -> {
                    ProvisionFulfillmentResultDto res = services.provisionReservationService().fulfillLine(
                            principal, reqId, lineId, readJson(req, CreateProvisionFulfillmentRequest.class), requestId(req));
                    writeJson(resp, HttpServletResponse.SC_CREATED, res);
                }
                default -> throw ApiException.notFound("The requested provision line action does not exist.");
            }
            return;
        }
        throw ApiException.notFound("The requested provision request endpoint does not exist.");
    }

    @Override
    protected void doPatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segs = segments(req, "/api/v1/provision-requests");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        if (segs.length == 1) {
            long reqId = ServletSupport.parsePositiveId(segs[0], "requestId");
            UpdateProvisionRequest body = readJson(req, UpdateProvisionRequest.class);
            writeJson(resp, HttpServletResponse.SC_OK,
                    services.provisionRequestService().updateDraft(principal, reqId, body, requestId(req)));
            return;
        }
        writeMethodNotAllowed(req, resp);
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }

    static String[] segments(HttpServletRequest req, String base) {
        String rel = AuthenticationFilter.relativePath(req);
        if (base.equals(rel) || (base + "/").equals(rel)) {
            return new String[0];
        }
        if (!rel.startsWith(base + "/")) {
            throw ApiException.notFound("Endpoint not found.");
        }
        String tail = rel.substring(base.length() + 1);
        while (tail.endsWith("/")) {
            tail = tail.substring(0, tail.length() - 1);
        }
        return tail.isEmpty() ? new String[0] : tail.split("/");
    }

    static Long parseOptionalLong(String raw, String field) {
        if (raw == null || raw.isBlank()) return null;
        return ServletSupport.parsePositiveId(raw.trim(), field);
    }

    static int parseOptionalInt(String raw, int defaultVal) {
        if (raw == null || raw.isBlank()) return defaultVal;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            throw ApiException.validation("Invalid integer parameter: " + raw);
        }
    }

    static <E extends Enum<E>> E parseOptionalEnum(String raw, Class<E> enumType, String field) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Invalid " + field + ": " + raw, Map.of("field", field));
        }
    }
}
