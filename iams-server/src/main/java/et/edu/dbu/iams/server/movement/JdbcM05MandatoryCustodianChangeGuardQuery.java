package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.server.integration.MandatoryCustodianChangeGuardQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Concrete M05 implementation of {@link MandatoryCustodianChangeGuardQuery} (OD-M05-P01)
 * executing strictly in {@code individual_asset ASC (Level 13 FOR UPDATE) -> asset_transfer ASC
 * (Level 14 FOR UPDATE)} order inside M03's {@code AssetTypeService.updateAssetType} transaction
 * under caller-held {@code asset_category (Level 3)} and {@code asset_type (Level 4)}.
 */
public final class JdbcM05MandatoryCustodianChangeGuardQuery implements MandatoryCustodianChangeGuardQuery {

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
        List<Long> nonRetiredAssetIds = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(ASSET_SQL)) {
            stmt.setLong(1, assetTypeId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long assetId = rs.getLong("asset_id");
                    String allocationState = rs.getString("allocation_state");
                    Long custodianUserId = rs.getObject("individual_custodian_user_id", Long.class);
                    if (("ALLOCATED".equals(allocationState) || "RESERVED".equals(allocationState))
                            && custodianUserId == null) {
                        return true;
                    }
                    nonRetiredAssetIds.add(assetId);
                }
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException(
                    "Failed to verify mandatory-custodian invariant on individual assets.", ex);
        }

        if (nonRetiredAssetIds.isEmpty()) {
            return false;
        }

        String placeholders = nonRetiredAssetIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        String transferSql = """
                SELECT transfer_id, destination_custodian_user_id
                FROM asset_transfer
                WHERE asset_id IN (%s)
                  AND status IN ('REQUESTED', 'APPROVED', 'DISPATCHED', 'ACTIVE', 'RETURNED')
                ORDER BY transfer_id ASC
                FOR UPDATE
                """.formatted(placeholders);
        try (PreparedStatement stmt = connection.prepareStatement(transferSql)) {
            int idx = 1;
            for (Long assetId : nonRetiredAssetIds) {
                stmt.setLong(idx++, assetId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (rs.getObject("destination_custodian_user_id", Long.class) == null) {
                        return true;
                    }
                }
            }
            return false;
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException(
                    "Failed to verify mandatory-custodian invariant on open transfers.", ex);
        }
    }
}
