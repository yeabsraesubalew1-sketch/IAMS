package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.server.integration.DepartmentInventoryReferenceQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Safe pre-M05 M04 implementation of {@link DepartmentInventoryReferenceQuery} verifying
 * positive quantity stock (Level 12) and active individual assets (Level 13) for a department
 * inside the caller's {@code DepartmentService.archiveDepartment} transaction.
 */
public final class JdbcM04DepartmentInventoryReferenceQuery implements DepartmentInventoryReferenceQuery {

    private static final String STOCK_SQL = """
            SELECT bucket_id
            FROM quantity_stock_bucket
            WHERE responsible_department_id = ?
              AND on_hand_quantity > 0
            ORDER BY bucket_id ASC
            LIMIT 1
            FOR UPDATE
            """;

    private static final String ASSET_SQL = """
            SELECT asset_id
            FROM individual_asset
            WHERE responsible_department_id = ?
              AND operational_state <> 'RETIRED'
            ORDER BY asset_id ASC
            LIMIT 1
            FOR UPDATE
            """;

    @Override
    public boolean hasActiveInventoryOrOpenWorkflows(Connection connection, long departmentId) {
        Objects.requireNonNull(connection, "connection must not be null");
        try {
            if (hasLockedMatch(connection, STOCK_SQL, departmentId)) {
                return true;
            }
            return hasLockedMatch(connection, ASSET_SQL, departmentId);
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException(
                    "Failed to verify active department inventory references.", ex);
        }
    }

    private static boolean hasLockedMatch(Connection connection, String sql, long departmentId) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, departmentId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }
}
