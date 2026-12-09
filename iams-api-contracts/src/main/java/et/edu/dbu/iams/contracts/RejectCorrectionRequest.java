package et.edu.dbu.iams.contracts;

/**
 * Payload for Institutional Administrator rejection of a pending COST_CORRECTION note.
 */
public record RejectCorrectionRequest(String reason) {
}
