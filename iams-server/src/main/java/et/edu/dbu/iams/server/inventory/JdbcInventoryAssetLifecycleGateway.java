package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;

import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Concrete M04 implementation of {@link InventoryAssetLifecycleGateway} enforcing canonical
 * {@code asset_id ASC} lock ordering and all orthogonal state/pool/retirement invariants.
 */
public final class JdbcInventoryAssetLifecycleGateway implements InventoryAssetLifecycleGateway {

    private final IndividualAssetRepository individualAssetRepository;

    public JdbcInventoryAssetLifecycleGateway(IndividualAssetRepository individualAssetRepository) {
        this.individualAssetRepository = Objects.requireNonNull(
                individualAssetRepository, "individualAssetRepository must not be null");
    }

    @Override
    public List<IndividualAssetRecord> lockAssetsForUpdate(Connection connection, List<Long> assetIds) {
        Objects.requireNonNull(connection, "connection must not be null");
        return individualAssetRepository.lockByIdsForUpdate(connection, assetIds);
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

        List<IndividualAssetRecord> locked = individualAssetRepository.lockByIdsForUpdate(
                connection, List.of(mutation.assetId()));
        if (locked.isEmpty()) {
            throw ApiException.notFound("Individual asset not found.");
        }
        IndividualAssetRecord existing = locked.get(0);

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
}
