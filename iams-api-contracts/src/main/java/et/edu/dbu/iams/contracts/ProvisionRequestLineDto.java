package et.edu.dbu.iams.contracts;

import java.time.Instant;

public record ProvisionRequestLineDto(
        long provisionRequestLineId,
        int lineNumber,
        ProvisionLineKind lineKind,
        Long assetTypeId,
        String assetTypeName,
        InventoryMode inventoryMode,
        boolean mandatoryCustodian,
        Long categoryId,
        String categoryName,
        Long proposedCategoryId,
        String proposedTypeName,
        String proposedManufacturer,
        String proposedModel,
        InventoryMode proposedInventoryMode,
        String proposedSpecifications,
        ProposedTypeStatus proposedTypeStatus,
        Long proposalResolvedByUserId,
        Instant proposalResolvedAtUtc,
        String proposalResolutionNotes,
        int requestedQuantity,
        int approvedQuantity,
        int reservedQuantity,
        int fulfilledQuantity,
        int cancelledQuantity,
        int remainingQuantity,
        ProvisionFulfillmentState lineFulfillmentState,
        String lineNotes,
        HistoricalCostEstimateDto historicalCostEstimate
) {
}
