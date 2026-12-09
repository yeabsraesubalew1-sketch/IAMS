package et.edu.dbu.iams.contracts;

import java.time.LocalDate;
import java.util.List;

/**
 * Payload for creating a multi-line institutional acquisition.
 */
public record CreateAcquisitionRequest(
        String acquisitionCode,
        AcquisitionType acquisitionType,
        LocalDate acquisitionDate,
        String sourceDetails,
        String notes,
        List<CreateAcquisitionLineRequest> lines
) {
    public CreateAcquisitionRequest {
        lines = ContractCollections.immutableList(lines);
    }
}
