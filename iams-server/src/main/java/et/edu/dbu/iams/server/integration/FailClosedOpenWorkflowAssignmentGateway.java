package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.util.List;
import java.util.Set;

/**
 * Fail-closed implementation used until the owning workflow module is implemented.
 * Prevents deactivation from silently stranding open workflow assignments.
 */
public final class FailClosedOpenWorkflowAssignmentGateway implements OpenWorkflowAssignmentGateway {

    @Override
    public List<String> findAndLockOpenAssignments(
            Connection connection,
            long userId,
            Set<OperationalRoleCode> affectedRoles
    ) {
        throw new ApiException(
                503,
                ApiErrorCodes.SERVICE_UNAVAILABLE,
                "Workflow assignment integration is unavailable; cannot safely deactivate workflow officer."
        );
    }
}
