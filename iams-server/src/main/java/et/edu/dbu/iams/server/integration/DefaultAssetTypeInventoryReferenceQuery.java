package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.server.db.DatabaseException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Default M03 implementation checking whether any acquisition line referencing {@code asset_type_id}
 * has registered inventory units ({@code cumulative_registered_quantity > 0}).
 */
public final class DefaultAssetTypeInventoryReferenceQuery implements AssetTypeInventoryReferenceQuery {

    @Override
    public boolean hasInventoryHistory(Connection connection, long assetTypeId) {
        String sql = """
                SELECT 1
                FROM acquisition_line
                WHERE asset_type_id = ?
                  AND cumulative_registered_quantity > 0
                LIMIT 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, assetTypeId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to verify inventory history for asset type.", ex);
        }
    }
}
