package et.edu.dbu.iams.server.organization;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.AssignLocationCustodianRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.LocationCustodianDto;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationListResponse;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateLocationRequest;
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
import et.edu.dbu.iams.server.integration.DefaultLocationInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.LocationInventoryReferenceQuery;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Transactional domain service managing physical locations, hierarchy compatibility,
 * cycle/state integrity under {@code location_hierarchy_lock}, and append-only auditing.
 */
public class LocationService {

    private static final String TARGET_ENTITY_TYPE = "LOCATION";

    private final TransactionManager transactionManager;
    private final LocationRepository locationRepository;
    private final LocationInventoryReferenceQuery inventoryReferenceQuery;
    private final UserAccountRepository userAccountRepository;
    private final UserRoleRepository userRoleRepository;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;

    public LocationService(
            TransactionManager transactionManager,
            LocationRepository locationRepository,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this(
                transactionManager,
                locationRepository,
                new DefaultLocationInventoryReferenceQuery(),
                new UserAccountRepository(),
                new UserRoleRepository(),
                authorizationService,
                auditWriter,
                clock
        );
    }

    public LocationService(
            TransactionManager transactionManager,
            LocationRepository locationRepository,
            LocationInventoryReferenceQuery inventoryReferenceQuery,
            UserAccountRepository userAccountRepository,
            UserRoleRepository userRoleRepository,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.locationRepository = Objects.requireNonNull(locationRepository, "locationRepository must not be null");
        this.inventoryReferenceQuery = Objects.requireNonNull(
                inventoryReferenceQuery, "inventoryReferenceQuery must not be null");
        this.userAccountRepository = Objects.requireNonNull(
                userAccountRepository, "userAccountRepository must not be null");
        this.userRoleRepository = Objects.requireNonNull(
                userRoleRepository, "userRoleRepository must not be null");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public LocationListResponse listLocations(
            AuthenticatedPrincipal principal,
            String searchQuery,
            Long parentLocationId,
            boolean rootOnly,
            LocationType typeFilter,
            OrganizationStatus statusFilter,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                "LIST",
                requestId
        );
        if (rootOnly && parentLocationId != null) {
            throw ApiException.validation(
                    "rootOnly and parentLocationId cannot both be specified.",
                    Map.of("field", "parentLocationId")
            );
        }
        if (parentLocationId != null && parentLocationId <= 0) {
            throw ApiException.validation("parentLocationId must be positive.", Map.of("field", "parentLocationId"));
        }

        String normalizedSearch = searchQuery != null && !searchQuery.isBlank()
                ? searchQuery.trim().toLowerCase(Locale.ROOT)
                : null;

        return transactionManager.executeInTransaction(connection -> {
            List<LocationRecord> all = locationRepository.findAll(connection);
            List<LocationDto> enriched = assembleAllDtos(all);

            List<LocationDto> filtered = enriched.stream()
                    .filter(dto -> !rootOnly || dto.parentLocationId() == null)
                    .filter(dto -> parentLocationId == null || Objects.equals(dto.parentLocationId(), parentLocationId))
                    .filter(dto -> typeFilter == null || dto.locationType() == typeFilter)
                    .filter(dto -> statusFilter == null || dto.status() == statusFilter)
                    .filter(dto -> matchesSearch(dto, normalizedSearch))
                    .sorted(Comparator.comparingInt(LocationDto::depth)
                            .thenComparing(LocationDto::hierarchyPath, String.CASE_INSENSITIVE_ORDER)
                            .thenComparingLong(LocationDto::locationId))
                    .toList();

            return new LocationListResponse(filtered);
        });
    }

    public LocationDto getLocation(
            AuthenticatedPrincipal principal,
            long locationId,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(locationId),
                requestId
        );
        validatePositiveId(locationId, "locationId");

        return transactionManager.executeInTransaction(connection -> {
            List<LocationRecord> all = locationRepository.findAll(connection);
            return assembleAllDtos(all).stream()
                    .filter(dto -> dto.locationId() == locationId)
                    .findFirst()
                    .orElseThrow(() -> ApiException.notFound("Location not found."));
        });
    }

    public LocationDto createLocation(
            AuthenticatedPrincipal principal,
            CreateLocationRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                "NEW",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Location creation payload is required.");
        }
        if (request.locationType() == null) {
            throw ApiException.validation("locationType is required.", Map.of("field", "locationType"));
        }
        if (request.parentLocationId() != null && request.parentLocationId() <= 0) {
            throw ApiException.validation("parentLocationId must be positive.", Map.of("field", "parentLocationId"));
        }

        String name = OrganizationNormalizer.normalizeRequiredName(request.name(), "name");
        String code = OrganizationNormalizer.normalizeOptionalCode(request.code(), "code");
        String description = OrganizationNormalizer.normalizeOptionalDescription(request.description(), "description");
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            locationRepository.lockHierarchySingleton(connection);

            LocationType parentType = null;
            if (request.parentLocationId() != null) {
                LocationRecord parent = locationRepository.lockByIdForUpdate(connection, request.parentLocationId())
                        .orElseThrow(() -> ApiException.notFound("Parent location not found."));
                if (parent.status() == OrganizationStatus.ARCHIVED) {
                    throw ApiException.conflict("Cannot create an active location beneath an archived parent.");
                }
                parentType = parent.locationType();
            }

            LocationHierarchyPolicy.validateParentChildTypes(request.locationType(), parentType);

            LocationRecord created = locationRepository.insert(
                    connection,
                    request.parentLocationId(),
                    request.locationType(),
                    name,
                    code,
                    description,
                    now
            );

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("LOCATION_CREATED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(created.locationId()))
                    .afterSummary(summaryMap(created))
                    .reason("Physical location created")
                    .requestId(requestId)
                    .build());

            return findDtoInTransaction(connection, created.locationId());
        });
    }

    public LocationDto updateLocation(
            AuthenticatedPrincipal principal,
            long locationId,
            UpdateLocationRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(locationId),
                requestId
        );
        validatePositiveId(locationId, "locationId");
        if (request == null) {
            throw ApiException.malformedJson("Location update payload is required.");
        }
        if (request.isLocationTypePresent() && request.locationType() == null) {
            throw ApiException.validation("locationType must not be null.", Map.of("field", "locationType"));
        }
        if (request.isParentLocationIdPresent() && request.parentLocationId() != null && request.parentLocationId() <= 0) {
            throw ApiException.validation("parentLocationId must be positive.", Map.of("field", "parentLocationId"));
        }

        String validatedName = request.isNamePresent()
                ? OrganizationNormalizer.normalizeRequiredName(request.name(), "name")
                : null;
        String validatedCode = request.isCodePresent()
                ? OrganizationNormalizer.normalizeOptionalCode(request.code(), "code")
                : null;
        String validatedDescription = request.isDescriptionPresent()
                ? OrganizationNormalizer.normalizeOptionalDescription(request.description(), "description")
                : null;
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            locationRepository.lockHierarchySingleton(connection);

            LocationRecord existing = locationRepository.lockByIdForUpdate(connection, locationId)
                    .orElseThrow(() -> ApiException.notFound("Location not found."));
            if (existing.status() == OrganizationStatus.ARCHIVED) {
                throw ApiException.conflict("Archived locations cannot be updated.");
            }

            Long proposedParentId = request.isParentLocationIdPresent()
                    ? request.parentLocationId()
                    : existing.parentLocationId();
            LocationType targetType = request.isLocationTypePresent()
                    ? request.locationType()
                    : existing.locationType();
            String targetName = request.isNamePresent() ? validatedName : existing.name();
            String targetCode = request.isCodePresent() ? validatedCode : existing.code();
            String targetDescription = request.isDescriptionPresent() ? validatedDescription : existing.description();

            if (proposedParentId != null && proposedParentId == locationId) {
                throw ApiException.conflict("A location cannot be its own parent.");
            }

            LocationType parentType = null;
            if (proposedParentId != null) {
                LocationRecord parent = locationRepository.lockByIdForUpdate(connection, proposedParentId)
                        .orElseThrow(() -> ApiException.notFound("Parent location not found."));
                if (parent.status() == OrganizationStatus.ARCHIVED) {
                    throw ApiException.conflict("Cannot move an active location beneath an archived parent.");
                }
                ensureNotDescendant(connection, locationId, parent);
                parentType = parent.locationType();
            }

            LocationHierarchyPolicy.validateParentChildTypes(targetType, parentType);

            if (targetType != existing.locationType()) {
                if (!isCustodianEligibleType(targetType) && locationRepository.hasCustodianColumn(connection)) {
                    LocationCustodianDto currentCustodian = locationRepository.findCustodian(connection, locationId)
                            .orElse(null);
                    if (currentCustodian != null && currentCustodian.custodianUserId() != null) {
                        throw ApiException.conflict(
                                "Cannot change location type to " + targetType.name()
                                        + " while a Location Custodian is assigned.");
                    }
                }
                List<LocationRecord> children = locationRepository.findChildren(connection, locationId);
                for (LocationRecord child : children) {
                    if (!LocationHierarchyPolicy.isParentTypePermitted(child.locationType(), targetType)) {
                        throw ApiException.conflict(
                                "Cannot change location type to " + targetType.name()
                                        + " while child '" + child.name() + "' (" + child.locationType().name()
                                        + ") depends on it."
                        );
                    }
                }
            }

            boolean parentChanged = !Objects.equals(existing.parentLocationId(), proposedParentId);
            boolean detailsChanged = existing.locationType() != targetType
                    || !Objects.equals(existing.name(), targetName)
                    || !Objects.equals(existing.code(), targetCode)
                    || !Objects.equals(existing.description(), targetDescription);

            if (!parentChanged && !detailsChanged) {
                return findDtoInTransaction(connection, locationId);
            }

            LocationRecord updated = locationRepository.update(
                    connection,
                    locationId,
                    proposedParentId,
                    targetType,
                    targetName,
                    targetCode,
                    targetDescription,
                    now
            );

            if (detailsChanged) {
                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(now)
                        .actorType("USER")
                        .actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS)
                        .actionType("LOCATION_UPDATED")
                        .targetEntityType(TARGET_ENTITY_TYPE)
                        .targetEntityId(String.valueOf(locationId))
                        .beforeSummary(summaryMap(existing))
                        .afterSummary(summaryMap(updated))
                        .reason("Physical location updated")
                        .requestId(requestId)
                        .build());
            }

            if (parentChanged) {
                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(now)
                        .actorType("USER")
                        .actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS)
                        .actionType("LOCATION_PARENT_CHANGED")
                        .targetEntityType(TARGET_ENTITY_TYPE)
                        .targetEntityId(String.valueOf(locationId))
                        .beforeSummary(parentSummaryMap(existing))
                        .afterSummary(parentSummaryMap(updated))
                        .reason("Physical location parent changed")
                        .requestId(requestId)
                        .build());
            }

            return findDtoInTransaction(connection, locationId);
        });
    }

    public LocationDto archiveLocation(
            AuthenticatedPrincipal principal,
            long locationId,
            String reason,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(locationId),
                requestId
        );
        validatePositiveId(locationId, "locationId");

        String normalizedReason = OrganizationNormalizer.normalizeOptionalReason(reason, "Physical location archived");
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            locationRepository.lockHierarchySingleton(connection);

            LocationRecord existing = locationRepository.lockByIdForUpdate(connection, locationId)
                    .orElseThrow(() -> ApiException.notFound("Location not found."));
            if (existing.status() == OrganizationStatus.ARCHIVED) {
                throw ApiException.conflict("Location is already archived.");
            }

            int activeDescendants = locationRepository.countActiveDescendants(connection, locationId);
            if (activeDescendants > 0) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Cannot archive location while active descendant locations exist.",
                        Map.of("activeDescendantCount", activeDescendants)
                );
            }

            if (inventoryReferenceQuery.hasActiveInventory(connection, locationId)) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Cannot archive location while active inventory references it.",
                        Map.of("locationId", locationId)
                );
            }

            LocationRecord archived = locationRepository.archive(connection, locationId, now);
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("LOCATION_ARCHIVED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(locationId))
                    .beforeSummary(summaryMap(existing))
                    .afterSummary(summaryMap(archived))
                    .reason(normalizedReason)
                    .requestId(requestId)
                    .build());

            return findDtoInTransaction(connection, locationId);
        });
    }

    public LocationCustodianDto getLocationCustodian(
            AuthenticatedPrincipal principal,
            long locationId,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(locationId),
                requestId
        );
        validatePositiveId(locationId, "locationId");
        return transactionManager.executeInTransaction(connection ->
                locationRepository.findCustodian(connection, locationId)
                        .orElseThrow(() -> ApiException.notFound("Location not found.")));
    }

    public LocationCustodianDto assignLocationCustodian(
            AuthenticatedPrincipal principal,
            long locationId,
            AssignLocationCustodianRequest request,
            String requestId
    ) {
        authorizeLocationCustodianMutation(principal, locationId, requestId);
        validatePositiveId(locationId, "locationId");
        if (request == null) {
            throw ApiException.malformedJson("Location custodian assignment payload is required.");
        }
        if (request.custodianUserId() != null && request.custodianUserId() <= 0) {
            throw ApiException.validation("custodianUserId must be positive.", Map.of("field", "custodianUserId"));
        }

        String reason = OrganizationNormalizer.normalizeOptionalReason(
                request.reason(),
                request.custodianUserId() != null ? "Location custodian assigned" : "Location custodian cleared"
        );
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            // Canonical lock order: user_account (if target custodian supplied) -> location_hierarchy_lock -> location
            if (request.custodianUserId() != null) {
                UserAccountRecord targetUser = userAccountRepository.lockByIdForUpdate(
                                connection, request.custodianUserId())
                        .orElseThrow(() -> ApiException.notFound("Target custodian user account not found."));
                if (targetUser.accountStatus() != AccountStatus.ACTIVE) {
                    throw ApiException.conflict("Deactivated user cannot be assigned as a Location Custodian.");
                }
                Set<OperationalRoleCode> activeRoles = userRoleRepository.findActiveRoles(
                        connection, request.custodianUserId());
                if (!activeRoles.contains(OperationalRoleCode.ASSET_CUSTODIAN)) {
                    throw ApiException.validation(
                            "Target user must hold active ASSET_CUSTODIAN role.",
                            Map.of("field", "custodianUserId")
                    );
                }
            }

            locationRepository.lockHierarchySingleton(connection);
            LocationRecord location = locationRepository.lockByIdForUpdate(connection, locationId)
                    .orElseThrow(() -> ApiException.notFound("Location not found."));
            if (location.status() == OrganizationStatus.ARCHIVED) {
                throw ApiException.conflict("Archived locations cannot have their Location Custodian changed.");
            }
            if (request.custodianUserId() != null && !isCustodianEligibleType(location.locationType())) {
                throw ApiException.validation(
                        "Location Custodian can only be assigned to ROOM, STORAGE_AREA, or OTHER locations.",
                        Map.of("field", "locationType", "locationType", location.locationType().name())
                );
            }

            LocationCustodianDto before = locationRepository.findCustodian(connection, locationId)
                    .orElseThrow(() -> ApiException.notFound("Location not found."));
            if (Objects.equals(before.custodianUserId(), request.custodianUserId())) {
                return before;
            }

            LocationCustodianDto updated = locationRepository.assignCustodian(
                    connection, locationId, request.custodianUserId(), principal.userId(), now);

            Map<String, Object> beforeMap = new LinkedHashMap<>();
            beforeMap.put("locationId", locationId);
            beforeMap.put("locationCustodianUserId", before.custodianUserId());
            Map<String, Object> afterMap = new LinkedHashMap<>();
            afterMap.put("locationId", locationId);
            afterMap.put("locationCustodianUserId", updated.custodianUserId());

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("LOCATION_CUSTODIAN_UPDATED")
                    .targetEntityType(TARGET_ENTITY_TYPE)
                    .targetEntityId(String.valueOf(locationId))
                    .beforeSummary(beforeMap)
                    .afterSummary(afterMap)
                    .reason(reason)
                    .requestId(requestId)
                    .build());

            return updated;
        });
    }

    private void authorizeLocationCustodianMutation(AuthenticatedPrincipal principal, long locationId, String requestId) {
        if (principal != null) {
            if (authorizationService.evaluate(
                    principal, Permission.ORG_POLICY_MANAGE, ResourceScope.global(), SeparationOfDutiesContext.none()
            ).allowed()) {
                return;
            }
            if (authorizationService.evaluate(
                    principal, Permission.LOCATION_CUSTODIAN_CHANGE, ResourceScope.global(),
                    SeparationOfDutiesContext.none()
            ).allowed()) {
                return;
            }
        }
        // Fail closed through AuthorizationService so exact denial audit (401/403) is persisted
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ENTITY_TYPE,
                String.valueOf(locationId),
                requestId
        );
    }

    private static boolean isCustodianEligibleType(LocationType type) {
        return type == LocationType.ROOM || type == LocationType.STORAGE_AREA || type == LocationType.OTHER;
    }

    private void ensureNotDescendant(Connection connection, long targetLocationId, LocationRecord proposedParent) {
        Set<Long> visited = new HashSet<>();
        LocationRecord cursor = proposedParent;
        while (cursor != null) {
            if (cursor.locationId() == targetLocationId) {
                throw ApiException.conflict("Cannot move a location beneath one of its own descendants.");
            }
            if (!visited.add(cursor.locationId())) {
                throw ApiException.conflict("Circular location hierarchy detected.");
            }
            Long nextParentId = cursor.parentLocationId();
            if (nextParentId == null) {
                break;
            }
            cursor = locationRepository.findById(connection, nextParentId).orElse(null);
        }
    }

    private LocationDto findDtoInTransaction(Connection connection, long locationId) {
        List<LocationRecord> all = locationRepository.findAll(connection);
        return assembleAllDtos(all).stream()
                .filter(dto -> dto.locationId() == locationId)
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Location not found."));
    }

    private static List<LocationDto> assembleAllDtos(List<LocationRecord> all) {
        Map<Long, LocationRecord> byId = new HashMap<>(all.size());
        Map<Long, Integer> childCounts = new HashMap<>();
        Map<Long, Integer> activeChildCounts = new HashMap<>();
        for (LocationRecord record : all) {
            byId.put(record.locationId(), record);
            if (record.parentLocationId() != null) {
                childCounts.merge(record.parentLocationId(), 1, Integer::sum);
                if (record.status() == OrganizationStatus.ACTIVE) {
                    activeChildCounts.merge(record.parentLocationId(), 1, Integer::sum);
                }
            }
        }

        List<LocationDto> dtos = new ArrayList<>(all.size());
        for (LocationRecord record : all) {
            LocationRecord parent = record.parentLocationId() != null ? byId.get(record.parentLocationId()) : null;
            List<String> segments = new ArrayList<>();
            Set<Long> visited = new HashSet<>();
            LocationRecord cursor = record;
            while (cursor != null && visited.add(cursor.locationId())) {
                segments.add(cursor.name());
                cursor = cursor.parentLocationId() != null ? byId.get(cursor.parentLocationId()) : null;
            }
            java.util.Collections.reverse(segments);
            String hierarchyPath = String.join(" / ", segments);
            int depth = Math.max(0, segments.size() - 1);

            dtos.add(new LocationDto(
                    record.locationId(),
                    record.parentLocationId(),
                    parent != null ? parent.name() : null,
                    record.locationType(),
                    record.name(),
                    record.code(),
                    record.description(),
                    record.status(),
                    hierarchyPath,
                    depth,
                    childCounts.getOrDefault(record.locationId(), 0),
                    activeChildCounts.getOrDefault(record.locationId(), 0),
                    record.createdAtUtc(),
                    record.updatedAtUtc()
            ));
        }
        return dtos;
    }

    private static boolean matchesSearch(LocationDto dto, String normalizedSearch) {
        if (normalizedSearch == null) {
            return true;
        }
        return dto.name().toLowerCase(Locale.ROOT).contains(normalizedSearch)
                || (dto.code() != null && dto.code().toLowerCase(Locale.ROOT).contains(normalizedSearch))
                || (dto.description() != null && dto.description().toLowerCase(Locale.ROOT).contains(normalizedSearch))
                || dto.hierarchyPath().toLowerCase(Locale.ROOT).contains(normalizedSearch);
    }

    private static void validatePositiveId(long id, String fieldName) {
        if (id <= 0) {
            throw ApiException.validation("Identifier must be positive.", Map.of("field", fieldName));
        }
    }

    private static Map<String, Object> summaryMap(LocationRecord record) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("locationId", record.locationId());
        summary.put("parentLocationId", record.parentLocationId());
        summary.put("locationType", record.locationType().name());
        summary.put("name", record.name());
        summary.put("code", record.code());
        summary.put("description", record.description());
        summary.put("status", record.status().name());
        return summary;
    }

    private static Map<String, Object> parentSummaryMap(LocationRecord record) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("locationId", record.locationId());
        summary.put("parentLocationId", record.parentLocationId());
        summary.put("locationType", record.locationType().name());
        summary.put("name", record.name());
        return summary;
    }
}
