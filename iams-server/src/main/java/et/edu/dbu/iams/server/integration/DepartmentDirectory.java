package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.util.Set;

/**
 * Cross-module read-only boundary for validating M02-owned departments
 * inside the caller's active JDBC transaction.
 */
public interface DepartmentDirectory {

    /**
     * Returns any requested department identifiers that do not exist or are not ACTIVE.
     */
    Set<Long> findMissingOrInactiveDepartments(Connection connection, Set<Long> departmentIds);
}
