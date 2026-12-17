package et.edu.dbu.iams.server.integration;

import java.sql.Connection;

/**
 * Safe fallback implementation used in isolated tests without M04/M05 wired.
 */
public final class DefaultDepartmentInventoryReferenceQuery implements DepartmentInventoryReferenceQuery {

    @Override
    public boolean hasActiveInventoryOrOpenWorkflows(Connection connection, long departmentId) {
        return false;
    }
}
