package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Immutable append-only physical delivery receipt associated with an acquisition line.
 */
public record AcquisitionDeliveryDto(
        long deliveryId,
        long acquisitionLineId,
        int deliverySequence,
        LocalDate deliveryDate,
        int quantityReceived,
        String deliveryReference,
        String notes,
        long recordedByUserId,
        String recordedByDisplayName,
        Instant recordedAtUtc
) {
}
