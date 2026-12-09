package et.edu.dbu.iams.contracts;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Audited correction adjustment note for acquisition cost, received quantity, or acquisition date.
 */
public record CorrectionNoteDto(
        long correctionNoteId,
        String noteCode,
        long acquisitionId,
        String acquisitionCode,
        Long acquisitionLineId,
        Integer lineNumber,
        CorrectionType correctionType,
        CorrectionStatus correctionStatus,
        boolean requiresAdminApproval,
        BigDecimal beforeUnitCost,
        BigDecimal afterUnitCost,
        String beforeCurrency,
        String afterCurrency,
        Integer beforeReceivedQuantity,
        Integer afterReceivedQuantity,
        LocalDate beforeAcquisitionDate,
        LocalDate afterAcquisitionDate,
        String reason,
        long submittedByUserId,
        String submittedByDisplayName,
        String submittedByPersonId,
        Instant submittedAtUtc,
        Long reviewedByUserId,
        String reviewedByDisplayName,
        String reviewedByPersonId,
        Instant reviewedAtUtc,
        String reviewNotes,
        Instant appliedAtUtc
) {
}
