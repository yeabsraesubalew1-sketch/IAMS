package et.edu.dbu.iams.server.servlet.audit;

import et.edu.dbu.iams.contracts.AuditLogListResponse;
import et.edu.dbu.iams.server.audit.AuditLogQueryService;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * Strictly read-only audit log inspection endpoint (FR-AUD-02, FR-AUD-03).
 * All mutating HTTP verbs (POST, PUT, PATCH, DELETE) return HTTP 405 Method Not Allowed.
 */
public class AuditLogsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        Long deptFilter = parseLong(req.getParameter("departmentId"));
        Long actorFilter = parseLong(req.getParameter("actingUserId"));
        Instant fromUtc = parseInstant(req.getParameter("fromUtc"));
        Instant toUtc = parseInstant(req.getParameter("toUtc"));
        int page = parseInt(req.getParameter("page"), 0);
        int size = parseInt(req.getParameter("size"), 50);

        AuditLogListResponse result = services.auditLogQueryService().search(
                principal,
                req.getParameter("category"),
                req.getParameter("action"),
                req.getParameter("entityType"),
                actorFilter,
                deptFilter,
                fromUtc,
                toUtc,
                page,
                "csv".equalsIgnoreCase(req.getParameter("format")) ? 200 : size,
                requestId(req)
        );

        if ("csv".equalsIgnoreCase(req.getParameter("format"))) {
            byte[] csv = AuditLogQueryService.toCsv(result.items()).getBytes(StandardCharsets.UTF_8);
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("text/csv; charset=UTF-8");
            resp.setHeader("Content-Disposition", "attachment; filename=\"iams-audit-log.csv\"");
            resp.setContentLength(csv.length);
            resp.getOutputStream().write(csv);
            return;
        }
        writeJson(resp, HttpServletResponse.SC_OK, result);
    }

    @Override protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException { writeMethodNotAllowed(req, resp); }
    @Override protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException { writeMethodNotAllowed(req, resp); }
    @Override protected void doPatch(HttpServletRequest req, HttpServletResponse resp) throws IOException { writeMethodNotAllowed(req, resp); }
    @Override protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException { writeMethodNotAllowed(req, resp); }

    private static Long parseLong(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            long val = Long.parseLong(raw.trim());
            if (val <= 0) throw et.edu.dbu.iams.server.error.ApiException.validation("Identifier filter must be positive.");
            return val;
        } catch (NumberFormatException ex) {
            throw et.edu.dbu.iams.server.error.ApiException.validation("Invalid numeric filter parameter: " + raw);
        }
    }

    private static int parseInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            throw et.edu.dbu.iams.server.error.ApiException.validation("Invalid integer pagination parameter: " + raw);
        }
    }

    private static Instant parseInstant(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Instant.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw et.edu.dbu.iams.server.error.ApiException.validation("Invalid ISO-8601 UTC timestamp: " + raw);
        }
    }
}
