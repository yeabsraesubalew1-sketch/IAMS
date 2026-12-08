package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Collection envelope for department listing and search responses.
 */
public record DepartmentListResponse(List<DepartmentDto> departments) {

    public DepartmentListResponse {
        departments = ContractCollections.immutableList(departments);
    }
}
