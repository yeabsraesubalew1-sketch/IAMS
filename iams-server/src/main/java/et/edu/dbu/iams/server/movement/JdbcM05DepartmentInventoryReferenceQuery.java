package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.server.integration.DepartmentInventoryReferenceQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Concrete M05 implementation of {@link DepartmentInventoryReferenceQuery} verifying
 * active quantity stock (Level 12), non-retired individual assets (Level 13), and open
 * M05 transfer workflows (Level 14) in canonical ascending order under caller-held
 * {@code department (Level 11 FOR UPDATE)}.
 */
public final class JdbcM05DepartmentInventoryReferenceQuery implements DepartmentInventoryReferenceQuery {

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

    private static final String TRANSFER_SQL = """
            SELECT transfer_id
            FROM asset_transfer
            WHERE (source_department_id = ? OR destination_department_id = ?)
              AND status IN ('REQUESTED', 'APPROVED', 'DISPATCHED', 'ACTIVE', 'RETURNED')
            ORDER BY transfer_id ASC
            LIMIT 1
            FOR UPDATE
            """;

    @Override
    public boolean hasActiveInventoryOrOpenWorkflows(Connection connection, long departmentId) {
        Objects.requireNonNull(connection, "connection must not be null");
        try {
            if (hasLockedSingleParamMatch(connection, STOCK_SQL, departmentId)) {
                return true;
            }
            if (hasLockedSingleParamMatch(connection, ASSET_SQL, departmentId)) {
                return true;
            }
            try (PreparedStatement stmt = connection.prepareStatement(TRANSFER_SQL)) {
                stmt.setLong(1, departmentId);
                stmt.setLong(2, departmentId);
                try (ResultSet rs = stmt.executeQuery()) {
                    return rs.next();
                }
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException(
                    "Failed to verify active department inventory and open transfer references.", ex);
        }
    }

    private static boolean hasLockedSingleParamMatch(Connection connection, String sql, long departmentId)
            throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, departmentId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }
}
