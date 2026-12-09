package et.edu.dbu.iams.server.acquisition;

import et.edu.dbu.iams.contracts.CorrectionNoteDto;
import et.edu.dbu.iams.contracts.CorrectionStatus;
import et.edu.dbu.iams.contracts.CorrectionType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Internal persistence projection for {@code acquisition_correction_note}.
 */
public record CorrectionNoteRecord(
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
    public CorrectionNoteDto toDto() {
        return new CorrectionNoteDto(
                correctionNoteId,
                noteCode,
                acquisitionId,
                acquisitionCode,
                acquisitionLineId,
                lineNumber,
                correctionType,
                correctionStatus,
                requiresAdminApproval,
                beforeUnitCost,
                afterUnitCost,
                beforeCurrency,
                afterCurrency,
                beforeReceivedQuantity,
                afterReceivedQuantity,
                beforeAcquisitionDate,
                afterAcquisitionDate,
                reason,
                submittedByUserId,
                submittedByDisplayName,
                submittedByPersonId,
                submittedAtUtc,
                reviewedByUserId,
                reviewedByDisplayName,
                reviewedByPersonId,
                reviewedAtUtc,
                reviewNotes,
                appliedAtUtc
        );
    }
}
