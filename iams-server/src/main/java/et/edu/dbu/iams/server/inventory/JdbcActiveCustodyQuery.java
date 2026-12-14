package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.server.integration.ActiveCustodyQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Concrete M04 implementation of {@link ActiveCustodyQuery} querying {@code individual_asset}
 * in ascending {@code asset_id} lock order under the caller's {@code TransactionManager} connection.
 */
public final class JdbcActiveCustodyQuery implements ActiveCustodyQuery {

    private static final String SQL = """
            SELECT asset_tag
            FROM individual_asset
            WHERE individual_custodian_user_id = ?
              AND operational_state <> 'RETIRED'
            ORDER BY asset_id ASC
            FOR UPDATE
            """;

    @Override
    public List<String> findAndLockActiveCustodyTags(Connection connection, long userId) {
        Objects.requireNonNull(connection, "connection must not be null");
        List<String> tags = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(SQL)) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    tags.add(rs.getString("asset_tag"));
                }
            }
            return Collections.unmodifiableList(tags);
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to verify active individual asset custody.", ex);
        }
    }
}
