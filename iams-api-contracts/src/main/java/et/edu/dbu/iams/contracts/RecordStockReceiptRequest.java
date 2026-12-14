package et.edu.dbu.iams.contracts;

/**
 * Request payload to record an initial RECEIPT movement into a Central Pool quantity stock bucket
 * from an M03 acquisition line.
 */
public record RecordStockReceiptRequest(
        Long acquisitionId,
        Long acquisitionLineId,
        Long assetTypeId,
        Long locationId,
        Integer quantityDelta
) {
}
