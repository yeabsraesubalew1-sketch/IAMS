package et.edu.dbu.iams.contracts;

import java.util.List;

public record CreateProvisionRequest(
        long primaryDepartmentId,
        String title,
        String justification,
        Long linkedParentRequestId,
        List<ProvisionRequestLineInput> lines
) {
    public CreateProvisionRequest {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }
}
