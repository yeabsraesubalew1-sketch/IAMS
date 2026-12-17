package et.edu.dbu.iams.contracts;

/**
 * Response returned by atomic individual-asset location move and custodian update endpoints.
 * {@code movement} may be {@code null} for no-op custodian updates where no state changed.
 */
public record AssetMovementResultDto(
        IndividualAssetDto asset,
        MovementHistoryDto movement
) {
}
