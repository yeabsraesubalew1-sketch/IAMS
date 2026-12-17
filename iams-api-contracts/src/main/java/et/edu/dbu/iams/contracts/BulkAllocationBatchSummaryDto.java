package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Immutable summary projection of an M05 {@code bulk_allocation_batch} header.
 */
public record BulkAllocationBatchSummaryDto(
        long batchId,
        String batchCode,
        BulkBatchKind batchKind,
        long targetDepartmentId,
        String targetDepartmentName,
        long targetLocationId,
        String targetLocationName,
        Long targetCustodianUserId,
        String targetCustodianName,
        int itemCount,
        int totalQuantity,
        String status,
        String reason,
        long actedByUserId,
        String actedByPersonId,
        String requestId,
        Instant createdAtUtc
) {
}
