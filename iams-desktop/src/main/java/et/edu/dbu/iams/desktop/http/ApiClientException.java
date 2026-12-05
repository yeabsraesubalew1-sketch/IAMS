package et.edu.dbu.iams.desktop.http;

import et.edu.dbu.iams.contracts.ApiError;

/**
 * Exception raised when an HTTP API call fails or returns an error envelope.
 */
public class ApiClientException extends RuntimeException {

    private final int statusCode;
    private final ApiError apiError;
    private final String requestId;

    public ApiClientException(int statusCode, ApiError apiError, String requestId, String message) {
        super(message);
        this.statusCode = statusCode;
        this.apiError = apiError;
        this.requestId = requestId;
    }

    public ApiClientException(String message, Throwable cause) {
        super(message, cause);
        this.statusCode = 0;
        this.apiError = null;
        this.requestId = null;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public ApiError getApiError() {
        return apiError;
    }

    public String getRequestId() {
        return requestId;
    }
}
