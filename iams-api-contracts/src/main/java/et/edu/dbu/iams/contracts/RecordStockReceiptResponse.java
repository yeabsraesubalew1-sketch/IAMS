package et.edu.dbu.iams.contracts;

/**
 * Response payload returned after committing an atomic stock receipt movement.
 */
public record RecordStockReceiptResponse(
        long acquisitionId,
        long acquisitionLineId,
        long assetTypeId,
        int cumulativeReceivedQuantity,
        int cumulativeRegisteredQuantity,
        int remainingRegistrableQuantity,
        boolean bucketCreated,
        QuantityStockBucketDto bucket,
        StockLedgerEntryDto ledgerEntry
) {
}
