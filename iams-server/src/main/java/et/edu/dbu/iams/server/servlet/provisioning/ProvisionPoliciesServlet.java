package et.edu.dbu.iams.server.servlet.provisioning;

import et.edu.dbu.iams.contracts.UpdateCategoryProvisionPolicyRequest;
import et.edu.dbu.iams.contracts.UpdateGlobalProvisionPolicyRequest;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

public class ProvisionPoliciesServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segs = ProvisionRequestsServlet.segments(req, "/api/v1/provision-policies");
        if (segs.length == 0) {
            ServerServices services = ServletSupport.requireServices(req);
            AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
            writeJson(resp, HttpServletResponse.SC_OK,
                    services.provisionPolicyService().getPolicies(principal, requestId(req)));
            return;
        }
        throw ApiException.notFound("Provision policy endpoint not found.");
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segs = ProvisionRequestsServlet.segments(req, "/api/v1/provision-policies");
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        if (segs.length == 1 && "global".equals(segs[0])) {
            writeJson(resp, HttpServletResponse.SC_OK,
                    services.provisionPolicyService().updateGlobal(
                            principal, readJson(req, UpdateGlobalProvisionPolicyRequest.class), requestId(req)));
            return;
        }
        if (segs.length == 2 && "categories".equals(segs[0])) {
            long categoryId = ServletSupport.parsePositiveId(segs[1], "categoryId");
            writeJson(resp, HttpServletResponse.SC_OK,
                    services.provisionPolicyService().updateCategoryOverride(
                            principal, categoryId, readJson(req, UpdateCategoryProvisionPolicyRequest.class), requestId(req)));
            return;
        }
        throw ApiException.notFound("Provision policy endpoint not found.");
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }
}
