package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.server.db.DatabaseException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

/**
 * Shared read/lock helper for resolving and locking M07 notification recipients strictly
 * at Global Lock Hierarchy Level 2 ({@code user_account ORDER BY user_id ASC FOR UPDATE}).
 */
public final class NotificationRecipientSupport {

    private NotificationRecipientSupport() {
    }

    public static List<Long> findActiveUsersWithRole(
            Connection connection,
            String roleCode,
            Long excludeUserId,
            String excludePersonIdCanonical
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT DISTINCT u.user_id
                FROM user_account u
                JOIN user_role_assignment ura
                  ON ura.user_id = u.user_id AND ura.revoked_at_utc IS NULL
                JOIN operational_role r
                  ON r.role_id = ura.role_id AND r.role_code = ?
                WHERE u.account_status = 'ACTIVE'
                """);
        if (excludeUserId != null) {
            sql.append(" AND u.user_id <> ? ");
        }
        if (excludePersonIdCanonical != null && !excludePersonIdCanonical.isBlank()) {
            sql.append(" AND u.institutional_person_id_canonical <> ? ");
        }
        sql.append(" ORDER BY u.user_id ASC ");

        List<Long> ids = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            stmt.setString(idx++, roleCode);
            if (excludeUserId != null) {
                stmt.setLong(idx++, excludeUserId);
            }
            if (excludePersonIdCanonical != null && !excludePersonIdCanonical.isBlank()) {
                stmt.setString(idx++, excludePersonIdCanonical);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            return ids;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to resolve notification recipients for role " + roleCode + ".", ex);
        }
    }

    public static List<Long> findActiveSupervisorsForDepartment(
            Connection connection,
            long departmentId,
            Long excludeUserId
    ) {
        String sql = """
                SELECT DISTINCT u.user_id
                FROM user_account u
                JOIN user_role_assignment ura
                  ON ura.user_id = u.user_id AND ura.revoked_at_utc IS NULL
                JOIN operational_role r
                  ON r.role_id = ura.role_id AND r.role_code = 'DEPARTMENT_SUPERVISOR'
                JOIN user_department_membership m
                  ON m.user_id = u.user_id AND m.department_id = ? AND m.revoked_at_utc IS NULL
                WHERE u.account_status = 'ACTIVE'
                """ + (excludeUserId != null ? " AND u.user_id <> ? " : "") + " ORDER BY u.user_id ASC ";

        List<Long> ids = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, departmentId);
            if (excludeUserId != null) {
                stmt.setLong(2, excludeUserId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            return ids;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to resolve supervisors for department #" + departmentId + ".", ex);
        }
    }

    public static List<Long> lockActiveUsersAscending(Connection connection, Collection<Long> candidateUserIds) {
        if (candidateUserIds == null || candidateUserIds.isEmpty()) {
            return List.of();
        }
        TreeSet<Long> sorted = new TreeSet<>();
        for (Long id : candidateUserIds) {
            if (id != null && id > 0) {
                sorted.add(id);
            }
        }
        if (sorted.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", sorted.stream().map(id -> "?").toList());
        String sql = "SELECT user_id FROM user_account WHERE user_id IN (" + placeholders
                + ") AND account_status = 'ACTIVE' ORDER BY user_id ASC FOR UPDATE";
        List<Long> locked = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sorted) {
                stmt.setLong(idx++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    locked.add(rs.getLong(1));
                }
            }
            return locked;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock notification recipient accounts.", ex);
        }
    }
}
