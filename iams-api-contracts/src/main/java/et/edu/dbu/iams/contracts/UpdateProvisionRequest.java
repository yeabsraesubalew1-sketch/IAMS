package et.edu.dbu.iams.contracts;

import java.util.List;

public record UpdateProvisionRequest(
        long expectedVersion,
        String title,
        String justification,
        Long linkedParentRequestId,
        boolean clearLinkedParentRequest,
        List<ProvisionRequestLineInput> lines
) {
    public UpdateProvisionRequest {
        lines = lines == null ? null : List.copyOf(lines);
    }
}
