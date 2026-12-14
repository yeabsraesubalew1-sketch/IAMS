package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.server.integration.LocationInventoryReferenceQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Concrete M04 implementation of {@link LocationInventoryReferenceQuery} executing indexed
 * {@code FOR UPDATE} current reads against {@code quantity_stock_bucket} and {@code individual_asset}
 * in canonical global lock order ({@code quantity_stock_bucket -> individual_asset}).
 */
public final class JdbcLocationInventoryReferenceQuery implements LocationInventoryReferenceQuery {

    private static final String BUCKET_CURRENT_READ_SQL = """
            SELECT 1
            FROM quantity_stock_bucket
            WHERE location_id = ? AND on_hand_quantity > 0
            LIMIT 1
            FOR UPDATE
            """;

    private static final String ASSET_CURRENT_READ_SQL = """
            SELECT 1
            FROM individual_asset
            WHERE location_id = ? AND operational_state <> 'RETIRED'
            LIMIT 1
            FOR UPDATE
            """;

    @Override
    public boolean hasActiveInventory(Connection connection, long locationId) {
        Objects.requireNonNull(connection, "connection must not be null");
        return existsCurrentRead(connection, BUCKET_CURRENT_READ_SQL, locationId)
                || existsCurrentRead(connection, ASSET_CURRENT_READ_SQL, locationId);
    }

    private static boolean existsCurrentRead(Connection connection, String sql, long locationId) {
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, locationId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to verify active inventory references for location.", ex);
        }
    }
}
