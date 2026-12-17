package et.edu.dbu.iams.server.movement;

import java.time.Instant;

public record BulkAllocationRecord(
        long batchId,
        String batchCode,
        M05WorkflowEnums.BulkBatchKind batchKind,
        long targetDepartmentId,
        long targetLocationId,
        Long targetCustodianUserId,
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
