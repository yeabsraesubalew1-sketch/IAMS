package et.edu.dbu.iams.server.servlet.operations;

import et.edu.dbu.iams.contracts.OperationsContracts;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

public class OperationsServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerServices s = ServletSupport.requireServices(req);
        AuthenticatedPrincipal p = ServletSupport.requirePrincipal(req);
        String rel = AuthenticationFilter.relativePath(req);
        String status = req.getParameter("status");
        if (rel.startsWith("/api/v1/incidents")) {
            writeJson(resp, HttpServletResponse.SC_OK, s.operationsService().listIncidents(p, status));
        } else if (rel.startsWith("/api/v1/maintenance-tasks")) {
            writeJson(resp, HttpServletResponse.SC_OK, s.operationsService().listMaintenanceTasks(p, status));
        } else if (rel.startsWith("/api/v1/disposals")) {
            writeJson(resp, HttpServletResponse.SC_OK, s.operationsService().listDisposals(p, status));
        } else {
            throw ApiException.notFound("Endpoint not found.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerServices s = ServletSupport.requireServices(req);
        AuthenticatedPrincipal p = ServletSupport.requirePrincipal(req);
        String rel = AuthenticationFilter.relativePath(req);
        if ("/api/v1/incidents".equals(rel)) {
            writeJson(resp, HttpServletResponse.SC_CREATED,
                    s.operationsService().createIncident(p, readJson(req, OperationsContracts.CreateIncidentRequest.class), requestId(req)));
        } else if (rel.startsWith("/api/v1/incidents/") && rel.endsWith("/actions")) {
            long id = parseIdBetween(rel, "/api/v1/incidents/", "/actions", "incidentId");
            writeJson(resp, HttpServletResponse.SC_OK,
                    s.operationsService().actOnIncident(p, id, readJson(req, OperationsContracts.IncidentActionRequest.class), requestId(req)));
        } else if ("/api/v1/maintenance-tasks".equals(rel)) {
            writeJson(resp, HttpServletResponse.SC_CREATED,
                    s.operationsService().createMaintenanceTask(p, readJson(req, OperationsContracts.CreateMaintenanceTaskRequest.class), requestId(req)));
        } else if (rel.startsWith("/api/v1/maintenance-tasks/") && rel.endsWith("/actions")) {
            long id = parseIdBetween(rel, "/api/v1/maintenance-tasks/", "/actions", "taskId");
            writeJson(resp, HttpServletResponse.SC_OK,
                    s.operationsService().actOnMaintenanceTask(p, id, readJson(req, OperationsContracts.MaintenanceActionRequest.class), requestId(req)));
        } else if ("/api/v1/disposals".equals(rel)) {
            writeJson(resp, HttpServletResponse.SC_CREATED,
                    s.operationsService().proposeDisposal(p, readJson(req, OperationsContracts.CreateDisposalRequest.class), requestId(req)));
        } else if (rel.startsWith("/api/v1/disposals/") && rel.endsWith("/actions")) {
            long id = parseIdBetween(rel, "/api/v1/disposals/", "/actions", "disposalId");
            writeJson(resp, HttpServletResponse.SC_OK,
                    s.operationsService().actOnDisposal(p, id, readJson(req, OperationsContracts.DisposalActionRequest.class), requestId(req)));
        } else {
            throw ApiException.notFound("Endpoint not found.");
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }

    private static long parseIdBetween(String rel, String prefix, String suffix, String name) {
        return ServletSupport.parsePositiveId(rel.substring(prefix.length(), rel.length() - suffix.length()), name);
    }
}
