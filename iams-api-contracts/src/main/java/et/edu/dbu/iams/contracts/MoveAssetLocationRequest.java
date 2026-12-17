package et.edu.dbu.iams.contracts;

/**
 * Direct atomic individual-asset location move request ({@code POST /api/v1/inventory/assets/{assetId}/location-move},
 * OD-M05-06). Preserves responsible department, custodian, and allocation state.
 */
public record MoveAssetLocationRequest(
        Long targetLocationId,
        String reason
) {
}
