package et.edu.dbu.iams.contracts;

import java.util.Map;
import java.util.Objects;

/**
 * Standard top-level API error response envelope.
 */
public record ApiErrorResponse(ApiError error) {

    public ApiErrorResponse {
        Objects.requireNonNull(error, "error must not be null");
    }

    public static ApiErrorResponse of(String code, String message, String requestId) {
        return new ApiErrorResponse(new ApiError(code, message, requestId, Map.of()));
    }

    public static ApiErrorResponse of(
            String code,
            String message,
            String requestId,
            Map<String, Object> details
    ) {
        return new ApiErrorResponse(new ApiError(code, message, requestId, details));
    }
}
