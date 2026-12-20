package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.util.List;

public record ProvisionReservationDetailDto(
        ProvisionReservationSummaryDto summary,
        List<ProvisionReservationItemDto> items,
        List<ProvisionReservationExtensionDto> extensions
) {
    public ProvisionReservationDetailDto {
        items = items == null ? List.of() : List.copyOf(items);
        extensions = extensions == null ? List.of() : List.copyOf(extensions);
    }

    public record ProvisionReservationItemDto(
            long reservationItemId,
            long assetId,
            String assetTag,
            String assetTypeName,
            ProvisionReservationItemState itemState,
            Instant updatedAtUtc
    ) {
    }

    public record ProvisionReservationExtensionDto(
            long extensionId,
            int extensionSequence,
            Instant previousExpiresAtUtc,
            Instant newExpiresAtUtc,
            int daysAdded,
            String reason,
            long extendedByUserId,
            String extendedByDisplayName,
            Instant extendedAtUtc
    ) {
    }
}
