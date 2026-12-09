package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Collection wrapper for acquisition summary queries.
 */
public record AcquisitionSummaryListResponse(List<AcquisitionSummaryDto> acquisitions) {
    public AcquisitionSummaryListResponse {
        acquisitions = ContractCollections.immutableList(acquisitions);
    }
}
