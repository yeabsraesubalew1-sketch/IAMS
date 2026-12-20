package et.edu.dbu.iams.server.error;

import et.edu.dbu.iams.contracts.ApiErrorCodes;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Controlled domain or transport exception mapped to a deterministic HTTP status and error contract.
 */
public class ApiException extends RuntimeException {

    private final int httpStatus;
    private final String errorCode;
    private final Map<String, Object> details;

    public ApiException(int httpStatus, String errorCode, String message) {
        this(httpStatus, errorCode, message, Map.of(), null);
    }

    public ApiException(int httpStatus, String errorCode, String message, Map<String, Object> details) {
        this(httpStatus, errorCode, message, details, null);
    }

    public ApiException(
            int httpStatus,
            String errorCode,
            String message,
            Map<String, Object> details,
            Throwable cause
    ) {
        super(Objects.requireNonNull(message, "message must not be null"), cause);
        this.httpStatus = httpStatus;
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
        this.details = details == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public Map<String, Object> getDetails() {
        return details;
    }

    public static ApiException validation(String message) {
        return validation(message, Map.of());
    }

    public static ApiException validation(String message, Map<String, Object> details) {
        return new ApiException(400, ApiErrorCodes.VALIDATION_ERROR, message, details);
    }

    public static ApiException malformedJson(String message) {
        return new ApiException(400, ApiErrorCodes.MALFORMED_JSON, message);
    }

    public static ApiException unauthorized(String message) {
        return new ApiException(401, ApiErrorCodes.UNAUTHORIZED, message);
    }

    public static ApiException forbidden(String message) {
        return new ApiException(403, ApiErrorCodes.FORBIDDEN, message);
    }

    public static ApiException insecureTransport(String message) {
        return new ApiException(403, ApiErrorCodes.INSECURE_TRANSPORT, message);
    }

    public static ApiException notFound(String message) {
        return new ApiException(404, ApiErrorCodes.NOT_FOUND, message);
    }

    public static ApiException methodNotAllowed(String method) {
        return new ApiException(
                405,
                ApiErrorCodes.METHOD_NOT_ALLOWED,
                "HTTP method " + method + " is not supported for this endpoint."
        );
    }

    public static ApiException conflict(String message) {
        return new ApiException(409, ApiErrorCodes.CONFLICT, message);
    }

    public static ApiException internalError(Throwable cause) {
        return new ApiException(
                500,
                ApiErrorCodes.INTERNAL_SERVER_ERROR,
                "An unexpected internal server error occurred.",
                Map.of(),
                cause
        );
    }
}
