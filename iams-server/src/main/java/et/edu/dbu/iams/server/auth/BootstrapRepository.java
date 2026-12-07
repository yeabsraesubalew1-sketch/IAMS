package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.Optional;

/**
 * JDBC repository for singleton {@code bootstrap_state}.
 */
public class BootstrapRepository {

    public boolean isAvailable(Connection connection) {
        String sql = "SELECT state FROM bootstrap_state WHERE singleton_id = 1";
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            return rs.next() && "AVAILABLE".equals(rs.getString("state"));
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to inspect bootstrap state.", ex);
        }
    }

    public Optional<BootstrapRow> lockSingletonForUpdate(Connection connection) {
        String sql = """
                SELECT state, challenge_hash, challenge_expires_at_utc, completed_at_utc
                FROM bootstrap_state
                WHERE singleton_id = 1
                FOR UPDATE
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            if (!rs.next()) {
                return Optional.empty();
            }
            return Optional.of(new BootstrapRow(
                    rs.getString("state"),
                    rs.getBytes("challenge_hash"),
                    JdbcSupport.getUtcInstant(rs, "challenge_expires_at_utc"),
                    JdbcSupport.getUtcInstant(rs, "completed_at_utc")
            ));
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock bootstrap state.", ex);
        }
    }

    public void storeChallenge(Connection connection, byte[] challengeHash, Instant expiresAt) {
        String sql = """
                UPDATE bootstrap_state
                SET challenge_hash = ?, challenge_expires_at_utc = ?
                WHERE singleton_id = 1 AND state = 'AVAILABLE'
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setBytes(1, challengeHash);
            JdbcSupport.setUtcTimestamp(stmt, 2, expiresAt);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to persist bootstrap challenge digest.", ex);
        }
    }

    public void markCompleted(Connection connection, Instant completedAt) {
        String sql = """
                UPDATE bootstrap_state
                SET state = 'COMPLETED',
                    challenge_hash = NULL,
                    challenge_expires_at_utc = NULL,
                    completed_at_utc = ?
                WHERE singleton_id = 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, completedAt);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to mark bootstrap completed.", ex);
        }
    }

    public void clearChallenge(Connection connection) {
        String sql = """
                UPDATE bootstrap_state
                SET challenge_hash = NULL, challenge_expires_at_utc = NULL
                WHERE singleton_id = 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to clear bootstrap challenge.", ex);
        }
    }

    public record BootstrapRow(
            String state,
            byte[] challengeHash,
            Instant challengeExpiresAtUtc,
            Instant completedAtUtc
    ) {
        public boolean isAvailable() {
            return "AVAILABLE".equals(state);
        }
    }
}
