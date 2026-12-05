package et.edu.dbu.iams.server.error;

import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.io.IOException;
import java.util.Map;

/**
 * Container error-dispatch servlet guaranteeing structured JSON error responses
 * with request IDs and zero stack-trace leakage.
 */
public class GlobalErrorServlet extends HttpServlet {

    private static final Logger log = LoggerFactory.getLogger(GlobalErrorServlet.class);

    @Override
    protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String requestId = RequestCorrelationFilter.getRequestId(req);
        boolean addedMdc = MDC.get(RequestCorrelationFilter.MDC_REQUEST_ID_KEY) == null;
        if (addedMdc) {
            MDC.put(RequestCorrelationFilter.MDC_REQUEST_ID_KEY, requestId);
        }
        try {
            resp.setHeader(TransportHeaders.REQUEST_ID, requestId);

            Object statusObj = req.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
            int rawStatus = statusObj instanceof Integer i ? i : 500;
            Object thrown = req.getAttribute(RequestDispatcher.ERROR_EXCEPTION);

            if (thrown instanceof ApiException apiEx) {
                ErrorResponseWriter.write(resp, apiEx, requestId);
                return;
            }

            if (thrown instanceof Throwable t) {
                log.error("Container-dispatched exception for URI={}",
                        req.getAttribute(RequestDispatcher.ERROR_REQUEST_URI), t);
            }

            int normalized = HttpStatusMapper.normalizeErrorStatus(rawStatus);
            ErrorResponseWriter.write(
                    resp,
                    normalized,
                    HttpStatusMapper.defaultErrorCode(normalized),
                    HttpStatusMapper.defaultPublicMessage(normalized),
                    requestId,
                    Map.of()
            );
        } finally {
            if (addedMdc) {
                MDC.remove(RequestCorrelationFilter.MDC_REQUEST_ID_KEY);
            }
        }
    }
}
