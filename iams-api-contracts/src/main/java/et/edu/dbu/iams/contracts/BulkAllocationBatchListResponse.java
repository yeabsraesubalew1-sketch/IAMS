package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Paginated list response for scoped bulk allocation batch searches.
 */
public record BulkAllocationBatchListResponse(
        List<BulkAllocationBatchSummaryDto> batches,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public BulkAllocationBatchListResponse {
        batches = ContractCollections.immutableList(batches);
    }
}
