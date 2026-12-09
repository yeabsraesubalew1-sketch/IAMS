package et.edu.dbu.iams.contracts;

/**
 * Lifecycle state of an acquisition correction adjustment note.
 */
public enum CorrectionStatus {
    PENDING_APPROVAL,
    APPLIED,
    REJECTED,
    CANCELLED
}
