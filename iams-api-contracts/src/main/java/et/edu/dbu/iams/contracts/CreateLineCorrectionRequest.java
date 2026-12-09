package et.edu.dbu.iams.contracts;

import java.math.BigDecimal;

/**
 * Payload for submitting a line-level COST_CORRECTION (pending Admin approval)
 * or RECEIVED_QUANTITY_CORRECTION (applied atomically by ASSET_MANAGER).
 */
public record CreateLineCorrectionRequest(
        CorrectionType correctionType,
        BigDecimal newUnitCost,
        String newCurrency,
        Integer newCumulativeReceivedQuantity,
        String reason
) {
}
