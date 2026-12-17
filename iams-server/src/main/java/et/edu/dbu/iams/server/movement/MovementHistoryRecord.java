package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;

import java.time.Instant;

public record MovementHistoryRecord(
        long historyId,
        M05WorkflowEnums.InventoryMovementEventType eventType,
        long assetId,
        Long bulkAllocationBatchId,
        Long transferId,
        Long fromDepartmentId,
        Long toDepartmentId,
        long fromLocationId,
        long toLocationId,
        Long fromCustodianUserId,
        Long toCustodianUserId,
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
