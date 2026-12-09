package et.edu.dbu.iams.contracts;

import java.time.LocalDate;

/**
 * Payload for an audited ASSET_MANAGER date correction on an acquisition header.
 */
public record CreateDateCorrectionRequest(
        LocalDate newAcquisitionDate,
        String reason
) {
}
