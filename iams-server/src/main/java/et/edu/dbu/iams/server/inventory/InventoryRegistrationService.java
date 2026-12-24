package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RecordStockReceiptResponse;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetItemRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.server.acquisition.AcquisitionLineRecord;
import et.edu.dbu.iams.server.acquisition.AcquisitionRecord;
import et.edu.dbu.iams.server.acquisition.AcquisitionRepository;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.catalogue.AssetTypeRecord;
import et.edu.dbu.iams.server.catalogue.AssetTypeRepository;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.AcquisitionLineProvenance;
import et.edu.dbu.iams.server.integration.AcquisitionRegistrationConsumptionResult;
import et.edu.dbu.iams.server.integration.AcquisitionRegistrationGateway;
import et.edu.dbu.iams.server.organization.LocationRecord;
import et.edu.dbu.iams.server.organization.LocationRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Transactional M04 registration service handling individual asset batch registration and
 * quantity stock {@code RECEIPT} movements into the Central Institutional Pool.
 *
 * <p>Strictly enforces the canonical Global Lock Hierarchy:
 * {@code asset_type -> acquisition -> acquisition_line -> location (ASC) -> quantity_stock_bucket (ASC) ->
 * individual_asset -> quantity_stock_ledger -> M03/M04 audit_log}, committing or rolling back
 * M03 and M04 state and audit events atomically inside a single {@link TransactionManager} transaction.
 */
public class InventoryRegistrationService {

    public static final int MAX_INDIVIDUAL_BATCH_SIZE = 10_000;
    public static final int MAX_RECEIPT_QUANTITY_DELTA = 1_000_000;

    private final TransactionManager transactionManager;
    private final AcquisitionRepository acquisitionRepository;
    private final LocationRepository locationRepository;
    private final IndividualAssetRepository individualAssetRepository;
    private final QuantityStockRepository quantityStockRepository;
    private final AcquisitionRegistrationGateway acquisitionRegistrationGateway;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;
    private final AssetTypeRepository assetTypeRepository;
    private final AssetTagSequenceRepository assetTagSequenceRepository;
    private final String institutionPrefix;

    public InventoryRegistrationService(
            TransactionManager transactionManager,
            AcquisitionRepository acquisitionRepository,
            LocationRepository locationRepository,
            IndividualAssetRepository individualAssetRepository,
            QuantityStockRepository quantityStockRepository,
            AcquisitionRegistrationGateway acquisitionRegistrationGateway,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this(transactionManager, acquisitionRepository, locationRepository,
                individualAssetRepository, quantityStockRepository,
                acquisitionRegistrationGateway, authorizationService, auditWriter, clock,
                new AssetTypeRepository(), new AssetTagSequenceRepository(),
                AssetTagNormalizer.DEFAULT_INSTITUTION_PREFIX);
    }

    public InventoryRegistrationService(
            TransactionManager transactionManager,
            AcquisitionRepository acquisitionRepository,
            LocationRepository locationRepository,
            IndividualAssetRepository individualAssetRepository,
            QuantityStockRepository quantityStockRepository,
            AcquisitionRegistrationGateway acquisitionRegistrationGateway,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock,
            AssetTypeRepository assetTypeRepository,
            AssetTagSequenceRepository assetTagSequenceRepository,
            String institutionPrefix
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.acquisitionRepository = Objects.requireNonNull(acquisitionRepository, "acquisitionRepository must not be null");
        this.locationRepository = Objects.requireNonNull(locationRepository, "locationRepository must not be null");
        this.individualAssetRepository = Objects.requireNonNull(
                individualAssetRepository, "individualAssetRepository must not be null");
        this.quantityStockRepository = Objects.requireNonNull(
                quantityStockRepository, "quantityStockRepository must not be null");
        this.acquisitionRegistrationGateway = Objects.requireNonNull(
                acquisitionRegistrationGateway, "acquisitionRegistrationGateway must not be null");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.assetTypeRepository = Objects.requireNonNull(assetTypeRepository, "assetTypeRepository must not be null");
        this.assetTagSequenceRepository = Objects.requireNonNull(
                assetTagSequenceRepository, "assetTagSequenceRepository must not be null");
        this.institutionPrefix = AssetTagNormalizer.resolveInstitutionPrefix(institutionPrefix);
    }

    public RegisterIndividualAssetsResponse registerIndividualAssets(
            AuthenticatedPrincipal principal,
            RegisterIndividualAssetsRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "INDIVIDUAL_ASSET",
                "REGISTER",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Individual asset registration payload is required.");
        }
        validatePositiveId(request.acquisitionId(), "acquisitionId");
        validatePositiveId(request.acquisitionLineId(), "acquisitionLineId");
        validatePositiveId(request.assetTypeId(), "assetTypeId");

        List<RegisterIndividualAssetItemRequest> rawItems = request.items();
        if (rawItems == null || rawItems.isEmpty()) {
            throw ApiException.validation("At least one asset item is required.", Map.of("field", "items"));
        }
        if (rawItems.size() > MAX_INDIVIDUAL_BATCH_SIZE) {
            throw ApiException.validation(
                    "Batch size exceeds maximum of " + MAX_INDIVIDUAL_BATCH_SIZE + " items.",
                    Map.of("field", "items")
            );
        }

        List<NormalizedItem> normalizedItems = new ArrayList<>(rawItems.size());
        Set<String> seenCanonicalTags = new HashSet<>();
        Set<Long> sortedDistinctLocations = new TreeSet<>();

        for (int i = 0; i < rawItems.size(); i++) {
            RegisterIndividualAssetItemRequest item = rawItems.get(i);
            if (item == null) {
                throw ApiException.validation("Registration item must not be null.", Map.of("itemIndex", i));
            }
            if (item.isDerivedAvailabilityPresent()) {
                throw ApiException.validation(
                        "derivedAvailability is server-computed and cannot be manually supplied.",
                        Map.of("field", "derivedAvailability", "itemIndex", i)
                );
            }
            validatePositiveId(item.locationId(), "items[" + i + "].locationId");

            String rawTag = item.assetTag();
            String displayTag = null;
            String canonicalTag = null;
            boolean autoGenerated = (rawTag == null || rawTag.isBlank());
            if (!autoGenerated) {
                AssetTagNormalizer.NormalizedAssetTag normalizedTag = AssetTagNormalizer.normalize(rawTag);
                if (!seenCanonicalTags.add(normalizedTag.canonicalTag())) {
                    throw new ApiException(
                            409,
                            ApiErrorCodes.CONFLICT,
                            "Duplicate assetTag in registration batch: " + normalizedTag.displayTag(),
                            Map.of("offendingAssetTag", normalizedTag.displayTag(), "itemIndex", i)
                    );
                }
                displayTag = normalizedTag.displayTag();
                canonicalTag = normalizedTag.canonicalTag();
            }

            String serialNumber = normalizeOptionalSerialNumber(item.serialNumber(), i);
            AssetCondition condition = item.condition() != null ? item.condition() : AssetCondition.NEW;

            sortedDistinctLocations.add(item.locationId());
            normalizedItems.add(new NormalizedItem(
                    displayTag,
                    canonicalTag,
                    serialNumber,
                    item.locationId(),
                    condition,
                    autoGenerated
            ));
        }

        AcquisitionLineRecord preLine = transactionManager.executeInTransaction(connection ->
                acquisitionRepository.findLineById(connection, request.acquisitionLineId())
                        .orElseThrow(() -> ApiException.notFound("Acquisition line not found.")));

        authorizationService.authorizeCentralPoolIntake(
                principal,
                preLine.categoryId(),
                "ACQUISITION_LINE",
                String.valueOf(request.acquisitionLineId()),
                requestId
        );

        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            // Canonical levels 4 -> 6 -> 7: asset_type -> acquisition -> acquisition_line
            AcquisitionRegistrationConsumptionResult consumption =
                    acquisitionRegistrationGateway.lockAndConsumeRegistrableQuantity(
                            connection,
                            request.acquisitionLineId(),
                            InventoryMode.INDIVIDUALLY_TRACKED,
                            normalizedItems.size(),
                            principal,
                            requestId
                    );

            AcquisitionLineProvenance provenance = consumption.provenance();
            validateProvenanceMatch(request.acquisitionId(), request.assetTypeId(), provenance);

            if (provenance.categoryId() != preLine.categoryId()) {
                authorizationService.authorizeCentralPoolIntake(
                        principal,
                        provenance.categoryId(),
                        "ACQUISITION_LINE",
                        String.valueOf(request.acquisitionLineId()),
                        requestId
                );
            }

            AcquisitionRecord acquisition = acquisitionRepository
                    .findById(connection, provenance.acquisitionId())
                    .orElseThrow(() -> new DatabaseException(
                            "Locked parent acquisition disappeared: " + provenance.acquisitionId(), null));
            validateConditionsForAcquisitionType(normalizedItems, acquisition.acquisitionType());

            // Canonical level 10: lock distinct location_ids in ascending numeric order
            for (Long locationId : sortedDistinctLocations) {
                LocationRecord loc = locationRepository.lockByIdForUpdate(connection, locationId)
                        .orElseThrow(() -> ApiException.notFound("Target location not found: " + locationId));
                if (loc.status() != OrganizationStatus.ACTIVE) {
                    throw new ApiException(
                            409,
                            ApiErrorCodes.CONFLICT,
                            "Cannot register inventory at archived location.",
                            Map.of("locationId", locationId)
                    );
                }
            }

            boolean anyAutoGenerated = normalizedItems.stream().anyMatch(NormalizedItem::autoGenerated);
            String typeSegment = null;
            if (anyAutoGenerated) {
                AssetTypeRecord assetType = assetTypeRepository.findById(connection, provenance.assetTypeId())
                        .orElseThrow(() -> new DatabaseException(
                                "Locked asset type disappeared: " + provenance.assetTypeId(), null));
                typeSegment = AssetTagNormalizer.deriveTypeSegment(
                        assetType.code(), assetType.name(), assetType.assetTypeId());
            }

            // Canonical level 13: insert individual_asset rows preserving original request item order
            List<IndividualAssetDto> createdDtos = new ArrayList<>(normalizedItems.size());
            List<Boolean> autoFlags = new ArrayList<>(normalizedItems.size());
            for (NormalizedItem item : normalizedItems) {
                String finalDisplayTag = item.assetTag();
                String finalCanonicalTag = item.canonicalTag();
                if (item.autoGenerated()) {
                    AssetTagNormalizer.NormalizedAssetTag generated;
                    do {
                        long seq = assetTagSequenceRepository.nextSequenceNumber(connection, typeSegment);
                        generated = AssetTagNormalizer.formatGeneratedTag(institutionPrefix, typeSegment, seq);
                    } while (!seenCanonicalTags.add(generated.canonicalTag())
                            || individualAssetRepository.existsByCanonicalTag(connection, generated.canonicalTag()));
                    finalDisplayTag = generated.displayTag();
                    finalCanonicalTag = generated.canonicalTag();
                }
                IndividualAssetRecord inserted = individualAssetRepository.insertCentralPoolAsset(
                        connection,
                        finalDisplayTag,
                        finalCanonicalTag,
                        item.serialNumber(),
                        provenance.assetTypeId(),
                        provenance.acquisitionLineId(),
                        item.condition(),
                        item.locationId(),
                        principal.userId(),
                        now
                );
                IndividualAssetDto dto = individualAssetRepository.findDtoById(connection, inserted.assetId())
                        .orElseThrow(() -> new DatabaseException(
                                "Inserted individual asset disappeared: " + inserted.assetId(), null));
                createdDtos.add(dto);
                autoFlags.add(item.autoGenerated());
            }

            // Canonical level 15: M03 split-phase registration audits followed by M04 business audits
            acquisitionRegistrationGateway.appendRegistrationAudits(connection, consumption, principal, requestId);

            for (int idx = 0; idx < createdDtos.size(); idx++) {
                IndividualAssetDto asset = createdDtos.get(idx);
                Map<String, Object> after = new LinkedHashMap<>();
                after.put("assetId", asset.assetId());
                after.put("assetTag", asset.assetTag());
                after.put("assetTagCanonical", asset.assetTagCanonical());
                after.put("assetTagAutoGenerated", autoFlags.get(idx));
                after.put("serialNumber", asset.serialNumber());
                after.put("assetTypeId", asset.assetTypeId());
                after.put("acquisitionLineId", asset.acquisitionLineId());
                after.put("locationId", asset.locationId());
                after.put("operationalState", asset.operationalState().name());
                after.put("condition", asset.condition().name());
                after.put("allocationState", asset.allocationState().name());

                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(now)
                        .actorType("USER")
                        .actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS)
                        .actionType("INDIVIDUAL_ASSET_REGISTERED")
                        .targetEntityType("INDIVIDUAL_ASSET")
                        .targetEntityId(String.valueOf(asset.assetId()))
                        .beforeSummary(null)
                        .afterSummary(after)
                        .reason("Registered individual asset from acquisition line " + provenance.acquisitionLineId())
                        .requestId(requestId)
                        .build());
            }

            return new RegisterIndividualAssetsResponse(
                    provenance.acquisitionId(),
                    provenance.acquisitionLineId(),
                    provenance.assetTypeId(),
                    provenance.cumulativeReceivedQuantity(),
                    provenance.cumulativeRegisteredQuantity(),
                    provenance.remainingRegistrableQuantity(),
                    createdDtos
            );
        });
    }

    public RecordStockReceiptResponse recordStockReceipt(
            AuthenticatedPrincipal principal,
            RecordStockReceiptRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "QUANTITY_STOCK_BUCKET",
                "RECEIPT",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Stock receipt payload is required.");
        }
        validatePositiveId(request.acquisitionId(), "acquisitionId");
        validatePositiveId(request.acquisitionLineId(), "acquisitionLineId");
        validatePositiveId(request.assetTypeId(), "assetTypeId");
        validatePositiveId(request.locationId(), "locationId");

        if (request.quantityDelta() == null
                || request.quantityDelta() <= 0
                || request.quantityDelta() > MAX_RECEIPT_QUANTITY_DELTA) {
            throw ApiException.validation(
                    "quantityDelta must be between 1 and " + MAX_RECEIPT_QUANTITY_DELTA + ".",
                    Map.of("field", "quantityDelta")
            );
        }

        AcquisitionLineRecord preLine = transactionManager.executeInTransaction(connection ->
                acquisitionRepository.findLineById(connection, request.acquisitionLineId())
                        .orElseThrow(() -> ApiException.notFound("Acquisition line not found.")));

        authorizationService.authorizeCentralPoolIntake(
                principal,
                preLine.categoryId(),
                "ACQUISITION_LINE",
                String.valueOf(request.acquisitionLineId()),
                requestId
        );

        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            // Canonical levels 4 -> 6 -> 7: asset_type -> acquisition -> acquisition_line
            AcquisitionRegistrationConsumptionResult consumption =
                    acquisitionRegistrationGateway.lockAndConsumeRegistrableQuantity(
                            connection,
                            request.acquisitionLineId(),
                            InventoryMode.QUANTITY_TRACKED,
                            request.quantityDelta(),
                            principal,
                            requestId
                    );

            AcquisitionLineProvenance provenance = consumption.provenance();
            validateProvenanceMatch(request.acquisitionId(), request.assetTypeId(), provenance);

            if (provenance.categoryId() != preLine.categoryId()) {
                authorizationService.authorizeCentralPoolIntake(
                        principal,
                        provenance.categoryId(),
                        "ACQUISITION_LINE",
                        String.valueOf(request.acquisitionLineId()),
                        requestId
                );
            }

            // Canonical level 10: lock location FOR UPDATE
            LocationRecord loc = locationRepository.lockByIdForUpdate(connection, request.locationId())
                    .orElseThrow(() -> ApiException.notFound("Target location not found: " + request.locationId()));
            if (loc.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Cannot record stock receipt at archived location.",
                        Map.of("locationId", request.locationId())
                );
            }

            // Canonical levels 12 -> 14: lock/create Central Pool bucket -> update projection & insert ledger
            QuantityStockRepository.LockedBucketResult bucketResult = quantityStockRepository.lockOrCreateBucket(
                    connection,
                    provenance.assetTypeId(),
                    request.locationId(),
                    null,
                    now
            );
            QuantityStockBucketRecord beforeBucket = bucketResult.bucket();

            StockLedgerEntryRecord ledgerEntry = quantityStockRepository.applyLockedBucketMovement(
                    connection,
                    beforeBucket,
                    StockMovementType.RECEIPT,
                    request.quantityDelta(),
                    0,
                    provenance.acquisitionLineId(),
                    null,
                    null,
                    null,
                    null,
                    "ACQUISITION_LINE",
                    String.valueOf(provenance.acquisitionLineId()),
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId,
                    now
            );

            QuantityStockBucketDto updatedBucket = quantityStockRepository
                    .findBucketDtoById(connection, beforeBucket.bucketId())
                    .orElseThrow(() -> new DatabaseException(
                            "Stock bucket disappeared after receipt: " + beforeBucket.bucketId(), null));

            // Canonical level 15: M03 split-phase audits followed by M04 business audits
            acquisitionRegistrationGateway.appendRegistrationAudits(connection, consumption, principal, requestId);

            if (bucketResult.created()) {
                Map<String, Object> createdSummary = new LinkedHashMap<>();
                createdSummary.put("bucketId", updatedBucket.bucketId());
                createdSummary.put("assetTypeId", updatedBucket.assetTypeId());
                createdSummary.put("locationId", updatedBucket.locationId());
                createdSummary.put("responsibleDepartmentId", null);
                createdSummary.put("verificationState", updatedBucket.verificationState().name());

                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(now)
                        .actorType("USER")
                        .actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS)
                        .actionType("QUANTITY_STOCK_BUCKET_CREATED")
                        .targetEntityType("QUANTITY_STOCK_BUCKET")
                        .targetEntityId(String.valueOf(updatedBucket.bucketId()))
                        .beforeSummary(null)
                        .afterSummary(createdSummary)
                        .reason("Created Central Pool quantity stock bucket")
                        .requestId(requestId)
                        .build());
            }

            Map<String, Object> beforeMap = new LinkedHashMap<>();
            beforeMap.put("onHandQuantity", beforeBucket.onHandQuantity());
            beforeMap.put("reservedQuantity", beforeBucket.reservedQuantity());

            Map<String, Object> afterMap = new LinkedHashMap<>();
            afterMap.put("onHandQuantity", updatedBucket.onHandQuantity());
            afterMap.put("reservedQuantity", updatedBucket.reservedQuantity());
            afterMap.put("quantityDelta", request.quantityDelta());
            afterMap.put("ledgerEntryId", ledgerEntry.ledgerEntryId());
            afterMap.put("acquisitionLineId", provenance.acquisitionLineId());

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("QUANTITY_STOCK_RECEIPT_RECORDED")
                    .targetEntityType("QUANTITY_STOCK_BUCKET")
                    .targetEntityId(String.valueOf(updatedBucket.bucketId()))
                    .beforeSummary(beforeMap)
                    .afterSummary(afterMap)
                    .reason("Recorded quantity stock RECEIPT from acquisition line " + provenance.acquisitionLineId())
                    .requestId(requestId)
                    .build());

            return new RecordStockReceiptResponse(
                    provenance.acquisitionId(),
                    provenance.acquisitionLineId(),
                    provenance.assetTypeId(),
                    provenance.cumulativeReceivedQuantity(),
                    provenance.cumulativeRegisteredQuantity(),
                    provenance.remainingRegistrableQuantity(),
                    bucketResult.created(),
                    updatedBucket,
                    ledgerEntry.toDto()
            );
        });
    }

    private static void validateProvenanceMatch(
            long requestedAcquisitionId,
            long requestedAssetTypeId,
            AcquisitionLineProvenance provenance
    ) {
        if (provenance.acquisitionId() != requestedAcquisitionId) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Acquisition line does not belong to the specified acquisition.",
                    Map.of(
                            "requestedAcquisitionId", requestedAcquisitionId,
                            "actualAcquisitionId", provenance.acquisitionId(),
                            "acquisitionLineId", provenance.acquisitionLineId()
                    )
            );
        }
        if (provenance.assetTypeId() != requestedAssetTypeId) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Acquisition line asset type does not match requested assetTypeId.",
                    Map.of(
                            "requestedAssetTypeId", requestedAssetTypeId,
                            "actualAssetTypeId", provenance.assetTypeId(),
                            "acquisitionLineId", provenance.acquisitionLineId()
                    )
            );
        }
    }

    private static void validateConditionsForAcquisitionType(
            List<NormalizedItem> items,
            AcquisitionType acquisitionType
    ) {
        if (acquisitionType == AcquisitionType.OPENING_INVENTORY) {
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            AssetCondition condition = items.get(i).condition();
            if (condition == AssetCondition.DAMAGED || condition == AssetCondition.UNUSABLE) {
                throw ApiException.validation(
                        "Condition " + condition.name() + " is only permitted during OPENING_INVENTORY registration.",
                        Map.of("field", "items[" + i + "].condition", "acquisitionType", acquisitionType.name())
                );
            }
        }
    }

    private static String normalizeOptionalSerialNumber(String raw, int itemIndex) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 120) {
            throw ApiException.validation(
                    "serialNumber must not exceed 120 characters.",
                    Map.of("field", "items[" + itemIndex + "].serialNumber")
            );
        }
        return trimmed;
    }

    private static void validatePositiveId(Long value, String field) {
        if (value == null || value <= 0) {
            throw ApiException.validation(field + " must be a positive identifier.", Map.of("field", field));
        }
    }

    private record NormalizedItem(
            String assetTag,
            String canonicalTag,
            String serialNumber,
            long locationId,
            AssetCondition condition,
            boolean autoGenerated
    ) {
    }
}
