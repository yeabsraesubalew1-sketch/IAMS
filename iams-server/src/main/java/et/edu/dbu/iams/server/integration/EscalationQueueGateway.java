package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.util.List;

/**
 * Cross-module transactional gateway routing open workflow assignments to the
 * Escalation and Reassignment Queue within the caller's active JDBC transaction.
 */
public interface EscalationQueueGateway {

    /**
     * Atomically reroutes the supplied open assignments to the Escalation Queue
     * inside the caller's active transaction connection. Returns count escalated.
     */
    int escalateOpenAssignments(
            Connection connection,
            long deactivatedUserId,
            List<String> assignmentRefs,
            String requestId
    );
}
