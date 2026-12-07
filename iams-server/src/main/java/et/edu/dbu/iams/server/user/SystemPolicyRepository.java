package et.edu.dbu.iams.server.user;

import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Repository for global institutional parameters stored in {@code system_policy}.
 */
public class SystemPolicyRepository {

    public static final String SESSION_INACTIVITY_TIMEOUT_KEY = "SESSION_INACTIVITY_TIMEOUT_MINUTES";
    public static final int DEFAULT_SESSION_TIMEOUT_MINUTES = 30;
    public static final int MIN_SESSION_TIMEOUT_MINUTES = 5;
    public static final int MAX_SESSION_TIMEOUT_MINUTES = 120;

    public int getSessionInactivityTimeoutMinutes(Connection connection) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = """
                SELECT numeric_value
                FROM system_policy
                WHERE policy_key = ? AND scope_type = 'GLOBAL' AND scope_id IS NULL
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, SESSION_INACTIVITY_TIMEOUT_KEY);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    int val = rs.getInt("numeric_value");
                    if (val >= MIN_SESSION_TIMEOUT_MINUTES && val <= MAX_SESSION_TIMEOUT_MINUTES) {
                        return val;
                    }
                }
                return DEFAULT_SESSION_TIMEOUT_MINUTES;
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to read session inactivity timeout policy.", ex);
        }
    }

    public Optional<PolicyEntry> findSessionPolicy(Connection connection) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = """
                SELECT numeric_value, updated_by_user_id, updated_at_utc
                FROM system_policy
                WHERE policy_key = ? AND scope_type = 'GLOBAL' AND scope_id IS NULL
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, SESSION_INACTIVITY_TIMEOUT_KEY);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                long rawUpdatedBy = rs.getLong("updated_by_user_id");
                Long updatedBy = rs.wasNull() ? null : rawUpdatedBy;
                return Optional.of(new PolicyEntry(
                        rs.getInt("numeric_value"),
                        updatedBy,
                        JdbcSupport.getUtcInstant(rs, "updated_at_utc")
                ));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to query session policy.", ex);
        }
    }

    public void updateSessionTimeout(Connection connection, int minutes, long updatedByUserId, Instant now) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(now, "now must not be null");
        String updateSql = """
                UPDATE system_policy
                SET scope_type = 'GLOBAL',
                    scope_id = NULL,
                    numeric_value = ?,
                    updated_by_user_id = ?,
                    updated_at_utc = ?
                WHERE policy_key = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(updateSql)) {
            stmt.setInt(1, minutes);
            stmt.setLong(2, updatedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 3, now);
            stmt.setString(4, SESSION_INACTIVITY_TIMEOUT_KEY);
            int updated = stmt.executeUpdate();
            if (updated == 0) {
                throw new DatabaseException(
                        "Required seeded system_policy row missing for key " + SESSION_INACTIVITY_TIMEOUT_KEY,
                        null
                );
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update session policy.", ex);
        }
    }

    public record PolicyEntry(int numericValue, Long updatedByUserId, Instant updatedAtUtc) {
    }
}
