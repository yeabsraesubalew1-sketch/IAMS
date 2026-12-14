package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Read projection of an individually tracked asset including all seven orthogonal dimensions.
 */
public record IndividualAssetDto(
        long assetId,
        String assetTag,
        String assetTagCanonical,
        String serialNumber,
        long assetTypeId,
        String assetTypeName,
        long categoryId,
        String categoryName,
        boolean borrowEligible,
        boolean mandatoryCustodian,
        long acquisitionLineId,
        long acquisitionId,
        String acquisitionCode,
        OperationalState operationalState,
        AssetCondition condition,
        AllocationState allocationState,
        boolean reviewerHoldActive,
        String reviewerHoldReason,
        Long responsibleDepartmentId,
        String responsibleDepartmentName,
        Long individualCustodianUserId,
        String individualCustodianName,
        long locationId,
        String locationName,
        VerificationState verificationState,
        Instant lastVerifiedAtUtc,
        Instant retiredAtUtc,
        DerivedAvailabilityDto derivedAvailability,
        long createdByUserId,
        long updatedByUserId,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
}
