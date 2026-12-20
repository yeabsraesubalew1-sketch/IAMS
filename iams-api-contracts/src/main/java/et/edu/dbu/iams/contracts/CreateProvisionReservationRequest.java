package et.edu.dbu.iams.contracts;

import java.util.List;

public record CreateProvisionReservationRequest(
        long requestExpectedVersion,
        ProvisionReservationKind reservationKind,
        List<Long> assetIds,
        Long sourceBucketId,
        Integer quantity,
        Integer durationDays
) {
    public CreateProvisionReservationRequest {
        assetIds = assetIds == null ? List.of() : List.copyOf(assetIds);
    }
}
