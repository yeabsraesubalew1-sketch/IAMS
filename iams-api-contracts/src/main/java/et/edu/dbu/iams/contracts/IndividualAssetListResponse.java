package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Paginated collection response for scoped individual asset searches.
 */
public record IndividualAssetListResponse(
        List<IndividualAssetDto> assets,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public IndividualAssetListResponse {
        assets = ContractCollections.immutableList(assets);
    }
}
