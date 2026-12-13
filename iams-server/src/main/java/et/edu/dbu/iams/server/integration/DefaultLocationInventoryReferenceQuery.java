package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Default pre-M04 implementation of {@link LocationInventoryReferenceQuery}.
 * Returns {@code false} when M04 inventory tables have not been migrated yet, fails closed with HTTP 503
 * if only one of the two M04 tables is present, and executes indexed {@code FOR UPDATE} current reads in
 * canonical hierarchy order ({@code quantity_stock_bucket -> individual_asset}) once M04 schema is present.
 */
public final class DefaultLocationInventoryReferenceQuery implements LocationInventoryReferenceQuery {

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
        boolean hasBucketTable = hasTable(connection, "quantity_stock_bucket");
        boolean hasAssetTable = hasTable(connection, "individual_asset");

        if (!hasBucketTable && !hasAssetTable) {
            return false;
        }
        if (hasBucketTable != hasAssetTable) {
            throw new ApiException(
                    503,
                    ApiErrorCodes.SERVICE_UNAVAILABLE,
                    "M04 inventory tables are partially initialized; cannot safely verify location references."
            );
        }

        if (existsCurrentRead(connection, BUCKET_CURRENT_READ_SQL, locationId)) {
            return true;
        }
        return existsCurrentRead(connection, ASSET_CURRENT_READ_SQL, locationId);
    }

    private static boolean existsCurrentRead(Connection connection, String sql, long locationId) {
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, locationId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to verify active inventory references for location.", ex);
        }
    }

    private static boolean hasTable(Connection connection, String tableName) {
        String sql = """
                SELECT 1
                FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = ?
                LIMIT 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, tableName);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to inspect inventory schema availability.", ex);
        }
    }
}
