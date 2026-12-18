package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.AssetMovementResultDto;
import et.edu.dbu.iams.contracts.AssignAssetCustodianRequest;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.InventoryMovementEventType;
import et.edu.dbu.iams.contracts.MoveAssetLocationRequest;
import et.edu.dbu.iams.contracts.MoveStockLocationRequest;
import et.edu.dbu.iams.contracts.MovementHistoryListResponse;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.PairedStockMovementResponse;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.contracts.StockReturnRequest;
import et.edu.dbu.iams.contracts.StockTransferRequest;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.catalogue.AssetTypeRecord;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
import et.edu.dbu.iams.server.inventory.IndividualAssetRepository;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Transactional M05 service handling location-only movements (assets and stock buckets),
 * individual custodian assignment/changes, direct paired quantity-stock transfers and returns,
 * and scoped {@code movement_and_custody_history} retrieval.
 */
public class InventoryMovementService {

    private final TransactionManager transactionManager;
    private final MovementHistoryRepository movementHistoryRepository;
    private final IndividualAssetRepository individualAssetRepository;
    private final QuantityStockRepository quantityStockRepository;
    private final InventoryAssetLifecycleGateway inventoryAssetLifecycleGateway;
    private final StockLedgerGateway stockLedgerGateway;
    private final UserRoleRepository userRoleRepository;
    private final UserMembershipRepository userMembershipRepository;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;
    private final M05ReadProjectionLoader projectionLoader;

    public InventoryMovementService(
            TransactionManager transactionManager,
            MovementHistoryRepository movementHistoryRepository,
            IndividualAssetRepository individualAssetRepository,
            QuantityStockRepository quantityStockRepository,
            InventoryAssetLifecycleGateway inventoryAssetLifecycleGateway,
            StockLedgerGateway stockLedgerGateway,
            UserRoleRepository userRoleRepository,
            UserMembershipRepository userMembershipRepository,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.movementHistoryRepository = Objects.requireNonNull(movementHistoryRepository, "movementHistoryRepository must not be null");
        this.individualAssetRepository = Objects.requireNonNull(individualAssetRepository, "individualAssetRepository must not be null");
        this.quantityStockRepository = Objects.requireNonNull(quantityStockRepository, "quantityStockRepository must not be null");
        this.inventoryAssetLifecycleGateway = Objects.requireNonNull(inventoryAssetLifecycleGateway, "inventoryAssetLifecycleGateway must not be null");
        this.stockLedgerGateway = Objects.requireNonNull(stockLedgerGateway, "stockLedgerGateway must not be null");
        this.userRoleRepository = Objects.requireNonNull(userRoleRepository, "userRoleRepository must not be null");
        this.userMembershipRepository = Objects.requireNonNull(userMembershipRepository, "userMembershipRepository must not be null");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.projectionLoader = new M05ReadProjectionLoader();
    }

    public AssetMovementResultDto moveAssetLocation(
            AuthenticatedPrincipal principal,
            long assetId,
            MoveAssetLocationRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_MOVEMENT_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "INDIVIDUAL_ASSET",
                String.valueOf(assetId),
                requestId
        );
        long validatedAssetId = M05ServiceSupport.requirePositiveId(assetId, "assetId");
        if (request == null) {
            throw ApiException.malformedJson("Asset location-move payload is required.");
        }
        long targetLocationId = M05ServiceSupport.requirePositiveId(request.targetLocationId(), "targetLocationId");
        String reason = M05ServiceSupport.normalizeOptionalReason(request.reason(), "reason", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                    inventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate(
                            conn,
                            new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                    List.of(principal.userId()),
                                    List.of(),
                                    List.of(),
                                    List.of(),
                                    List.of(),
                                    List.of(targetLocationId),
                                    List.of(),
                                    List.of(validatedAssetId)
                            )
                    );
            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            authorizationService.authorizeDualBoundaryMutation(
                    principal,
                    Permission.ASSET_MOVEMENT_MANAGE,
                    asset.responsibleDepartmentId(),
                    assetType.categoryId(),
                    asset.responsibleDepartmentId(),
                    SeparationOfDutiesContext.none(),
                    "INDIVIDUAL_ASSET",
                    String.valueOf(validatedAssetId),
                    requestId
            );

            if (asset.operationalState() == OperationalState.RETIRED) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Retired asset cannot be relocated.",
                        Map.of("assetId", validatedAssetId)
                );
            }
            if (asset.reviewerHoldActive()) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Assets under an active reviewer hold cannot undergo location-only moves.",
                        Map.of("assetId", validatedAssetId)
                );
            }
            if (!M05ServiceSupport.findOpenTransferAssetIdsForUpdate(conn, List.of(validatedAssetId)).isEmpty()) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Location-only moves are blocked while an interdepartmental transfer is open.",
                        Map.of("assetId", validatedAssetId)
                );
            }
            if (asset.locationId() == targetLocationId) {
                throw ApiException.validation(
                        "targetLocationId must differ from the asset's current location.",
                        Map.of("field", "targetLocationId", "locationId", targetLocationId)
                );
            }

            inventoryAssetLifecycleGateway.updateAssetState(
                    conn,
                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset.assetId(),
                            asset.operationalState(),
                            asset.condition(),
                            asset.allocationState(),
                            asset.reviewerHoldActive(),
                            asset.reviewerHoldReason(),
                            asset.responsibleDepartmentId(),
                            asset.individualCustodianUserId(),
                            targetLocationId,
                            asset.verificationState(),
                            asset.lastVerifiedAtUtc(),
                            null,
                            principal.userId(),
                            now
                    )
            );

            MovementHistoryRecord history = movementHistoryRepository.insert(
                    conn,
                    M05WorkflowEnums.InventoryMovementEventType.LOCATION_MOVE,
                    asset.assetId(),
                    null,
                    null,
                    asset.responsibleDepartmentId(),
                    asset.responsibleDepartmentId(),
                    asset.locationId(),
                    targetLocationId,
                    asset.individualCustodianUserId(),
                    asset.individualCustodianUserId(),
                    asset.allocationState(),
                    asset.allocationState(),
                    asset.condition(),
                    reason,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId,
                    now
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "ASSET_LOCATION_MOVED",
                    "INDIVIDUAL_ASSET",
                    String.valueOf(asset.assetId()),
                    Map.of("locationId", asset.locationId()),
                    Map.of("locationId", targetLocationId),
                    reason,
                    requestId
            );

            IndividualAssetDto assetDto = individualAssetRepository.findDtoById(conn, asset.assetId())
                    .orElseThrow(() -> ApiException.notFound("Updated individual asset disappeared."));
            return new AssetMovementResultDto(assetDto, projectionLoader.hydrateMovement(conn, history));
        });
    }

    public AssetMovementResultDto assignOrUpdateCustodian(
            AuthenticatedPrincipal principal,
            long assetId,
            AssignAssetCustodianRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.INDIVIDUAL_CUSTODY_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "INDIVIDUAL_ASSET",
                String.valueOf(assetId),
                requestId
        );
        long validatedAssetId = M05ServiceSupport.requirePositiveId(assetId, "assetId");
        if (request == null) {
            throw ApiException.malformedJson("Custodian update payload is required.");
        }
        Long targetCustodianUserId = M05ServiceSupport.validateOptionalPositiveId(
                request.custodianUserId(), "custodianUserId");
        String reason = M05ServiceSupport.normalizeOptionalReason(request.reason(), "reason", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            List<Long> targetCustodianLocks = targetCustodianUserId != null ? List.of(targetCustodianUserId) : List.of();
            InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                    inventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate(
                            conn,
                            new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                    List.of(principal.userId()),
                                    List.of(),
                                    targetCustodianLocks,
                                    List.of(),
                                    List.of(),
                                    List.of(),
                                    List.of(),
                                    List.of(validatedAssetId)
                            )
                    );
            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            authorizationService.authorizeDualBoundaryMutation(
                    principal,
                    Permission.INDIVIDUAL_CUSTODY_MANAGE,
                    asset.responsibleDepartmentId(),
                    assetType.categoryId(),
                    asset.responsibleDepartmentId(),
                    SeparationOfDutiesContext.none(),
                    "INDIVIDUAL_ASSET",
                    String.valueOf(validatedAssetId),
                    requestId
            );

            if (asset.responsibleDepartmentId() == null) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Unallocated Central Pool assets cannot be assigned an individual custodian.",
                        Map.of("assetId", validatedAssetId)
                );
            }
            if (asset.operationalState() == OperationalState.RETIRED) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Retired asset cannot change individual custodian.",
                        Map.of("assetId", validatedAssetId)
                );
            }
            if (!M05ServiceSupport.findOpenTransferAssetIdsForUpdate(conn, List.of(validatedAssetId)).isEmpty()) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Individual custodian cannot change while an interdepartmental transfer is open.",
                        Map.of("assetId", validatedAssetId)
                );
            }

            if (Objects.equals(asset.individualCustodianUserId(), targetCustodianUserId)) {
                IndividualAssetDto assetDto = individualAssetRepository.findDtoById(conn, asset.assetId())
                        .orElseThrow(() -> ApiException.notFound("Individual asset not found."));
                return new AssetMovementResultDto(assetDto, null);
            }

            if (targetCustodianUserId == null) {
                if (assetType.mandatoryCustodian()) {
                    throw new ApiException(
                            409,
                            ApiErrorCodes.CONFLICT,
                            "Individual custodian cannot be removed while allocated because mandatoryCustodian is enabled on this asset type.",
                            Map.of("assetId", validatedAssetId, "assetTypeId", assetType.assetTypeId())
                    );
                }
            } else {
                UserAccountRecord lockedCustodian = locked.users().get(targetCustodianUserId);
                M05ServiceSupport.requireEligibleCustodian(
                        conn,
                        lockedCustodian,
                        asset.responsibleDepartmentId(),
                        userRoleRepository,
                        userMembershipRepository,
                        "custodianUserId"
                );
            }

            inventoryAssetLifecycleGateway.updateAssetState(
                    conn,
                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset.assetId(),
                            asset.operationalState(),
                            asset.condition(),
                            asset.allocationState(),
                            asset.reviewerHoldActive(),
                            asset.reviewerHoldReason(),
                            asset.responsibleDepartmentId(),
                            targetCustodianUserId,
                            asset.locationId(),
                            asset.verificationState(),
                            asset.lastVerifiedAtUtc(),
                            null,
                            principal.userId(),
                            now
                    )
            );

            M05WorkflowEnums.InventoryMovementEventType eventType;
            String auditAction;
            if (targetCustodianUserId == null) {
                eventType = M05WorkflowEnums.InventoryMovementEventType.CUSTODIAN_REMOVED;
                auditAction = "ASSET_CUSTODIAN_REMOVED";
            } else if (asset.individualCustodianUserId() == null) {
                eventType = M05WorkflowEnums.InventoryMovementEventType.CUSTODIAN_ASSIGNED;
                auditAction = "ASSET_CUSTODIAN_ASSIGNED";
            } else {
                eventType = M05WorkflowEnums.InventoryMovementEventType.CUSTODIAN_CHANGED;
                auditAction = "ASSET_CUSTODIAN_CHANGED";
            }

            MovementHistoryRecord history = movementHistoryRepository.insert(
                    conn,
                    eventType,
                    asset.assetId(),
                    null,
                    null,
                    asset.responsibleDepartmentId(),
                    asset.responsibleDepartmentId(),
                    asset.locationId(),
                    asset.locationId(),
                    asset.individualCustodianUserId(),
                    targetCustodianUserId,
                    asset.allocationState(),
                    asset.allocationState(),
                    asset.condition(),
                    reason,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId,
                    now
            );

            Map<String, Object> beforeMap = asset.individualCustodianUserId() != null
                    ? Map.of("individualCustodianUserId", asset.individualCustodianUserId())
                    : Map.of();
            Map<String, Object> afterMap = targetCustodianUserId != null
                    ? Map.of("individualCustodianUserId", targetCustodianUserId)
                    : Map.of();
            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    auditAction,
                    "INDIVIDUAL_ASSET",
                    String.valueOf(asset.assetId()),
                    beforeMap,
                    afterMap,
                    reason,
                    requestId
            );

            IndividualAssetDto assetDto = individualAssetRepository.findDtoById(conn, asset.assetId())
                    .orElseThrow(() -> ApiException.notFound("Updated individual asset disappeared."));
            return new AssetMovementResultDto(assetDto, projectionLoader.hydrateMovement(conn, history));
        });
    }

    public PairedStockMovementResponse moveStockLocation(
            AuthenticatedPrincipal principal,
            long bucketId,
            MoveStockLocationRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ALLOCATION_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "QUANTITY_STOCK_BUCKET",
                String.valueOf(bucketId),
                requestId
        );
        long validatedBucketId = M05ServiceSupport.requirePositiveId(bucketId, "bucketId");
        if (request == null) {
            throw ApiException.malformedJson("Stock location-move payload is required.");
        }
        long targetLocationId = M05ServiceSupport.requirePositiveId(request.targetLocationId(), "targetLocationId");
        int quantity = M05ServiceSupport.requirePositiveInt(request.quantity(), "quantity");
        String reason = M05ServiceSupport.normalizeOptionalReason(request.reason(), "reason", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            var sourcePreRead = quantityStockRepository.findBucketRecordById(conn, validatedBucketId)
                    .orElseThrow(() -> ApiException.notFound("Quantity stock bucket not found."));
            StockLedgerGateway.PreparedPairedMovement prepared = stockLedgerGateway.preparePairedMovement(
                    conn,
                    new StockLedgerGateway.PreparePairedMovementCommand(
                            validatedBucketId,
                            targetLocationId,
                            sourcePreRead.responsibleDepartmentId(),
                            StockMovementType.TRANSFER,
                            quantity,
                            "STOCK_LOCATION_MOVE",
                            reason,
                            principal,
                            now
                    )
            );
            Long deptId = prepared.sourceBucket().responsibleDepartmentId();
            authorizationService.authorizeDualBoundaryMutation(
                    principal,
                    Permission.ALLOCATION_MANAGE,
                    deptId,
                    prepared.categoryId(),
                    deptId,
                    SeparationOfDutiesContext.none(),
                    "QUANTITY_STOCK_BUCKET",
                    String.valueOf(validatedBucketId),
                    requestId
            );

            StockLedgerGateway.PairedMovementResult ledgerResult = stockLedgerGateway.recordPreparedPairedMovement(
                    conn,
                    prepared,
                    null,
                    "QUANTITY_STOCK_BUCKET",
                    String.valueOf(validatedBucketId),
                    requestId
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "STOCK_LOCATION_MOVED",
                    "QUANTITY_STOCK_BUCKET",
                    String.valueOf(validatedBucketId),
                    Map.of("locationId", prepared.sourceBucket().locationId(), "quantity", quantity),
                    Map.of(
                            "destinationBucketId", prepared.destinationBucket().bucketId(),
                            "locationId", targetLocationId,
                            "quantity", quantity
                    ),
                    reason,
                    requestId
            );

            return buildPairedStockResponse(conn, prepared, ledgerResult);
        });
    }

    public PairedStockMovementResponse transferStock(
            AuthenticatedPrincipal principal,
            StockTransferRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ALLOCATION_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "QUANTITY_STOCK_BUCKET",
                "STOCK_TRANSFER",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Stock transfer payload is required.");
        }
        long sourceBucketId = M05ServiceSupport.requirePositiveId(request.sourceBucketId(), "sourceBucketId");
        long destDepartmentId = M05ServiceSupport.requirePositiveId(
                request.destinationDepartmentId(), "destinationDepartmentId");
        long destLocationId = M05ServiceSupport.requirePositiveId(
                request.destinationLocationId(), "destinationLocationId");
        int quantity = M05ServiceSupport.requirePositiveInt(request.quantity(), "quantity");
        String reason = M05ServiceSupport.normalizeOptionalReason(request.reason(), "reason", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            StockLedgerGateway.PreparedPairedMovement prepared = stockLedgerGateway.preparePairedMovement(
                    conn,
                    new StockLedgerGateway.PreparePairedMovementCommand(
                            sourceBucketId,
                            destLocationId,
                            destDepartmentId,
                            StockMovementType.TRANSFER,
                            quantity,
                            "STOCK_TRANSFER",
                            reason,
                            principal,
                            now
                    )
            );
            Long sourceDepartmentId = prepared.sourceBucket().responsibleDepartmentId();
            if (sourceDepartmentId == null) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Central Pool stock allocations must use /api/v1/inventory/stock-allocations.",
                        Map.of("sourceBucketId", sourceBucketId)
                );
            }
            if (sourceDepartmentId == destDepartmentId) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Interdepartmental stock transfers require distinct source and destination departments.",
                        Map.of("sourceBucketId", sourceBucketId, "departmentId", sourceDepartmentId)
                );
            }

            authorizationService.authorizeDualBoundaryMutation(
                    principal,
                    Permission.ALLOCATION_MANAGE,
                    sourceDepartmentId,
                    prepared.categoryId(),
                    destDepartmentId,
                    SeparationOfDutiesContext.none(),
                    "QUANTITY_STOCK_BUCKET",
                    String.valueOf(sourceBucketId),
                    requestId
            );

            StockLedgerGateway.PairedMovementResult ledgerResult = stockLedgerGateway.recordPreparedPairedMovement(
                    conn,
                    prepared,
                    null,
                    "QUANTITY_STOCK_BUCKET",
                    String.valueOf(sourceBucketId),
                    requestId
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "STOCK_TRANSFERRED",
                    "QUANTITY_STOCK_BUCKET",
                    String.valueOf(sourceBucketId),
                    Map.of("sourceDepartmentId", sourceDepartmentId, "quantity", quantity),
                    Map.of(
                            "destinationBucketId", prepared.destinationBucket().bucketId(),
                            "destinationDepartmentId", destDepartmentId,
                            "destinationLocationId", destLocationId,
                            "quantity", quantity
                    ),
                    reason,
                    requestId
            );

            return buildPairedStockResponse(conn, prepared, ledgerResult);
        });
    }

    public PairedStockMovementResponse returnStockToCentralPool(
            AuthenticatedPrincipal principal,
            StockReturnRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ALLOCATION_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "QUANTITY_STOCK_BUCKET",
                "STOCK_RETURN",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Stock return payload is required.");
        }
        long sourceBucketId = M05ServiceSupport.requirePositiveId(request.sourceBucketId(), "sourceBucketId");
        long centralPoolLocationId = M05ServiceSupport.requirePositiveId(
                request.centralPoolLocationId(), "centralPoolLocationId");
        int quantity = M05ServiceSupport.requirePositiveInt(request.quantity(), "quantity");
        String reason = M05ServiceSupport.normalizeOptionalReason(request.reason(), "reason", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            StockLedgerGateway.PreparedPairedMovement prepared = stockLedgerGateway.preparePairedMovement(
                    conn,
                    new StockLedgerGateway.PreparePairedMovementCommand(
                            sourceBucketId,
                            centralPoolLocationId,
                            null,
                            StockMovementType.RETURN,
                            quantity,
                            "STOCK_RETURN_CENTRAL_POOL",
                            reason,
                            principal,
                            now
                    )
            );
            Long sourceDepartmentId = prepared.sourceBucket().responsibleDepartmentId();
            if (sourceDepartmentId == null) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Source stock bucket is already held by the Central Institutional Pool.",
                        Map.of("sourceBucketId", sourceBucketId)
                );
            }

            authorizationService.authorizeDualBoundaryMutation(
                    principal,
                    Permission.ALLOCATION_MANAGE,
                    sourceDepartmentId,
                    prepared.categoryId(),
                    null,
                    SeparationOfDutiesContext.none(),
                    "QUANTITY_STOCK_BUCKET",
                    String.valueOf(sourceBucketId),
                    requestId
            );

            StockLedgerGateway.PairedMovementResult ledgerResult = stockLedgerGateway.recordPreparedPairedMovement(
                    conn,
                    prepared,
                    null,
                    "QUANTITY_STOCK_BUCKET",
                    String.valueOf(sourceBucketId),
                    requestId
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "STOCK_RETURNED",
                    "QUANTITY_STOCK_BUCKET",
                    String.valueOf(sourceBucketId),
                    Map.of("sourceDepartmentId", sourceDepartmentId, "quantity", quantity),
                    Map.of(
                            "destinationBucketId", prepared.destinationBucket().bucketId(),
                            "centralPoolLocationId", centralPoolLocationId,
                            "quantity", quantity
                    ),
                    reason,
                    requestId
            );

            return buildPairedStockResponse(conn, prepared, ledgerResult);
        });
    }

    public MovementHistoryListResponse listAssetMovements(
            AuthenticatedPrincipal principal,
            long assetId,
            Integer page,
            Integer size,
            String requestId
    ) {
        long validatedAssetId = M05ServiceSupport.requirePositiveId(assetId, "assetId");
        int normalizedPage = M05ServiceSupport.normalizePage(page);
        int normalizedSize = M05ServiceSupport.normalizeSize(size);
        authorizationService.requireAuthorized(
                principal,
                Permission.ALLOCATION_READ,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "MOVEMENT_HISTORY",
                String.valueOf(validatedAssetId),
                requestId
        );

        return transactionManager.executeInTransaction(conn -> {
            IndividualAssetRecord asset = individualAssetRepository.findById(conn, validatedAssetId)
                    .orElseThrow(() -> ApiException.notFound("Individual asset not found."));
            Long categoryId = projectionLoader.loadAssetCategoryId(conn, validatedAssetId);
            authorizationService.authorizeInventoryRead(
                    principal,
                    asset.responsibleDepartmentId(),
                    categoryId,
                    asset.individualCustodianUserId(),
                    "INDIVIDUAL_ASSET",
                    String.valueOf(validatedAssetId),
                    requestId
            );
            long totalElements = projectionLoader.countMovementsByAssetId(conn, validatedAssetId);
            long offset = (long) normalizedPage * (long) normalizedSize;
            List<MovementHistoryRecord> rows = movementHistoryRepository.listByAssetId(
                    conn, validatedAssetId, offset, normalizedSize);
            return new MovementHistoryListResponse(
                    projectionLoader.hydrateMovements(conn, rows),
                    normalizedPage,
                    normalizedSize,
                    totalElements,
                    M05ServiceSupport.computeTotalPages(totalElements, normalizedSize)
            );
        });
    }

    public MovementHistoryListResponse searchMovements(
            AuthenticatedPrincipal principal,
            Long assetId,
            InventoryMovementEventType eventType,
            Long custodianUserId,
            Integer page,
            Integer size,
            String requestId
    ) {
        Long validatedAssetId = M05ServiceSupport.validateOptionalPositiveId(assetId, "assetId");
        Long validatedCustodianId = M05ServiceSupport.validateOptionalPositiveId(custodianUserId, "custodianUserId");
        int normalizedPage = M05ServiceSupport.normalizePage(page);
        int normalizedSize = M05ServiceSupport.normalizeSize(size);
        M05WorkflowEnums.InventoryMovementEventType internalEventType = M05ServiceSupport.toInternal(eventType);

        InventoryCollectionScope scope = authorizationService.authorizeInventoryCollectionQuery(
                principal,
                null,
                null,
                false,
                "MOVEMENT_HISTORY",
                requestId
        );

        return transactionManager.executeInTransaction(conn -> {
            long totalElements = projectionLoader.countMovements(
                    conn, scope, validatedAssetId, internalEventType, validatedCustodianId);
            long offset = (long) normalizedPage * (long) normalizedSize;
            List<MovementHistoryRecord> rows = movementHistoryRepository.searchHistory(
                    conn, scope, validatedAssetId, internalEventType, validatedCustodianId, offset, normalizedSize);
            return new MovementHistoryListResponse(
                    projectionLoader.hydrateMovements(conn, rows),
                    normalizedPage,
                    normalizedSize,
                    totalElements,
                    M05ServiceSupport.computeTotalPages(totalElements, normalizedSize)
            );
        });
    }

    private PairedStockMovementResponse buildPairedStockResponse(
            java.sql.Connection conn,
            StockLedgerGateway.PreparedPairedMovement prepared,
            StockLedgerGateway.PairedMovementResult ledgerResult
    ) {
        QuantityStockBucketDto sourceDto = quantityStockRepository
                .findBucketDtoById(conn, prepared.sourceBucket().bucketId())
                .orElseThrow(() -> ApiException.notFound("Source quantity stock bucket not found."));
        QuantityStockBucketDto destDto = quantityStockRepository
                .findBucketDtoById(conn, prepared.destinationBucket().bucketId())
                .orElseThrow(() -> ApiException.notFound("Destination quantity stock bucket not found."));
        return new PairedStockMovementResponse(
                prepared.destinationCreated(),
                sourceDto,
                destDto,
                ledgerResult.sourceEntry(),
                ledgerResult.destinationEntry()
        );
    }
}
