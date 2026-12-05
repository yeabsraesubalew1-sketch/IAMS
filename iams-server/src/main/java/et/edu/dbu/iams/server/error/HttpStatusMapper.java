package et.edu.dbu.iams.server.error;

import et.edu.dbu.iams.contracts.ApiErrorCodes;

/**
 * Maps HTTP status codes to canonical API error codes and safe public messages.
 */
public final class HttpStatusMapper {

    private HttpStatusMapper() {
    }

    public static String defaultErrorCode(int status) {
        return switch (status) {
            case 400 -> ApiErrorCodes.VALIDATION_ERROR;
            case 401 -> ApiErrorCodes.UNAUTHORIZED;
            case 403 -> ApiErrorCodes.FORBIDDEN;
            case 404 -> ApiErrorCodes.NOT_FOUND;
            case 405 -> ApiErrorCodes.METHOD_NOT_ALLOWED;
            case 409 -> ApiErrorCodes.CONFLICT;
            case 503 -> ApiErrorCodes.SERVICE_UNAVAILABLE;
            default -> ApiErrorCodes.INTERNAL_SERVER_ERROR;
        };
    }

    public static String defaultPublicMessage(int status) {
        return switch (status) {
            case 400 -> "The supplied request is invalid.";
            case 401 -> "Authentication is required.";
            case 403 -> "Access to the requested operation is forbidden.";
            case 404 -> "The requested endpoint or resource was not found.";
            case 405 -> "The requested HTTP method is not allowed for this endpoint.";
            case 409 -> "The request conflicts with the current resource state.";
            case 503 -> "The service is temporarily unavailable.";
            default -> "An unexpected internal server error occurred.";
        };
    }

    public static int normalizeErrorStatus(int status) {
        return switch (status) {
            case 400, 401, 403, 404, 405, 409, 500, 503 -> status;
            default -> status >= 400 && status < 500 ? 400 : 500;
        };
    }
}
