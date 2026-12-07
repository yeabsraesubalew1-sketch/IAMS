package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.util.List;

/**
 * Fail-closed implementation used until the owning workflow/notification module is implemented.
 */
public final class FailClosedEscalationQueueGateway implements EscalationQueueGateway {

    @Override
    public int escalateOpenAssignments(
            Connection connection,
            long deactivatedUserId,
            List<String> assignmentRefs,
            String requestId
    ) {
        if (assignmentRefs == null || assignmentRefs.isEmpty()) {
            return 0;
        }
        throw new ApiException(
                503,
                ApiErrorCodes.SERVICE_UNAVAILABLE,
                "Escalation queue integration is unavailable; cannot deactivate user with open workflow assignments."
        );
    }
}
