package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;

import java.sql.Connection;
import java.time.Instant;
import java.util.List;

/**
 * M04-owned transactional SPI boundary through which future modules (M05–M10) mutate
 * {@code individual_asset} state dimensions inside their {@code TransactionManager} transaction.
 * Enforces canonical {@code asset_id ASC} lock ordering and all orthogonal state/pool/retirement invariants.
 */
public interface InventoryAssetLifecycleGateway {

    /**
     * Locks distinct {@code assetIds} in ascending {@code asset_id ASC} order using {@code FOR UPDATE}.
     */
    List<IndividualAssetRecord> lockAssetsForUpdate(Connection connection, List<Long> assetIds);

    /**
     * Validates and applies a state mutation to an individual asset on the caller's transaction connection.
     */
    IndividualAssetRecord updateAssetState(Connection connection, AssetStateMutation mutation);

    record AssetStateMutation(
            long assetId,
            OperationalState operationalState,
            AssetCondition condition,
            AllocationState allocationState,
            boolean reviewerHoldActive,
            String reviewerHoldReason,
            Long responsibleDepartmentId,
            Long individualCustodianUserId,
            long locationId,
            VerificationState verificationState,
            Instant lastVerifiedAtUtc,
            Instant retiredAtUtc,
            long updatedByUserId,
            Instant updatedAtUtc
    ) {
    }
}
