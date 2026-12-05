package et.edu.dbu.iams.desktop.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import et.edu.dbu.iams.contracts.ApiError;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.LiveHealthResponse;
import et.edu.dbu.iams.contracts.ReadyHealthResponse;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.desktop.config.DesktopConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Centralized asynchronous HTTP/JSON client built on {@link HttpClient}.
 * Uses {@code sendAsync()} exclusively and shares a {@link CookieManager} for sessions.
 */
public final class IamsHttpClient {

    private static final Logger log = LoggerFactory.getLogger(IamsHttpClient.class);
    private static final String CLIENT_CORRELATION_HEADER = "X-Client-Request-ID";

    private final DesktopConfig config;
    private final CookieManager cookieManager;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public IamsHttpClient(DesktopConfig config) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.cookieManager = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(config.connectTimeout())
                .cookieHandler(cookieManager)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.objectMapper = createObjectMapper();
    }

    public CookieManager cookieManager() {
        return cookieManager;
    }

    public CompletableFuture<LiveHealthResponse> checkLiveHealth() {
        return sendAsync("GET", "/api/v1/health/live", null, LiveHealthResponse.class);
    }

    public CompletableFuture<ReadyHealthResponse> checkReadyHealth() {
        HttpRequest request = buildRequest("GET", "/api/v1/health/ready", null);
        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .handle((response, throwable) -> handleReadyResponse(response, throwable));
    }

    public <T> CompletableFuture<T> sendAsync(
            String method,
            String relativePath,
            Object requestBody,
            Class<T> responseType
    ) {
        HttpRequest request = buildRequest(method, relativePath, requestBody);
        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .handle((response, throwable) -> handleResponse(response, throwable, responseType));
    }

    public <T> T parseResponse(int statusCode, String body, String responseRequestId, Class<T> responseType) {
        if (statusCode >= 200 && statusCode < 300) {
            if (responseType == Void.class || responseType == void.class) {
                return null;
            }
            try {
                return objectMapper.readValue(body, responseType);
            } catch (JsonProcessingException ex) {
                throw new ApiClientException("Failed to deserialize server response.", ex);
            }
        }
        throw buildErrorException(statusCode, body, responseRequestId);
    }

    private ReadyHealthResponse handleReadyResponse(HttpResponse<String> response, Throwable throwable) {
        if (throwable != null) {
            throw unwrapTransportFailure(throwable);
        }
        int status = response.statusCode();
        String requestId = response.headers().firstValue(TransportHeaders.REQUEST_ID).orElse(null);
        String body = response.body();
        if (status == 200 || status == 503) {
            try {
                return objectMapper.readValue(body, ReadyHealthResponse.class);
            } catch (JsonProcessingException ex) {
                if (status == 200) {
                    throw new ApiClientException("Failed to deserialize readiness response.", ex);
                }
                throw buildErrorException(status, body, requestId);
            }
        }
        throw buildErrorException(status, body, requestId);
    }

    private <T> T handleResponse(HttpResponse<String> response, Throwable throwable, Class<T> responseType) {
        if (throwable != null) {
            throw unwrapTransportFailure(throwable);
        }
        String requestId = response.headers().firstValue(TransportHeaders.REQUEST_ID).orElse(null);
        return parseResponse(response.statusCode(), response.body(), requestId, responseType);
    }

    private HttpRequest buildRequest(String method, String relativePath, Object requestBody) {
        URI target = config.resolveEndpoint(relativePath);
        String clientCorrelation = UUID.randomUUID().toString();

        HttpRequest.Builder builder = HttpRequest.newBuilder(target)
                .timeout(config.requestTimeout())
                .header("Accept", "application/json")
                .header(CLIENT_CORRELATION_HEADER, clientCorrelation);

        if (requestBody == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            try {
                String json = objectMapper.writeValueAsString(requestBody);
                builder.header("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
                builder.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            } catch (JsonProcessingException ex) {
                throw new ApiClientException("Failed to serialize request payload.", ex);
            }
        }
        return builder.build();
    }

    private ApiClientException buildErrorException(int statusCode, String body, String headerRequestId) {
        if (body != null && !body.isBlank()) {
            try {
                ApiErrorResponse envelope = objectMapper.readValue(body, ApiErrorResponse.class);
                ApiError apiError = envelope.error();
                String effectiveRequestId = apiError.requestId() != null ? apiError.requestId() : headerRequestId;
                return new ApiClientException(statusCode, apiError, effectiveRequestId, apiError.message());
            } catch (JsonProcessingException ignored) {
                log.debug("Non-JSON or unrecognized error body for HTTP {}", statusCode);
            }
        }
        return new ApiClientException(
                statusCode,
                null,
                headerRequestId,
                "Backend request failed with HTTP status " + statusCode + "."
        );
    }

    private static ApiClientException unwrapTransportFailure(Throwable throwable) {
        Throwable cause = throwable instanceof CompletionException && throwable.getCause() != null
                ? throwable.getCause()
                : throwable;
        String detail = cause.getMessage() != null && !cause.getMessage().isBlank()
                ? cause.getMessage()
                : cause.getClass().getSimpleName();
        log.warn("Backend communication failed: {}", detail);
        return new ApiClientException("Unable to communicate with backend server: " + detail, cause);
    }

    private static ObjectMapper createObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        return mapper;
    }
}
