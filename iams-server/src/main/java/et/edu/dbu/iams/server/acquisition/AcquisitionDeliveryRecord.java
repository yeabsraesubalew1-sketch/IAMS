package et.edu.dbu.iams.server.acquisition;

import et.edu.dbu.iams.contracts.AcquisitionDeliveryDto;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Internal persistence projection for immutable append-only {@code acquisition_delivery}.
 */
public record AcquisitionDeliveryRecord(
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
    public AcquisitionDeliveryDto toDto() {
        return new AcquisitionDeliveryDto(
                deliveryId,
                acquisitionLineId,
                deliverySequence,
                deliveryDate,
                quantityReceived,
                deliveryReference,
                notes,
                recordedByUserId,
                recordedByDisplayName,
                recordedAtUtc
        );
    }
}
