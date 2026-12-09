package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Summary representation of a multi-line acquisition header for list/filter views.
 */
public record AcquisitionSummaryDto(
        long acquisitionId,
        String acquisitionCode,
        AcquisitionType acquisitionType,
        LocalDate originalAcquisitionDate,
        LocalDate effectiveAcquisitionDate,
        String sourceDetails,
        String notes,
        int lineCount,
        Integer totalExpectedQuantity,
        int totalReceivedQuantity,
        int totalRegisteredQuantity,
        int pendingCostCorrectionCount,
        long createdByUserId,
        String createdByDisplayName,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
}
