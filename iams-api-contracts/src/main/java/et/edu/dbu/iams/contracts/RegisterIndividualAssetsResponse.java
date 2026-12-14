package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Response payload returned upon atomic registration of individual assets (preserving request item order).
 */
public record RegisterIndividualAssetsResponse(
        long acquisitionId,
        long acquisitionLineId,
        long assetTypeId,
        int cumulativeReceivedQuantity,
        int cumulativeRegisteredQuantity,
        int remainingRegistrableQuantity,
        List<IndividualAssetDto> assets
) {
    public RegisterIndividualAssetsResponse {
        assets = ContractCollections.immutableList(assets);
    }
}
