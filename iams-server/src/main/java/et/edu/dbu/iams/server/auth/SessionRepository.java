package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Optional;

/**
 * JDBC repository for opaque server-side {@code auth_session} persistence.
 */
public class SessionRepository {

    public long insertSession(
            Connection connection,
            long userId,
            byte[] tokenHash,
            long authVersion,
            Instant now,
            Instant expiresAt
    ) {
        String sql = """
                INSERT INTO auth_session (
                    user_id, token_hash, auth_version,
                    created_at_utc, last_seen_at_utc, expires_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setLong(1, userId);
            stmt.setBytes(2, tokenHash);
            stmt.setLong(3, authVersion);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            JdbcSupport.setUtcTimestamp(stmt, 5, now);
            JdbcSupport.setUtcTimestamp(stmt, 6, expiresAt);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve session_id.", null);
                }
                return keys.getLong(1);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to create auth_session.", ex);
        }
    }

    public Optional<SessionAccountRow> findByTokenDigest(Connection connection, byte[] tokenHash) {
        String sql = """
                SELECT s.session_id, s.user_id, s.auth_version AS session_auth_version,
                       s.expires_at_utc, s.revoked_at_utc,
                       ua.institutional_person_id, ua.institutional_person_id_canonical,
                       ua.username, ua.display_name, ua.account_status, ua.auth_version AS current_auth_version
                FROM auth_session s
                INNER JOIN user_account ua ON ua.user_id = s.user_id
                WHERE s.token_hash = ?
                LIMIT 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setBytes(1, tokenHash);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new SessionAccountRow(
                        rs.getLong("session_id"),
                        rs.getLong("user_id"),
                        rs.getLong("session_auth_version"),
                        JdbcSupport.getUtcInstant(rs, "expires_at_utc"),
                        JdbcSupport.getUtcInstant(rs, "revoked_at_utc"),
                        rs.getString("institutional_person_id"),
                        rs.getString("institutional_person_id_canonical"),
                        rs.getString("username"),
                        rs.getString("display_name"),
                        AccountStatus.valueOf(rs.getString("account_status")),
                        rs.getLong("current_auth_version")
                ));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to query session by token digest.", ex);
        }
    }

    public boolean touchActiveSession(
            Connection connection,
            long sessionId,
            long expectedAuthVersion,
            Instant now,
            Instant newExpiresAt
    ) {
        String sql = """
                UPDATE auth_session s
                INNER JOIN user_account ua ON ua.user_id = s.user_id
                SET s.last_seen_at_utc = ?, s.expires_at_utc = ?
                WHERE s.session_id = ?
                  AND s.revoked_at_utc IS NULL
                  AND s.expires_at_utc > ?
                  AND s.auth_version = ?
                  AND ua.account_status = 'ACTIVE'
                  AND ua.auth_version = s.auth_version
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            JdbcSupport.setUtcTimestamp(stmt, 2, newExpiresAt);
            stmt.setLong(3, sessionId);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            stmt.setLong(5, expectedAuthVersion);
            return stmt.executeUpdate() > 0;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to refresh session activity timestamp.", ex);
        }
    }

    public boolean revokeSession(Connection connection, long sessionId, Instant now, String reason) {
        String sql = """
                UPDATE auth_session
                SET revoked_at_utc = ?, revoke_reason = ?
                WHERE session_id = ? AND revoked_at_utc IS NULL
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            stmt.setString(2, reason);
            stmt.setLong(3, sessionId);
            return stmt.executeUpdate() > 0;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to revoke session.", ex);
        }
    }

    public int revokeAllActiveSessionsForUser(Connection connection, long userId, Instant now, String reason) {
        String sql = """
                UPDATE auth_session
                SET revoked_at_utc = ?, revoke_reason = ?
                WHERE user_id = ? AND revoked_at_utc IS NULL
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            stmt.setString(2, reason);
            stmt.setLong(3, userId);
            return stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to revoke user sessions.", ex);
        }
    }

    public int purgeExpiredOrRevokedOlderThan(Connection connection, Instant cutoff) {
        String sql = """
                DELETE FROM auth_session
                WHERE (revoked_at_utc IS NOT NULL AND revoked_at_utc < ?)
                   OR (revoked_at_utc IS NULL AND expires_at_utc < ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, cutoff);
            JdbcSupport.setUtcTimestamp(stmt, 2, cutoff);
            return stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to purge expired auth sessions.", ex);
        }
    }

    public record SessionAccountRow(
            long sessionId,
            long userId,
            long sessionAuthVersion,
            Instant expiresAtUtc,
            Instant revokedAtUtc,
            String institutionalPersonId,
            String institutionalPersonIdCanonical,
            String username,
            String displayName,
            AccountStatus accountStatus,
            long currentAuthVersion
    ) {
    }
}
