package et.edu.dbu.iams.contracts;

/**
 * Response returned after atomically allocating Central Pool quantity stock into a department bucket.
 */
public record AllocateStockResponse(
        BulkAllocationBatchSummaryDto batch,
        PairedStockMovementResponse movement
) {
}
