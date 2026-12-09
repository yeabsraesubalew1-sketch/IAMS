package et.edu.dbu.iams.contracts;

/**
 * Payload for Institutional Administrator approval of a pending COST_CORRECTION note.
 */
public record ApproveCorrectionRequest(String reviewNotes) {
}
