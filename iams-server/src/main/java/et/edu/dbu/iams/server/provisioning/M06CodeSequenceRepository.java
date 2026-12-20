package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.server.db.DatabaseException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Atomic year-scoped sequence generator for {@code PRV-YYYY-NNNN}, {@code RSV-YYYY-NNNN},
 * and {@code FUL-YYYY-NNNN} backed by {@code m06_code_sequence} (Level 15a).
 */
public class M06CodeSequenceRepository {

    public enum SequenceKind {
        REQUEST("PRV"),
        RESERVATION("RSV"),
        FULFILLMENT("FUL");

        private final String prefix;

        SequenceKind(String prefix) {
            this.prefix = prefix;
        }

        public String prefix() {
            return prefix;
        }
    }

    public String nextRequestCode(Connection connection, int year) {
        return nextCode(connection, SequenceKind.REQUEST, year);
    }

    public String nextReservationCode(Connection connection, int year) {
        return nextCode(connection, SequenceKind.RESERVATION, year);
    }

    public String nextFulfillmentCode(Connection connection, int year) {
        return nextCode(connection, SequenceKind.FULFILLMENT, year);
    }

    public String nextCode(Connection connection, SequenceKind kind, int sequenceYear) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
        try (PreparedStatement ensure = connection.prepareStatement(
                "INSERT INTO m06_code_sequence (sequence_kind, sequence_year, next_number) VALUES (?, ?, 1) "
                        + "ON DUPLICATE KEY UPDATE sequence_kind = sequence_kind")) {
            ensure.setString(1, kind.name());
            ensure.setInt(2, sequenceYear);
            ensure.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to initialize M06 code sequence.", ex);
        }

        long allocated;
        try (PreparedStatement lock = connection.prepareStatement(
                "SELECT next_number FROM m06_code_sequence WHERE sequence_kind = ? AND sequence_year = ? FOR UPDATE")) {
            lock.setString(1, kind.name());
            lock.setInt(2, sequenceYear);
            try (ResultSet rs = lock.executeQuery()) {
                if (!rs.next()) {
                    throw new DatabaseException("M06 code sequence row disappeared.", null);
                }
                allocated = rs.getLong("next_number");
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock M06 code sequence.", ex);
        }

        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE m06_code_sequence SET next_number = ? WHERE sequence_kind = ? AND sequence_year = ?")) {
            update.setLong(1, Math.addExact(allocated, 1L));
            update.setString(2, kind.name());
            update.setInt(3, sequenceYear);
            update.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to advance M06 code sequence.", ex);
        }

        return "%s-%04d-%04d".formatted(kind.prefix(), sequenceYear, allocated);
    }
}
