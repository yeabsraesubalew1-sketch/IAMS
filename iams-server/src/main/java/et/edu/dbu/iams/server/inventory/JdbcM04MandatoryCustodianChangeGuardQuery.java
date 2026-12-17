package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.server.integration.MandatoryCustodianChangeGuardQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Safe pre-M05 M04 implementation of {@link MandatoryCustodianChangeGuardQuery} (OD-M05-P01)
 * acquiring Level 13 {@code individual_asset ASC FOR UPDATE} locks inside M03's
 * {@code AssetTypeService.updateAssetType} transaction when toggling {@code mandatory_custodian}
 * from {@code false} to {@code true}.
 */
public final class JdbcM04MandatoryCustodianChangeGuardQuery implements MandatoryCustodianChangeGuardQuery {

    private static final String ASSET_SQL = """
            SELECT asset_id, allocation_state, individual_custodian_user_id
            FROM individual_asset
            WHERE asset_type_id = ?
              AND operational_state <> 'RETIRED'
            ORDER BY asset_id ASC
            FOR UPDATE
            """;

    @Override
    public boolean hasUncustodiedActiveInventoryOrOpenTransfers(Connection connection, long assetTypeId) {
        Objects.requireNonNull(connection, "connection must not be null");
        try (PreparedStatement stmt = connection.prepareStatement(ASSET_SQL)) {
            stmt.setLong(1, assetTypeId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String allocationState = rs.getString("allocation_state");
                    Long custodianUserId = rs.getObject("individual_custodian_user_id", Long.class);
                    if (("ALLOCATED".equals(allocationState) || "RESERVED".equals(allocationState))
                            && custodianUserId == null) {
                        return true;
                    }
                }
            }
            return false;
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException(
                    "Failed to verify mandatory-custodian invariant on existing individual assets.", ex);
        }
    }
}
