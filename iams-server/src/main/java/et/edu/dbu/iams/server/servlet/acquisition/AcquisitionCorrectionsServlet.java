package et.edu.dbu.iams.server.servlet.acquisition;

import et.edu.dbu.iams.contracts.ApproveCorrectionRequest;
import et.edu.dbu.iams.contracts.ArchiveOrganizationRequest;
import et.edu.dbu.iams.contracts.CorrectionNoteDto;
import et.edu.dbu.iams.contracts.CorrectionNoteListResponse;
import et.edu.dbu.iams.contracts.CorrectionStatus;
import et.edu.dbu.iams.contracts.CorrectionType;
import et.edu.dbu.iams.contracts.RejectCorrectionRequest;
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
 * Resource servlet routing {@code /api/v1/acquisition-corrections} and
 * {@code /api/v1/acquisition-corrections/{noteId}/{approve|reject|cancel}}.
 */
public class AcquisitionCorrectionsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            CorrectionStatus status = parseStatus(req.getParameter("status"));
            CorrectionType type = parseType(req.getParameter("type"));
            Long acquisitionId = parseOptionalPositiveId(req.getParameter("acquisitionId"));
            CorrectionNoteListResponse list = services.correctionAdjustmentService()
                    .listCorrections(principal, status, type, acquisitionId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, list);
            return;
        }

        if (segments.length == 1) {
            long noteId = ServletSupport.parsePositiveId(segments[0], "noteId");
            CorrectionNoteDto note = services.correctionAdjustmentService()
                    .getCorrection(principal, noteId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, note);
            return;
        }

        if (isWorkflowAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested correction note resource does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 2) {
            long noteId = ServletSupport.parsePositiveId(segments[0], "noteId");
            String action = segments[1];
            if ("approve".equals(action)) {
                ApproveCorrectionRequest payload = readOptionalJson(req, ApproveCorrectionRequest.class);
                CorrectionNoteDto approved = services.correctionAdjustmentService()
                        .approveCostCorrection(principal, noteId, payload, requestId(req));
                writeJson(resp, HttpServletResponse.SC_OK, approved);
                return;
            }
            if ("reject".equals(action)) {
                RejectCorrectionRequest payload = readJson(req, RejectCorrectionRequest.class);
                CorrectionNoteDto rejected = services.correctionAdjustmentService()
                        .rejectCostCorrection(principal, noteId, payload, requestId(req));
                writeJson(resp, HttpServletResponse.SC_OK, rejected);
                return;
            }
            if ("cancel".equals(action)) {
                ArchiveOrganizationRequest payload = readOptionalJson(req, ArchiveOrganizationRequest.class);
                CorrectionNoteDto cancelled = services.correctionAdjustmentService().cancelCostCorrection(
                        principal, noteId, payload != null ? payload.reason() : null, requestId(req));
                writeJson(resp, HttpServletResponse.SC_OK, cancelled);
                return;
            }
        }

        if (segments.length <= 1) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested correction note endpoint does not exist.");
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        rejectKnownPathMethod(req, resp);
    }

    @Override
    protected void doPatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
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
        if (segments.length <= 1 || isWorkflowAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested correction note endpoint does not exist.");
    }

    private static String[] extractSegments(HttpServletRequest req) {
        String rel = AuthenticationFilter.relativePath(req);
        if ("/api/v1/acquisition-corrections".equals(rel) || "/api/v1/acquisition-corrections/".equals(rel)) {
            return new String[0];
        }
        String prefix = "/api/v1/acquisition-corrections/";
        if (!rel.startsWith(prefix)) {
            throw ApiException.notFound("The requested correction note endpoint does not exist.");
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

    private static boolean isWorkflowAction(String[] segments) {
        return segments.length == 2
                && ("approve".equals(segments[1]) || "reject".equals(segments[1]) || "cancel".equals(segments[1]));
    }

    private static CorrectionStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return CorrectionStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Unknown correctionStatus: " + raw, Map.of("field", "status"));
        }
    }

    private static CorrectionType parseType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return CorrectionType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Unknown correctionType: " + raw, Map.of("field", "type"));
        }
    }

    private static Long parseOptionalPositiveId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return ServletSupport.parsePositiveId(raw.trim(), "acquisitionId");
    }
}
