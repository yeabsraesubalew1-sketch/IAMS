package et.edu.dbu.iams.contracts;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Line specification inside a multi-line acquisition creation request.
 */
public record CreateAcquisitionLineRequest(
        Long assetTypeId,
        BigDecimal unitCost,
        String currency,
        Integer expectedQuantity,
        Integer initialReceivedQuantity,
        LocalDate initialDeliveryDate,
        String initialDeliveryReference,
        String initialDeliveryNotes,
        Long originatingProvisionRequestLineId,
        String lineNotes
) {
}
