package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.OperationalRoleCode;

import java.sql.Connection;
import java.util.List;
import java.util.Set;

/**
 * Cross-module transactional gateway querying open workflow assignments affected by
 * deactivation of a Department Supervisor, Technician, or Inspector.
 */
public interface OpenWorkflowAssignmentGateway {

    /**
     * Locks and returns identifiers of open workflow assignments owned by or assigned to {@code userId}
     * within the caller's active JDBC transaction.
     */
    List<String> findAndLockOpenAssignments(
            Connection connection,
            long userId,
            Set<OperationalRoleCode> affectedRoles
    );
}
