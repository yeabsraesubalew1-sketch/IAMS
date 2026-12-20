package et.edu.dbu.iams.contracts;

import java.time.Instant;

public record ProvisionApprovalHistoryDto(
        long approvalHistoryId,
        int approvalCycle,
        String actionSlot,
        Long lineId,
        String decision,
        long actorUserId,
        String actorDisplayName,
        String fromState,
        String toState,
        String reason,
        Instant occurredAtUtc
) {
}
