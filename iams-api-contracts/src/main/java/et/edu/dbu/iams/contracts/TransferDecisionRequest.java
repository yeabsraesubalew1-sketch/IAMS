package et.edu.dbu.iams.contracts;

/**
 * Three-party transfer approval or rejection request used by {@code /approve}, {@code /reject},
 * and {@code /conversion-decisions} endpoints (OD-M05-03, OD-M05-04, OD-M05-11).
 * {@code notes} is mandatory when {@code decision == REJECT}.
 */
public record TransferDecisionRequest(
        TransferApprovalParty requiredParty,
        ApprovalDecision decision,
        String notes,
        Long expectedVersion
) {
}
