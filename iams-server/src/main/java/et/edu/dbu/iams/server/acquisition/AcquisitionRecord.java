package et.edu.dbu.iams.server.acquisition;

import et.edu.dbu.iams.contracts.AcquisitionSummaryDto;
import et.edu.dbu.iams.contracts.AcquisitionType;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Internal persistence projection for {@code acquisition}.
 */
public record AcquisitionRecord(
        long acquisitionId,
        String acquisitionCode,
        String acquisitionCodeCanonical,
        AcquisitionType acquisitionType,
        LocalDate originalAcquisitionDate,
        LocalDate effectiveAcquisitionDate,
        String sourceDetails,
        String notes,
        long createdByUserId,
        String createdByDisplayName,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
    public AcquisitionSummaryDto toSummaryDto(
            int lineCount,
            Integer totalExpectedQuantity,
            int totalReceivedQuantity,
            int totalRegisteredQuantity,
            int pendingCostCorrectionCount
    ) {
        return new AcquisitionSummaryDto(
                acquisitionId,
                acquisitionCode,
                acquisitionType,
                originalAcquisitionDate,
                effectiveAcquisitionDate,
                sourceDetails,
                notes,
                lineCount,
                totalExpectedQuantity,
                totalReceivedQuantity,
                totalRegisteredQuantity,
                pendingCostCorrectionCount,
                createdByUserId,
                createdByDisplayName,
                createdAtUtc,
                updatedAtUtc
        );
    }
}
