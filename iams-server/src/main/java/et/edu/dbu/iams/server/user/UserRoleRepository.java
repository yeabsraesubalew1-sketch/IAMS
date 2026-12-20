package et.edu.dbu.iams.server.user;

import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * JDBC repository for {@code operational_role} and {@code user_role_assignment}.
 * Revocations mark historical rows rather than deleting history.
 */
public class UserRoleRepository {

    public Set<OperationalRoleCode> findActiveRoles(Connection connection, long userId) {
        return findActiveRolesForUsers(connection, Set.of(userId)).getOrDefault(userId, Set.of());
    }

    public Set<OperationalRoleCode> findActiveRolesForShare(Connection connection, long userId) {
        String sql = """
                SELECT r.role_code
                FROM user_role_assignment ura
                INNER JOIN operational_role r ON r.role_id = ura.role_id
                WHERE ura.revoked_at_utc IS NULL AND ura.user_id = ?
                ORDER BY r.role_id ASC
                FOR SHARE
                """;
        EnumSet<OperationalRoleCode> roles = EnumSet.noneOf(OperationalRoleCode.class);
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    roles.add(OperationalRoleCode.valueOf(rs.getString("role_code")));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load user role assignments for share.", ex);
        }
        return roles.isEmpty() ? Set.of() : Collections.unmodifiableSet(roles);
    }

    public Map<Long, Set<OperationalRoleCode>> findActiveRolesForUsers(Connection connection, Set<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = userIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = """
                SELECT ura.user_id, r.role_code
                FROM user_role_assignment ura
                INNER JOIN operational_role r ON r.role_id = ura.role_id
                WHERE ura.revoked_at_utc IS NULL AND ura.user_id IN (%s)
                ORDER BY r.role_id ASC
                """.formatted(placeholders);

        Map<Long, Set<OperationalRoleCode>> result = new LinkedHashMap<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long userId : userIds) {
                stmt.setLong(idx++, userId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long uid = rs.getLong("user_id");
                    OperationalRoleCode code = OperationalRoleCode.valueOf(rs.getString("role_code"));
                    result.computeIfAbsent(uid, k -> EnumSet.noneOf(OperationalRoleCode.class)).add(code);
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load user role assignments.", ex);
        }
        Map<Long, Set<OperationalRoleCode>> immutable = new LinkedHashMap<>();
        result.forEach((k, v) -> immutable.put(k, Collections.unmodifiableSet(v)));
        return immutable;
    }

    public boolean grantRole(
            Connection connection,
            long userId,
            OperationalRoleCode roleCode,
            Long actorUserId,
            Instant now
    ) {
        Set<OperationalRoleCode> current = findActiveRoles(connection, userId);
        if (current.contains(roleCode)) {
            return false;
        }
        insertActiveRoleRow(connection, userId, roleCode, actorUserId, now);
        return true;
    }

    public boolean revokeRole(
            Connection connection,
            long userId,
            OperationalRoleCode roleCode,
            long actorUserId,
            Instant now,
            String reason
    ) {
        String sql = """
                UPDATE user_role_assignment ura
                INNER JOIN operational_role r ON r.role_id = ura.role_id
                SET ura.revoked_by_user_id = ?, ura.revoked_at_utc = ?, ura.revoke_reason = ?
                WHERE ura.user_id = ? AND r.role_code = ? AND ura.revoked_at_utc IS NULL
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            if (reason == null || reason.isBlank()) {
                stmt.setNull(3, Types.VARCHAR);
            } else {
                stmt.setString(3, reason.trim());
            }
            stmt.setLong(4, userId);
            stmt.setString(5, roleCode.name());
            return stmt.executeUpdate() > 0;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to revoke operational role.", ex);
        }
    }

    public void replaceRoles(
            Connection connection,
            long userId,
            Set<OperationalRoleCode> targetRoles,
            long actorUserId,
            Instant now,
            String reason
    ) {
        Set<OperationalRoleCode> currentRoles = findActiveRoles(connection, userId);
        for (OperationalRoleCode existing : currentRoles) {
            if (!targetRoles.contains(existing)) {
                revokeRole(connection, userId, existing, actorUserId, now, reason);
            }
        }
        for (OperationalRoleCode desired : targetRoles) {
            if (!currentRoles.contains(desired)) {
                insertActiveRoleRow(connection, userId, desired, actorUserId, now);
            }
        }
    }

    private void insertActiveRoleRow(
            Connection connection,
            long userId,
            OperationalRoleCode roleCode,
            Long actorUserId,
            Instant now
    ) {
        String sql = """
                INSERT INTO user_role_assignment (user_id, role_id, assigned_by_user_id, assigned_at_utc)
                SELECT ?, r.role_id, ?, ?
                FROM operational_role r
                WHERE r.role_code = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, userId);
            if (actorUserId == null) {
                stmt.setNull(2, Types.BIGINT);
            } else {
                stmt.setLong(2, actorUserId);
            }
            JdbcSupport.setUtcTimestamp(stmt, 3, now);
            stmt.setString(4, roleCode.name());
            int rows = stmt.executeUpdate();
            if (rows == 0) {
                throw new DatabaseException("Canonical operational role missing from database: " + roleCode, null);
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw ApiException.conflict("Role is already assigned to user.");
            }
            throw new DatabaseException("Failed to insert user role assignment.", ex);
        }
    }
}
