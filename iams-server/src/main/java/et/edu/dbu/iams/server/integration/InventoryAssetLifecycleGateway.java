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
 *
 * <p>Enforces the approved global lock hierarchy ({@code location (ASC) -> individual_asset (ASC)}),
 * active physical-location validation for all locations holding or receiving active inventory,
 * and all orthogonal state/pool/retirement invariants.
 *
 * <p><strong>Enforceable caller precondition:</strong> Callers that need to inspect and lock
 * multiple assets before relocating any asset to a new {@code locationId} MUST pre-lock all
 * destination {@code locationId}s alongside the target assets via
 * {@link #lockActiveLocationsAndAssetsForUpdate(Connection, List, List)} so that every
 * {@code location} lock is acquired strictly before any {@code individual_asset} lock.
 */
public interface InventoryAssetLifecycleGateway {

    /**
     * Locks each distinct current location of {@code assetIds} in ascending {@code location_id ASC}
     * order ({@code FOR UPDATE}), verifies non-retired assets currently reside at {@code ACTIVE}
     * locations, and then locks {@code assetIds} in ascending {@code asset_id ASC} order.
     */
    List<IndividualAssetRecord> lockAssetsForUpdate(Connection connection, List<Long> assetIds);

    /**
     * Locks all distinct {@code targetLocationIds} together with the current locations of
     * {@code assetIds} in ascending {@code location_id ASC} order ({@code FOR UPDATE}), validates
     * every target location and every non-retired asset's current location is {@code ACTIVE}
     * (throwing {@code 409 CONFLICT} on any {@code ARCHIVED} location), and then locks distinct
     * {@code assetIds} in ascending {@code asset_id ASC} order.
     */
    List<IndividualAssetRecord> lockActiveLocationsAndAssetsForUpdate(
            Connection connection,
            List<Long> targetLocationIds,
            List<Long> assetIds
    );

    /**
     * Validates and applies a state mutation to an individual asset on the caller's transaction
     * connection, locking affected locations ({@code location_id ASC}) before {@code assetId} and
     * rejecting any assignment of active or relocated inventory to an {@code ARCHIVED} location.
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
