package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Paginated list response for scoped interdepartmental asset transfer queries.
 */
public record AssetTransferListResponse(
        List<AssetTransferDto> transfers,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public AssetTransferListResponse {
        transfers = ContractCollections.immutableList(transfers);
    }
}
