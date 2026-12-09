package et.edu.dbu.iams.server.acquisition;

import et.edu.dbu.iams.contracts.AcquisitionDeliveryDto;
import et.edu.dbu.iams.contracts.AcquisitionLineDto;
import et.edu.dbu.iams.contracts.InventoryMode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Internal persistence projection for {@code acquisition_line} joined with asset type & category metadata.
 */
public record AcquisitionLineRecord(
        long acquisitionLineId,
        long acquisitionId,
        int lineNumber,
        long assetTypeId,
        String assetTypeName,
        long categoryId,
        String categoryName,
        InventoryMode inventoryMode,
        boolean borrowEligible,
        boolean mandatoryCustodian,
        BigDecimal originalUnitCost,
        String originalCurrency,
        BigDecimal effectiveUnitCost,
        String effectiveCurrency,
        Integer expectedQuantity,
        int cumulativeReceivedQuantity,
        int cumulativeRegisteredQuantity,
        Long originatingProvisionRequestLineId,
        String lineNotes,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
    public int remainingRegistrableQuantity() {
        return Math.max(0, cumulativeReceivedQuantity - cumulativeRegisteredQuantity);
    }

    public boolean overExpected() {
        return expectedQuantity != null && cumulativeReceivedQuantity > expectedQuantity;
    }

    public AcquisitionLineDto toDto(List<AcquisitionDeliveryDto> deliveries) {
        return new AcquisitionLineDto(
                acquisitionLineId,
                acquisitionId,
                lineNumber,
                assetTypeId,
                assetTypeName,
                categoryId,
                categoryName,
                inventoryMode,
                originalUnitCost,
                originalCurrency,
                effectiveUnitCost,
                effectiveCurrency,
                expectedQuantity,
                cumulativeReceivedQuantity,
                cumulativeRegisteredQuantity,
                remainingRegistrableQuantity(),
                overExpected(),
                originatingProvisionRequestLineId,
                lineNotes,
                createdAtUtc,
                updatedAtUtc,
                deliveries
        );
    }
}
