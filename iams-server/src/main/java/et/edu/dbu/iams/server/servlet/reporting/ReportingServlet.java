package et.edu.dbu.iams.server.servlet.reporting;

import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class ReportingServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerServices s = ServletSupport.requireServices(req);
        AuthenticatedPrincipal p = ServletSupport.requirePrincipal(req);
        String rel = AuthenticationFilter.relativePath(req);
        if ("/api/v1/reports/dashboard".equals(rel)) {
            writeJson(resp, HttpServletResponse.SC_OK, s.reportingService().dashboardSummary(p));
            return;
        }
        String prefix = "/api/v1/reports/";
        if (rel.startsWith(prefix) && rel.endsWith("/export")) {
            String family = rel.substring(prefix.length(), rel.length() - "/export".length());
            String deptParam = req.getParameter("departmentId");
            Long deptId = (deptParam != null && !deptParam.isBlank())
                    ? ServletSupport.parsePositiveId(deptParam.trim(), "departmentId") : null;
            byte[] csv = s.reportingService().exportCsvReport(p, family, deptId).getBytes(StandardCharsets.UTF_8);
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("text/csv; charset=UTF-8");
            resp.setHeader("Content-Disposition", "attachment; filename=\"iams-" + family + "-report.csv\"");
            resp.setContentLength(csv.length);
            resp.getOutputStream().write(csv);
            return;
        }
        throw ApiException.notFound("Report endpoint not found.");
    }
}
