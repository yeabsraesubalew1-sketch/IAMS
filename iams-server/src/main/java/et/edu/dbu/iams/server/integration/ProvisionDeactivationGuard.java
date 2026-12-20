package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.util.List;
import java.util.Set;

/**
 * M01 governance guard invoked under {@code governance_lock} (Level 1) after Level 14 transfer checks.
 * Blocks deactivation or department membership removal of the sole remaining eligible active supervisor
 * for open {@code DEPARTMENT_REVIEW} provision requests.
 */
public interface ProvisionDeactivationGuard {

    ProvisionDeactivationGuard NO_OP = (connection, userId, personIdCanonical, removedDepartmentIds) -> List.of();

    List<String> findAndLockBlockingProvisionRequestCodes(
            Connection connection,
            long userId,
            String personIdCanonical,
            Set<Long> removedDepartmentIds
    );
}
