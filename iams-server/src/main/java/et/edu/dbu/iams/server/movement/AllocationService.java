package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.AllocateIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.AllocateIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.AllocateStockRequest;
import et.edu.dbu.iams.contracts.AllocateStockResponse;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.BulkAllocationBatchDetailDto;
import et.edu.dbu.iams.contracts.BulkAllocationBatchListResponse;
import et.edu.dbu.iams.contracts.BulkAllocationBatchSummaryDto;
import et.edu.dbu.iams.contracts.BulkBatchKind;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.PairedStockMovementResponse;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockMovementType;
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
import et.edu.dbu.iams.server.inventory.InventoryRegistrationService;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Transactional M05 service handling Central Institutional Pool allocations for
 * individually tracked assets ({@code /api/v1/inventory/allocations}) and strictly
 * separate quantity-tracked stock ({@code /api/v1/inventory/stock-allocations}).
 */
public class AllocationService {

    private final TransactionManager transactionManager;
    private final M05CodeSequenceRepository codeSequenceRepository;
    private final BulkAllocationRepository bulkAllocationRepository;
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
    private final ZoneId institutionalTimezone;
    private final M05ReadProjectionLoader projectionLoader;

    public AllocationService(
            TransactionManager transactionManager,
            M05CodeSequenceRepository codeSequenceRepository,
            BulkAllocationRepository bulkAllocationRepository,
            MovementHistoryRepository movementHistoryRepository,
            IndividualAssetRepository individualAssetRepository,
            QuantityStockRepository quantityStockRepository,
            InventoryAssetLifecycleGateway inventoryAssetLifecycleGateway,
            StockLedgerGateway stockLedgerGateway,
            UserRoleRepository userRoleRepository,
            UserMembershipRepository userMembershipRepository,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock,
            ZoneId institutionalTimezone
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.codeSequenceRepository = Objects.requireNonNull(codeSequenceRepository, "codeSequenceRepository must not be null");
        this.bulkAllocationRepository = Objects.requireNonNull(bulkAllocationRepository, "bulkAllocationRepository must not be null");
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
        this.institutionalTimezone = Objects.requireNonNull(institutionalTimezone, "institutionalTimezone must not be null");
        this.projectionLoader = new M05ReadProjectionLoader();
    }

    public AllocateIndividualAssetsResponse allocateIndividualAssets(
            AuthenticatedPrincipal principal,
            AllocateIndividualAssetsRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ALLOCATION_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "BULK_ALLOCATION_BATCH",
                "ALLOCATE",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Individual allocation payload is required.");
        }

        String requestedBatchCode = M05ServiceSupport.normalizeOptionalBatchCode(request.batchCode());
        long targetDepartmentId = M05ServiceSupport.requirePositiveId(request.targetDepartmentId(), "targetDepartmentId");
        long targetLocationId = M05ServiceSupport.requirePositiveId(request.targetLocationId(), "targetLocationId");
        Long targetCustodianUserId = M05ServiceSupport.validateOptionalPositiveId(
                request.targetCustodianUserId(), "targetCustodianUserId");
        String reason = M05ServiceSupport.normalizeOptionalReason(request.reason(), "reason", 500);

        List<Long> rawAssetIds = request.assetIds();
        if (rawAssetIds == null || rawAssetIds.isEmpty()) {
            throw ApiException.validation("At least one assetId is required.", Map.of("field", "assetIds"));
        }
        if (rawAssetIds.size() > InventoryRegistrationService.MAX_INDIVIDUAL_BATCH_SIZE) {
            throw ApiException.validation(
                    "Batch size exceeds maximum of " + InventoryRegistrationService.MAX_INDIVIDUAL_BATCH_SIZE + " assets.",
                    Map.of("field", "assetIds")
            );
        }

        Set<Long> seenIds = new LinkedHashSet<>();
        List<Long> duplicateIds = new ArrayList<>();
        for (int i = 0; i < rawAssetIds.size(); i++) {
            long assetId = M05ServiceSupport.requirePositiveId(rawAssetIds.get(i), "assetIds[" + i + "]");
            if (!seenIds.add(assetId)) {
                duplicateIds.add(assetId);
            }
        }
        if (!duplicateIds.isEmpty()) {
            throw ApiException.validation(
                    "Duplicate assetId entries are not allowed in a single allocation batch.",
                    Map.of("field", "assetIds", "duplicateAssetIds", List.copyOf(duplicateIds))
            );
        }

        Instant now = clock.instant();
        int seqYear = M05ServiceSupport.currentInstitutionalYear(clock, institutionalTimezone);

        return transactionManager.executeInTransaction(conn -> {
            List<Long> custodianLockIds = targetCustodianUserId != null ? List.of(targetCustodianUserId) : List.of();
            InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                    inventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate(
                            conn,
                            new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                    List.of(principal.userId()),
                                    List.of(),
                                    custodianLockIds,
                                    List.of(),
                                    List.of(),
                                    List.of(targetLocationId),
                                    List.of(targetDepartmentId),
                                    rawAssetIds
                            )
                    );

            // Enforce OD-M05-01 dual-boundary scope against every distinct locked category + target department
            for (Long categoryId : locked.categories().keySet()) {
                authorizationService.authorizeDualBoundaryMutation(
                        principal,
                        Permission.ALLOCATION_MANAGE,
                        null,
                        categoryId,
                        targetDepartmentId,
                        SeparationOfDutiesContext.none(),
                        "BULK_ALLOCATION_BATCH",
                        requestedBatchCode != null ? requestedBatchCode : "CREATE",
                        requestId
                );
            }

            for (AssetTypeRecord assetType : locked.assetTypes().values()) {
                if (assetType.mandatoryCustodian() && targetCustodianUserId == null) {
                    throw ApiException.validation(
                            "targetCustodianUserId is required for asset type " + assetType.name() + ".",
                            Map.of("field", "targetCustodianUserId", "assetTypeId", assetType.assetTypeId())
                    );
                }
            }

            if (targetCustodianUserId != null) {
                UserAccountRecord lockedCustodian = locked.users().get(targetCustodianUserId);
                M05ServiceSupport.requireEligibleCustodian(
                        conn,
                        lockedCustodian,
                        targetDepartmentId,
                        userRoleRepository,
                        userMembershipRepository,
                        "targetCustodianUserId"
                );
            }

            Set<Long> openTransferAssetIds = M05ServiceSupport.findOpenTransferAssetIdsForUpdate(conn, rawAssetIds);
            Map<Long, IndividualAssetRecord> assetsById = new LinkedHashMap<>();
            for (IndividualAssetRecord a : locked.assets()) {
                assetsById.put(a.assetId(), a);
            }

            List<String> offendingAssetTags = new ArrayList<>();
            for (Long assetId : rawAssetIds) {
                IndividualAssetRecord asset = assetsById.get(assetId);
                AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());
                if (!isEligibleForCentralPoolAllocation(asset, assetType, openTransferAssetIds)) {
                    offendingAssetTags.add(asset.assetTag());
                }
            }
            if (!offendingAssetTags.isEmpty()) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "One or more assets are not eligible for Central Pool allocation.",
                        Map.of(
                                "offendingAssetTags", List.copyOf(offendingAssetTags),
                                "offendingAssetCount", offendingAssetTags.size()
                        )
                );
            }

            String batchCode = requestedBatchCode != null
                    ? requestedBatchCode
                    : codeSequenceRepository.nextBatchCode(conn, seqYear);

            BulkAllocationRecord batch = bulkAllocationRepository.insertBatch(
                    conn,
                    batchCode,
                    M05WorkflowEnums.BulkBatchKind.INDIVIDUAL_ASSETS,
                    targetDepartmentId,
                    targetLocationId,
                    targetCustodianUserId,
                    rawAssetIds.size(),
                    rawAssetIds.size(),
                    reason,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId,
                    now
            );

            List<BulkAllocationRepository.NewBatchItem> batchItems = new ArrayList<>(rawAssetIds.size());
            for (int i = 0; i < rawAssetIds.size(); i++) {
                IndividualAssetRecord asset = assetsById.get(rawAssetIds.get(i));
                batchItems.add(new BulkAllocationRepository.NewBatchItem(
                        i,
                        asset.assetId(),
                        asset.locationId(),
                        targetLocationId,
                        targetCustodianUserId
                ));
            }
            bulkAllocationRepository.insertItems(conn, batch.batchId(), batchItems);

            M05WorkflowEnums.InventoryMovementEventType movementEventType = rawAssetIds.size() == 1
                    ? M05WorkflowEnums.InventoryMovementEventType.CENTRAL_POOL_ALLOCATION
                    : M05WorkflowEnums.InventoryMovementEventType.BULK_ALLOCATION;

            List<IndividualAssetDto> allocatedDtos = new ArrayList<>(rawAssetIds.size());
            for (Long assetId : rawAssetIds) {
                IndividualAssetRecord existing = assetsById.get(assetId);
                inventoryAssetLifecycleGateway.updateAssetState(
                        conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                existing.assetId(),
                                existing.operationalState(),
                                existing.condition(),
                                AllocationState.ALLOCATED,
                                false,
                                null,
                                targetDepartmentId,
                                targetCustodianUserId,
                                targetLocationId,
                                existing.verificationState(),
                                existing.lastVerifiedAtUtc(),
                                null,
                                principal.userId(),
                                now
                        )
                );

                movementHistoryRepository.insert(
                        conn,
                        movementEventType,
                        existing.assetId(),
                        batch.batchId(),
                        null,
                        null,
                        targetDepartmentId,
                        existing.locationId(),
                        targetLocationId,
                        null,
                        targetCustodianUserId,
                        existing.allocationState(),
                        AllocationState.ALLOCATED,
                        existing.condition(),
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
                        "ASSET_ALLOCATED_FROM_CENTRAL_POOL",
                        "INDIVIDUAL_ASSET",
                        String.valueOf(existing.assetId()),
                        Map.of(
                                "allocationState", existing.allocationState().name(),
                                "locationId", existing.locationId()
                        ),
                        Map.of(
                                "allocationState", AllocationState.ALLOCATED.name(),
                                "responsibleDepartmentId", targetDepartmentId,
                                "locationId", targetLocationId,
                                "batchId", batch.batchId(),
                                "batchCode", batch.batchCode()
                        ),
                        reason,
                        requestId
                );

                IndividualAssetDto updatedDto = individualAssetRepository.findDtoById(conn, existing.assetId())
                        .orElseThrow(() -> ApiException.notFound("Allocated asset not found after update."));
                allocatedDtos.add(updatedDto);
            }

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "BULK_ALLOCATION_BATCH_COMPLETED",
                    "BULK_ALLOCATION_BATCH",
                    String.valueOf(batch.batchId()),
                    null,
                    Map.of(
                            "batchCode", batch.batchCode(),
                            "batchKind", M05WorkflowEnums.BulkBatchKind.INDIVIDUAL_ASSETS.name(),
                            "targetDepartmentId", targetDepartmentId,
                            "targetLocationId", targetLocationId,
                            "itemCount", rawAssetIds.size()
                    ),
                    reason,
                    requestId
            );

            BulkAllocationBatchSummaryDto batchSummary = projectionLoader.hydrateBatchSummary(conn, batch);
            return new AllocateIndividualAssetsResponse(batchSummary, allocatedDtos);
        });
    }

    public AllocateStockResponse allocateQuantityStock(
            AuthenticatedPrincipal principal,
            AllocateStockRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ALLOCATION_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "BULK_ALLOCATION_BATCH",
                "ALLOCATE_STOCK",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Stock allocation payload is required.");
        }

        String requestedBatchCode = M05ServiceSupport.normalizeOptionalBatchCode(request.batchCode());
        long sourceBucketId = M05ServiceSupport.requirePositiveId(request.sourceBucketId(), "sourceBucketId");
        long targetDepartmentId = M05ServiceSupport.requirePositiveId(request.targetDepartmentId(), "targetDepartmentId");
        long targetLocationId = M05ServiceSupport.requirePositiveId(request.targetLocationId(), "targetLocationId");
        int quantity = M05ServiceSupport.requirePositiveInt(request.quantity(), "quantity");
        String reason = M05ServiceSupport.normalizeOptionalReason(request.reason(), "reason", 500);

        Instant now = clock.instant();
        int seqYear = M05ServiceSupport.currentInstitutionalYear(clock, institutionalTimezone);

        return transactionManager.executeInTransaction(conn -> {
            // Split-phase Step 1: Prepare and lock parent + bucket dependencies (Level 2..12)
            StockLedgerGateway.PreparedPairedMovement prepared = stockLedgerGateway.preparePairedMovement(
                    conn,
                    new StockLedgerGateway.PreparePairedMovementCommand(
                            sourceBucketId,
                            targetLocationId,
                            targetDepartmentId,
                            StockMovementType.ALLOCATION,
                            quantity,
                            "CENTRAL_POOL_ALLOCATION",
                            reason,
                            principal,
                            now
                    )
            );

            if (prepared.sourceBucket().responsibleDepartmentId() != null) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Quantity stock allocation requires a Central Institutional Pool source bucket.",
                        Map.of(
                                "sourceBucketId", sourceBucketId,
                                "responsibleDepartmentId", prepared.sourceBucket().responsibleDepartmentId()
                        )
                );
            }

            authorizationService.authorizeDualBoundaryMutation(
                    principal,
                    Permission.ALLOCATION_MANAGE,
                    null,
                    prepared.categoryId(),
                    targetDepartmentId,
                    SeparationOfDutiesContext.none(),
                    "BULK_ALLOCATION_BATCH",
                    requestedBatchCode != null ? requestedBatchCode : String.valueOf(sourceBucketId),
                    requestId
            );

            // Split-phase Step 2: Sequence + Batch header insert (Level 14) BEFORE ledger insert (fk_qsl_bulk_batch)
            String batchCode = requestedBatchCode != null
                    ? requestedBatchCode
                    : codeSequenceRepository.nextBatchCode(conn, seqYear);
            BulkAllocationRecord batch = bulkAllocationRepository.insertBatch(
                    conn,
                    batchCode,
                    M05WorkflowEnums.BulkBatchKind.QUANTITY_STOCK,
                    targetDepartmentId,
                    targetLocationId,
                    null,
                    1,
                    quantity,
                    reason,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId,
                    now
            );

            // Split-phase Step 3: Record paired ledger movement referencing batchId (Level 15)
            StockLedgerGateway.PairedMovementResult movementResult = stockLedgerGateway.recordPreparedPairedMovement(
                    conn,
                    prepared,
                    batch.batchId(),
                    "BULK_ALLOCATION_BATCH",
                    batch.batchCode(),
                    requestId
            );

            // Split-phase Step 4: Business audit on same outer transaction connection (Level 17)
            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "STOCK_ALLOCATED_FROM_CENTRAL_POOL",
                    "BULK_ALLOCATION_BATCH",
                    String.valueOf(batch.batchId()),
                    Map.of("sourceBucketId", sourceBucketId, "quantity", quantity),
                    Map.of(
                            "batchCode", batch.batchCode(),
                            "destinationBucketId", prepared.destinationBucket().bucketId(),
                            "targetDepartmentId", targetDepartmentId,
                            "targetLocationId", targetLocationId,
                            "quantity", quantity
                    ),
                    reason,
                    requestId
            );

            QuantityStockBucketDto sourceDto = quantityStockRepository.findBucketDtoById(conn, sourceBucketId)
                    .orElseThrow(() -> ApiException.notFound("Source quantity stock bucket not found."));
            QuantityStockBucketDto destDto = quantityStockRepository
                    .findBucketDtoById(conn, prepared.destinationBucket().bucketId())
                    .orElseThrow(() -> ApiException.notFound("Destination quantity stock bucket not found."));

            BulkAllocationBatchSummaryDto summary = projectionLoader.hydrateBatchSummary(conn, batch);
            PairedStockMovementResponse pairedResponse = new PairedStockMovementResponse(
                    prepared.destinationCreated(),
                    sourceDto,
                    destDto,
                    movementResult.sourceEntry(),
                    movementResult.destinationEntry()
            );
            return new AllocateStockResponse(summary, pairedResponse);
        });
    }

    public BulkAllocationBatchListResponse listBatches(
            AuthenticatedPrincipal principal,
            Long targetDepartmentId,
            BulkBatchKind batchKind,
            Integer page,
            Integer size,
            String requestId
    ) {
        Long validatedDept = M05ServiceSupport.validateOptionalPositiveId(targetDepartmentId, "targetDepartmentId");
        int normalizedPage = M05ServiceSupport.normalizePage(page);
        int normalizedSize = M05ServiceSupport.normalizeSize(size);
        M05WorkflowEnums.BulkBatchKind internalKind = M05ServiceSupport.toInternal(batchKind);

        InventoryCollectionScope scope = authorizationService.authorizeInventoryCollectionQuery(
                principal,
                validatedDept,
                null,
                false,
                "BULK_ALLOCATION_BATCH",
                requestId
        );

        return transactionManager.executeInTransaction(conn -> {
            long offset = (long) normalizedPage * (long) normalizedSize;
            long totalElements = projectionLoader.countBatches(conn, scope, validatedDept, internalKind);
            List<BulkAllocationRecord> rows = bulkAllocationRepository.listBatches(
                    conn, scope, validatedDept, internalKind, offset, normalizedSize);
            List<BulkAllocationBatchSummaryDto> summaries = projectionLoader.hydrateBatchSummaries(conn, rows);
            return new BulkAllocationBatchListResponse(
                    summaries,
                    normalizedPage,
                    normalizedSize,
                    totalElements,
                    M05ServiceSupport.computeTotalPages(totalElements, normalizedSize)
            );
        });
    }

    public BulkAllocationBatchDetailDto getBatchDetail(
            AuthenticatedPrincipal principal,
            long batchId,
            String requestId
    ) {
        long validatedBatchId = M05ServiceSupport.requirePositiveId(batchId, "batchId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ALLOCATION_READ,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "BULK_ALLOCATION_BATCH",
                String.valueOf(validatedBatchId),
                requestId
        );

        return transactionManager.executeInTransaction(conn -> {
            BulkAllocationRecord batch = bulkAllocationRepository.findBatchById(conn, validatedBatchId)
                    .orElseThrow(() -> ApiException.notFound("Bulk allocation batch not found."));

            Set<Long> categoryIds = projectionLoader.loadBatchAssetCategoryIds(conn, validatedBatchId, batch);
            if (categoryIds.isEmpty()) {
                authorizationService.authorizeInventoryRead(
                        principal,
                        batch.targetDepartmentId(),
                        null,
                        batch.targetCustodianUserId(),
                        "BULK_ALLOCATION_BATCH",
                        String.valueOf(validatedBatchId),
                        requestId
                );
            } else {
                for (Long categoryId : categoryIds) {
                    authorizationService.authorizeInventoryRead(
                            principal,
                            batch.targetDepartmentId(),
                            categoryId,
                            batch.targetCustodianUserId(),
                            "BULK_ALLOCATION_BATCH",
                            String.valueOf(validatedBatchId),
                            requestId
                    );
                }
            }

            List<BulkAllocationItemRecord> items = batch.batchKind() == M05WorkflowEnums.BulkBatchKind.INDIVIDUAL_ASSETS
                    ? bulkAllocationRepository.findItemsByBatchId(conn, validatedBatchId)
                    : List.of();
            List<StockLedgerEntryDto> ledgerEntries = batch.batchKind() == M05WorkflowEnums.BulkBatchKind.QUANTITY_STOCK
                    ? projectionLoader.findLedgerEntriesForBatch(conn, validatedBatchId)
                    : List.of();
            return projectionLoader.hydrateBatchDetail(conn, batch, items, ledgerEntries);
        });
    }

    private static boolean isEligibleForCentralPoolAllocation(
            IndividualAssetRecord asset,
            AssetTypeRecord assetType,
            Set<Long> openTransferAssetIds
    ) {
        if (asset == null || assetType == null) {
            return false;
        }
        return assetType.inventoryMode() == InventoryMode.INDIVIDUALLY_TRACKED
                && asset.operationalState() == OperationalState.IN_SERVICE
                && asset.allocationState() == AllocationState.UNALLOCATED
                && asset.responsibleDepartmentId() == null
                && !asset.reviewerHoldActive()
                && (asset.condition() == AssetCondition.NEW
                || asset.condition() == AssetCondition.GOOD
                || asset.condition() == AssetCondition.FAIR)
                && !openTransferAssetIds.contains(asset.assetId());
    }
}
