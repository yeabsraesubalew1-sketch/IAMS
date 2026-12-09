package et.edu.dbu.iams.server.organization;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationListResponse;
import et.edu.dbu.iams.contracts.LocationType;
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
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.locationRepository = Objects.requireNonNull(locationRepository, "locationRepository must not be null");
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
