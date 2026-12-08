package et.edu.dbu.iams.desktop.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import et.edu.dbu.iams.contracts.AccountLifecycleRequest;
import et.edu.dbu.iams.contracts.ApiError;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.ArchiveOrganizationRequest;
import et.edu.dbu.iams.contracts.AuthPolicyResponse;
import et.edu.dbu.iams.contracts.AuthPolicyUpdateRequest;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.BootstrapStatusResponse;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.CredentialResetRequest;
import et.edu.dbu.iams.contracts.DeactivateUserResponse;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.DepartmentListResponse;
import et.edu.dbu.iams.contracts.LiveHealthResponse;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationListResponse;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.LoginRequest;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.PasswordChangeRequest;
import et.edu.dbu.iams.contracts.ReadyHealthResponse;
import et.edu.dbu.iams.contracts.SessionInfoResponse;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.contracts.UpdateDepartmentRequest;
import et.edu.dbu.iams.contracts.UpdateLocationRequest;
import et.edu.dbu.iams.contracts.UserListResponse;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.desktop.config.DesktopConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/**
 * Centralized asynchronous HTTP/JSON client built on {@link HttpClient}.
 * Uses {@code sendAsync()} exclusively and shares a {@link CookieManager} for sessions.
 * Never logs cookies, session tokens, or credential payloads.
 */
public final class IamsHttpClient {

    private static final Logger log = LoggerFactory.getLogger(IamsHttpClient.class);
    private static final String CLIENT_CORRELATION_HEADER = "X-Client-Request-ID";

    private final DesktopConfig config;
    private final CookieManager cookieManager;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private volatile Consumer<ApiClientException> unauthorizedListener;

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

    public void clearCookies() {
        cookieManager.getCookieStore().removeAll();
    }

    public void setUnauthorizedListener(Consumer<ApiClientException> unauthorizedListener) {
        this.unauthorizedListener = unauthorizedListener;
    }

    public CompletableFuture<LiveHealthResponse> checkLiveHealth() {
        return sendAsync("GET", "/api/v1/health/live", null, LiveHealthResponse.class);
    }

    public CompletableFuture<ReadyHealthResponse> checkReadyHealth() {
        HttpRequest request = buildRequest("GET", "/api/v1/health/ready", null, null);
        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .handle(this::handleReadyResponse);
    }

    public CompletableFuture<BootstrapStatusResponse> checkBootstrapStatus() {
        return sendAsync("GET", "/api/v1/bootstrap/status", null, null, BootstrapStatusResponse.class, false);
    }

    public CompletableFuture<UserSummaryDto> bootstrapAdmin(String challengeToken, BootstrapAdminRequest request) {
        Map<String, String> headers = challengeToken != null && !challengeToken.isBlank()
                ? Map.of(TransportHeaders.BOOTSTRAP_CHALLENGE, challengeToken.trim())
                : Map.of();
        return sendAsync("POST", "/api/v1/bootstrap", headers, request, UserSummaryDto.class, false);
    }

    public CompletableFuture<SessionInfoResponse> login(LoginRequest request) {
        return sendAsync("POST", "/api/v1/auth/login", null, request, SessionInfoResponse.class, false);
    }

    public CompletableFuture<SessionInfoResponse> getCurrentSession() {
        return sendAsync("GET", "/api/v1/auth/session", null, SessionInfoResponse.class);
    }

    public CompletableFuture<Void> logout() {
        return sendAsync("POST", "/api/v1/auth/logout", null, Void.class)
                .whenComplete((ignored, error) -> clearCookies());
    }

    public CompletableFuture<Void> changeOwnPassword(PasswordChangeRequest request) {
        return sendAsync("POST", "/api/v1/auth/password/change", request, Void.class)
                .whenComplete((ignored, error) -> {
                    if (error == null) {
                        clearCookies();
                    }
                });
    }

    public CompletableFuture<AuthPolicyResponse> getAuthPolicy() {
        return sendAsync("GET", "/api/v1/auth/policy", null, AuthPolicyResponse.class);
    }

    public CompletableFuture<AuthPolicyResponse> updateAuthPolicy(AuthPolicyUpdateRequest request) {
        return sendAsync("PUT", "/api/v1/auth/policy", request, AuthPolicyResponse.class);
    }

    public CompletableFuture<UserListResponse> listUsers(String searchQuery) {
        String path = "/api/v1/users";
        if (searchQuery != null && !searchQuery.isBlank()) {
            path = path + "?q=" + URLEncoder.encode(searchQuery.trim(), StandardCharsets.UTF_8);
        }
        return sendAsync("GET", path, null, UserListResponse.class);
    }

    public CompletableFuture<UserSummaryDto> createUser(CreateUserRequest request) {
        return sendAsync("POST", "/api/v1/users", request, UserSummaryDto.class);
    }

    public CompletableFuture<UserSummaryDto> activateUser(long userId, String reason) {
        return sendAsync("POST", "/api/v1/users/" + userId + "/activate",
                new AccountLifecycleRequest(reason), UserSummaryDto.class);
    }

    public CompletableFuture<DeactivateUserResponse> deactivateUser(long userId, String reason) {
        return sendAsync("POST", "/api/v1/users/" + userId + "/deactivate",
                new AccountLifecycleRequest(reason), DeactivateUserResponse.class);
    }

    public CompletableFuture<Void> resetCredentials(long userId, CredentialResetRequest request) {
        return sendAsync("POST", "/api/v1/users/" + userId + "/credentials/reset", request, Void.class);
    }

    public CompletableFuture<DepartmentListResponse> listDepartments(String searchQuery, OrganizationStatus statusFilter) {
        StringBuilder path = new StringBuilder("/api/v1/departments");
        String sep = "?";
        if (searchQuery != null && !searchQuery.isBlank()) {
            path.append(sep).append("q=").append(URLEncoder.encode(searchQuery.trim(), StandardCharsets.UTF_8));
            sep = "&";
        }
        if (statusFilter != null) {
            path.append(sep).append("status=").append(statusFilter.name());
        }
        return sendAsync("GET", path.toString(), null, DepartmentListResponse.class);
    }

    public CompletableFuture<DepartmentDto> getDepartment(long departmentId) {
        return sendAsync("GET", "/api/v1/departments/" + departmentId, null, DepartmentDto.class);
    }

    public CompletableFuture<DepartmentDto> createDepartment(CreateDepartmentRequest request) {
        return sendAsync("POST", "/api/v1/departments", request, DepartmentDto.class);
    }

    public CompletableFuture<DepartmentDto> updateDepartment(long departmentId, UpdateDepartmentRequest request) {
        return sendAsync("PATCH", "/api/v1/departments/" + departmentId, request, DepartmentDto.class);
    }

    public CompletableFuture<DepartmentDto> archiveDepartment(long departmentId, String reason) {
        return sendAsync("POST", "/api/v1/departments/" + departmentId + "/archive",
                new ArchiveOrganizationRequest(reason), DepartmentDto.class);
    }

    public CompletableFuture<LocationListResponse> listLocations(
            String searchQuery,
            Long parentLocationId,
            boolean rootOnly,
            LocationType typeFilter,
            OrganizationStatus statusFilter
    ) {
        StringBuilder path = new StringBuilder("/api/v1/locations");
        String sep = "?";
        if (searchQuery != null && !searchQuery.isBlank()) {
            path.append(sep).append("q=").append(URLEncoder.encode(searchQuery.trim(), StandardCharsets.UTF_8));
            sep = "&";
        }
        if (parentLocationId != null) {
            path.append(sep).append("parentLocationId=").append(parentLocationId);
            sep = "&";
        }
        if (rootOnly) {
            path.append(sep).append("rootOnly=true");
            sep = "&";
        }
        if (typeFilter != null) {
            path.append(sep).append("locationType=").append(typeFilter.name());
            sep = "&";
        }
        if (statusFilter != null) {
            path.append(sep).append("status=").append(statusFilter.name());
        }
        return sendAsync("GET", path.toString(), null, LocationListResponse.class);
    }

    public CompletableFuture<LocationDto> getLocation(long locationId) {
        return sendAsync("GET", "/api/v1/locations/" + locationId, null, LocationDto.class);
    }

    public CompletableFuture<LocationDto> createLocation(CreateLocationRequest request) {
        return sendAsync("POST", "/api/v1/locations", request, LocationDto.class);
    }

    public CompletableFuture<LocationDto> updateLocation(long locationId, UpdateLocationRequest request) {
        return sendAsync("PATCH", "/api/v1/locations/" + locationId, request, LocationDto.class);
    }

    public CompletableFuture<LocationDto> archiveLocation(long locationId, String reason) {
        return sendAsync("POST", "/api/v1/locations/" + locationId + "/archive",
                new ArchiveOrganizationRequest(reason), LocationDto.class);
    }

    public <T> CompletableFuture<T> sendAsync(
            String method,
            String relativePath,
            Object requestBody,
            Class<T> responseType
    ) {
        return sendAsync(method, relativePath, null, requestBody, responseType, true);
    }

    public <T> CompletableFuture<T> sendAsync(
            String method,
            String relativePath,
            Map<String, String> extraHeaders,
            Object requestBody,
            Class<T> responseType,
            boolean notifyOnUnauthorized
    ) {
        HttpRequest request = buildRequest(method, relativePath, extraHeaders, requestBody);
        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .handle((response, throwable) -> handleResponse(response, throwable, responseType, notifyOnUnauthorized));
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

    private <T> T handleResponse(
            HttpResponse<String> response,
            Throwable throwable,
            Class<T> responseType,
            boolean notifyOnUnauthorized
    ) {
        if (throwable != null) {
            throw unwrapTransportFailure(throwable);
        }
        String requestId = response.headers().firstValue(TransportHeaders.REQUEST_ID).orElse(null);
        try {
            return parseResponse(response.statusCode(), response.body(), requestId, responseType);
        } catch (ApiClientException ex) {
            if (notifyOnUnauthorized && ex.getStatusCode() == 401) {
                clearCookies();
                Consumer<ApiClientException> listener = this.unauthorizedListener;
                if (listener != null) {
                    listener.accept(ex);
                }
            }
            throw ex;
        }
    }

    private HttpRequest buildRequest(
            String method,
            String relativePath,
            Map<String, String> extraHeaders,
            Object requestBody
    ) {
        URI target = config.resolveEndpoint(relativePath);
        String clientCorrelation = UUID.randomUUID().toString();

        HttpRequest.Builder builder = HttpRequest.newBuilder(target)
                .timeout(config.requestTimeout())
                .header("Accept", "application/json")
                .header(CLIENT_CORRELATION_HEADER, clientCorrelation);

        if (extraHeaders != null) {
            extraHeaders.forEach(builder::header);
        }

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
