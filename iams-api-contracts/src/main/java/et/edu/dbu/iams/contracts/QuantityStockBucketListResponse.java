package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Paginated collection response for scoped quantity stock bucket searches.
 */
public record QuantityStockBucketListResponse(
        List<QuantityStockBucketDto> buckets,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public QuantityStockBucketListResponse {
        buckets = ContractCollections.immutableList(buckets);
    }
}
