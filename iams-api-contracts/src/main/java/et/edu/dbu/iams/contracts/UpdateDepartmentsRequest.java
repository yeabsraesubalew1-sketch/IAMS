package et.edu.dbu.iams.contracts;

import java.util.Set;

/**
 * Request payload replacing a user's active permanent department memberships.
 */
public record UpdateDepartmentsRequest(
        Set<Long> departmentIds,
        String reason
) {
    public UpdateDepartmentsRequest {
        departmentIds = ContractCollections.immutableSet(departmentIds);
    }
}
