package et.edu.dbu.iams.server.health;

import et.edu.dbu.iams.contracts.HealthCheckItem;
import et.edu.dbu.iams.contracts.HealthStatus;
import et.edu.dbu.iams.contracts.ReadyHealthResponse;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

/**
 * Readiness endpoint ({@code GET /api/v1/health/ready}) verifying MySQL connectivity
 * and Flyway migration state without leaking internal diagnostics.
 */
public class ReadyHealthServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerConfig config = AppBootstrapListener.getConfig(req.getServletContext());
        String service = config != null ? config.serviceName() : ServerConfig.DEFAULT_SERVICE_NAME;
        String version = config != null ? config.appVersion() : ServerConfig.DEFAULT_APP_VERSION;

        DatabaseManager dbManager = AppBootstrapListener.getDatabaseManager(req.getServletContext());
        DatabaseManager.ReadinessResult readiness = dbManager != null
                ? dbManager.checkReadiness()
                : new DatabaseManager.ReadinessResult(false, Map.of(
                        "database", new HealthCheckItem(HealthStatus.DOWN, "Database manager is not initialized.")
                ));

        int httpStatus = readiness.ready()
                ? HttpServletResponse.SC_OK
                : HttpServletResponse.SC_SERVICE_UNAVAILABLE;
        HealthStatus overallStatus = readiness.ready() ? HealthStatus.UP : HealthStatus.DOWN;

        ReadyHealthResponse payload = new ReadyHealthResponse(
                overallStatus,
                service,
                version,
                Instant.now(),
                requestId(req),
                readiness.checks()
        );
        writeJson(resp, httpStatus, payload);
    }
}
