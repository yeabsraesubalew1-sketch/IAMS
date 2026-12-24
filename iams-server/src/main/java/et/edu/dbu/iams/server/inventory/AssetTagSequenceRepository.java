package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.server.db.DatabaseException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Atomic sequence generator for auto-generated institutional asset tags backed by
 * {@code asset_tag_sequence} ({@code FOR UPDATE}). Zero {@code DELETE} statements.
 */
public class AssetTagSequenceRepository {

    public long nextSequenceNumber(Connection connection, String typeSegment) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(typeSegment, "typeSegment must not be null");

        String ensureSql = """
                INSERT INTO asset_tag_sequence (type_segment, next_number)
                VALUES (?, 1)
                ON DUPLICATE KEY UPDATE type_segment = type_segment
                """;
        try (PreparedStatement ensureStmt = connection.prepareStatement(ensureSql)) {
            ensureStmt.setString(1, typeSegment);
            ensureStmt.executeUpdate();
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to initialize asset tag sequence.", ex);
        }

        long allocated;
        String lockSql = """
                SELECT next_number
                FROM asset_tag_sequence
                WHERE type_segment = ?
                FOR UPDATE
                """;
        try (PreparedStatement lockStmt = connection.prepareStatement(lockSql)) {
            lockStmt.setString(1, typeSegment);
            try (ResultSet rs = lockStmt.executeQuery()) {
                if (!rs.next()) {
                    throw new DatabaseException("Asset tag sequence row disappeared for segment: " + typeSegment, null);
                }
                allocated = rs.getLong("next_number");
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to lock asset tag sequence.", ex);
        }

        String updateSql = """
                UPDATE asset_tag_sequence
                SET next_number = ?
                WHERE type_segment = ?
                """;
        try (PreparedStatement updateStmt = connection.prepareStatement(updateSql)) {
            updateStmt.setLong(1, Math.addExact(allocated, 1L));
            updateStmt.setString(2, typeSegment);
            updateStmt.executeUpdate();
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to advance asset tag sequence.", ex);
        }

        return allocated;
    }
}
