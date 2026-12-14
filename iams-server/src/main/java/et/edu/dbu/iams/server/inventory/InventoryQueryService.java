package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.IndividualAssetListResponse;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.QuantityStockBucketListResponse;
import et.edu.dbu.iams.contracts.StockLedgerListResponse;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;

import java.util.Map;
import java.util.Objects;

/**
 * Read-only M04 query service enforcing server-side RBAC, Central Pool isolation,
 * and deterministic pagination ({@code default 25}, {@code max 100}).
 */
public class InventoryQueryService {

    public static final int DEFAULT_PAGE_SIZE = 25;
    public static final int MAX_PAGE_SIZE = 100;

    private final TransactionManager transactionManager;
    private final IndividualAssetRepository individualAssetRepository;
    private final QuantityStockRepository quantityStockRepository;
    private final AuthorizationService authorizationService;

    public InventoryQueryService(
            TransactionManager transactionManager,
            IndividualAssetRepository individualAssetRepository,
            QuantityStockRepository quantityStockRepository,
            AuthorizationService authorizationService
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.individualAssetRepository = Objects.requireNonNull(
                individualAssetRepository, "individualAssetRepository must not be null");
        this.quantityStockRepository = Objects.requireNonNull(
                quantityStockRepository, "quantityStockRepository must not be null");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService must not be null");
    }

    public IndividualAssetListResponse listIndividualAssets(
            AuthenticatedPrincipal principal,
            IndividualAssetRepository.SearchCriteria criteria,
            Integer page,
            Integer size,
            String requestId
    ) {
        Objects.requireNonNull(criteria, "criteria must not be null");
        int resolvedPage = validatePage(page);
        int resolvedSize = validateSize(size);
        validateOptionalPositiveFilter(criteria.assetTypeId(), "assetTypeId");
        validateOptionalPositiveFilter(criteria.locationId(), "locationId");
        validateOptionalPositiveFilter(criteria.custodianUserId(), "custodianUserId");

        InventoryCollectionScope scope = authorizationService.authorizeInventoryCollectionQuery(
                principal,
                criteria.departmentId(),
                criteria.categoryId(),
                criteria.centralPoolOnly(),
                "INDIVIDUAL_ASSET",
                requestId
        );

        return transactionManager.executeInTransaction(connection ->
                individualAssetRepository.searchDtos(connection, scope, criteria, resolvedPage, resolvedSize));
    }

    public IndividualAssetDto getIndividualAsset(
            AuthenticatedPrincipal principal,
            long assetId,
            String requestId
    ) {
        if (principal == null) {
            authorizationService.authorizeInventoryRead(
                    null, null, null, null, "INDIVIDUAL_ASSET", String.valueOf(assetId), requestId);
        }
        if (assetId <= 0) {
            throw ApiException.validation("assetId must be positive.", Map.of("field", "assetId"));
        }

        IndividualAssetDto asset = transactionManager.executeInTransaction(connection ->
                individualAssetRepository.findDtoById(connection, assetId)
                        .orElseThrow(() -> ApiException.notFound("Individual asset not found.")));

        authorizationService.authorizeInventoryRead(
                principal,
                asset.responsibleDepartmentId(),
                asset.categoryId(),
                asset.individualCustodianUserId(),
                "INDIVIDUAL_ASSET",
                String.valueOf(assetId),
                requestId
        );
        return asset;
    }

    public QuantityStockBucketListResponse listStockBuckets(
            AuthenticatedPrincipal principal,
            QuantityStockRepository.BucketSearchCriteria criteria,
            Integer page,
            Integer size,
            String requestId
    ) {
        Objects.requireNonNull(criteria, "criteria must not be null");
        int resolvedPage = validatePage(page);
        int resolvedSize = validateSize(size);
        validateOptionalPositiveFilter(criteria.assetTypeId(), "assetTypeId");
        validateOptionalPositiveFilter(criteria.locationId(), "locationId");

        InventoryCollectionScope scope = authorizationService.authorizeInventoryCollectionQuery(
                principal,
                criteria.departmentId(),
                criteria.categoryId(),
                criteria.centralPoolOnly(),
                "QUANTITY_STOCK_BUCKET",
                requestId
        );

        return transactionManager.executeInTransaction(connection ->
                quantityStockRepository.searchBucketDtos(connection, scope, criteria, resolvedPage, resolvedSize));
    }

    public StockLedgerListResponse getBucketLedger(
            AuthenticatedPrincipal principal,
            long bucketId,
            StockMovementType movementTypeFilter,
            boolean sortAscending,
            Integer page,
            Integer size,
            String requestId
    ) {
        if (principal == null) {
            authorizationService.authorizeInventoryRead(
                    null, null, null, null, "QUANTITY_STOCK_BUCKET", String.valueOf(bucketId), requestId);
        }
        if (bucketId <= 0) {
            throw ApiException.validation("bucketId must be positive.", Map.of("field", "bucketId"));
        }
        int resolvedPage = validatePage(page);
        int resolvedSize = validateSize(size);

        QuantityStockBucketDto bucket = transactionManager.executeInTransaction(connection ->
                quantityStockRepository.findBucketDtoById(connection, bucketId)
                        .orElseThrow(() -> ApiException.notFound("Quantity stock bucket not found.")));

        authorizationService.authorizeInventoryRead(
                principal,
                bucket.responsibleDepartmentId(),
                bucket.categoryId(),
                null,
                "QUANTITY_STOCK_BUCKET",
                String.valueOf(bucketId),
                requestId
        );

        return transactionManager.executeInTransaction(connection ->
                quantityStockRepository.findLedgerByBucketId(
                        connection, bucket, movementTypeFilter, sortAscending, resolvedPage, resolvedSize));
    }

    private static int validatePage(Integer page) {
        if (page == null) {
            return 0;
        }
        if (page < 0) {
            throw ApiException.validation("page must be >= 0.", Map.of("field", "page"));
        }
        return page;
    }

    private static int validateSize(Integer size) {
        if (size == null) {
            return DEFAULT_PAGE_SIZE;
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.validation(
                    "size must be between 1 and " + MAX_PAGE_SIZE + ".",
                    Map.of("field", "size")
            );
        }
        return size;
    }

    private static void validateOptionalPositiveFilter(Long id, String field) {
        if (id != null && id <= 0) {
            throw ApiException.validation(field + " must be positive.", Map.of("field", field));
        }
    }
}
