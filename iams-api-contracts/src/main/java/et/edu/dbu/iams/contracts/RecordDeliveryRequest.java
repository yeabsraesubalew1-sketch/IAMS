package et.edu.dbu.iams.contracts;

import java.time.LocalDate;

/**
 * Payload for recording an immutable append-only physical delivery on an acquisition line.
 */
public record RecordDeliveryRequest(
        LocalDate deliveryDate,
        int quantityReceived,
        String deliveryReference,
        String notes
) {
}
