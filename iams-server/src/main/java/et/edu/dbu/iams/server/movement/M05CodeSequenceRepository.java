package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.server.db.DatabaseException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Atomic year-scoped sequence generator for {@code BAT-YYYY-NNNN} and {@code TRF-YYYY-NNNN}
 * backed by {@code m05_code_sequence (Level 14 FOR UPDATE)}. Zero {@code DELETE} statements.
 */
public class M05CodeSequenceRepository {

    public enum SequenceKind {
        BATCH("BAT"),
        TRANSFER("TRF");

        private final String prefix;

        SequenceKind(String prefix) {
            this.prefix = prefix;
        }

        public String prefix() {
            return prefix;
        }
    }

    public String nextBatchCode(Connection connection, int sequenceYear) {
        return nextCode(connection, SequenceKind.BATCH, sequenceYear);
    }

    public String nextTransferCode(Connection connection, int sequenceYear) {
        return nextCode(connection, SequenceKind.TRANSFER, sequenceYear);
    }

    public String nextCode(Connection connection, SequenceKind kind, int sequenceYear) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(kind, "kind must not be null");

        String ensureSql = """
                INSERT INTO m05_code_sequence (sequence_kind, sequence_year, next_number)
                VALUES (?, ?, 1)
                ON DUPLICATE KEY UPDATE sequence_kind = sequence_kind
                """;
        try (PreparedStatement ensureStmt = connection.prepareStatement(ensureSql)) {
            ensureStmt.setString(1, kind.name());
            ensureStmt.setInt(2, sequenceYear);
            ensureStmt.executeUpdate();
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to initialize M05 code sequence.", ex);
        }

        long allocated;
        String lockSql = """
                SELECT next_number
                FROM m05_code_sequence
                WHERE sequence_kind = ? AND sequence_year = ?
                FOR UPDATE
                """;
        try (PreparedStatement lockStmt = connection.prepareStatement(lockSql)) {
            lockStmt.setString(1, kind.name());
            lockStmt.setInt(2, sequenceYear);
            try (ResultSet rs = lockStmt.executeQuery()) {
                if (!rs.next()) {
                    throw new DatabaseException("M05 code sequence row disappeared.", null);
                }
                allocated = rs.getLong("next_number");
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to lock M05 code sequence.", ex);
        }

        String updateSql = """
                UPDATE m05_code_sequence
                SET next_number = ?
                WHERE sequence_kind = ? AND sequence_year = ?
                """;
        try (PreparedStatement updateStmt = connection.prepareStatement(updateSql)) {
            updateStmt.setLong(1, Math.addExact(allocated, 1L));
            updateStmt.setString(2, kind.name());
            updateStmt.setInt(3, sequenceYear);
            updateStmt.executeUpdate();
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to advance M05 code sequence.", ex);
        }

        return "%s-%04d-%04d".formatted(kind.prefix(), sequenceYear, allocated);
    }
}
