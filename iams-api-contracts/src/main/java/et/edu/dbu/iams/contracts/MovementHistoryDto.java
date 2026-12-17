package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Append-only individual asset movement and custody timeline event projection.
 */
public record MovementHistoryDto(
        long historyId,
        InventoryMovementEventType eventType,
        long assetId,
        String assetTag,
        Long bulkAllocationBatchId,
        Long transferId,
        Long fromDepartmentId,
        String fromDepartmentName,
        Long toDepartmentId,
        String toDepartmentName,
        long fromLocationId,
        String fromLocationName,
        long toLocationId,
        String toLocationName,
        Long fromCustodianUserId,
        String fromCustodianName,
        Long toCustodianUserId,
        String toCustodianName,
        AllocationState fromAllocationState,
        AllocationState toAllocationState,
        AssetCondition assetConditionAtEvent,
        String reason,
        long actedByUserId,
        String actedByPersonId,
        String requestId,
        Instant occurredAtUtc
) {
}
