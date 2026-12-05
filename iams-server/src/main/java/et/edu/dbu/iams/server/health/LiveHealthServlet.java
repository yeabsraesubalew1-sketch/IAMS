package et.edu.dbu.iams.server.health;

import et.edu.dbu.iams.contracts.HealthStatus;
import et.edu.dbu.iams.contracts.LiveHealthResponse;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.time.Instant;

/**
 * Liveness endpoint ({@code GET /api/v1/health/live}) reporting whether the servlet
 * container application is running.
 */
public class LiveHealthServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerConfig config = AppBootstrapListener.getConfig(req.getServletContext());
        String service = config != null ? config.serviceName() : ServerConfig.DEFAULT_SERVICE_NAME;
        String version = config != null ? config.appVersion() : ServerConfig.DEFAULT_APP_VERSION;

        LiveHealthResponse payload = new LiveHealthResponse(
                HealthStatus.UP,
                service,
                version,
                Instant.now(),
                requestId(req)
        );
        writeJson(resp, HttpServletResponse.SC_OK, payload);
    }
}
