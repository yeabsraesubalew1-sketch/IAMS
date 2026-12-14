package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.server.integration.AssetTypeInventoryReferenceQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Concrete M04 implementation of {@link AssetTypeInventoryReferenceQuery} checking M03 registration counts
 * as well as real M04 {@code individual_asset} and {@code quantity_stock_ledger} history.
 */
public final class JdbcAssetTypeInventoryReferenceQuery implements AssetTypeInventoryReferenceQuery {

    private static final String ACQ_LINE_SQL = """
            SELECT 1
            FROM acquisition_line
            WHERE asset_type_id = ?
              AND cumulative_registered_quantity > 0
            LIMIT 1
            """;

    private static final String INDIVIDUAL_ASSET_SQL = """
            SELECT 1
            FROM individual_asset
            WHERE asset_type_id = ?
            LIMIT 1
            """;

    private static final String STOCK_LEDGER_SQL = """
            SELECT 1
            FROM quantity_stock_ledger qsl
            JOIN quantity_stock_bucket qsb ON qsb.bucket_id = qsl.bucket_id
            WHERE qsb.asset_type_id = ?
            LIMIT 1
            """;

    @Override
    public boolean hasInventoryHistory(Connection connection, long assetTypeId) {
        Objects.requireNonNull(connection, "connection must not be null");
        return exists(connection, ACQ_LINE_SQL, assetTypeId)
                || exists(connection, INDIVIDUAL_ASSET_SQL, assetTypeId)
                || exists(connection, STOCK_LEDGER_SQL, assetTypeId);
    }

    private static boolean exists(Connection connection, String sql, long assetTypeId) {
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, assetTypeId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to verify inventory history for asset type.", ex);
        }
    }
}
