package et.edu.dbu.iams.server.organization;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.LocationCustodianDto;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Parameterized JDBC repository for {@code location} and {@code location_hierarchy_lock}.
 */
public class LocationRepository {

    private static final String SELECT_COLUMNS = """
            location_id, parent_location_id, location_type, location_name, location_code,
            description, active_status, created_at_utc, updated_at_utc
            """;

    public void lockHierarchySingleton(Connection connection) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = "SELECT lock_version FROM location_hierarchy_lock WHERE singleton_id = 1 FOR UPDATE";
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            if (!rs.next()) {
                throw new DatabaseException("Location hierarchy lock singleton row is missing.", null);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to acquire location hierarchy lock.", ex);
        }
    }

    public LocationRecord insert(
            Connection connection,
            Long parentLocationId,
            LocationType locationType,
            String name,
            String code,
            String description,
            Instant now
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = """
                INSERT INTO location (
                    parent_location_id, location_type, location_name, location_code,
                    description, active_status, created_at_utc, updated_at_utc
                ) VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            setNullableLong(stmt, 1, parentLocationId);
            stmt.setString(2, locationType.name());
            stmt.setString(3, name);
            setNullableString(stmt, 4, code);
            setNullableString(stmt, 5, description);
            JdbcSupport.setUtcTimestamp(stmt, 6, now);
            JdbcSupport.setUtcTimestamp(stmt, 7, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated location_id.", null);
                }
                long locationId = keys.getLong(1);
                return new LocationRecord(
                        locationId,
                        parentLocationId,
                        locationType,
                        name,
                        code,
                        description,
                        OrganizationStatus.ACTIVE,
                        now,
                        now
                );
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw translateConflict(ex);
            }
            throw new DatabaseException("Failed to insert physical location.", ex);
        }
    }

    public Optional<LocationRecord> findById(Connection connection, long locationId) {
        String sql = "SELECT " + SELECT_COLUMNS + " FROM location WHERE location_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, locationId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load location.", ex);
        }
    }

    public Optional<LocationRecord> lockByIdForUpdate(Connection connection, long locationId) {
        String sql = "SELECT " + SELECT_COLUMNS + " FROM location WHERE location_id = ? FOR UPDATE";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, locationId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock location row.", ex);
        }
    }

    public List<LocationRecord> findAll(Connection connection) {
        String sql = "SELECT " + SELECT_COLUMNS + " FROM location ORDER BY location_name ASC, location_id ASC";
        List<LocationRecord> rows = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                rows.add(mapRow(rs));
            }
            return rows;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to query physical locations.", ex);
        }
    }

    public List<LocationRecord> findChildren(Connection connection, long parentLocationId) {
        String sql = "SELECT " + SELECT_COLUMNS + " FROM location WHERE parent_location_id = ? ORDER BY location_name ASC, location_id ASC";
        List<LocationRecord> children = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, parentLocationId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    children.add(mapRow(rs));
                }
            }
            return children;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to query child locations.", ex);
        }
    }

    public int countActiveDescendants(Connection connection, long locationId) {
        String sql = """
                WITH RECURSIVE descendants AS (
                    SELECT location_id, active_status
                    FROM location
                    WHERE parent_location_id = ?
                    UNION ALL
                    SELECT l.location_id, l.active_status
                    FROM location l
                    INNER JOIN descendants d ON l.parent_location_id = d.location_id
                )
                SELECT COUNT(*) FROM descendants WHERE active_status = 'ACTIVE'
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, locationId);
            try (ResultSet rs = stmt.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to inspect active descendant locations.", ex);
        }
    }

    public LocationRecord update(
            Connection connection,
            long locationId,
            Long parentLocationId,
            LocationType locationType,
            String name,
            String code,
            String description,
            Instant now
    ) {
        String sql = """
                UPDATE location
                SET parent_location_id = ?, location_type = ?, location_name = ?,
                    location_code = ?, description = ?, updated_at_utc = ?
                WHERE location_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            setNullableLong(stmt, 1, parentLocationId);
            stmt.setString(2, locationType.name());
            stmt.setString(3, name);
            setNullableString(stmt, 4, code);
            setNullableString(stmt, 5, description);
            JdbcSupport.setUtcTimestamp(stmt, 6, now);
            stmt.setLong(7, locationId);
            stmt.executeUpdate();
            return findById(connection, locationId)
                    .orElseThrow(() -> new DatabaseException("Location disappeared during update.", null));
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw translateConflict(ex);
            }
            throw new DatabaseException("Failed to update physical location.", ex);
        }
    }

    public LocationRecord archive(Connection connection, long locationId, Instant now) {
        String sql = """
                UPDATE location
                SET active_status = 'ARCHIVED', updated_at_utc = ?
                WHERE location_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            stmt.setLong(2, locationId);
            stmt.executeUpdate();
            return findById(connection, locationId)
                    .orElseThrow(() -> new DatabaseException("Location disappeared during archive.", null));
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to archive physical location.", ex);
        }
    }

    public boolean hasCustodianColumn(Connection connection) {
        String sql = """
                SELECT 1
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'location'
                  AND COLUMN_NAME = 'location_custodian_user_id'
                LIMIT 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            return rs.next();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to inspect V6 location custodian column.", ex);
        }
    }

    public Optional<LocationCustodianDto> findCustodian(Connection connection, long locationId) {
        if (!hasCustodianColumn(connection)) {
            throw new ApiException(
                    503,
                    ApiErrorCodes.SERVICE_UNAVAILABLE,
                    "Location custodian schema (V6) is unavailable."
            );
        }
        String sql = """
                SELECT l.location_id,
                       l.location_custodian_user_id,
                       u.username,
                       u.display_name,
                       l.location_custodian_updated_at_utc
                FROM location l
                LEFT JOIN user_account u ON u.user_id = l.location_custodian_user_id
                WHERE l.location_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, locationId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                long rawCustodianId = rs.getLong("location_custodian_user_id");
                Long custodianId = rs.wasNull() ? null : rawCustodianId;
                return Optional.of(new LocationCustodianDto(
                        rs.getLong("location_id"),
                        custodianId,
                        rs.getString("username"),
                        rs.getString("display_name"),
                        JdbcSupport.getUtcInstant(rs, "location_custodian_updated_at_utc")
                ));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load location custodian.", ex);
        }
    }

    public LocationCustodianDto assignCustodian(
            Connection connection,
            long locationId,
            Long custodianUserId,
            long actorUserId,
            Instant now
    ) {
        if (!hasCustodianColumn(connection)) {
            throw new ApiException(
                    503,
                    ApiErrorCodes.SERVICE_UNAVAILABLE,
                    "Location custodian schema (V6) is unavailable."
            );
        }
        String sql = """
                UPDATE location
                SET location_custodian_user_id = ?,
                    location_custodian_updated_at_utc = ?,
                    location_custodian_updated_by_user_id = ?,
                    updated_at_utc = ?
                WHERE location_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            setNullableLong(stmt, 1, custodianUserId);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            stmt.setLong(5, locationId);
            stmt.executeUpdate();
            return findCustodian(connection, locationId)
                    .orElseThrow(() -> new DatabaseException("Location disappeared during custodian update.", null));
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to update location custodian.", ex);
        }
    }

    private static ApiException translateConflict(SQLException ex) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "";
        if (msg.contains("uk_location_parent_scope_name")) {
            return ApiException.conflict("A location with this name already exists under the selected parent.");
        }
        if (msg.contains("uk_location_parent_scope_code")) {
            return ApiException.conflict("A location with this code already exists under the selected parent.");
        }
        return ApiException.conflict("Location name or code conflicts with a sibling location.");
    }

    private static void setNullableLong(PreparedStatement stmt, int idx, Long value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.BIGINT);
        } else {
            stmt.setLong(idx, value);
        }
    }

    private static void setNullableString(PreparedStatement stmt, int idx, String value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.VARCHAR);
        } else {
            stmt.setString(idx, value);
        }
    }

    private static LocationRecord mapRow(ResultSet rs) throws SQLException {
        long rawParent = rs.getLong("parent_location_id");
        Long parentId = rs.wasNull() ? null : rawParent;
        return new LocationRecord(
                rs.getLong("location_id"),
                parentId,
                LocationType.valueOf(rs.getString("location_type")),
                rs.getString("location_name"),
                rs.getString("location_code"),
                rs.getString("description"),
                OrganizationStatus.valueOf(rs.getString("active_status")),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }
}
