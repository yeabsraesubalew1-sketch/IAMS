package et.edu.dbu.iams.server.user;

import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * JDBC repository for M01-owned permanent {@code user_department_membership} links to M02 {@code department}.
 */
public class UserMembershipRepository {

    public Set<Long> findActiveDepartmentIds(Connection connection, long userId) {
        return findActiveDepartmentsForUsers(connection, Set.of(userId)).getOrDefault(userId, Set.of());
    }

    public Set<Long> findActiveDepartmentIdsForShare(Connection connection, long userId) {
        String sql = """
                SELECT department_id
                FROM user_department_membership
                WHERE revoked_at_utc IS NULL AND user_id = ?
                ORDER BY department_id ASC
                FOR SHARE
                """;
        Set<Long> result = new LinkedHashSet<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    result.add(rs.getLong("department_id"));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load user department memberships for share.", ex);
        }
        return result.isEmpty() ? Set.of() : Collections.unmodifiableSet(result);
    }

    public Map<Long, Set<Long>> findActiveDepartmentsForUsers(Connection connection, Set<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = userIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = """
                SELECT user_id, department_id
                FROM user_department_membership
                WHERE revoked_at_utc IS NULL AND user_id IN (%s)
                ORDER BY department_id ASC
                """.formatted(placeholders);

        Map<Long, Set<Long>> result = new LinkedHashMap<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long userId : userIds) {
                stmt.setLong(idx++, userId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long uid = rs.getLong("user_id");
                    long deptId = rs.getLong("department_id");
                    result.computeIfAbsent(uid, k -> new LinkedHashSet<>()).add(deptId);
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load user department memberships.", ex);
        }
        Map<Long, Set<Long>> immutable = new LinkedHashMap<>();
        result.forEach((k, v) -> immutable.put(k, Collections.unmodifiableSet(v)));
        return immutable;
    }

    public void replaceMemberships(
            Connection connection,
            long userId,
            Set<Long> targetDepartmentIds,
            Long actorUserId,
            Instant now
    ) {
        Set<Long> current = findActiveDepartmentIds(connection, userId);

        String revokeSql = """
                UPDATE user_department_membership
                SET revoked_by_user_id = ?, revoked_at_utc = ?
                WHERE user_id = ? AND department_id = ? AND revoked_at_utc IS NULL
                """;
        for (Long existingId : current) {
            if (!targetDepartmentIds.contains(existingId)) {
                try (PreparedStatement stmt = connection.prepareStatement(revokeSql)) {
                    if (actorUserId == null) {
                        stmt.setNull(1, Types.BIGINT);
                    } else {
                        stmt.setLong(1, actorUserId);
                    }
                    JdbcSupport.setUtcTimestamp(stmt, 2, now);
                    stmt.setLong(3, userId);
                    stmt.setLong(4, existingId);
                    stmt.executeUpdate();
                } catch (SQLException ex) {
                    throw new DatabaseException("Failed to revoke user department membership.", ex);
                }
            }
        }

        String insertSql = """
                INSERT INTO user_department_membership (user_id, department_id, assigned_by_user_id, assigned_at_utc)
                VALUES (?, ?, ?, ?)
                """;
        for (Long deptId : targetDepartmentIds) {
            if (!current.contains(deptId)) {
                try (PreparedStatement stmt = connection.prepareStatement(insertSql)) {
                    stmt.setLong(1, userId);
                    stmt.setLong(2, deptId);
                    if (actorUserId == null) {
                        stmt.setNull(3, Types.BIGINT);
                    } else {
                        stmt.setLong(3, actorUserId);
                    }
                    JdbcSupport.setUtcTimestamp(stmt, 4, now);
                    stmt.executeUpdate();
                } catch (SQLException ex) {
                    throw new DatabaseException("Failed to assign user department membership.", ex);
                }
            }
        }
    }
}
