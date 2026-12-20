package et.edu.dbu.iams.desktop.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import et.edu.dbu.iams.contracts.AcceptTransferRequest;
import et.edu.dbu.iams.contracts.AccountLifecycleRequest;
import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionLineDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryListResponse;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.AllocateIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.AllocateIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.AllocateStockRequest;
import et.edu.dbu.iams.contracts.AllocateStockResponse;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiError;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.ApproveCorrectionRequest;
import et.edu.dbu.iams.contracts.ArchiveOrganizationRequest;
import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetCategoryListResponse;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.AssetMovementResultDto;
import et.edu.dbu.iams.contracts.AssetTransferDetailDto;
import et.edu.dbu.iams.contracts.AssetTransferDto;
import et.edu.dbu.iams.contracts.AssetTransferListResponse;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.AssetTypeListResponse;
import et.edu.dbu.iams.contracts.AssignAssetCustodianRequest;
import et.edu.dbu.iams.contracts.AuthPolicyResponse;
import et.edu.dbu.iams.contracts.AuthPolicyUpdateRequest;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.BootstrapStatusResponse;
import et.edu.dbu.iams.contracts.BulkAllocationBatchDetailDto;
import et.edu.dbu.iams.contracts.BulkAllocationBatchListResponse;
import et.edu.dbu.iams.contracts.BulkBatchKind;
import et.edu.dbu.iams.contracts.CancelTransferRequest;
import et.edu.dbu.iams.contracts.CloseTransferReturnRequest;
import et.edu.dbu.iams.contracts.ConvertTransferRequest;
import et.edu.dbu.iams.contracts.CorrectionNoteDto;
import et.edu.dbu.iams.contracts.CorrectionNoteListResponse;
import et.edu.dbu.iams.contracts.CorrectionStatus;
import et.edu.dbu.iams.contracts.CorrectionType;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.CreateAssetTransferRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateDateCorrectionRequest;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLineCorrectionRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.CredentialResetRequest;
import et.edu.dbu.iams.contracts.DeactivateUserResponse;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.DepartmentListResponse;
import et.edu.dbu.iams.contracts.DispatchTransferRequest;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.IndividualAssetListResponse;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.InventoryMovementEventType;
import et.edu.dbu.iams.contracts.LiveHealthResponse;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationListResponse;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.LoginRequest;
import et.edu.dbu.iams.contracts.MoveAssetLocationRequest;
import et.edu.dbu.iams.contracts.MoveStockLocationRequest;
import et.edu.dbu.iams.contracts.MovementHistoryListResponse;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.PairedStockMovementResponse;
import et.edu.dbu.iams.contracts.PasswordChangeRequest;
import et.edu.dbu.iams.contracts.PatchAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.PatchAcquisitionRequest;
import et.edu.dbu.iams.contracts.QuantityStockBucketListResponse;
import et.edu.dbu.iams.contracts.ReadyHealthResponse;
import et.edu.dbu.iams.contracts.UpdateDepartmentsRequest;
import et.edu.dbu.iams.contracts.UpdateInventoryScopeRequest;
import et.edu.dbu.iams.contracts.UpdateRolesRequest;
import et.edu.dbu.iams.contracts.RecordDeliveryRequest;
import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RecordStockReceiptResponse;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.RejectCorrectionRequest;
import et.edu.dbu.iams.contracts.ReturnTransferRequest;
import et.edu.dbu.iams.contracts.SessionInfoResponse;
import et.edu.dbu.iams.contracts.StockLedgerListResponse;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.contracts.StockReturnRequest;
import et.edu.dbu.iams.contracts.StockTransferRequest;
import et.edu.dbu.iams.contracts.TransferDecisionRequest;
import et.edu.dbu.iams.contracts.TransferMode;
import et.edu.dbu.iams.contracts.TransferStatus;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.contracts.UpdateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.UpdateAssetTypeRequest;
import et.edu.dbu.iams.contracts.UpdateDepartmentRequest;
import et.edu.dbu.iams.contracts.UpdateLocationRequest;
import et.edu.dbu.iams.contracts.UserListResponse;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.contracts.VerificationState;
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
import java.time.LocalDate;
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

    public CompletableFuture<UserSummaryDto> updateUserRoles(long userId, UpdateRolesRequest request) {
        return sendAsync("PUT", "/api/v1/users/" + userId + "/roles", request, UserSummaryDto.class);
    }

    public CompletableFuture<UserSummaryDto> updateUserDepartments(long userId, UpdateDepartmentsRequest request) {
        return sendAsync("PUT", "/api/v1/users/" + userId + "/departments", request, UserSummaryDto.class);
    }

    public CompletableFuture<UserSummaryDto> updateUserInventoryScope(long userId, UpdateInventoryScopeRequest request) {
        return sendAsync("PUT", "/api/v1/users/" + userId + "/inventory-scope", request, UserSummaryDto.class);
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

    public CompletableFuture<AssetCategoryListResponse> listCategories(
            String searchQuery,
            OrganizationStatus statusFilter
    ) {
        StringBuilder path = new StringBuilder("/api/v1/catalogue/categories");
        String sep = "?";
        if (searchQuery != null && !searchQuery.isBlank()) {
            path.append(sep).append("q=").append(URLEncoder.encode(searchQuery.trim(), StandardCharsets.UTF_8));
            sep = "&";
        }
        if (statusFilter != null) {
            path.append(sep).append("status=").append(statusFilter.name());
        }
        return sendAsync("GET", path.toString(), null, AssetCategoryListResponse.class);
    }

    public CompletableFuture<AssetCategoryDto> getCategory(long categoryId) {
        return sendAsync("GET", "/api/v1/catalogue/categories/" + categoryId, null, AssetCategoryDto.class);
    }

    public CompletableFuture<AssetCategoryDto> createCategory(CreateAssetCategoryRequest request) {
        return sendAsync("POST", "/api/v1/catalogue/categories", request, AssetCategoryDto.class);
    }

    public CompletableFuture<AssetCategoryDto> updateCategory(long categoryId, UpdateAssetCategoryRequest request) {
        return sendAsync("PATCH", "/api/v1/catalogue/categories/" + categoryId, request, AssetCategoryDto.class);
    }

    public CompletableFuture<AssetCategoryDto> archiveCategory(long categoryId, String reason) {
        return sendAsync("POST", "/api/v1/catalogue/categories/" + categoryId + "/archive",
                new ArchiveOrganizationRequest(reason), AssetCategoryDto.class);
    }

    public CompletableFuture<AssetTypeListResponse> listAssetTypes(
            String searchQuery,
            Long categoryId,
            InventoryMode inventoryMode,
            Boolean borrowEligible,
            OrganizationStatus statusFilter
    ) {
        StringBuilder path = new StringBuilder("/api/v1/catalogue/types");
        String sep = "?";
        if (searchQuery != null && !searchQuery.isBlank()) {
            path.append(sep).append("q=").append(URLEncoder.encode(searchQuery.trim(), StandardCharsets.UTF_8));
            sep = "&";
        }
        if (categoryId != null) {
            path.append(sep).append("categoryId=").append(categoryId);
            sep = "&";
        }
        if (inventoryMode != null) {
            path.append(sep).append("inventoryMode=").append(inventoryMode.name());
            sep = "&";
        }
        if (borrowEligible != null) {
            path.append(sep).append("borrowEligible=").append(borrowEligible);
            sep = "&";
        }
        if (statusFilter != null) {
            path.append(sep).append("status=").append(statusFilter.name());
        }
        return sendAsync("GET", path.toString(), null, AssetTypeListResponse.class);
    }

    public CompletableFuture<AssetTypeDto> getAssetType(long assetTypeId) {
        return sendAsync("GET", "/api/v1/catalogue/types/" + assetTypeId, null, AssetTypeDto.class);
    }

    public CompletableFuture<AssetTypeDto> createAssetType(CreateAssetTypeRequest request) {
        return sendAsync("POST", "/api/v1/catalogue/types", request, AssetTypeDto.class);
    }

    public CompletableFuture<AssetTypeDto> updateAssetType(long assetTypeId, UpdateAssetTypeRequest request) {
        return sendAsync("PATCH", "/api/v1/catalogue/types/" + assetTypeId, request, AssetTypeDto.class);
    }

    public CompletableFuture<AssetTypeDto> archiveAssetType(long assetTypeId, String reason) {
        return sendAsync("POST", "/api/v1/catalogue/types/" + assetTypeId + "/archive",
                new ArchiveOrganizationRequest(reason), AssetTypeDto.class);
    }

    public CompletableFuture<AcquisitionSummaryListResponse> listAcquisitions(
            String searchQuery,
            AcquisitionType typeFilter,
            Long categoryId,
            Long assetTypeId,
            LocalDate fromDate,
            LocalDate toDate,
            boolean pendingRegistrationOnly
    ) {
        StringBuilder path = new StringBuilder("/api/v1/acquisitions");
        String sep = "?";
        if (searchQuery != null && !searchQuery.isBlank()) {
            path.append(sep).append("q=").append(URLEncoder.encode(searchQuery.trim(), StandardCharsets.UTF_8));
            sep = "&";
        }
        if (typeFilter != null) {
            path.append(sep).append("type=").append(typeFilter.name());
            sep = "&";
        }
        if (categoryId != null) {
            path.append(sep).append("categoryId=").append(categoryId);
            sep = "&";
        }
        if (assetTypeId != null) {
            path.append(sep).append("assetTypeId=").append(assetTypeId);
            sep = "&";
        }
        if (fromDate != null) {
            path.append(sep).append("fromDate=").append(fromDate);
            sep = "&";
        }
        if (toDate != null) {
            path.append(sep).append("toDate=").append(toDate);
            sep = "&";
        }
        if (pendingRegistrationOnly) {
            path.append(sep).append("pendingRegistrationOnly=true");
        }
        return sendAsync("GET", path.toString(), null, AcquisitionSummaryListResponse.class);
    }

    public CompletableFuture<AcquisitionDetailDto> getAcquisition(long acquisitionId) {
        return sendAsync("GET", "/api/v1/acquisitions/" + acquisitionId, null, AcquisitionDetailDto.class);
    }

    public CompletableFuture<AcquisitionDetailDto> createAcquisition(CreateAcquisitionRequest request) {
        return sendAsync("POST", "/api/v1/acquisitions", request, AcquisitionDetailDto.class);
    }

    public CompletableFuture<AcquisitionDetailDto> patchAcquisition(
            long acquisitionId,
            PatchAcquisitionRequest request
    ) {
        return sendAsync("PATCH", "/api/v1/acquisitions/" + acquisitionId, request, AcquisitionDetailDto.class);
    }

    public CompletableFuture<AcquisitionLineDto> patchAcquisitionLine(
            long acquisitionId,
            long lineId,
            PatchAcquisitionLineRequest request
    ) {
        return sendAsync("PATCH", "/api/v1/acquisitions/" + acquisitionId + "/lines/" + lineId,
                request, AcquisitionLineDto.class);
    }

    public CompletableFuture<AcquisitionLineDto> recordDelivery(
            long acquisitionId,
            long lineId,
            RecordDeliveryRequest request
    ) {
        return sendAsync("POST", "/api/v1/acquisitions/" + acquisitionId + "/lines/" + lineId + "/deliveries",
                request, AcquisitionLineDto.class);
    }

    public CompletableFuture<CorrectionNoteListResponse> listCorrections(
            CorrectionStatus statusFilter,
            CorrectionType typeFilter,
            Long acquisitionId
    ) {
        StringBuilder path = new StringBuilder("/api/v1/acquisition-corrections");
        String sep = "?";
        if (statusFilter != null) {
            path.append(sep).append("status=").append(statusFilter.name());
            sep = "&";
        }
        if (typeFilter != null) {
            path.append(sep).append("type=").append(typeFilter.name());
            sep = "&";
        }
        if (acquisitionId != null) {
            path.append(sep).append("acquisitionId=").append(acquisitionId);
        }
        return sendAsync("GET", path.toString(), null, CorrectionNoteListResponse.class);
    }

    public CompletableFuture<CorrectionNoteDto> getCorrection(long noteId) {
        return sendAsync("GET", "/api/v1/acquisition-corrections/" + noteId, null, CorrectionNoteDto.class);
    }

    public CompletableFuture<CorrectionNoteDto> applyDateCorrection(
            long acquisitionId,
            CreateDateCorrectionRequest request
    ) {
        return sendAsync("POST", "/api/v1/acquisitions/" + acquisitionId + "/corrections",
                request, CorrectionNoteDto.class);
    }

    public CompletableFuture<CorrectionNoteDto> submitLineCorrection(
            long acquisitionId,
            long lineId,
            CreateLineCorrectionRequest request
    ) {
        return sendAsync("POST", "/api/v1/acquisitions/" + acquisitionId + "/lines/" + lineId + "/corrections",
                request, CorrectionNoteDto.class);
    }

    public CompletableFuture<CorrectionNoteDto> approveCostCorrection(long noteId, ApproveCorrectionRequest request) {
        return sendAsync("POST", "/api/v1/acquisition-corrections/" + noteId + "/approve",
                request != null ? request : new ApproveCorrectionRequest(null), CorrectionNoteDto.class);
    }

    public CompletableFuture<CorrectionNoteDto> rejectCostCorrection(long noteId, RejectCorrectionRequest request) {
        return sendAsync("POST", "/api/v1/acquisition-corrections/" + noteId + "/reject",
                request, CorrectionNoteDto.class);
    }

    public CompletableFuture<CorrectionNoteDto> cancelCostCorrection(long noteId, String reason) {
        return sendAsync("POST", "/api/v1/acquisition-corrections/" + noteId + "/cancel",
                new ArchiveOrganizationRequest(reason), CorrectionNoteDto.class);
    }

    public CompletableFuture<IndividualAssetListResponse> listIndividualAssets(
            Long departmentId,
            Long categoryId,
            Long assetTypeId,
            Long locationId,
            boolean centralPoolOnly,
            OperationalState operationalState,
            AssetCondition condition,
            AllocationState allocationState,
            VerificationState verificationState,
            String assetTag,
            String serialNumber,
            Integer page,
            Integer size
    ) {
        StringBuilder path = new StringBuilder("/api/v1/inventory/assets");
        String sep = "?";
        if (departmentId != null) {
            path.append(sep).append("departmentId=").append(departmentId);
            sep = "&";
        }
        if (categoryId != null) {
            path.append(sep).append("categoryId=").append(categoryId);
            sep = "&";
        }
        if (assetTypeId != null) {
            path.append(sep).append("assetTypeId=").append(assetTypeId);
            sep = "&";
        }
        if (locationId != null) {
            path.append(sep).append("locationId=").append(locationId);
            sep = "&";
        }
        if (centralPoolOnly) {
            path.append(sep).append("centralPoolOnly=true");
            sep = "&";
        }
        if (operationalState != null) {
            path.append(sep).append("operationalState=").append(operationalState.name());
            sep = "&";
        }
        if (condition != null) {
            path.append(sep).append("condition=").append(condition.name());
            sep = "&";
        }
        if (allocationState != null) {
            path.append(sep).append("allocationState=").append(allocationState.name());
            sep = "&";
        }
        if (verificationState != null) {
            path.append(sep).append("verificationState=").append(verificationState.name());
            sep = "&";
        }
        if (assetTag != null && !assetTag.isBlank()) {
            path.append(sep).append("assetTag=").append(URLEncoder.encode(assetTag.trim(), StandardCharsets.UTF_8));
            sep = "&";
        }
        if (serialNumber != null && !serialNumber.isBlank()) {
            path.append(sep).append("serialNumber=").append(URLEncoder.encode(serialNumber.trim(), StandardCharsets.UTF_8));
            sep = "&";
        }
        if (page != null) {
            path.append(sep).append("page=").append(page);
            sep = "&";
        }
        if (size != null) {
            path.append(sep).append("size=").append(size);
        }
        return sendAsync("GET", path.toString(), null, IndividualAssetListResponse.class);
    }

    public CompletableFuture<IndividualAssetDto> getIndividualAsset(long assetId) {
        return sendAsync("GET", "/api/v1/inventory/assets/" + assetId, null, IndividualAssetDto.class);
    }

    public CompletableFuture<RegisterIndividualAssetsResponse> registerIndividualAssets(
            RegisterIndividualAssetsRequest request
    ) {
        return sendAsync("POST", "/api/v1/inventory/assets", request, RegisterIndividualAssetsResponse.class);
    }

    public CompletableFuture<QuantityStockBucketListResponse> listStockBuckets(
            Long departmentId,
            Long categoryId,
            Long assetTypeId,
            Long locationId,
            boolean centralPoolOnly,
            VerificationState verificationState,
            boolean nonZeroOnly,
            Integer page,
            Integer size
    ) {
        StringBuilder path = new StringBuilder("/api/v1/inventory/stock-buckets");
        String sep = "?";
        if (departmentId != null) {
            path.append(sep).append("departmentId=").append(departmentId);
            sep = "&";
        }
        if (categoryId != null) {
            path.append(sep).append("categoryId=").append(categoryId);
            sep = "&";
        }
        if (assetTypeId != null) {
            path.append(sep).append("assetTypeId=").append(assetTypeId);
            sep = "&";
        }
        if (locationId != null) {
            path.append(sep).append("locationId=").append(locationId);
            sep = "&";
        }
        if (centralPoolOnly) {
            path.append(sep).append("centralPoolOnly=true");
            sep = "&";
        }
        if (verificationState != null) {
            path.append(sep).append("verificationState=").append(verificationState.name());
            sep = "&";
        }
        if (nonZeroOnly) {
            path.append(sep).append("nonZeroOnly=true");
            sep = "&";
        }
        if (page != null) {
            path.append(sep).append("page=").append(page);
            sep = "&";
        }
        if (size != null) {
            path.append(sep).append("size=").append(size);
        }
        return sendAsync("GET", path.toString(), null, QuantityStockBucketListResponse.class);
    }

    public CompletableFuture<StockLedgerListResponse> getBucketLedger(
            long bucketId,
            StockMovementType movementType,
            String sortDir,
            Integer page,
            Integer size
    ) {
        StringBuilder path = new StringBuilder("/api/v1/inventory/stock-buckets/" + bucketId + "/ledger");
        String sep = "?";
        if (movementType != null) {
            path.append(sep).append("movementType=").append(movementType.name());
            sep = "&";
        }
        if (sortDir != null && !sortDir.isBlank()) {
            path.append(sep).append("sortDir=").append(sortDir.trim());
            sep = "&";
        }
        if (page != null) {
            path.append(sep).append("page=").append(page);
            sep = "&";
        }
        if (size != null) {
            path.append(sep).append("size=").append(size);
        }
        return sendAsync("GET", path.toString(), null, StockLedgerListResponse.class);
    }

    public CompletableFuture<RecordStockReceiptResponse> recordStockReceipt(RecordStockReceiptRequest request) {
        return sendAsync("POST", "/api/v1/inventory/stock-receipts", request, RecordStockReceiptResponse.class);
    }

    // --- M05 Allocation Management ---

    public CompletableFuture<BulkAllocationBatchListResponse> listAllocationBatches(
            Long targetDepartmentId,
            BulkBatchKind batchKind,
            Integer page,
            Integer size
    ) {
        StringBuilder path = new StringBuilder("/api/v1/inventory/allocations");
        String sep = "?";
        if (targetDepartmentId != null) {
            path.append(sep).append("targetDepartmentId=").append(targetDepartmentId);
            sep = "&";
        }
        if (batchKind != null) {
            path.append(sep).append("batchKind=").append(batchKind.name());
            sep = "&";
        }
        if (page != null) {
            path.append(sep).append("page=").append(page);
            sep = "&";
        }
        if (size != null) {
            path.append(sep).append("size=").append(size);
        }
        return sendAsync("GET", path.toString(), null, BulkAllocationBatchListResponse.class);
    }

    public CompletableFuture<BulkAllocationBatchDetailDto> getAllocationBatchDetail(long batchId) {
        return sendAsync("GET", "/api/v1/inventory/allocations/" + batchId, null, BulkAllocationBatchDetailDto.class);
    }

    public CompletableFuture<AllocateIndividualAssetsResponse> allocateIndividualAssets(
            AllocateIndividualAssetsRequest request
    ) {
        return sendAsync("POST", "/api/v1/inventory/allocations", request, AllocateIndividualAssetsResponse.class);
    }

    public CompletableFuture<AllocateStockResponse> allocateQuantityStock(AllocateStockRequest request) {
        return sendAsync("POST", "/api/v1/inventory/stock-allocations", request, AllocateStockResponse.class);
    }

    // --- M05 Individual Asset & Quantity-Stock Movements ---

    public CompletableFuture<AssetMovementResultDto> moveAssetLocation(
            long assetId,
            MoveAssetLocationRequest request
    ) {
        return sendAsync("POST", "/api/v1/inventory/assets/" + assetId + "/location-move",
                request, AssetMovementResultDto.class);
    }

    public CompletableFuture<AssetMovementResultDto> assignOrUpdateCustodian(
            long assetId,
            AssignAssetCustodianRequest request
    ) {
        return sendAsync("PUT", "/api/v1/inventory/assets/" + assetId + "/custodian",
                request, AssetMovementResultDto.class);
    }

    public CompletableFuture<MovementHistoryListResponse> listAssetMovements(
            long assetId,
            Integer page,
            Integer size
    ) {
        StringBuilder path = new StringBuilder("/api/v1/inventory/assets/" + assetId + "/movements");
        String sep = "?";
        if (page != null) {
            path.append(sep).append("page=").append(page);
            sep = "&";
        }
        if (size != null) {
            path.append(sep).append("size=").append(size);
        }
        return sendAsync("GET", path.toString(), null, MovementHistoryListResponse.class);
    }

    public CompletableFuture<MovementHistoryListResponse> searchMovements(
            Long assetId,
            InventoryMovementEventType eventType,
            Long custodianUserId,
            Integer page,
            Integer size
    ) {
        StringBuilder path = new StringBuilder("/api/v1/inventory/movements");
        String sep = "?";
        if (assetId != null) {
            path.append(sep).append("assetId=").append(assetId);
            sep = "&";
        }
        if (eventType != null) {
            path.append(sep).append("eventType=").append(eventType.name());
            sep = "&";
        }
        if (custodianUserId != null) {
            path.append(sep).append("custodianUserId=").append(custodianUserId);
            sep = "&";
        }
        if (page != null) {
            path.append(sep).append("page=").append(page);
            sep = "&";
        }
        if (size != null) {
            path.append(sep).append("size=").append(size);
        }
        return sendAsync("GET", path.toString(), null, MovementHistoryListResponse.class);
    }

    public CompletableFuture<PairedStockMovementResponse> moveStockLocation(
            long bucketId,
            MoveStockLocationRequest request
    ) {
        return sendAsync("POST", "/api/v1/inventory/stock-buckets/" + bucketId + "/location-move",
                request, PairedStockMovementResponse.class);
    }

    public CompletableFuture<PairedStockMovementResponse> transferStock(StockTransferRequest request) {
        return sendAsync("POST", "/api/v1/inventory/stock-transfers", request, PairedStockMovementResponse.class);
    }

    public CompletableFuture<PairedStockMovementResponse> returnStockToCentralPool(StockReturnRequest request) {
        return sendAsync("POST", "/api/v1/inventory/stock-returns", request, PairedStockMovementResponse.class);
    }

    // --- M05 Interdepartmental Asset Transfers ---

    public CompletableFuture<AssetTransferListResponse> listTransfers(
            TransferStatus status,
            TransferMode transferMode,
            boolean overdueOnly,
            Long sourceDepartmentId,
            Long destinationDepartmentId,
            Integer page,
            Integer size
    ) {
        return listTransfers(null, status, transferMode, overdueOnly, sourceDepartmentId, destinationDepartmentId, page, size);
    }

    public CompletableFuture<AssetTransferListResponse> listTransfers(
            Long assetId,
            TransferStatus status,
            TransferMode transferMode,
            boolean overdueOnly,
            Long sourceDepartmentId,
            Long destinationDepartmentId,
            Integer page,
            Integer size
    ) {
        StringBuilder path = new StringBuilder("/api/v1/inventory/transfers");
        String sep = "?";
        if (assetId != null) {
            path.append(sep).append("assetId=").append(assetId);
            sep = "&";
        }
        if (status != null) {
            path.append(sep).append("status=").append(status.name());
            sep = "&";
        }
        if (transferMode != null) {
            path.append(sep).append("transferMode=").append(transferMode.name());
            sep = "&";
        }
        if (overdueOnly) {
            path.append(sep).append("overdueOnly=true");
            sep = "&";
        }
        if (sourceDepartmentId != null) {
            path.append(sep).append("sourceDepartmentId=").append(sourceDepartmentId);
            sep = "&";
        }
        if (destinationDepartmentId != null) {
            path.append(sep).append("destinationDepartmentId=").append(destinationDepartmentId);
            sep = "&";
        }
        if (page != null) {
            path.append(sep).append("page=").append(page);
            sep = "&";
        }
        if (size != null) {
            path.append(sep).append("size=").append(size);
        }
        return sendAsync("GET", path.toString(), null, AssetTransferListResponse.class);
    }

    public CompletableFuture<AssetTransferDetailDto> getTransferDetail(long transferId) {
        return sendAsync("GET", "/api/v1/inventory/transfers/" + transferId, null, AssetTransferDetailDto.class);
    }

    public CompletableFuture<AssetTransferDto> createTransfer(CreateAssetTransferRequest request) {
        return sendAsync("POST", "/api/v1/inventory/transfers", request, AssetTransferDto.class);
    }

    public CompletableFuture<AssetTransferDetailDto> approveTransfer(long transferId, TransferDecisionRequest request) {
        return sendAsync("POST", "/api/v1/inventory/transfers/" + transferId + "/approve",
                request, AssetTransferDetailDto.class);
    }

    public CompletableFuture<AssetTransferDetailDto> rejectTransfer(long transferId, TransferDecisionRequest request) {
        return sendAsync("POST", "/api/v1/inventory/transfers/" + transferId + "/reject",
                request, AssetTransferDetailDto.class);
    }

    public CompletableFuture<AssetTransferDetailDto> cancelTransfer(long transferId, CancelTransferRequest request) {
        return sendAsync("POST", "/api/v1/inventory/transfers/" + transferId + "/cancel",
                request, AssetTransferDetailDto.class);
    }

    public CompletableFuture<AssetTransferDetailDto> dispatchTransfer(long transferId, DispatchTransferRequest request) {
        return sendAsync("POST", "/api/v1/inventory/transfers/" + transferId + "/dispatch",
                request, AssetTransferDetailDto.class);
    }

    public CompletableFuture<AssetTransferDetailDto> acceptTransfer(long transferId, AcceptTransferRequest request) {
        return sendAsync("POST", "/api/v1/inventory/transfers/" + transferId + "/accept",
                request, AssetTransferDetailDto.class);
    }

    public CompletableFuture<AssetTransferDetailDto> returnTransfer(long transferId, ReturnTransferRequest request) {
        return sendAsync("POST", "/api/v1/inventory/transfers/" + transferId + "/return",
                request, AssetTransferDetailDto.class);
    }

    public CompletableFuture<AssetTransferDetailDto> closeTransferReturn(
            long transferId,
            CloseTransferReturnRequest request
    ) {
        return sendAsync("POST", "/api/v1/inventory/transfers/" + transferId + "/close-return",
                request, AssetTransferDetailDto.class);
    }

    public CompletableFuture<AssetTransferDetailDto> requestTransferConversion(
            long transferId,
            ConvertTransferRequest request
    ) {
        return sendAsync("POST", "/api/v1/inventory/transfers/" + transferId + "/convert-to-permanent",
                request, AssetTransferDetailDto.class);
    }

    public CompletableFuture<AssetTransferDetailDto> decideTransferConversion(
            long transferId,
            TransferDecisionRequest request
    ) {
        return sendAsync("POST", "/api/v1/inventory/transfers/" + transferId + "/conversion-decisions",
                request, AssetTransferDetailDto.class);
    }

    // --- M06 Resource Provisioning & Fulfillment ---

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestListResponse> listProvisionRequests(
            Long departmentId,
            et.edu.dbu.iams.contracts.ProvisionApprovalState approvalState,
            et.edu.dbu.iams.contracts.ProvisionFulfillmentState fulfillmentState,
            boolean pendingProposalOnly,
            boolean mineOnly,
            String search,
            int page,
            int size
    ) {
        StringBuilder path = new StringBuilder("/api/v1/provision-requests?page=" + page + "&size=" + size);
        if (departmentId != null) path.append("&departmentId=").append(departmentId);
        if (approvalState != null) path.append("&approvalState=").append(approvalState.name());
        if (fulfillmentState != null) path.append("&fulfillmentState=").append(fulfillmentState.name());
        if (pendingProposalOnly) path.append("&pendingProposalOnly=true");
        if (mineOnly) path.append("&mineOnly=true");
        if (search != null && !search.isBlank()) {
            path.append("&q=").append(URLEncoder.encode(search.trim(), StandardCharsets.UTF_8));
        }
        return sendAsync("GET", path.toString(), null, et.edu.dbu.iams.contracts.ProvisionRequestListResponse.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> getProvisionRequestDetail(long reqId) {
        return sendAsync("GET", "/api/v1/provision-requests/" + reqId, null,
                et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> createProvisionRequest(
            et.edu.dbu.iams.contracts.CreateProvisionRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-requests", request,
                et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> submitProvisionRequest(
            long reqId, long expectedVersion, String note
    ) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/submit",
                new et.edu.dbu.iams.contracts.VersionOnlyActionRequest(expectedVersion, note),
                et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> resubmitProvisionRequest(
            long reqId, long expectedVersion, String note
    ) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/resubmit",
                new et.edu.dbu.iams.contracts.VersionOnlyActionRequest(expectedVersion, note),
                et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> decideProvisionStage1(
            long reqId, et.edu.dbu.iams.contracts.Stage1DecisionRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/stage1-decision",
                request, et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> resolveProvisionProposal(
            long reqId, long lineId, et.edu.dbu.iams.contracts.ResolveProposedTypeRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/lines/" + lineId + "/resolve-proposal",
                request, et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> decideProvisionStage2(
            long reqId, et.edu.dbu.iams.contracts.Stage2DecisionRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/stage2-decision",
                request, et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> setProvisionPriority(
            long reqId, et.edu.dbu.iams.contracts.SetProvisionPriorityRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/priority",
                request, et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> copyRejectedProvisionRequest(long reqId) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/copy-draft",
                null, et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> cancelProvisionRequest(
            long reqId, et.edu.dbu.iams.contracts.CancelProvisionRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/cancel",
                request, et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionRequestDetailDto> cancelUnfulfilledProvision(
            long reqId, et.edu.dbu.iams.contracts.CancelUnfulfilledRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/cancel-unfulfilled",
                request, et.edu.dbu.iams.contracts.ProvisionRequestDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionReservationDetailDto> createProvisionReservation(
            long reqId, long lineId, et.edu.dbu.iams.contracts.CreateProvisionReservationRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/lines/" + lineId + "/reservations",
                request, et.edu.dbu.iams.contracts.ProvisionReservationDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionFulfillmentResultDto> fulfillProvisionLine(
            long reqId, long lineId, et.edu.dbu.iams.contracts.CreateProvisionFulfillmentRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-requests/" + reqId + "/lines/" + lineId + "/fulfillments",
                request, et.edu.dbu.iams.contracts.ProvisionFulfillmentResultDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionReservationListResponse> listProvisionReservations(
            Long requestId, et.edu.dbu.iams.contracts.ProvisionReservationState state, int page, int size
    ) {
        StringBuilder path = new StringBuilder("/api/v1/provision-reservations?page=" + page + "&size=" + size);
        if (requestId != null) path.append("&requestId=").append(requestId);
        if (state != null) path.append("&state=").append(state.name());
        return sendAsync("GET", path.toString(), null,
                et.edu.dbu.iams.contracts.ProvisionReservationListResponse.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionReservationDetailDto> extendProvisionReservation(
            long reservationId, et.edu.dbu.iams.contracts.ExtendReservationRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-reservations/" + reservationId + "/extend",
                request, et.edu.dbu.iams.contracts.ProvisionReservationDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionReservationDetailDto> cancelProvisionReservation(
            long reservationId, et.edu.dbu.iams.contracts.CancelReservationRequest request
    ) {
        return sendAsync("POST", "/api/v1/provision-reservations/" + reservationId + "/cancel",
                request, et.edu.dbu.iams.contracts.ProvisionReservationDetailDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ExpireDueReservationsResponse> expireDueProvisionReservations(int batchSize) {
        return sendAsync("POST", "/api/v1/provision-reservations/expire-due?batchSize=" + batchSize,
                null, et.edu.dbu.iams.contracts.ExpireDueReservationsResponse.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionPoliciesResponse> getProvisionPolicies() {
        return sendAsync("GET", "/api/v1/provision-policies", null,
                et.edu.dbu.iams.contracts.ProvisionPoliciesResponse.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionPoliciesResponse.GlobalProvisionPolicyDto> updateGlobalProvisionPolicy(
            et.edu.dbu.iams.contracts.UpdateGlobalProvisionPolicyRequest request
    ) {
        return sendAsync("PUT", "/api/v1/provision-policies/global", request,
                et.edu.dbu.iams.contracts.ProvisionPoliciesResponse.GlobalProvisionPolicyDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.ProvisionPoliciesResponse.CategoryProvisionPolicyDto> updateCategoryProvisionPolicy(
            long categoryId, et.edu.dbu.iams.contracts.UpdateCategoryProvisionPolicyRequest request
    ) {
        return sendAsync("PUT", "/api/v1/provision-policies/categories/" + categoryId, request,
                et.edu.dbu.iams.contracts.ProvisionPoliciesResponse.CategoryProvisionPolicyDto.class);
    }

    // --- M07 Notifications & Audit Logs ---

    public CompletableFuture<et.edu.dbu.iams.contracts.NotificationListResponse> listNotifications(boolean unreadOnly) {
        return sendAsync("GET", "/api/v1/notifications?unreadOnly=" + unreadOnly, null,
                et.edu.dbu.iams.contracts.NotificationListResponse.class);
    }

    public CompletableFuture<String> markNotificationRead(long notificationId) {
        return sendRawAsync("POST", "/api/v1/notifications/" + notificationId + "/read", null);
    }

    public CompletableFuture<String> markAllNotificationsRead() {
        return sendRawAsync("POST", "/api/v1/notifications/read-all", null);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.AuditLogListResponse> listAuditLogs(
            String category, String action, String entityType, int page, int size
    ) {
        StringBuilder path = new StringBuilder("/api/v1/audit-logs?page=" + page + "&size=" + size);
        if (category != null && !category.isBlank()) path.append("&category=").append(URLEncoder.encode(category, StandardCharsets.UTF_8));
        if (action != null && !action.isBlank()) path.append("&action=").append(URLEncoder.encode(action, StandardCharsets.UTF_8));
        if (entityType != null && !entityType.isBlank()) path.append("&entityType=").append(URLEncoder.encode(entityType, StandardCharsets.UTF_8));
        return sendAsync("GET", path.toString(), null, et.edu.dbu.iams.contracts.AuditLogListResponse.class);
    }

    public CompletableFuture<String> downloadCsvAsync(String relativePath) {
        return sendRawAsync("GET", relativePath, null);
    }

    // --- M09 Incidents & Maintenance + M10 Disposal ---

    public CompletableFuture<et.edu.dbu.iams.contracts.OperationsContracts.IncidentListResponse> listIncidents(String status) {
        String p = "/api/v1/incidents" + (status != null && !status.isBlank() ? "?status=" + status : "");
        return sendAsync("GET", p, null, et.edu.dbu.iams.contracts.OperationsContracts.IncidentListResponse.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.OperationsContracts.IncidentDto> createIncident(
            et.edu.dbu.iams.contracts.OperationsContracts.CreateIncidentRequest req) {
        return sendAsync("POST", "/api/v1/incidents", req, et.edu.dbu.iams.contracts.OperationsContracts.IncidentDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.OperationsContracts.IncidentDto> actOnIncident(
            long id, et.edu.dbu.iams.contracts.OperationsContracts.IncidentActionRequest req) {
        return sendAsync("POST", "/api/v1/incidents/" + id + "/actions", req,
                et.edu.dbu.iams.contracts.OperationsContracts.IncidentDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.OperationsContracts.MaintenanceListResponse> listMaintenanceTasks(String status) {
        String p = "/api/v1/maintenance-tasks" + (status != null && !status.isBlank() ? "?status=" + status : "");
        return sendAsync("GET", p, null, et.edu.dbu.iams.contracts.OperationsContracts.MaintenanceListResponse.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.OperationsContracts.MaintenanceTaskDto> createMaintenanceTask(
            et.edu.dbu.iams.contracts.OperationsContracts.CreateMaintenanceTaskRequest req) {
        return sendAsync("POST", "/api/v1/maintenance-tasks", req,
                et.edu.dbu.iams.contracts.OperationsContracts.MaintenanceTaskDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.OperationsContracts.MaintenanceTaskDto> actOnMaintenanceTask(
            long id, et.edu.dbu.iams.contracts.OperationsContracts.MaintenanceActionRequest req) {
        return sendAsync("POST", "/api/v1/maintenance-tasks/" + id + "/actions", req,
                et.edu.dbu.iams.contracts.OperationsContracts.MaintenanceTaskDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.OperationsContracts.DisposalListResponse> listDisposals(String status) {
        String p = "/api/v1/disposals" + (status != null && !status.isBlank() ? "?status=" + status : "");
        return sendAsync("GET", p, null, et.edu.dbu.iams.contracts.OperationsContracts.DisposalListResponse.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.OperationsContracts.DisposalRecordDto> proposeDisposal(
            et.edu.dbu.iams.contracts.OperationsContracts.CreateDisposalRequest req) {
        return sendAsync("POST", "/api/v1/disposals", req,
                et.edu.dbu.iams.contracts.OperationsContracts.DisposalRecordDto.class);
    }

    public CompletableFuture<et.edu.dbu.iams.contracts.OperationsContracts.DisposalRecordDto> actOnDisposal(
            long id, et.edu.dbu.iams.contracts.OperationsContracts.DisposalActionRequest req) {
        return sendAsync("POST", "/api/v1/disposals/" + id + "/actions", req,
                et.edu.dbu.iams.contracts.OperationsContracts.DisposalRecordDto.class);
    }

    // --- Reporting Dashboard ---

    public CompletableFuture<et.edu.dbu.iams.contracts.OperationsContracts.DashboardSummaryResponse> getDashboardSummary() {
        return sendAsync("GET", "/api/v1/reports/dashboard", null,
                et.edu.dbu.iams.contracts.OperationsContracts.DashboardSummaryResponse.class);
    }

    public CompletableFuture<String> sendRawAsync(String method, String relativePath, Object requestBody) {
        HttpRequest request = buildRequest(method, relativePath, null, requestBody);
        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .handle((resp, err) -> {
                    if (err != null) throw unwrapTransportFailure(err);
                    if (resp.statusCode() >= 200 && resp.statusCode() < 300) return resp.body();
                    String reqId = resp.headers().firstValue(TransportHeaders.REQUEST_ID).orElse(null);
                    throw buildErrorException(resp.statusCode(), resp.body(), reqId);
                });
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
