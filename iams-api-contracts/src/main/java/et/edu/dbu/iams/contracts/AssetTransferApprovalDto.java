package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Append-only approval or rejection decision projection for a single transfer party slot.
 */
public record AssetTransferApprovalDto(
        long approvalId,
        long transferId,
        TransferApprovalPhase approvalPhase,
        TransferApprovalParty requiredParty,
        ApprovalDecision decision,
        long decidedByUserId,
        String decidedByPersonId,
        String decisionNotes,
        String requestId,
        Instant decidedAtUtc
) {
}
