package et.edu.dbu.iams.contracts;

public record ProvisionFulfillmentResultDto(
        ProvisionFulfillmentDto fulfillment,
        BulkAllocationBatchSummaryDto bulkAllocationBatch,
        ProvisionRequestLineDto updatedLine,
        ProvisionRequestSummaryDto updatedRequestSummary
) {
}
