package et.edu.dbu.iams.server.catalogue;

import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.AssetTypeListResponse;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateAssetTypeRequest;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.AssetTypeInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.DefaultMandatoryCustodianChangeGuardQuery;
import et.edu.dbu.iams.server.integration.MandatoryCustodianChangeGuardQuery;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Transactional domain service managing Level 2 Asset Types with category-scoped RBAC,
 * OD-M03-02 optional manufacturer/model handling, OD-M03-03 QUANTITY_TRACKED policy flags,
 * OD-M03-04 inventory mode lock enforcement, and global lock ordering (category -> asset_type).
 */
public class AssetTypeService {

    private static final String TARGET_ENTITY_TYPE = "ASSET_TYPE";

    private final TransactionManager transactionManager;
    private final AssetCategoryRepository categoryRepository;
    private final AssetTypeRepository assetTypeRepository;
    private final AssetTypeInventoryReferenceQuery inventoryReferenceQuery;
    private final MandatoryCustodianChangeGuardQuery mandatoryCustodianChangeGuardQuery;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;

    public AssetTypeService(
            TransactionManager transactionManager,
            AssetCategoryRepository categoryRepository,
            AssetTypeRepository assetTypeRepository,
            AssetTypeInventoryReferenceQuery inventoryReferenceQuery,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this(
                transactionManager,
                categoryRepository,
                assetTypeRepository,
                inventoryReferenceQuery,
                new DefaultMandatoryCustodianChangeGuardQuery(),
                authorizationService,
                auditWriter,
                clock
        );
    }

    public AssetTypeService(
            TransactionManager transactionManager,
            AssetCategoryRepository categoryRepository,
            AssetTypeRepository assetTypeRepository,
            AssetTypeInventoryReferenceQuery inventoryReferenceQuery,
            MandatoryCustodianChangeGuardQuery mandatoryCustodianChangeGuardQuery,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.categoryRepository = Objects.requireNonNull(categoryRepository, "categoryRepository must not be null");
        this.assetTypeRepository = Objects.requireNonNull(assetTypeRepository, "assetTypeRepository must not be null");
        this.inventoryReferenceQuery = Objects.requireNonNull(inventoryReferenceQuery, "inventoryReferenceQuery must not be null");
        this.mandatoryCustodianChangeGuardQuery = Objects.requireNonNull(
                mandatoryCustodianChangeGuardQuery, "mandatoryCustodianChangeGuardQuery must not be null");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public AssetTypeListResponse listAssetTypes(
            AuthenticatedPrincipal principal,
            String searchQuery,
            Long categoryId,
            InventoryMode inventoryMode,
            Boolean borrowEligible,
            OrganizationStatus statusFilter,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                "LIST",
                requestId
        );
        if (categoryId != null && categoryId <= 0) {
            throw ApiException.validation("categoryId must be positive.", Map.of("field", "categoryId"));
        }

        return transactionManager.executeInTransaction(connection -> {
            List<AssetTypeDto> items = assetTypeRepository.list(
                            connection, searchQuery, categoryId, inventoryMode, borrowEligible, statusFilter)
                    .stream()
                    .map(AssetTypeRecord::toDto)
                    .toList();
            return new AssetTypeListResponse(items);
        });
    }

    public AssetTypeDto getAssetType(
            AuthenticatedPrincipal principal,
            long assetTypeId,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(assetTypeId),
                requestId
        );
        validatePositiveId(assetTypeId, "assetTypeId");

        return transactionManager.executeInTransaction(connection ->
                assetTypeRepository.findById(connection, assetTypeId)
                        .map(AssetTypeRecord::toDto)
                        .orElseThrow(() -> ApiException.notFound("Asset type not found."))
        );
    }

    public AssetTypeDto createAssetType(
            AuthenticatedPrincipal principal,
            CreateAssetTypeRequest request,
            String requestId
    ) {
        if (request == null) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.ASSET_CATALOGUE_MANAGE,
                    ResourceScope.forCollectionQuery(),
                    SeparationOfDutiesContext.none(),
                    TARGET_ENTITY_TYPE,
                    "NEW",
                    requestId
            );
            throw ApiException.malformedJson("Asset type creation payload is required.");
        }
        if (request.categoryId() == null || request.categoryId() <= 0) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.ASSET_CATALOGUE_MANAGE,
                    ResourceScope.forCollectionQuery(),
                    SeparationOfDutiesContext.none(),
                    TARGET_ENTITY_TYPE,
                    "NEW",
                    requestId
            );
            throw ApiException.validation("categoryId must be a positive identifier.", Map.of("field", "categoryId"));
        }

        long categoryId = request.categoryId();
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forInventory(null, categoryId),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                "NEW",
                requestId
        );

        if (request.inventoryMode() == null) {
            throw ApiException.validation("inventoryMode is required.", Map.of("field", "inventoryMode"));
        }
        validateQuantityModePolicy(request.inventoryMode(), request.borrowEligible(), request.mandatoryCustodian());

        String code = CatalogueNormalizer.normalizeOptionalCode(request.code(), "code");
        String codeCanonical = CatalogueNormalizer.canonicalCode(code);
        String name = CatalogueNormalizer.normalizeRequiredName(request.name(), "name");
        String nameCanonical = CatalogueNormalizer.canonicalName(name);
        String manufacturer = CatalogueNormalizer.normalizeOptionalManufacturerOrModel(request.manufacturer(), "manufacturer");
        String manufacturerCanonical = CatalogueNormalizer.canonicalManufacturerOrModel(manufacturer);
        String model = CatalogueNormalizer.normalizeOptionalManufacturerOrModel(request.model(), "model");
        String modelCanonical = CatalogueNormalizer.canonicalManufacturerOrModel(model);
        String description = CatalogueNormalizer.normalizeOptionalDescription(request.description(), "description");
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection ->
                createAssetTypeOnConnection(connection, principal, request, now, requestId).toDto());
    }

    /**
     * Connection-scoped helper allowing M06 proposed-type resolution to create a new {@code AssetType}
     * atomically inside the caller's outer transaction (Level 3 -> Level 4 before Level 15 writes).
     */
    public AssetTypeRecord createAssetTypeOnConnection(
            Connection connection,
            AuthenticatedPrincipal principal,
            CreateAssetTypeRequest request,
            Instant now,
            String requestId
    ) throws et.edu.dbu.iams.server.audit.AuditWriteException {
        if (request == null || request.categoryId() == null || request.categoryId() <= 0) {
            throw ApiException.validation("categoryId must be a positive identifier.", Map.of("field", "categoryId"));
        }
        long categoryId = request.categoryId();
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forInventory(null, categoryId),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                "NEW",
                requestId
        );
        if (request.inventoryMode() == null) {
            throw ApiException.validation("inventoryMode is required.", Map.of("field", "inventoryMode"));
        }
        validateQuantityModePolicy(request.inventoryMode(), request.borrowEligible(), request.mandatoryCustodian());

        String code = CatalogueNormalizer.normalizeOptionalCode(request.code(), "code");
        String codeCanonical = CatalogueNormalizer.canonicalCode(code);
        String name = CatalogueNormalizer.normalizeRequiredName(request.name(), "name");
        String nameCanonical = CatalogueNormalizer.canonicalName(name);
        String manufacturer = CatalogueNormalizer.normalizeOptionalManufacturerOrModel(request.manufacturer(), "manufacturer");
        String manufacturerCanonical = CatalogueNormalizer.canonicalManufacturerOrModel(manufacturer);
        String model = CatalogueNormalizer.normalizeOptionalManufacturerOrModel(request.model(), "model");
        String modelCanonical = CatalogueNormalizer.canonicalManufacturerOrModel(model);
        String description = CatalogueNormalizer.normalizeOptionalDescription(request.description(), "description");

        AssetCategoryRecord category = categoryRepository.lockByIdForUpdate(connection, categoryId)
                .orElseThrow(() -> ApiException.notFound("Target asset category not found."));
        if (category.status() == OrganizationStatus.ARCHIVED) {
            throw ApiException.conflict("Cannot create an asset type under an archived category.");
        }

        AssetTypeRecord created = assetTypeRepository.insert(
                connection,
                categoryId,
                code,
                codeCanonical,
                name,
                nameCanonical,
                manufacturer,
                manufacturerCanonical,
                model,
                modelCanonical,
                description,
                request.inventoryMode(),
                request.borrowEligible(),
                request.mandatoryCustodian(),
                principal.userId(),
                now
        );
        auditWriter.append(connection, AuditEvent.builder()
                .occurredAt(now)
                .actorType("USER")
                .actingUserId(principal.userId())
                .institutionalPersonId(principal.institutionalPersonId())
                .category(AuditCategory.BUSINESS)
                .actionType("ASSET_TYPE_CREATED")
                .targetEntityType(TARGET_ENTITY_TYPE)
                .targetEntityId(String.valueOf(created.assetTypeId()))
                .afterSummary(summaryMap(created))
                .reason("Asset type created")
                .requestId(requestId)
                .build());
        return created;
    }

    public AssetTypeDto updateAssetType(
            AuthenticatedPrincipal principal,
            long assetTypeId,
            UpdateAssetTypeRequest request,
            String requestId
    ) {
        validatePositiveId(assetTypeId, "assetTypeId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(assetTypeId),
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Asset type update payload is required.");
        }
        if (request.isCategoryIdPresent() && (request.categoryId() == null || request.categoryId() <= 0)) {
            throw ApiException.validation("categoryId must be a positive identifier.", Map.of("field", "categoryId"));
        }
        if (request.isInventoryModePresent() && request.inventoryMode() == null) {
            throw ApiException.validation("inventoryMode must not be null.", Map.of("field", "inventoryMode"));
        }
        if (request.isBorrowEligiblePresent() && request.borrowEligible() == null) {
            throw ApiException.validation("borrowEligible must not be null.", Map.of("field", "borrowEligible"));
        }
        if (request.isMandatoryCustodianPresent() && request.mandatoryCustodian() == null) {
            throw ApiException.validation("mandatoryCustodian must not be null.", Map.of("field", "mandatoryCustodian"));
        }

        String validatedCode = request.isCodePresent()
                ? CatalogueNormalizer.normalizeOptionalCode(request.code(), "code")
                : null;
        String validatedName = request.isNamePresent()
                ? CatalogueNormalizer.normalizeRequiredName(request.name(), "name")
                : null;
        String validatedManufacturer = request.isManufacturerPresent()
                ? CatalogueNormalizer.normalizeOptionalManufacturerOrModel(request.manufacturer(), "manufacturer")
                : null;
        String validatedModel = request.isModelPresent()
                ? CatalogueNormalizer.normalizeOptionalManufacturerOrModel(request.model(), "model")
                : null;
        String validatedDescription = request.isDescriptionPresent()
                ? CatalogueNormalizer.normalizeOptionalDescription(request.description(), "description")
                : null;

        AssetTypeRecord snapshot = transactionManager.executeInTransaction(connection ->
                assetTypeRepository.findById(connection, assetTypeId)
                        .orElseThrow(() -> ApiException.notFound("Asset type not found."))
        );

        long originalCategoryId = snapshot.categoryId();
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forInventory(null, originalCategoryId),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(assetTypeId),
                requestId
        );
        long requestedCategoryId = request.isCategoryIdPresent() ? request.categoryId() : originalCategoryId;
        if (requestedCategoryId != originalCategoryId) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.ASSET_CATALOGUE_MANAGE,
                    ResourceScope.forInventory(null, requestedCategoryId),
                    SeparationOfDutiesContext.none(),
                    TARGET_ENTITY_TYPE,
                    String.valueOf(assetTypeId),
                    requestId
            );
        }

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            // Global lock hierarchy: 1. asset_category (ASC) -> 2. asset_type
            if (requestedCategoryId == originalCategoryId) {
                categoryRepository.lockByIdForUpdate(connection, originalCategoryId);
            } else {
                long firstCat = Math.min(originalCategoryId, requestedCategoryId);
                long secondCat = Math.max(originalCategoryId, requestedCategoryId);
                categoryRepository.lockByIdForUpdate(connection, firstCat);
                categoryRepository.lockByIdForUpdate(connection, secondCat);
            }

            AssetTypeRecord existing = assetTypeRepository.lockByIdForUpdate(connection, assetTypeId)
                    .orElseThrow(() -> ApiException.notFound("Asset type not found."));
            if (existing.categoryId() != originalCategoryId) {
                throw ApiException.conflict("Asset type category changed concurrently; please retry.");
            }
            if (existing.status() == OrganizationStatus.ARCHIVED) {
                throw ApiException.conflict("Archived asset types cannot be updated.");
            }

            if (requestedCategoryId != existing.categoryId()) {
                AssetCategoryRecord targetCategory = categoryRepository.findById(connection, requestedCategoryId)
                        .orElseThrow(() -> ApiException.notFound("Target asset category not found."));
                if (targetCategory.status() == OrganizationStatus.ARCHIVED) {
                    throw ApiException.conflict("Cannot move asset type into an archived category.");
                }
            }

            String targetCode = request.isCodePresent() ? validatedCode : existing.code();
            String targetCodeCanonical = CatalogueNormalizer.canonicalCode(targetCode);
            String targetName = request.isNamePresent() ? validatedName : existing.name();
            String targetNameCanonical = CatalogueNormalizer.canonicalName(targetName);
            String targetManufacturer = request.isManufacturerPresent() ? validatedManufacturer : existing.manufacturer();
            String targetManufacturerCanonical = CatalogueNormalizer.canonicalManufacturerOrModel(targetManufacturer);
            String targetModel = request.isModelPresent() ? validatedModel : existing.model();
            String targetModelCanonical = CatalogueNormalizer.canonicalManufacturerOrModel(targetModel);
            String targetDescription = request.isDescriptionPresent() ? validatedDescription : existing.description();
            InventoryMode targetMode = request.isInventoryModePresent() ? request.inventoryMode() : existing.inventoryMode();
            boolean targetBorrow = request.isBorrowEligiblePresent() ? request.borrowEligible() : existing.borrowEligible();
            boolean targetCustodian = request.isMandatoryCustodianPresent() ? request.mandatoryCustodian() : existing.mandatoryCustodian();

            validateQuantityModePolicy(targetMode, targetBorrow, targetCustodian);

            if (targetMode != existing.inventoryMode()) {
                if (existing.inventoryModeLocked()
                        || inventoryReferenceQuery.hasInventoryHistory(connection, assetTypeId)) {
                    throw ApiException.conflict(
                            "Inventory mode is permanently locked after inventory registration has occurred.");
                }
            }

            if (!existing.mandatoryCustodian() && targetCustodian
                    && mandatoryCustodianChangeGuardQuery.hasUncustodiedActiveInventoryOrOpenTransfers(
                    connection, assetTypeId)) {
                throw ApiException.conflict(
                        "Cannot enable mandatory_custodian while uncustodied active assets or open NULL-custodian transfers exist.");
            }

            if (existing.categoryId() == requestedCategoryId
                    && Objects.equals(existing.code(), targetCode)
                    && Objects.equals(existing.name(), targetName)
                    && Objects.equals(existing.manufacturer(), targetManufacturer)
                    && Objects.equals(existing.model(), targetModel)
                    && Objects.equals(existing.description(), targetDescription)
                    && existing.inventoryMode() == targetMode
                    && existing.borrowEligible() == targetBorrow
                    && existing.mandatoryCustodian() == targetCustodian) {
                return existing.toDto();
            }

            AssetTypeRecord updated = assetTypeRepository.update(
                    connection,
                    assetTypeId,
                    requestedCategoryId,
                    targetCode,
                    targetCodeCanonical,
                    targetName,
                    targetNameCanonical,
                    targetManufacturer,
                    targetManufacturerCanonical,
                    targetModel,
                    targetModelCanonical,
                    targetDescription,
                    targetMode,
                    targetBorrow,
                    targetCustodian,
                    principal.userId(),
                    now
            );
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ASSET_TYPE_UPDATED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(assetTypeId))
                    .beforeSummary(summaryMap(existing))
                    .afterSummary(summaryMap(updated))
                    .reason("Asset type updated")
                    .requestId(requestId)
                    .build());
            return updated.toDto();
        });
    }

    public AssetTypeDto archiveAssetType(
            AuthenticatedPrincipal principal,
            long assetTypeId,
            String reason,
            String requestId
    ) {
        validatePositiveId(assetTypeId, "assetTypeId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(assetTypeId),
                requestId
        );

        AssetTypeRecord snapshot = transactionManager.executeInTransaction(connection ->
                assetTypeRepository.findById(connection, assetTypeId)
                        .orElseThrow(() -> ApiException.notFound("Asset type not found."))
        );
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forInventory(null, snapshot.categoryId()),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(assetTypeId),
                requestId
        );

        String normalizedReason = CatalogueNormalizer.normalizeOptionalReason(reason, "Asset type archived");
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            // Global lock hierarchy: 1. asset_category -> 2. asset_type
            categoryRepository.lockByIdForUpdate(connection, snapshot.categoryId());
            AssetTypeRecord existing = assetTypeRepository.lockByIdForUpdate(connection, assetTypeId)
                    .orElseThrow(() -> ApiException.notFound("Asset type not found."));
            if (existing.categoryId() != snapshot.categoryId()) {
                throw ApiException.conflict("Asset type category changed concurrently; please retry.");
            }
            if (existing.status() == OrganizationStatus.ARCHIVED) {
                throw ApiException.conflict("Asset type is already archived.");
            }

            AssetTypeRecord archived = assetTypeRepository.archive(connection, assetTypeId, principal.userId(), now);
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ASSET_TYPE_ARCHIVED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(assetTypeId))
                    .beforeSummary(summaryMap(existing))
                    .afterSummary(summaryMap(archived))
                    .reason(normalizedReason)
                    .requestId(requestId)
                    .build());
            return archived.toDto();
        });
    }

    private static void validateQuantityModePolicy(
            InventoryMode inventoryMode,
            boolean borrowEligible,
            boolean mandatoryCustodian
    ) {
        if (inventoryMode == InventoryMode.QUANTITY_TRACKED && (borrowEligible || mandatoryCustodian)) {
            throw ApiException.validation(
                    "QUANTITY_TRACKED asset types cannot enable borrowEligible or mandatoryCustodian.",
                    Map.of("field", "inventoryMode", "inventoryMode", inventoryMode.name())
            );
        }
    }

    private static void validatePositiveId(long id, String fieldName) {
        if (id <= 0) {
            throw ApiException.validation("Identifier must be positive.", Map.of("field", fieldName));
        }
    }

    private static Map<String, Object> summaryMap(AssetTypeRecord record) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("assetTypeId", record.assetTypeId());
        map.put("categoryId", record.categoryId());
        map.put("code", record.code());
        map.put("name", record.name());
        map.put("manufacturer", record.manufacturer());
        map.put("model", record.model());
        map.put("inventoryMode", record.inventoryMode().name());
        map.put("inventoryModeLocked", record.inventoryModeLocked());
        map.put("borrowEligible", record.borrowEligible());
        map.put("mandatoryCustodian", record.mandatoryCustodian());
        map.put("status", record.status().name());
        return map;
    }
}
