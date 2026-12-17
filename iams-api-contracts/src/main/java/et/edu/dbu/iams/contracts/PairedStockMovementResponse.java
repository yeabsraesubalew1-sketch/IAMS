package et.edu.dbu.iams.contracts;

/**
 * Response returned by paired quantity-stock movement endpoints (location move, transfer, return,
 * and stock allocation movement leg).
 */
public record PairedStockMovementResponse(
        boolean destinationBucketCreated,
        QuantityStockBucketDto sourceBucket,
        QuantityStockBucketDto destinationBucket,
        StockLedgerEntryDto sourceLedgerEntry,
        StockLedgerEntryDto destinationLedgerEntry
) {
}
