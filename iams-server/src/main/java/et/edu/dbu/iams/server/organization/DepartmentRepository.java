package et.edu.dbu.iams.server.organization;

import et.edu.dbu.iams.contracts.OrganizationStatus;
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

/**
 * Parameterized JDBC repository for M02's canonical {@code department} table.
 */
public class DepartmentRepository {

    private static final String SELECT_COLUMNS = """
            department_id, department_code, department_name, active_status, created_at_utc, updated_at_utc
            """;

    public DepartmentRecord insert(Connection connection, String code, String name, Instant now) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = """
                INSERT INTO department (
                    department_code, department_name, active_status, created_at_utc, updated_at_utc
                ) VALUES (?, ?, 'ACTIVE', ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, code);
            stmt.setString(2, name);
            JdbcSupport.setUtcTimestamp(stmt, 3, now);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated department_id.", null);
                }
                long departmentId = keys.getLong(1);
                return new DepartmentRecord(departmentId, code, name, OrganizationStatus.ACTIVE, now, now);
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw translateConflict(ex);
            }
            throw new DatabaseException("Failed to insert department.", ex);
        }
    }

    public Optional<DepartmentRecord> findById(Connection connection, long departmentId) {
        String sql = "SELECT " + SELECT_COLUMNS + " FROM department WHERE department_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, departmentId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load department.", ex);
        }
    }

    public Optional<DepartmentRecord> lockByIdForUpdate(Connection connection, long departmentId) {
        String sql = "SELECT " + SELECT_COLUMNS + " FROM department WHERE department_id = ? FOR UPDATE";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, departmentId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock department row.", ex);
        }
    }

    public List<DepartmentRecord> list(
            Connection connection,
            String searchTerm,
            OrganizationStatus statusFilter
    ) {
        StringBuilder sql = new StringBuilder("SELECT ").append(SELECT_COLUMNS).append(" FROM department WHERE 1=1");
        boolean hasSearch = searchTerm != null && !searchTerm.isBlank();
        if (hasSearch) {
            sql.append(" AND (LOWER(department_code) LIKE ? ESCAPE '!' OR LOWER(department_name) LIKE ? ESCAPE '!')");
        }
        if (statusFilter != null) {
            sql.append(" AND active_status = ?");
        }
        sql.append(" ORDER BY department_name ASC, department_id ASC");

        List<DepartmentRecord> results = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            if (hasSearch) {
                String pattern = OrganizationNormalizer.escapeLikePattern(searchTerm);
                stmt.setString(idx++, pattern);
                stmt.setString(idx++, pattern);
            }
            if (statusFilter != null) {
                stmt.setString(idx, statusFilter.name());
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    results.add(mapRow(rs));
                }
            }
            return results;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to list departments.", ex);
        }
    }

    public DepartmentRecord update(
            Connection connection,
            long departmentId,
            String code,
            String name,
            Instant now
    ) {
        String sql = """
                UPDATE department
                SET department_code = ?, department_name = ?, updated_at_utc = ?
                WHERE department_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setString(1, code);
            stmt.setString(2, name);
            JdbcSupport.setUtcTimestamp(stmt, 3, now);
            stmt.setLong(4, departmentId);
            stmt.executeUpdate();
            return findById(connection, departmentId)
                    .orElseThrow(() -> new DatabaseException("Department disappeared during update.", null));
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw translateConflict(ex);
            }
            throw new DatabaseException("Failed to update department.", ex);
        }
    }

    public DepartmentRecord archive(Connection connection, long departmentId, Instant now) {
        String sql = """
                UPDATE department
                SET active_status = 'ARCHIVED', updated_at_utc = ?
                WHERE department_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            stmt.setLong(2, departmentId);
            stmt.executeUpdate();
            return findById(connection, departmentId)
                    .orElseThrow(() -> new DatabaseException("Department disappeared during archive.", null));
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to archive department.", ex);
        }
    }

    private static ApiException translateConflict(SQLException ex) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "";
        if (msg.contains("uk_department_code")) {
            return ApiException.conflict("A department with this code already exists.");
        }
        if (msg.contains("uk_department_name")) {
            return ApiException.conflict("A department with this name already exists.");
        }
        return ApiException.conflict("Department code or name conflicts with an existing department.");
    }

    private static DepartmentRecord mapRow(ResultSet rs) throws SQLException {
        return new DepartmentRecord(
                rs.getLong("department_id"),
                rs.getString("department_code"),
                rs.getString("department_name"),
                OrganizationStatus.valueOf(rs.getString("active_status")),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }
}
