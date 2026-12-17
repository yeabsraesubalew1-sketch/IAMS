package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Response returned after atomically allocating {@code 1..N} individual assets from Central Pool.
 */
public record AllocateIndividualAssetsResponse(
        BulkAllocationBatchSummaryDto batch,
        List<IndividualAssetDto> allocatedAssets
) {
    public AllocateIndividualAssetsResponse {
        allocatedAssets = ContractCollections.immutableList(allocatedAssets);
    }
}
