package et.edu.dbu.iams.server.catalogue;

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
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Parameterized JDBC repository for M03's {@code asset_category} table.
 */
public class AssetCategoryRepository {

    private static final String SELECT_WITH_COUNTS = """
            SELECT c.category_id,
                   c.category_code,
                   c.category_code_canonical,
                   c.category_name,
                   c.category_name_canonical,
                   c.description,
                   c.active_status,
                   c.created_by_user_id,
                   c.updated_by_user_id,
                   c.created_at_utc,
                   c.updated_at_utc,
                   (SELECT COUNT(*) FROM asset_type t WHERE t.category_id = c.category_id) AS asset_type_count,
                   (SELECT COUNT(*) FROM asset_type t WHERE t.category_id = c.category_id AND t.active_status = 'ACTIVE') AS active_asset_type_count
            FROM asset_category c
            """;

    public AssetCategoryRecord insert(
            Connection connection,
            String code,
            String codeCanonical,
            String name,
            String nameCanonical,
            String description,
            long actorUserId,
            Instant now
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = """
                INSERT INTO asset_category (
                    category_code, category_code_canonical,
                    category_name, category_name_canonical,
                    description, active_status,
                    created_by_user_id, updated_by_user_id,
                    created_at_utc, updated_at_utc
                ) VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            setNullableString(stmt, 1, code);
            setNullableString(stmt, 2, codeCanonical);
            stmt.setString(3, name);
            stmt.setString(4, nameCanonical);
            setNullableString(stmt, 5, description);
            stmt.setLong(6, actorUserId);
            stmt.setLong(7, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 8, now);
            JdbcSupport.setUtcTimestamp(stmt, 9, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated category_id.", null);
                }
                long categoryId = keys.getLong(1);
                return new AssetCategoryRecord(
                        categoryId, code, codeCanonical, name, nameCanonical, description,
                        OrganizationStatus.ACTIVE, 0, 0, actorUserId, actorUserId, now, now
                );
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw translateConflict(ex);
            }
            throw new DatabaseException("Failed to insert asset category.", ex);
        }
    }

    public Optional<AssetCategoryRecord> findById(Connection connection, long categoryId) {
        String sql = SELECT_WITH_COUNTS + " WHERE c.category_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, categoryId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load asset category.", ex);
        }
    }

    public Optional<AssetCategoryRecord> lockByIdForUpdate(Connection connection, long categoryId) {
        String sql = """
                SELECT category_id,
                       category_code,
                       category_code_canonical,
                       category_name,
                       category_name_canonical,
                       description,
                       active_status,
                       created_by_user_id,
                       updated_by_user_id,
                       created_at_utc,
                       updated_at_utc
                FROM asset_category
                WHERE category_id = ?
                FOR UPDATE
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, categoryId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                int[] counts = countChildTypes(connection, categoryId);
                return Optional.of(new AssetCategoryRecord(
                        rs.getLong("category_id"),
                        rs.getString("category_code"),
                        rs.getString("category_code_canonical"),
                        rs.getString("category_name"),
                        rs.getString("category_name_canonical"),
                        rs.getString("description"),
                        OrganizationStatus.valueOf(rs.getString("active_status")),
                        counts[0],
                        counts[1],
                        rs.getLong("created_by_user_id"),
                        rs.getLong("updated_by_user_id"),
                        JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                        JdbcSupport.getUtcInstant(rs, "updated_at_utc")
                ));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock asset category row.", ex);
        }
    }

    /**
     * Locks {@code asset_category} rows strictly in ascending {@code category_id} order without
     * querying downstream {@code asset_type} rows so Level 3 precedes Level 4 cleanly.
     */
    public Map<Long, AssetCategoryRecord> lockByIdsAscendingForUpdate(
            Connection connection,
            Collection<Long> categoryIds
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (categoryIds == null || categoryIds.isEmpty()) {
            return Map.of();
        }
        TreeSet<Long> sortedUnique = new TreeSet<>(categoryIds);
        String placeholders = sortedUnique.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = """
                SELECT category_id,
                       category_code,
                       category_code_canonical,
                       category_name,
                       category_name_canonical,
                       description,
                       active_status,
                       created_by_user_id,
                       updated_by_user_id,
                       created_at_utc,
                       updated_at_utc
                FROM asset_category
                WHERE category_id IN (%s)
                ORDER BY category_id ASC
                FOR UPDATE
                """.formatted(placeholders);
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sortedUnique) {
                stmt.setLong(idx++, id);
            }
            Map<Long, AssetCategoryRecord> locked = new LinkedHashMap<>();
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long catId = rs.getLong("category_id");
                    locked.put(catId, new AssetCategoryRecord(
                            catId,
                            rs.getString("category_code"),
                            rs.getString("category_code_canonical"),
                            rs.getString("category_name"),
                            rs.getString("category_name_canonical"),
                            rs.getString("description"),
                            OrganizationStatus.valueOf(rs.getString("active_status")),
                            0,
                            0,
                            rs.getLong("created_by_user_id"),
                            rs.getLong("updated_by_user_id"),
                            JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                            JdbcSupport.getUtcInstant(rs, "updated_at_utc")
                    ));
                }
            }
            return Collections.unmodifiableMap(locked);
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock asset category rows.", ex);
        }
    }

    public List<AssetCategoryRecord> list(
            Connection connection,
            String searchTerm,
            OrganizationStatus statusFilter
    ) {
        StringBuilder sql = new StringBuilder(SELECT_WITH_COUNTS).append(" WHERE 1=1");
        boolean hasSearch = searchTerm != null && !searchTerm.isBlank();
        if (hasSearch) {
            sql.append(" AND (LOWER(COALESCE(c.category_code, '')) LIKE ? ESCAPE '!' OR LOWER(c.category_name) LIKE ? ESCAPE '!')");
        }
        if (statusFilter != null) {
            sql.append(" AND c.active_status = ?");
        }
        sql.append(" ORDER BY c.category_name ASC, c.category_id ASC");

        List<AssetCategoryRecord> results = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            if (hasSearch) {
                String pattern = CatalogueNormalizer.escapeLikePattern(searchTerm);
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
            throw new DatabaseException("Failed to list asset categories.", ex);
        }
    }

    public AssetCategoryRecord update(
            Connection connection,
            long categoryId,
            String code,
            String codeCanonical,
            String name,
            String nameCanonical,
            String description,
            long actorUserId,
            Instant now
    ) {
        String sql = """
                UPDATE asset_category
                SET category_code = ?,
                    category_code_canonical = ?,
                    category_name = ?,
                    category_name_canonical = ?,
                    description = ?,
                    updated_by_user_id = ?,
                    updated_at_utc = ?
                WHERE category_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            setNullableString(stmt, 1, code);
            setNullableString(stmt, 2, codeCanonical);
            stmt.setString(3, name);
            stmt.setString(4, nameCanonical);
            setNullableString(stmt, 5, description);
            stmt.setLong(6, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 7, now);
            stmt.setLong(8, categoryId);
            stmt.executeUpdate();
            return findById(connection, categoryId)
                    .orElseThrow(() -> new DatabaseException("Asset category disappeared during update.", null));
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw translateConflict(ex);
            }
            throw new DatabaseException("Failed to update asset category.", ex);
        }
    }

    public AssetCategoryRecord archive(Connection connection, long categoryId, long actorUserId, Instant now) {
        String sql = """
                UPDATE asset_category
                SET active_status = 'ARCHIVED',
                    updated_by_user_id = ?,
                    updated_at_utc = ?
                WHERE category_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, categoryId);
            stmt.executeUpdate();
            return findById(connection, categoryId)
                    .orElseThrow(() -> new DatabaseException("Asset category disappeared during archive.", null));
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to archive asset category.", ex);
        }
    }

    private int[] countChildTypes(Connection connection, long categoryId) throws SQLException {
        String sql = """
                SELECT COUNT(*) AS total_count,
                       COALESCE(SUM(CASE WHEN active_status = 'ACTIVE' THEN 1 ELSE 0 END), 0) AS active_count
                FROM asset_type
                WHERE category_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, categoryId);
            try (ResultSet rs = stmt.executeQuery()) {
                rs.next();
                return new int[]{rs.getInt("total_count"), rs.getInt("active_count")};
            }
        }
    }

    private static ApiException translateConflict(SQLException ex) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "";
        if (msg.contains("uk_asset_category_code_canonical")) {
            return ApiException.conflict("An asset category with this code already exists.");
        }
        if (msg.contains("uk_asset_category_name_canonical")) {
            return ApiException.conflict("An asset category with this name already exists.");
        }
        return ApiException.conflict("Asset category code or name conflicts with an existing category.");
    }

    private static AssetCategoryRecord mapRow(ResultSet rs) throws SQLException {
        return new AssetCategoryRecord(
                rs.getLong("category_id"),
                rs.getString("category_code"),
                rs.getString("category_code_canonical"),
                rs.getString("category_name"),
                rs.getString("category_name_canonical"),
                rs.getString("description"),
                OrganizationStatus.valueOf(rs.getString("active_status")),
                rs.getInt("asset_type_count"),
                rs.getInt("active_asset_type_count"),
                rs.getLong("created_by_user_id"),
                rs.getLong("updated_by_user_id"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }

    private static void setNullableString(PreparedStatement stmt, int idx, String value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.VARCHAR);
        } else {
            stmt.setString(idx, value);
        }
    }
}
