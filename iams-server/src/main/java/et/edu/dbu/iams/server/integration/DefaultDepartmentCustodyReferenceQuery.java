package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.util.Set;

/**
 * Safe pre-M05/unit-test default returning no blocking references when M04/M05 is not wired.
 */
public final class DefaultDepartmentCustodyReferenceQuery implements DepartmentCustodyReferenceQuery {

    @Override
    public DepartmentCustodyReferences findAndLockBlockingReferences(
            Connection connection,
            long userId,
            Set<Long> removedDepartmentIds
    ) {
        return DepartmentCustodyReferences.empty();
    }
}
