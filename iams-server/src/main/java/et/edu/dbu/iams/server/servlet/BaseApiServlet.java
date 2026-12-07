package et.edu.dbu.iams.server.servlet;

import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.error.ErrorResponseWriter;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import et.edu.dbu.iams.server.json.JsonCodec;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Shared base servlet providing consistent JSON parsing, response serialization,
 * method-not-allowed handling, and exception translation.
 */
public abstract class BaseApiServlet extends HttpServlet {

    private static final Logger log = LoggerFactory.getLogger(BaseApiServlet.class);

    @Override
    protected void service(HttpServletRequest req, HttpServletResponse resp)
            throws ServletException, IOException {
        String requestId = RequestCorrelationFilter.getRequestId(req);
        try {
            if ("PATCH".equalsIgnoreCase(req.getMethod())) {
                doPatch(req, resp);
            } else {
                super.service(req, resp);
            }
        } catch (ApiException ex) {
            log.warn("Request failed: {} {} -> status={}, code={}",
                    req.getMethod(), req.getRequestURI(), ex.getHttpStatus(), ex.getErrorCode());
            ErrorResponseWriter.write(resp, ex, requestId);
        } catch (Throwable ex) {
            log.error("Unexpected servlet failure during {} {}", req.getMethod(), req.getRequestURI(), ex);
            ErrorResponseWriter.write(
                    resp,
                    500,
                    null,
                    "An unexpected internal server error occurred.",
                    requestId,
                    Map.of()
            );
        }
    }

    protected String requestId(HttpServletRequest req) {
        return RequestCorrelationFilter.getRequestId(req);
    }

    protected <T> T readJson(HttpServletRequest req, Class<T> type) throws IOException {
        return JsonCodec.readJson(req, type);
    }

    protected <T> T readOptionalJson(HttpServletRequest req, Class<T> type) throws IOException {
        try (InputStream in = req.getInputStream()) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length == 0) {
                return null;
            }
            String raw = new String(bytes, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return null;
            }
            return JsonCodec.readJson(raw, type);
        }
    }

    protected void writeJson(HttpServletResponse resp, int status, Object payload) throws IOException {
        JsonCodec.writeJson(resp, status, payload);
    }

    protected void writeMethodNotAllowed(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ErrorResponseWriter.write(resp, ApiException.methodNotAllowed(req.getMethod()), requestId(req));
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }

    protected void doPatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }

    @Override
    protected void doOptions(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }

    @Override
    protected void doHead(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }

    @Override
    protected void doTrace(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        writeMethodNotAllowed(req, resp);
    }
}
