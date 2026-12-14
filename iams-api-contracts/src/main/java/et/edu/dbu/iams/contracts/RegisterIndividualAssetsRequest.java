package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Atomic batch registration request for 1..N individually tracked assets from a single acquisition line.
 */
public record RegisterIndividualAssetsRequest(
        Long acquisitionId,
        Long acquisitionLineId,
        Long assetTypeId,
        List<RegisterIndividualAssetItemRequest> items
) {
    public RegisterIndividualAssetsRequest {
        items = ContractCollections.immutableList(items);
    }
}
