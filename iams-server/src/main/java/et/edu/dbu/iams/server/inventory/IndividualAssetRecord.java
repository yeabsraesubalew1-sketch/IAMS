package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.VerificationState;

import java.time.Instant;

/**
 * Persistence record mirroring a row in {@code individual_asset}.
 */
public record IndividualAssetRecord(
        long assetId,
        String assetTag,
        String assetTagCanonical,
        String serialNumber,
        long assetTypeId,
        long acquisitionLineId,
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
        long createdByUserId,
        long updatedByUserId,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
}
