package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.InventoryMode;

import java.math.BigDecimal;

/**
 * Verified acquisition line provenance and inherited asset-type policy returned by
 * {@link AcquisitionRegistrationGateway} to M04 inventory registration services.
 */
public record AcquisitionLineProvenance(
        long acquisitionId,
        String acquisitionCode,
        long acquisitionLineId,
        int lineNumber,
        long assetTypeId,
        long categoryId,
        InventoryMode inventoryMode,
        boolean borrowEligible,
        boolean mandatoryCustodian,
        BigDecimal effectiveUnitCost,
        String effectiveCurrency,
        int cumulativeReceivedQuantity,
        int cumulativeRegisteredQuantity,
        int remainingRegistrableQuantity
) {
}
