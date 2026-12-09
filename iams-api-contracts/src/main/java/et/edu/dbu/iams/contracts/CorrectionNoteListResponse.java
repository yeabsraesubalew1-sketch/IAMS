package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Collection wrapper for acquisition correction note queries.
 */
public record CorrectionNoteListResponse(List<CorrectionNoteDto> corrections) {
    public CorrectionNoteListResponse {
        corrections = ContractCollections.immutableList(corrections);
    }
}
