package et.edu.dbu.iams.server.servlet.acquisition;

import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionLineDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryListResponse;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.CorrectionNoteDto;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateDateCorrectionRequest;
import et.edu.dbu.iams.contracts.CreateLineCorrectionRequest;
import et.edu.dbu.iams.contracts.PatchAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.PatchAcquisitionRequest;
import et.edu.dbu.iams.contracts.RecordDeliveryRequest;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;

/**
 * Resource servlet routing {@code /api/v1/acquisitions} and {@code /api/v1/acquisitions/{id}/*}.
 */
public class AcquisitionsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            String search = req.getParameter("q");
            AcquisitionType type = parseAcquisitionType(req.getParameter("type"));
            Long categoryId = parseOptionalPositiveId(req.getParameter("categoryId"), "categoryId");
            Long assetTypeId = parseOptionalPositiveId(req.getParameter("assetTypeId"), "assetTypeId");
            LocalDate fromDate = parseOptionalDate(req.getParameter("fromDate"), "fromDate");
            LocalDate toDate = parseOptionalDate(req.getParameter("toDate"), "toDate");
            boolean pendingRegistrationOnly = parseOptionalBoolean(req.getParameter("pendingRegistrationOnly"));

            AcquisitionSummaryListResponse list = services.acquisitionService().listAcquisitions(
                    principal, search, type, categoryId, assetTypeId, fromDate, toDate,
                    pendingRegistrationOnly, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, list);
            return;
        }

        if (segments.length == 1) {
            long acquisitionId = ServletSupport.parsePositiveId(segments[0], "acquisitionId");
            AcquisitionDetailDto detail = services.acquisitionService()
                    .getAcquisition(principal, acquisitionId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, detail);
            return;
        }

        if (isDeliveriesAction(segments)
                || isHeaderCorrectionsAction(segments)
                || isLineResource(segments)
                || isLineCorrectionsAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested acquisition resource does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            CreateAcquisitionRequest payload = readJson(req, CreateAcquisitionRequest.class);
            AcquisitionDetailDto created = services.acquisitionService()
                    .createAcquisition(principal, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, created);
            return;
        }

        if (isDeliveriesAction(segments)) {
            long acquisitionId = ServletSupport.parsePositiveId(segments[0], "acquisitionId");
            long lineId = ServletSupport.parsePositiveId(segments[2], "lineId");
            RecordDeliveryRequest payload = readJson(req, RecordDeliveryRequest.class);
            AcquisitionLineDto updatedLine = services.acquisitionService()
                    .recordDelivery(principal, acquisitionId, lineId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, updatedLine);
            return;
        }

        if (isHeaderCorrectionsAction(segments)) {
            long acquisitionId = ServletSupport.parsePositiveId(segments[0], "acquisitionId");
            CreateDateCorrectionRequest payload = readJson(req, CreateDateCorrectionRequest.class);
            CorrectionNoteDto note = services.correctionAdjustmentService()
                    .applyDateCorrection(principal, acquisitionId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, note);
            return;
        }

        if (isLineCorrectionsAction(segments)) {
            long acquisitionId = ServletSupport.parsePositiveId(segments[0], "acquisitionId");
            long lineId = ServletSupport.parsePositiveId(segments[2], "lineId");
            CreateLineCorrectionRequest payload = readJson(req, CreateLineCorrectionRequest.class);
            CorrectionNoteDto note = services.correctionAdjustmentService()
                    .submitLineCorrection(principal, acquisitionId, lineId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, note);
            return;
        }

        if (segments.length == 1 || isLineResource(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested acquisition endpoint does not exist.");
    }

    @Override
    protected void doPatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 1) {
            long acquisitionId = ServletSupport.parsePositiveId(segments[0], "acquisitionId");
            PatchAcquisitionRequest payload = readJson(req, PatchAcquisitionRequest.class);
            AcquisitionDetailDto updated = services.acquisitionService()
                    .patchAcquisitionNotes(principal, acquisitionId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, updated);
            return;
        }

        if (isLineResource(segments)) {
            long acquisitionId = ServletSupport.parsePositiveId(segments[0], "acquisitionId");
            long lineId = ServletSupport.parsePositiveId(segments[2], "lineId");
            PatchAcquisitionLineRequest payload = readJson(req, PatchAcquisitionLineRequest.class);
            AcquisitionLineDto updated = services.acquisitionService()
                    .patchAcquisitionLineNotes(principal, acquisitionId, lineId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, updated);
            return;
        }

        if (segments.length == 0
                || isDeliveriesAction(segments)
                || isHeaderCorrectionsAction(segments)
                || isLineCorrectionsAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested acquisition endpoint does not exist.");
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        rejectKnownPathMethod(req, resp);
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        rejectKnownPathMethod(req, resp);
    }

    protected void rejectKnownPathMethod(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractSegments(req);
        ServletSupport.requireServices(req);
        ServletSupport.requirePrincipal(req);
        if (segments.length <= 1
                || isLineResource(segments)
                || isDeliveriesAction(segments)
                || isHeaderCorrectionsAction(segments)
                || isLineCorrectionsAction(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested acquisition endpoint does not exist.");
    }

    protected static String[] extractSegments(HttpServletRequest req) {
        String rel = AuthenticationFilter.relativePath(req);
        if ("/api/v1/acquisitions".equals(rel) || "/api/v1/acquisitions/".equals(rel)) {
            return new String[0];
        }
        String prefix = "/api/v1/acquisitions/";
        if (!rel.startsWith(prefix)) {
            throw ApiException.notFound("The requested acquisition endpoint does not exist.");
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

    protected static boolean isLineResource(String[] segments) {
        return segments.length == 3 && "lines".equals(segments[1]);
    }

    protected static boolean isDeliveriesAction(String[] segments) {
        return segments.length == 4 && "lines".equals(segments[1]) && "deliveries".equals(segments[3]);
    }

    protected static boolean isHeaderCorrectionsAction(String[] segments) {
        return segments.length == 2 && "corrections".equals(segments[1]);
    }

    protected static boolean isLineCorrectionsAction(String[] segments) {
        return segments.length == 4 && "lines".equals(segments[1]) && "corrections".equals(segments[3]);
    }

    private static AcquisitionType parseAcquisitionType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return AcquisitionType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Unknown acquisitionType: " + raw, Map.of("field", "type"));
        }
    }

    private static Long parseOptionalPositiveId(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return ServletSupport.parsePositiveId(raw.trim(), fieldName);
    }

    private static LocalDate parseOptionalDate(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw ApiException.validation("Invalid ISO date for " + fieldName + ": " + raw,
                    Map.of("field", fieldName));
        }
    }

    private static boolean parseOptionalBoolean(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(normalized)) {
            return true;
        }
        if ("false".equals(normalized)) {
            return false;
        }
        throw ApiException.validation("Invalid boolean value for pendingRegistrationOnly: " + raw,
                Map.of("field", "pendingRegistrationOnly"));
    }
}
