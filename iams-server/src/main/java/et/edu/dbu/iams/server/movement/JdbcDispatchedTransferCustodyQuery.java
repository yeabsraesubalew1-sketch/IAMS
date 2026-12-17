package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.server.integration.DispatchedTransferCustodyQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Concrete M05 implementation of {@link DispatchedTransferCustodyQuery} used by
 * {@code UserAccountService.enforceLastAdminAndCustodyRemovalGuards} strictly when
 * revoking or removing {@code ASSET_CUSTODIAN}. Locks matching {@code asset_transfer} rows in
 * ascending {@code transfer_id ASC FOR UPDATE} order via {@code idx_at_dst_custodian}.
 */
public final class JdbcDispatchedTransferCustodyQuery implements DispatchedTransferCustodyQuery {

    private static final String SQL = """
            SELECT transfer_code
            FROM asset_transfer
            WHERE destination_custodian_user_id = ?
              AND status = 'DISPATCHED'
            ORDER BY transfer_id ASC
            FOR UPDATE
            """;

    @Override
    public List<String> findAndLockDispatchedDestinationTransferCodes(Connection connection, long userId) {
        Objects.requireNonNull(connection, "connection must not be null");
        List<String> transferCodes = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(SQL)) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    transferCodes.add(rs.getString("transfer_code"));
                }
            }
            return Collections.unmodifiableList(transferCodes);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException(
                    "Failed to verify dispatched transfer destination custody.", ex);
        }
    }
}
