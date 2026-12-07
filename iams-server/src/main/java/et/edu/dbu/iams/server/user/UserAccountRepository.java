package et.edu.dbu.iams.server.user;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Parameterized JDBC repository for {@code user_account} and {@code governance_lock}.
 */
public class UserAccountRepository {

    private static final String SELECT_COLUMNS = """
            user_id, institutional_person_id, institutional_person_id_canonical,
            username, username_canonical, email, email_canonical,
            display_name, account_status, auth_version, created_at_utc, updated_at_utc
            """;

    public void lockGovernanceSingleton(Connection connection) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = "SELECT lock_version FROM governance_lock WHERE singleton_id = 1 FOR UPDATE";
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            if (!rs.next()) {
                throw new DatabaseException("Governance lock singleton row is missing.", null);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to acquire governance lock.", ex);
        }
    }

    public UserAccountRecord insert(
            Connection connection,
            String institutionalPersonId,
            String institutionalPersonIdCanonical,
            String username,
            String usernameCanonical,
            String email,
            String emailCanonical,
            String displayName,
            AccountStatus accountStatus,
            Instant now
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = """
                INSERT INTO user_account (
                    institutional_person_id, institutional_person_id_canonical,
                    username, username_canonical,
                    email, email_canonical,
                    display_name, account_status, auth_version,
                    created_at_utc, updated_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, institutionalPersonId);
            stmt.setString(2, institutionalPersonIdCanonical);
            stmt.setString(3, username);
            stmt.setString(4, usernameCanonical);
            stmt.setString(5, email);
            stmt.setString(6, emailCanonical);
            stmt.setString(7, displayName);
            stmt.setString(8, accountStatus.name());
            JdbcSupport.setUtcTimestamp(stmt, 9, now);
            JdbcSupport.setUtcTimestamp(stmt, 10, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated user_id.", null);
                }
                long userId = keys.getLong(1);
                return new UserAccountRecord(
                        userId,
                        institutionalPersonId,
                        institutionalPersonIdCanonical,
                        username,
                        usernameCanonical,
                        email,
                        emailCanonical,
                        displayName,
                        accountStatus,
                        1L,
                        now,
                        now
                );
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw translateAccountConflict(ex);
            }
            throw new DatabaseException("Failed to insert user account.", ex);
        }
    }

    public Optional<UserAccountRecord> findById(Connection connection, long userId) {
        String sql = "SELECT " + SELECT_COLUMNS + " FROM user_account WHERE user_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to query user account.", ex);
        }
    }

    public Optional<UserAccountRecord> lockByIdForUpdate(Connection connection, long userId) {
        String sql = "SELECT " + SELECT_COLUMNS + " FROM user_account WHERE user_id = ? FOR UPDATE";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock user account.", ex);
        }
    }

    public Optional<UserAccountRecord> findByCanonicalLoginIdentifier(Connection connection, String canonicalIdentifier) {
        String sql = """
                SELECT %s FROM user_account
                WHERE username_canonical = ? OR email_canonical = ?
                LIMIT 1
                """.formatted(SELECT_COLUMNS);
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, canonicalIdentifier);
            stmt.setString(2, canonicalIdentifier);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to query user account by login identifier.", ex);
        }
    }

    public int countActiveUsersWithRole(Connection connection, OperationalRoleCode roleCode) {
        String sql = """
                SELECT COUNT(DISTINCT ua.user_id)
                FROM user_account ua
                INNER JOIN user_role_assignment ura ON ura.user_id = ua.user_id AND ura.revoked_at_utc IS NULL
                INNER JOIN operational_role r ON r.role_id = ura.role_id
                WHERE ua.account_status = 'ACTIVE' AND r.role_code = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, roleCode.name());
            try (ResultSet rs = stmt.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to count active users with role.", ex);
        }
    }

    public void updateIdentityFields(
            Connection connection,
            long userId,
            String username,
            String usernameCanonical,
            String email,
            String emailCanonical,
            String displayName,
            Instant now
    ) {
        String sql = """
                UPDATE user_account
                SET username = ?, username_canonical = ?,
                    email = ?, email_canonical = ?,
                    display_name = ?, updated_at_utc = ?
                WHERE user_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, username);
            stmt.setString(2, usernameCanonical);
            stmt.setString(3, email);
            stmt.setString(4, emailCanonical);
            stmt.setString(5, displayName);
            JdbcSupport.setUtcTimestamp(stmt, 6, now);
            stmt.setLong(7, userId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw translateAccountConflict(ex);
            }
            throw new DatabaseException("Failed to update user identity fields.", ex);
        }
    }

    public long updateStatusAndIncrementAuthVersion(
            Connection connection,
            long userId,
            AccountStatus status,
            Instant now
    ) {
        String sql = """
                UPDATE user_account
                SET account_status = ?, auth_version = auth_version + 1, updated_at_utc = ?
                WHERE user_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, status.name());
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, userId);
            stmt.executeUpdate();
            return readAuthVersion(connection, userId);
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update user account status.", ex);
        }
    }

    public long incrementAuthVersion(Connection connection, long userId, Instant now) {
        String sql = """
                UPDATE user_account
                SET auth_version = auth_version + 1, updated_at_utc = ?
                WHERE user_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            stmt.setLong(2, userId);
            stmt.executeUpdate();
            return readAuthVersion(connection, userId);
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to increment user auth_version.", ex);
        }
    }

    public List<UserAccountRecord> searchUsers(
            Connection connection,
            String searchTerm,
            boolean institutionWide,
            Set<Long> scopedDepartmentIds
    ) {
        if (!institutionWide && (scopedDepartmentIds == null || scopedDepartmentIds.isEmpty())) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder("SELECT DISTINCT ");
        sql.append("ua.user_id, ua.institutional_person_id, ua.institutional_person_id_canonical, ");
        sql.append("ua.username, ua.username_canonical, ua.email, ua.email_canonical, ");
        sql.append("ua.display_name, ua.account_status, ua.auth_version, ua.created_at_utc, ua.updated_at_utc ");
        sql.append("FROM user_account ua ");

        if (!institutionWide) {
            String placeholders = scopedDepartmentIds.stream().map(id -> "?").collect(Collectors.joining(", "));
            sql.append("INNER JOIN user_department_membership udm ON udm.user_id = ua.user_id ");
            sql.append("AND udm.revoked_at_utc IS NULL AND udm.department_id IN (").append(placeholders).append(") ");
        }

        boolean hasSearch = searchTerm != null && !searchTerm.isBlank();
        if (hasSearch) {
            sql.append("WHERE (ua.username_canonical LIKE ? OR ua.email_canonical LIKE ? ");
            sql.append("OR ua.institutional_person_id_canonical LIKE ? OR LOWER(ua.display_name) LIKE ?) ");
        }
        sql.append("ORDER BY ua.user_id ASC");

        List<UserAccountRecord> rows = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            if (!institutionWide) {
                for (Long deptId : scopedDepartmentIds) {
                    stmt.setLong(idx++, deptId);
                }
            }
            if (hasSearch) {
                String pattern = "%" + searchTerm.trim().toLowerCase() + "%";
                stmt.setString(idx++, pattern);
                stmt.setString(idx++, pattern);
                stmt.setString(idx++, "%" + searchTerm.trim().toUpperCase() + "%");
                stmt.setString(idx, pattern);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    rows.add(mapRow(rs));
                }
            }
            return rows;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to search user accounts.", ex);
        }
    }

    private long readAuthVersion(Connection connection, long userId) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT auth_version FROM user_account WHERE user_id = ?")) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    throw new DatabaseException("User account disappeared during update.", null);
                }
                return rs.getLong(1);
            }
        }
    }

    private static ApiException translateAccountConflict(SQLException ex) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "";
        if (msg.contains("uk_user_account_person_id_canonical")) {
            return ApiException.conflict("An account with this Institutional Person ID already exists.");
        }
        if (msg.contains("uk_user_account_username_canonical")) {
            return ApiException.conflict("An account with this username already exists.");
        }
        if (msg.contains("uk_user_account_email_canonical")) {
            return ApiException.conflict("An account with this email address already exists.");
        }
        return ApiException.conflict("Account identity conflicts with an existing record.");
    }

    private static UserAccountRecord mapRow(ResultSet rs) throws SQLException {
        return new UserAccountRecord(
                rs.getLong("user_id"),
                rs.getString("institutional_person_id"),
                rs.getString("institutional_person_id_canonical"),
                rs.getString("username"),
                rs.getString("username_canonical"),
                rs.getString("email"),
                rs.getString("email_canonical"),
                rs.getString("display_name"),
                AccountStatus.valueOf(rs.getString("account_status")),
                rs.getLong("auth_version"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }
}
