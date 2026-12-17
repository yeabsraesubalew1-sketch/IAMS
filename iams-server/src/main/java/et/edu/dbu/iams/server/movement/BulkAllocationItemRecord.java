package et.edu.dbu.iams.server.movement;

public record BulkAllocationItemRecord(
        long batchItemId,
        long batchId,
        int itemOrder,
        long assetId,
        long sourceLocationId,
        long targetLocationId,
        Long assignedCustodianUserId
) {
}
