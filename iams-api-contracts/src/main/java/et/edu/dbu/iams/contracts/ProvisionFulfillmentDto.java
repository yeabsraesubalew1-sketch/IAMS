package et.edu.dbu.iams.contracts;

import java.time.Instant;

public record ProvisionFulfillmentDto(
        long fulfillmentId,
        String fulfillmentCode,
        long requestId,
        long provisionRequestLineId,
        Long reservationId,
        ProvisionFulfillmentChannel fulfillmentChannel,
        Long bulkAllocationBatchId,
        String bulkAllocationBatchCode,
        int quantityFulfilled,
        String notes,
        long fulfilledByUserId,
        String fulfilledByDisplayName,
        Instant fulfilledAtUtc
) {
}
