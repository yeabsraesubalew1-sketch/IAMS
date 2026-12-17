package et.edu.dbu.iams.contracts;

/**
 * Individual-asset custodian assignment, replacement, or removal request
 * ({@code PUT /api/v1/inventory/assets/{assetId}/custodian}, OD-M05-05).
 * Pass {@code custodianUserId == null} to remove custodian where {@code mandatory_custodian == false}.
 */
public record AssignAssetCustodianRequest(
        Long custodianUserId,
        String reason
) {
}
