package et.edu.dbu.iams.server.servlet;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.HealthStatus;
import et.edu.dbu.iams.contracts.LiveHealthResponse;
import et.edu.dbu.iams.contracts.ReadyHealthResponse;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.error.GlobalErrorServlet;
import et.edu.dbu.iams.server.error.HttpStatusMapper;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import et.edu.dbu.iams.server.filter.TransportSecurityFilter;
import et.edu.dbu.iams.server.health.LiveHealthServlet;
import et.edu.dbu.iams.server.health.ReadyHealthServlet;
import et.edu.dbu.iams.server.json.JsonCodec;
import jakarta.servlet.FilterChain;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendWebInfrastructureTest {

    @Test
    void statusMapperCoversAllContractCodes() {
        assertEquals(ApiErrorCodes.VALIDATION_ERROR, HttpStatusMapper.defaultErrorCode(400));
        assertEquals(ApiErrorCodes.UNAUTHORIZED, HttpStatusMapper.defaultErrorCode(401));
        assertEquals(ApiErrorCodes.FORBIDDEN, HttpStatusMapper.defaultErrorCode(403));
        assertEquals(ApiErrorCodes.NOT_FOUND, HttpStatusMapper.defaultErrorCode(404));
        assertEquals(ApiErrorCodes.METHOD_NOT_ALLOWED, HttpStatusMapper.defaultErrorCode(405));
        assertEquals(ApiErrorCodes.CONFLICT, HttpStatusMapper.defaultErrorCode(409));
        assertEquals(ApiErrorCodes.INTERNAL_SERVER_ERROR, HttpStatusMapper.defaultErrorCode(500));
        assertEquals(500, HttpStatusMapper.normalizeErrorStatus(502));
    }

    @Test
    void malformedJsonThrowsStructuredBadRequestException() {
        ApiException ex = assertThrows(ApiException.class,
                () -> JsonCodec.readJson("{invalid-json", Map.class));
        assertEquals(400, ex.getHttpStatus());
        assertEquals(ApiErrorCodes.MALFORMED_JSON, ex.getErrorCode());
    }

    @Test
    void requestCorrelationFilterBindsHeaderAndCleansMdcOnException() throws Exception {
        RequestCorrelationFilter filter = new RequestCorrelationFilter();
        ServletContext ctx = ServletTestHarness.stubServletContext();
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "GET", "/api/v1/boom", null, true, "127.0.0.1", "localhost", Map.of(), ctx);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();

        FilterChain throwingChain = (r, s) -> {
            assertNotNull(MDC.get(RequestCorrelationFilter.MDC_REQUEST_ID_KEY));
            throw new RuntimeException("Simulated JDBC password=secret SQL failure");
        };

        filter.doFilter(req, res.response(), throwingChain);

        assertNull(MDC.get(RequestCorrelationFilter.MDC_REQUEST_ID_KEY));
        assertEquals(500, res.status());
        String headerId = res.header(TransportHeaders.REQUEST_ID);
        assertNotNull(headerId);
        UUID.fromString(headerId);

        ApiErrorResponse error = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.INTERNAL_SERVER_ERROR, error.error().code());
        assertEquals(headerId, error.error().requestId());
        assertFalse(res.body().contains("Simulated JDBC"));
        assertFalse(res.body().contains("secret"));
    }

    @Test
    void transportSecurityFilterAllowsLoopbackAndTrustedProxyAndRejectsPlaintextLan() throws Exception {
        ServerConfig defaultCfg = ServerConfig.fromSources(Map.of(), new Properties(), new Properties());
        assertTrue(TransportSecurityFilter.isTransportAllowed(false, "127.0.0.1", "localhost", null, defaultCfg));
        assertTrue(TransportSecurityFilter.isTransportAllowed(false, "::1", "[::1]", null, defaultCfg));
        assertFalse(TransportSecurityFilter.isTransportAllowed(false, "192.168.1.50", "iams.dbu.edu.et", "https", defaultCfg));

        ServerConfig proxyCfg = ServerConfig.fromSources(
                Map.of("IAMS_TRUST_PROXY", "true", "IAMS_TRUSTED_PROXIES", "10.0.0.5"),
                new Properties(),
                new Properties()
        );
        assertTrue(TransportSecurityFilter.isTransportAllowed(false, "10.0.0.5", "iams.dbu.edu.et", "https", proxyCfg));
        assertFalse(TransportSecurityFilter.isTransportAllowed(false, "10.0.0.99", "iams.dbu.edu.et", "https", proxyCfg));

        TransportSecurityFilter filter = new TransportSecurityFilter();
        ServletContext ctx = ServletTestHarness.stubServletContext();
        ctx.setAttribute(AppBootstrapListener.CONFIG_ATTR, defaultCfg);
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "GET", "/api/v1/health/live", null, false, "192.168.1.50", "iams.dbu.edu.et", Map.of(), ctx);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();

        filter.doFilter(req, res.response(), (r, s) -> {
            throw new AssertionError("Chain must not execute for insecure transport");
        });

        assertEquals(403, res.status());
        ApiErrorResponse error = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.INSECURE_TRANSPORT, error.error().code());
        assertNotNull(error.error().requestId());
    }

    @Test
    void liveReadyNotFoundAndMethodNotAllowedReturnConsistentContracts() throws Exception {
        ServletContext ctx = ServletTestHarness.stubServletContext();
        ServerConfig cfg = ServerConfig.fromSources(Map.of(), new Properties(), new Properties());
        ctx.setAttribute(AppBootstrapListener.CONFIG_ATTR, cfg);
        ctx.setAttribute(AppBootstrapListener.DB_MANAGER_ATTR, DatabaseManager.initialize(cfg));

        // 1. GET /api/v1/health/live -> 200
        LiveHealthServlet liveServlet = new LiveHealthServlet();
        HttpServletRequest liveReq = ServletTestHarness.stubRequest(
                "GET", "/api/v1/health/live", null, false, "127.0.0.1", "localhost", Map.of(), ctx);
        ServletTestHarness.ResponseCapture liveRes = ServletTestHarness.stubResponse();
        new RequestCorrelationFilter().doFilter(liveReq, liveRes.response(), (r, s) -> liveServlet.service(r, s));

        assertEquals(200, liveRes.status());
        LiveHealthResponse liveBody = JsonCodec.mapper().readValue(liveRes.body(), LiveHealthResponse.class);
        assertEquals(HealthStatus.UP, liveBody.status());
        assertEquals(liveRes.header(TransportHeaders.REQUEST_ID), liveBody.requestId());

        // 2. POST /api/v1/health/live -> 405
        HttpServletRequest postLiveReq = ServletTestHarness.stubRequest(
                "POST", "/api/v1/health/live", null, false, "127.0.0.1", "localhost", Map.of(), ctx);
        ServletTestHarness.ResponseCapture postLiveRes = ServletTestHarness.stubResponse();
        new RequestCorrelationFilter().doFilter(postLiveReq, postLiveRes.response(), (r, s) -> liveServlet.service(r, s));

        assertEquals(405, postLiveRes.status());
        ApiErrorResponse methodErr = JsonCodec.mapper().readValue(postLiveRes.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.METHOD_NOT_ALLOWED, methodErr.error().code());

        // 3. GET /api/v1/health/ready without configured DB -> 503 DOWN without leaking secrets
        ReadyHealthServlet readyServlet = new ReadyHealthServlet();
        HttpServletRequest readyReq = ServletTestHarness.stubRequest(
                "GET", "/api/v1/health/ready", null, false, "127.0.0.1", "localhost", Map.of(), ctx);
        ServletTestHarness.ResponseCapture readyRes = ServletTestHarness.stubResponse();
        new RequestCorrelationFilter().doFilter(readyReq, readyRes.response(), (r, s) -> readyServlet.service(r, s));

        assertEquals(503, readyRes.status());
        ReadyHealthResponse readyBody = JsonCodec.mapper().readValue(readyRes.body(), ReadyHealthResponse.class);
        assertEquals(HealthStatus.DOWN, readyBody.status());
        assertEquals(HealthStatus.DOWN, readyBody.checks().get("database").status());

        // 4. Unknown route -> 404 NOT_FOUND
        ApiNotFoundServlet notFoundServlet = new ApiNotFoundServlet();
        HttpServletRequest notFoundReq = ServletTestHarness.stubRequest(
                "GET", "/api/v1/does-not-exist", null, false, "127.0.0.1", "localhost", Map.of(), ctx);
        ServletTestHarness.ResponseCapture notFoundRes = ServletTestHarness.stubResponse();
        new RequestCorrelationFilter().doFilter(notFoundReq, notFoundRes.response(), (r, s) -> notFoundServlet.service(r, s));

        assertEquals(404, notFoundRes.status());
        ApiErrorResponse notFoundBody = JsonCodec.mapper().readValue(notFoundRes.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.NOT_FOUND, notFoundBody.error().code());

        // 5. GlobalErrorServlet container dispatch -> 500 JSON without stack trace
        GlobalErrorServlet globalErrorServlet = new GlobalErrorServlet();
        HttpServletRequest errReq = ServletTestHarness.stubRequest(
                "GET", "/internal/error", null, false, "127.0.0.1", "localhost", Map.of(), ctx);
        errReq.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
        errReq.setAttribute(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("jdbc:mysql://secret"));
        ServletTestHarness.ResponseCapture errRes = ServletTestHarness.stubResponse();
        globalErrorServlet.service(errReq, errRes.response());

        assertEquals(500, errRes.status());
        assertFalse(errRes.body().contains("jdbc:mysql"));
        ApiErrorResponse errBody = JsonCodec.mapper().readValue(errRes.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.INTERNAL_SERVER_ERROR, errBody.error().code());
        assertNotNull(errBody.error().requestId());
    }
}
