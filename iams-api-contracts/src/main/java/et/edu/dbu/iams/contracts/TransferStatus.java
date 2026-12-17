package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * Interdepartmental asset transfer lifecycle states (SRS Table 2.4, OD-M05-04, OD-M05-07, OD-M05-11).
 */
public enum TransferStatus {
    REQUESTED(true),
    APPROVED(true),
    DISPATCHED(true),
    ACTIVE(true),
    RETURNED(true),
    COMPLETED(false),
    REJECTED(false),
    CANCELLED(false);

    private final boolean open;

    TransferStatus(boolean open) {
        this.open = open;
    }

    @JsonIgnore
    public boolean isOpen() {
        return open;
    }
}
