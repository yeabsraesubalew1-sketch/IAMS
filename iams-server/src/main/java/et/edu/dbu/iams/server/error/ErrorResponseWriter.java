package et.edu.dbu.iams.server.error;

import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.server.json.JsonCodec;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

/**
 * Writes standardized JSON error envelopes without exposing internal diagnostics.
 */
public final class ErrorResponseWriter {

    private ErrorResponseWriter() {
    }

    public static void write(
            HttpServletResponse response,
            int status,
            String code,
            String message,
            String requestId,
            Map<String, Object> details
    ) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        int normalizedStatus = HttpStatusMapper.normalizeErrorStatus(status);
        String resolvedCode = code != null ? code : HttpStatusMapper.defaultErrorCode(normalizedStatus);
        String resolvedMessage = message != null ? message : HttpStatusMapper.defaultPublicMessage(normalizedStatus);
        response.setHeader(TransportHeaders.REQUEST_ID, requestId);
        ApiErrorResponse envelope = ApiErrorResponse.of(resolvedCode, resolvedMessage, requestId, details);
        JsonCodec.writeJson(response, normalizedStatus, envelope);
    }

    public static void write(
            HttpServletResponse response,
            ApiException exception,
            String requestId
    ) throws IOException {
        write(
                response,
                exception.getHttpStatus(),
                exception.getErrorCode(),
                exception.getMessage(),
                requestId,
                exception.getDetails()
        );
    }
}
