package et.edu.dbu.iams.server.filter;

import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.error.ErrorResponseWriter;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/**
 * Generates a unique server-side request ID per incoming HTTP request, binds it to
 * request attributes, SLF4J MDC, and {@code X-Request-ID} response header, logs
 * request outcomes, and translates uncaught exceptions into standard JSON errors.
 */
public class RequestCorrelationFilter implements Filter {

    public static final String REQUEST_ID_ATTR = "iams.requestId";
    public static final String MDC_REQUEST_ID_KEY = "requestId";

    private static final Logger log = LoggerFactory.getLogger(RequestCorrelationFilter.class);

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        if (!(req instanceof HttpServletRequest request) || !(res instanceof HttpServletResponse response)) {
            chain.doFilter(req, res);
            return;
        }

        String requestId = resolveOrGenerateRequestId(request);
        long startNanos = System.nanoTime();
        MDC.put(MDC_REQUEST_ID_KEY, requestId);
        response.setHeader(TransportHeaders.REQUEST_ID, requestId);

        try {
            chain.doFilter(request, response);
        } catch (ApiException ex) {
            log.warn("API exception for {} {}: status={}, code={}",
                    request.getMethod(), request.getRequestURI(), ex.getHttpStatus(), ex.getErrorCode());
            ErrorResponseWriter.write(response, ex, requestId);
        } catch (Throwable ex) {
            log.error("Unhandled exception during {} {}", request.getMethod(), request.getRequestURI(), ex);
            ErrorResponseWriter.write(
                    response,
                    500,
                    null,
                    "An unexpected internal server error occurred.",
                    requestId,
                    Map.of()
            );
        } finally {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.info("HTTP {} {} -> {} ({} ms)",
                    request.getMethod(), request.getRequestURI(), response.getStatus(), durationMs);
            MDC.remove(MDC_REQUEST_ID_KEY);
        }
    }

    public static String resolveOrGenerateRequestId(HttpServletRequest request) {
        Object existing = request.getAttribute(REQUEST_ID_ATTR);
        if (existing instanceof String s && !s.isBlank()) {
            return s;
        }
        String generated = UUID.randomUUID().toString();
        request.setAttribute(REQUEST_ID_ATTR, generated);
        return generated;
    }

    public static String getRequestId(HttpServletRequest request) {
        Object attr = request.getAttribute(REQUEST_ID_ATTR);
        return attr instanceof String s && !s.isBlank() ? s : resolveOrGenerateRequestId(request);
    }
}
