package et.edu.dbu.iams.server.servlet.auth;

import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.BootstrapStatusResponse;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.filter.TransportSecurityFilter;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

/**
 * Handles loopback-only initial administrator bootstrap endpoints:
 * {@code GET /api/v1/bootstrap/status} and {@code POST /api/v1/bootstrap}.
 * Loopback check uses the actual socket peer address only; forwarded headers are ignored.
 */
public class BootstrapServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = AuthenticationFilter.relativePath(req);
        if ("/api/v1/bootstrap".equals(path)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        if (!"/api/v1/bootstrap/status".equals(path)) {
            throw ApiException.notFound("The requested bootstrap endpoint does not exist.");
        }

        ServerServices services = ServletSupport.requireServices(req);
        if (!TransportSecurityFilter.isLoopbackIp(req.getRemoteAddr())) {
            services.denialRecorder().recordAnonymousDenial(
                    AuditCategory.AUTHORIZATION_DENIAL,
                    "BOOTSTRAP_DENIED",
                    "BOOTSTRAP",
                    "1",
                    Map.of("reasonCode", "NON_LOOPBACK_STATUS_ORIGIN"),
                    "Bootstrap status is restricted to loopback access.",
                    requestId(req)
            );
            throw ApiException.forbidden("Bootstrap access is permitted only from the host loopback interface.");
        }

        boolean available = services.bootstrapService().isBootstrapAvailable();
        writeJson(resp, HttpServletResponse.SC_OK, new BootstrapStatusResponse(available));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = AuthenticationFilter.relativePath(req);
        if ("/api/v1/bootstrap/status".equals(path)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        if (!"/api/v1/bootstrap".equals(path)) {
            throw ApiException.notFound("The requested bootstrap endpoint does not exist.");
        }

        ServerServices services = ServletSupport.requireServices(req);
        boolean isLoopbackSocket = TransportSecurityFilter.isLoopbackIp(req.getRemoteAddr());
        String challengeToken = req.getHeader(TransportHeaders.BOOTSTRAP_CHALLENGE);
        BootstrapAdminRequest payload = readJson(req, BootstrapAdminRequest.class);

        UserSummaryDto created = services.bootstrapService().bootstrapInitialAdmin(
                payload,
                challengeToken,
                isLoopbackSocket,
                requestId(req)
        );
        writeJson(resp, HttpServletResponse.SC_CREATED, created);
    }
}
