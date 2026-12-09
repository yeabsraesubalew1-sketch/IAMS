package et.edu.dbu.iams.contracts;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Detailed view of a single acquisition line including original vs. effective values and delivery log.
 */
public record AcquisitionLineDto(
        long acquisitionLineId,
        long acquisitionId,
        int lineNumber,
        long assetTypeId,
        String assetTypeName,
        long categoryId,
        String categoryName,
        InventoryMode inventoryMode,
        BigDecimal originalUnitCost,
        String originalCurrency,
        BigDecimal effectiveUnitCost,
        String effectiveCurrency,
        Integer expectedQuantity,
        int cumulativeReceivedQuantity,
        int cumulativeRegisteredQuantity,
        int remainingRegistrableQuantity,
        boolean overExpected,
        Long originatingProvisionRequestLineId,
        String lineNotes,
        Instant createdAtUtc,
        Instant updatedAtUtc,
        List<AcquisitionDeliveryDto> deliveries
) {
    public AcquisitionLineDto {
        deliveries = ContractCollections.immutableList(deliveries);
    }
}
