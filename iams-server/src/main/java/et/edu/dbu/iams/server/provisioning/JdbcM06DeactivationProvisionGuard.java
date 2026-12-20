package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.integration.ProvisionDeactivationGuard;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Concrete M06 deactivation / membership-removal guard executed strictly under M01
 * {@code governance_lock} (Level 1) after Level 14 transfer guards.
 * Locks open {@code DEPARTMENT_REVIEW} requests in {@code request_id ASC} order (Level 15c)
 * and blocks only if the target user is the sole eligible active supervisor for a request.
 */
public final class JdbcM06DeactivationProvisionGuard implements ProvisionDeactivationGuard {

    @Override
    public List<String> findAndLockBlockingProvisionRequestCodes(
            Connection connection,
            long userId,
            String personIdCanonical,
            Set<Long> removedDepartmentIds
    ) {
        if (removedDepartmentIds == null || removedDepartmentIds.isEmpty()) {
            return List.of();
        }
        String ph = Collections.nCopies(removedDepartmentIds.size(), "?").stream().collect(Collectors.joining(", "));
        String lockSql = """
                SELECT request_id, request_code, primary_department_id, requester_person_id
                FROM provision_request
                WHERE approval_state = 'DEPARTMENT_REVIEW'
                  AND primary_department_id IN (%s)
                ORDER BY request_id ASC
                FOR UPDATE
                """.formatted(ph);
        List<String> blocking = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(lockSql)) {
            int i = 1;
            for (Long deptId : removedDepartmentIds) {
                stmt.setLong(i++, deptId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String code = rs.getString("request_code");
                    long deptId = rs.getLong("primary_department_id");
                    String requesterPersonId = rs.getString("requester_person_id");
                    if (!existsAlternativeSupervisor(connection, deptId, userId, requesterPersonId)) {
                        blocking.add(code);
                    }
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to evaluate M06 deactivation provision guard.", ex);
        }
        return blocking;
    }

    private boolean existsAlternativeSupervisor(
            Connection connection,
            long departmentId,
            long excludedUserId,
            String requesterPersonId
    ) throws SQLException {
        // Plain read under governance_lock (Level 1), matching accepted M05 guard pattern.
        String sql = """
                SELECT 1
                FROM user_account u
                JOIN user_role_assignment ura ON ura.user_id = u.user_id AND ura.revoked_at_utc IS NULL
                JOIN operational_role r ON r.role_id = ura.role_id AND r.role_code = 'DEPARTMENT_SUPERVISOR'
                JOIN user_department_membership udm ON udm.user_id = u.user_id AND udm.revoked_at_utc IS NULL
                WHERE u.account_status = 'ACTIVE'
                  AND u.user_id <> ?
                  AND udm.department_id = ?
                  AND u.institutional_person_id_canonical <> ?
                LIMIT 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, excludedUserId);
            stmt.setLong(2, departmentId);
            stmt.setString(3, requesterPersonId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }
}
