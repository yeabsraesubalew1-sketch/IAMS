package et.edu.dbu.iams.contracts;

import java.util.List;

public record CreateProvisionFulfillmentRequest(
        long requestExpectedVersion,
        Long reservationId,
        Long reservationExpectedVersion,
        ProvisionReservationKind fulfillmentKind,
        long targetLocationId,
        Long targetCustodianUserId,
        List<Long> assetIds,
        Long sourceBucketId,
        Integer quantity,
        String batchCode,
        String notes
) {
    public CreateProvisionFulfillmentRequest {
        assetIds = assetIds == null ? List.of() : List.copyOf(assetIds);
    }
}
