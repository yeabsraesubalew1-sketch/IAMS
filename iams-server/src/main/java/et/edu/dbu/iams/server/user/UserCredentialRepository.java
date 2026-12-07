package et.edu.dbu.iams.server.user;

import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;

/**
 * JDBC repository for {@code user_credential}. Password hashes are never exposed in API DTOs.
 */
public class UserCredentialRepository {

    public void insertCredential(Connection connection, long userId, String passwordHash, Instant now) {
        String sql = """
                INSERT INTO user_credential (user_id, password_hash, password_changed_at_utc)
                VALUES (?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, userId);
            stmt.setString(2, passwordHash);
            JdbcSupport.setUtcTimestamp(stmt, 3, now);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to store user credential.", ex);
        }
    }

    public Optional<String> findPasswordHash(Connection connection, long userId) {
        String sql = "SELECT password_hash FROM user_credential WHERE user_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(rs.getString("password_hash")) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to retrieve user credential.", ex);
        }
    }

    public void updatePasswordHash(Connection connection, long userId, String passwordHash, Instant now) {
        String sql = """
                UPDATE user_credential
                SET password_hash = ?, password_changed_at_utc = ?
                WHERE user_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, passwordHash);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, userId);
            int updated = stmt.executeUpdate();
            if (updated == 0) {
                insertCredential(connection, userId, passwordHash, now);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update user credential.", ex);
        }
    }
}
