package et.edu.dbu.iams.server.movement;

import java.time.Instant;

public record AssetTransferApprovalRecord(
        long approvalId,
        long transferId,
        M05WorkflowEnums.TransferApprovalPhase approvalPhase,
        M05WorkflowEnums.TransferApprovalParty requiredParty,
        M05WorkflowEnums.ApprovalDecision decision,
        long decidedByUserId,
        String decidedByPersonId,
        String decisionNotes,
        String requestId,
        Instant decidedAtUtc
) {
}
