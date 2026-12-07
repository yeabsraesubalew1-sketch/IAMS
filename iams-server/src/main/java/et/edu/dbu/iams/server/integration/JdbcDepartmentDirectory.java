package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * JDBC adapter reading M02's canonical {@code department} table using the caller's connection.
 * Fails closed with HTTP 503 if M02 schema is absent.
 */
public final class JdbcDepartmentDirectory implements DepartmentDirectory {

    @Override
    public Set<Long> findMissingOrInactiveDepartments(Connection connection, Set<Long> departmentIds) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (departmentIds == null || departmentIds.isEmpty()) {
            return Set.of();
        }

        String placeholders = departmentIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = "SELECT department_id FROM department WHERE active_status = 'ACTIVE' AND department_id IN ("
                + placeholders + ")";

        Set<Long> activeIds = new LinkedHashSet<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long departmentId : departmentIds) {
                stmt.setLong(idx++, departmentId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    activeIds.add(rs.getLong(1));
                }
            }
        } catch (SQLException ex) {
            if ("42S02".equals(ex.getSQLState()) || ex.getErrorCode() == 1146) {
                throw new ApiException(
                        503,
                        ApiErrorCodes.SERVICE_UNAVAILABLE,
                        "Department directory is unavailable until M02 migration is applied."
                );
            }
            throw new DatabaseException("Failed to validate department references.", ex);
        }

        Set<Long> missing = new LinkedHashSet<>();
        for (Long id : departmentIds) {
            if (!activeIds.contains(id)) {
                missing.add(id);
            }
        }
        return missing;
    }
}
