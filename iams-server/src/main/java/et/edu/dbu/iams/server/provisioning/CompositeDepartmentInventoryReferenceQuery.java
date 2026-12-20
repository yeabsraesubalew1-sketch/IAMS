package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.integration.DepartmentInventoryReferenceQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Composes M05 department archival checks (Levels 12-14) with M06 open provision-request checks (Level 15c).
 */
public final class CompositeDepartmentInventoryReferenceQuery implements DepartmentInventoryReferenceQuery {

    private final DepartmentInventoryReferenceQuery delegate;

    public CompositeDepartmentInventoryReferenceQuery(DepartmentInventoryReferenceQuery delegate) {
        this.delegate = Objects.requireNonNull(delegate);
    }

    @Override
    public boolean hasActiveInventoryOrOpenWorkflows(Connection connection, long departmentId) {
        if (delegate.hasActiveInventoryOrOpenWorkflows(connection, departmentId)) {
            return true;
        }
        String sql = """
                SELECT 1
                FROM provision_request pr
                WHERE pr.primary_department_id = ?
                  AND (
                      pr.approval_state IN ('SUBMITTED', 'DEPARTMENT_REVIEW', 'ASSET_REVIEW', 'NEEDS_CLARIFICATION')
                      OR (
                          pr.approval_state IN ('APPROVED', 'PARTIALLY_APPROVED')
                          AND EXISTS (
                              SELECT 1 FROM provision_request_line pl
                              WHERE pl.request_id = pr.request_id AND pl.is_removed = 0
                                AND (pl.remaining_quantity > 0 OR pl.reserved_quantity > 0)
                          )
                      )
                  )
                LIMIT 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, departmentId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to check M06 department archival guard.", ex);
        }
    }
}
