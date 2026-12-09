package et.edu.dbu.iams.server.catalogue;

import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetCategoryListResponse;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateAssetCategoryRequest;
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

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Transactional domain service managing Level 1 Asset Categories with scope-enforced
 * top-level creation (OD-M03-06), non-destructive archival, and atomic business auditing.
 */
public class AssetCategoryService {

    private static final String TARGET_ENTITY_TYPE = "ASSET_CATEGORY";

    private final TransactionManager transactionManager;
    private final AssetCategoryRepository categoryRepository;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;

    public AssetCategoryService(
            TransactionManager transactionManager,
            AssetCategoryRepository categoryRepository,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.categoryRepository = Objects.requireNonNull(categoryRepository, "categoryRepository must not be null");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public AssetCategoryListResponse listCategories(
            AuthenticatedPrincipal principal,
            String searchQuery,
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
        return transactionManager.executeInTransaction(connection -> {
            List<AssetCategoryDto> items = categoryRepository.list(connection, searchQuery, statusFilter).stream()
                    .map(AssetCategoryRecord::toDto)
                    .toList();
            return new AssetCategoryListResponse(items);
        });
    }

    public AssetCategoryDto getCategory(
            AuthenticatedPrincipal principal,
            long categoryId,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(categoryId),
                requestId
        );
        validatePositiveId(categoryId, "categoryId");

        return transactionManager.executeInTransaction(connection ->
                categoryRepository.findById(connection, categoryId)
                        .map(AssetCategoryRecord::toDto)
                        .orElseThrow(() -> ApiException.notFound("Asset category not found."))
        );
    }

    public AssetCategoryDto createCategory(
            AuthenticatedPrincipal principal,
            CreateAssetCategoryRequest request,
            String requestId
    ) {
        // OD-M03-06: Top-level category creation requires INSTITUTION_WIDE inventory scope
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                "NEW",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Asset category creation payload is required.");
        }

        String code = CatalogueNormalizer.normalizeOptionalCode(request.code(), "code");
        String codeCanonical = CatalogueNormalizer.canonicalCode(code);
        String name = CatalogueNormalizer.normalizeRequiredName(request.name(), "name");
        String nameCanonical = CatalogueNormalizer.canonicalName(name);
        String description = CatalogueNormalizer.normalizeOptionalDescription(request.description(), "description");
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            AssetCategoryRecord created = categoryRepository.insert(
                    connection, code, codeCanonical, name, nameCanonical, description, principal.userId(), now);
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("CATEGORY_CREATED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(created.categoryId()))
                    .afterSummary(summaryMap(created))
                    .reason("Asset category created")
                    .requestId(requestId)
                    .build());
            return created.toDto();
        });
    }

    public AssetCategoryDto updateCategory(
            AuthenticatedPrincipal principal,
            long categoryId,
            UpdateAssetCategoryRequest request,
            String requestId
    ) {
        validatePositiveId(categoryId, "categoryId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forInventory(null, categoryId),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(categoryId),
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Asset category update payload is required.");
        }

        String validatedCode = request.isCodePresent()
                ? CatalogueNormalizer.normalizeOptionalCode(request.code(), "code")
                : null;
        String validatedName = request.isNamePresent()
                ? CatalogueNormalizer.normalizeRequiredName(request.name(), "name")
                : null;
        String validatedDescription = request.isDescriptionPresent()
                ? CatalogueNormalizer.normalizeOptionalDescription(request.description(), "description")
                : null;
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            AssetCategoryRecord existing = categoryRepository.lockByIdForUpdate(connection, categoryId)
                    .orElseThrow(() -> ApiException.notFound("Asset category not found."));
            if (existing.status() == OrganizationStatus.ARCHIVED) {
                throw ApiException.conflict("Archived asset categories cannot be updated.");
            }

            String targetCode = request.isCodePresent() ? validatedCode : existing.code();
            String targetCodeCanonical = CatalogueNormalizer.canonicalCode(targetCode);
            String targetName = request.isNamePresent() ? validatedName : existing.name();
            String targetNameCanonical = CatalogueNormalizer.canonicalName(targetName);
            String targetDescription = request.isDescriptionPresent() ? validatedDescription : existing.description();

            if (Objects.equals(existing.code(), targetCode)
                    && Objects.equals(existing.name(), targetName)
                    && Objects.equals(existing.description(), targetDescription)) {
                return existing.toDto();
            }

            AssetCategoryRecord updated = categoryRepository.update(
                    connection, categoryId, targetCode, targetCodeCanonical, targetName, targetNameCanonical,
                    targetDescription, principal.userId(), now);
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("CATEGORY_UPDATED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(categoryId))
                    .beforeSummary(summaryMap(existing))
                    .afterSummary(summaryMap(updated))
                    .reason("Asset category updated")
                    .requestId(requestId)
                    .build());
            return updated.toDto();
        });
    }

    public AssetCategoryDto archiveCategory(
            AuthenticatedPrincipal principal,
            long categoryId,
            String reason,
            String requestId
    ) {
        validatePositiveId(categoryId, "categoryId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forInventory(null, categoryId),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(categoryId),
                requestId
        );

        String normalizedReason = CatalogueNormalizer.normalizeOptionalReason(reason, "Asset category archived");
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            AssetCategoryRecord existing = categoryRepository.lockByIdForUpdate(connection, categoryId)
                    .orElseThrow(() -> ApiException.notFound("Asset category not found."));
            if (existing.status() == OrganizationStatus.ARCHIVED) {
                throw ApiException.conflict("Asset category is already archived.");
            }
            if (existing.activeAssetTypeCount() > 0) {
                throw ApiException.conflict(
                        "Asset category cannot be archived while it has active asset types.");
            }

            AssetCategoryRecord archived = categoryRepository.archive(connection, categoryId, principal.userId(), now);
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("CATEGORY_ARCHIVED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(categoryId))
                    .beforeSummary(summaryMap(existing))
                    .afterSummary(summaryMap(archived))
                    .reason(normalizedReason)
                    .requestId(requestId)
                    .build());
            return archived.toDto();
        });
    }

    private static void validatePositiveId(long id, String fieldName) {
        if (id <= 0) {
            throw ApiException.validation("Identifier must be positive.", Map.of("field", fieldName));
        }
    }

    private static Map<String, Object> summaryMap(AssetCategoryRecord record) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("categoryId", record.categoryId());
        map.put("code", record.code());
        map.put("name", record.name());
        map.put("description", record.description());
        map.put("status", record.status().name());
        return map;
    }
}
