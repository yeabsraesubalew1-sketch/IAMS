package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Full acquisition detail including immutable original vs. effective header dates,
 * line items with delivery history, and correction adjustment notes.
 */
public record AcquisitionDetailDto(
        long acquisitionId,
        String acquisitionCode,
        AcquisitionType acquisitionType,
        LocalDate originalAcquisitionDate,
        LocalDate effectiveAcquisitionDate,
        String sourceDetails,
        String notes,
        long createdByUserId,
        String createdByDisplayName,
        Instant createdAtUtc,
        Instant updatedAtUtc,
        List<AcquisitionLineDto> lines,
        List<CorrectionNoteDto> correctionNotes
) {
    public AcquisitionDetailDto {
        lines = ContractCollections.immutableList(lines);
        correctionNotes = ContractCollections.immutableList(correctionNotes);
    }
}
