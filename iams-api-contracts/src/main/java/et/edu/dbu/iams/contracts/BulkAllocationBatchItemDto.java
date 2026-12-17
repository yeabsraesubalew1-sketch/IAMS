package et.edu.dbu.iams.contracts;

/**
 * Immutable item projection inside an {@link BulkBatchKind#INDIVIDUAL_ASSETS} allocation batch.
 */
public record BulkAllocationBatchItemDto(
        long batchItemId,
        long batchId,
        int itemOrder,
        long assetId,
        String assetTag,
        long sourceLocationId,
        String sourceLocationName,
        long targetLocationId,
        String targetLocationName,
        Long assignedCustodianUserId,
        String assignedCustodianName
) {
}
