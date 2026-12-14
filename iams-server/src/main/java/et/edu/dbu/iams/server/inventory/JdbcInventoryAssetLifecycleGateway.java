package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.organization.LocationRecord;
import et.edu.dbu.iams.server.organization.LocationRepository;

import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Concrete M04 implementation of {@link InventoryAssetLifecycleGateway} enforcing global lock
 * hierarchy ({@code location (ASC) -> individual_asset (ASC)}), active-location invariants,
 * and all orthogonal state/pool/retirement invariants.
 */
public final class JdbcInventoryAssetLifecycleGateway implements InventoryAssetLifecycleGateway {

    private final IndividualAssetRepository individualAssetRepository;
    private final LocationRepository locationRepository;

    public JdbcInventoryAssetLifecycleGateway(IndividualAssetRepository individualAssetRepository) {
        this(individualAssetRepository, new LocationRepository());
    }

    public JdbcInventoryAssetLifecycleGateway(
            IndividualAssetRepository individualAssetRepository,
            LocationRepository locationRepository
    ) {
        this.individualAssetRepository = Objects.requireNonNull(
                individualAssetRepository, "individualAssetRepository must not be null");
        this.locationRepository = Objects.requireNonNull(
                locationRepository, "locationRepository must not be null");
    }

    @Override
    public List<IndividualAssetRecord> lockAssetsForUpdate(Connection connection, List<Long> assetIds) {
        return lockActiveLocationsAndAssetsForUpdate(connection, List.of(), assetIds);
    }

    @Override
    public List<IndividualAssetRecord> lockActiveLocationsAndAssetsForUpdate(
            Connection connection,
            List<Long> targetLocationIds,
            List<Long> assetIds
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        List<Long> safeTargetLocations = targetLocationIds == null ? List.of() : targetLocationIds;
        List<Long> safeAssetIds = assetIds == null ? List.of() : assetIds;

        for (Long locationId : safeTargetLocations) {
            if (locationId == null || locationId <= 0) {
                throw ApiException.validation("locationId must be positive.", Map.of("field", "locationId"));
            }
        }

        Map<Long, Long> preReadLocations = individualAssetRepository.findLocationsByAssetIds(connection, safeAssetIds);
        Set<Long> sortedLocationIds = new TreeSet<>(safeTargetLocations);
        sortedLocationIds.addAll(preReadLocations.values());

        Map<Long, LocationRecord> lockedLocations = lockLocationsAscending(connection, sortedLocationIds);
        for (Long targetLocationId : safeTargetLocations) {
            LocationRecord targetLocation = lockedLocations.get(targetLocationId);
            if (targetLocation.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Physical location is archived and cannot receive or retain active individual assets.",
                        Map.of("locationId", targetLocationId)
                );
            }
        }

        List<IndividualAssetRecord> lockedAssets = individualAssetRepository.lockByIdsForUpdate(connection, safeAssetIds);
        for (IndividualAssetRecord asset : lockedAssets) {
            LocationRecord currentLocation = lockedLocations.get(asset.locationId());
            if (currentLocation == null) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Individual asset location changed concurrently; retry transaction.",
                        Map.of("assetId", asset.assetId(), "locationId", asset.locationId())
                );
            }
            if (asset.operationalState() != OperationalState.RETIRED
                    && currentLocation.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Physical location is archived and cannot retain active individual assets.",
                        Map.of("assetId", asset.assetId(), "locationId", asset.locationId())
                );
            }
        }
        return lockedAssets;
    }

    @Override
    public IndividualAssetRecord updateAssetState(Connection connection, AssetStateMutation mutation) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(mutation, "mutation must not be null");
        Objects.requireNonNull(mutation.operationalState(), "operationalState must not be null");
        Objects.requireNonNull(mutation.condition(), "condition must not be null");
        Objects.requireNonNull(mutation.allocationState(), "allocationState must not be null");
        Objects.requireNonNull(mutation.verificationState(), "verificationState must not be null");
        Objects.requireNonNull(mutation.updatedAtUtc(), "updatedAtUtc must not be null");

        if (mutation.locationId() <= 0) {
            throw ApiException.validation("locationId must be positive.", Map.of("field", "locationId"));
        }

        IndividualAssetRecord preRead = individualAssetRepository.findById(connection, mutation.assetId())
                .orElseThrow(() -> ApiException.notFound("Individual asset not found."));

        Set<Long> sortedLocationIds = new TreeSet<>();
        sortedLocationIds.add(preRead.locationId());
        sortedLocationIds.add(mutation.locationId());
        Map<Long, LocationRecord> lockedLocations = lockLocationsAscending(connection, sortedLocationIds);

        List<IndividualAssetRecord> locked = individualAssetRepository.lockByIdsForUpdate(
                connection, List.of(mutation.assetId()));
        if (locked.isEmpty()) {
            throw ApiException.notFound("Individual asset not found.");
        }
        IndividualAssetRecord existing = locked.get(0);
        if (!lockedLocations.containsKey(existing.locationId())) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Individual asset location changed concurrently; retry transaction.",
                    Map.of("assetId", existing.assetId(), "locationId", existing.locationId())
            );
        }

        LocationRecord targetLocation = lockedLocations.get(mutation.locationId());
        if (mutation.operationalState() != OperationalState.RETIRED
                && targetLocation.status() != OrganizationStatus.ACTIVE) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Physical location is archived and cannot assign or retain active individual assets.",
                    Map.of("locationId", targetLocation.locationId(), "assetId", existing.assetId())
            );
        }
        if (mutation.locationId() != existing.locationId()
                && targetLocation.status() != OrganizationStatus.ACTIVE) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Destination physical location is archived and cannot receive individual assets.",
                    Map.of("locationId", targetLocation.locationId(), "assetId", existing.assetId())
            );
        }

        if (existing.operationalState() == OperationalState.RETIRED) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Retired individual asset is terminal and cannot be modified.",
                    Map.of("assetId", existing.assetId(), "assetTag", existing.assetTag())
            );
        }

        String normalizedHoldReason = mutation.reviewerHoldReason() != null && !mutation.reviewerHoldReason().isBlank()
                ? mutation.reviewerHoldReason().trim()
                : null;
        if (mutation.reviewerHoldActive() && normalizedHoldReason == null) {
            throw ApiException.validation(
                    "reviewerHoldReason is required when reviewerHoldActive is true.",
                    Map.of("field", "reviewerHoldReason")
            );
        }

        if (mutation.allocationState() == AllocationState.ALLOCATED && mutation.responsibleDepartmentId() == null) {
            throw ApiException.validation(
                    "ALLOCATED assets require a responsibleDepartmentId.",
                    Map.of("field", "responsibleDepartmentId")
            );
        }
        if (mutation.allocationState() == AllocationState.UNALLOCATED && mutation.responsibleDepartmentId() != null) {
            throw ApiException.validation(
                    "UNALLOCATED Central Pool assets must have null responsibleDepartmentId.",
                    Map.of("field", "responsibleDepartmentId")
            );
        }

        if (mutation.operationalState() == OperationalState.RETIRED) {
            if (mutation.retiredAtUtc() == null) {
                throw ApiException.validation(
                        "retiredAtUtc is required when transitioning an asset to RETIRED.",
                        Map.of("field", "retiredAtUtc")
                );
            }
            if (mutation.allocationState() != AllocationState.UNALLOCATED
                    || mutation.responsibleDepartmentId() != null
                    || mutation.reviewerHoldActive()
                    || mutation.individualCustodianUserId() != null) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Cannot retire individual asset while allocation, department responsibility, hold, or custody remains active.",
                        Map.of("assetId", existing.assetId(), "assetTag", existing.assetTag())
                );
            }
        } else if (mutation.retiredAtUtc() != null) {
            throw ApiException.validation(
                    "retiredAtUtc may only be set when operationalState is RETIRED.",
                    Map.of("field", "retiredAtUtc")
            );
        }

        return individualAssetRepository.updateState(
                connection,
                mutation.assetId(),
                mutation.operationalState(),
                mutation.condition(),
                mutation.allocationState(),
                mutation.reviewerHoldActive(),
                normalizedHoldReason,
                mutation.responsibleDepartmentId(),
                mutation.individualCustodianUserId(),
                mutation.locationId(),
                mutation.verificationState(),
                mutation.lastVerifiedAtUtc(),
                mutation.retiredAtUtc(),
                mutation.updatedByUserId(),
                mutation.updatedAtUtc()
        );
    }

    private Map<Long, LocationRecord> lockLocationsAscending(Connection connection, Set<Long> sortedLocationIds) {
        Map<Long, LocationRecord> lockedLocations = new LinkedHashMap<>();
        for (Long locationId : sortedLocationIds) {
            LocationRecord locked = locationRepository.lockByIdForUpdate(connection, locationId)
                    .orElseThrow(() -> ApiException.notFound("Physical location not found."));
            lockedLocations.put(locationId, locked);
        }
        return lockedLocations;
    }
}
