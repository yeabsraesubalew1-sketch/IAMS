package et.edu.dbu.iams.server.catalogue;

import et.edu.dbu.iams.contracts.InventoryMode;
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
 * Parameterized JDBC repository for M03's {@code asset_type} table.
 */
public class AssetTypeRepository {

    private static final String SELECT_JOINED = """
            SELECT t.asset_type_id,
                   t.category_id,
                   c.category_name,
                   t.type_code,
                   t.type_code_canonical,
                   t.type_name,
                   t.type_name_canonical,
                   t.manufacturer,
                   t.manufacturer_canonical,
                   t.model,
                   t.model_canonical,
                   t.description,
                   t.inventory_mode,
                   t.inventory_mode_locked,
                   t.inventory_mode_locked_at_utc,
                   t.borrow_eligible,
                   t.mandatory_custodian,
                   t.active_status,
                   t.created_by_user_id,
                   t.updated_by_user_id,
                   t.created_at_utc,
                   t.updated_at_utc
            FROM asset_type t
            JOIN asset_category c ON c.category_id = t.category_id
            """;

    public AssetTypeRecord insert(
            Connection connection,
            long categoryId,
            String code,
            String codeCanonical,
            String name,
            String nameCanonical,
            String manufacturer,
            String manufacturerCanonical,
            String model,
            String modelCanonical,
            String description,
            InventoryMode inventoryMode,
            boolean borrowEligible,
            boolean mandatoryCustodian,
            long actorUserId,
            Instant now
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = """
                INSERT INTO asset_type (
                    category_id,
                    type_code, type_code_canonical,
                    type_name, type_name_canonical,
                    manufacturer, manufacturer_canonical,
                    model, model_canonical,
                    description,
                    inventory_mode, inventory_mode_locked, inventory_mode_locked_at_utc,
                    borrow_eligible, mandatory_custodian,
                    active_status,
                    created_by_user_id, updated_by_user_id,
                    created_at_utc, updated_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, NULL, ?, ?, 'ACTIVE', ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setLong(1, categoryId);
            setNullableString(stmt, 2, code);
            setNullableString(stmt, 3, codeCanonical);
            stmt.setString(4, name);
            stmt.setString(5, nameCanonical);
            setNullableString(stmt, 6, manufacturer);
            stmt.setString(7, manufacturerCanonical);
            setNullableString(stmt, 8, model);
            stmt.setString(9, modelCanonical);
            setNullableString(stmt, 10, description);
            stmt.setString(11, inventoryMode.name());
            stmt.setInt(12, borrowEligible ? 1 : 0);
            stmt.setInt(13, mandatoryCustodian ? 1 : 0);
            stmt.setLong(14, actorUserId);
            stmt.setLong(15, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 16, now);
            JdbcSupport.setUtcTimestamp(stmt, 17, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated asset_type_id.", null);
                }
                long assetTypeId = keys.getLong(1);
                return findById(connection, assetTypeId)
                        .orElseThrow(() -> new DatabaseException("Inserted asset type not found.", null));
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw translateConflict(ex);
            }
            throw new DatabaseException("Failed to insert asset type.", ex);
        }
    }

    public Optional<AssetTypeRecord> findById(Connection connection, long assetTypeId) {
        String sql = SELECT_JOINED + " WHERE t.asset_type_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, assetTypeId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load asset type.", ex);
        }
    }

    public Optional<AssetTypeRecord> lockByIdForUpdate(Connection connection, long assetTypeId) {
        String sql = """
                SELECT asset_type_id,
                       category_id,
                       type_code,
                       type_code_canonical,
                       type_name,
                       type_name_canonical,
                       manufacturer,
                       manufacturer_canonical,
                       model,
                       model_canonical,
                       description,
                       inventory_mode,
                       inventory_mode_locked,
                       inventory_mode_locked_at_utc,
                       borrow_eligible,
                       mandatory_custodian,
                       active_status,
                       created_by_user_id,
                       updated_by_user_id,
                       created_at_utc,
                       updated_at_utc
                FROM asset_type
                WHERE asset_type_id = ?
                FOR UPDATE
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, assetTypeId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                long categoryId = rs.getLong("category_id");
                String categoryName = loadCategoryName(connection, categoryId);
                return Optional.of(new AssetTypeRecord(
                        rs.getLong("asset_type_id"),
                        categoryId,
                        categoryName,
                        rs.getString("type_code"),
                        rs.getString("type_code_canonical"),
                        rs.getString("type_name"),
                        rs.getString("type_name_canonical"),
                        rs.getString("manufacturer"),
                        rs.getString("manufacturer_canonical"),
                        rs.getString("model"),
                        rs.getString("model_canonical"),
                        rs.getString("description"),
                        InventoryMode.valueOf(rs.getString("inventory_mode")),
                        rs.getInt("inventory_mode_locked") == 1,
                        JdbcSupport.getUtcInstant(rs, "inventory_mode_locked_at_utc"),
                        rs.getInt("borrow_eligible") == 1,
                        rs.getInt("mandatory_custodian") == 1,
                        OrganizationStatus.valueOf(rs.getString("active_status")),
                        rs.getLong("created_by_user_id"),
                        rs.getLong("updated_by_user_id"),
                        JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                        JdbcSupport.getUtcInstant(rs, "updated_at_utc")
                ));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock asset type row.", ex);
        }
    }

    /**
     * Non-locking lookup of {@code category_id} for {@code assetTypeIds} used as a pre-read hint
     * before acquiring {@code asset_category (Level 3) -> asset_type (Level 4)} locks.
     */
    public Map<Long, Long> findCategoryIdsByTypeIds(
            Connection connection,
            Collection<Long> assetTypeIds
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (assetTypeIds == null || assetTypeIds.isEmpty()) {
            return Map.of();
        }
        TreeSet<Long> sortedUnique = new TreeSet<>(assetTypeIds);
        String placeholders = sortedUnique.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = "SELECT asset_type_id, category_id FROM asset_type WHERE asset_type_id IN ("
                + placeholders + ") ORDER BY asset_type_id ASC";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sortedUnique) {
                stmt.setLong(idx++, id);
            }
            Map<Long, Long> categories = new LinkedHashMap<>();
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    categories.put(rs.getLong("asset_type_id"), rs.getLong("category_id"));
                }
            }
            return Collections.unmodifiableMap(categories);
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load asset type category hints.", ex);
        }
    }

    /**
     * Locks {@code asset_type} rows strictly in ascending {@code asset_type_id} order without
     * re-reading {@code asset_category} after lock acquisition.
     */
    public Map<Long, AssetTypeRecord> lockByIdsAscendingForUpdate(
            Connection connection,
            Collection<Long> assetTypeIds
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (assetTypeIds == null || assetTypeIds.isEmpty()) {
            return Map.of();
        }
        TreeSet<Long> sortedUnique = new TreeSet<>(assetTypeIds);
        String placeholders = sortedUnique.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = """
                SELECT asset_type_id,
                       category_id,
                       type_code,
                       type_code_canonical,
                       type_name,
                       type_name_canonical,
                       manufacturer,
                       manufacturer_canonical,
                       model,
                       model_canonical,
                       description,
                       inventory_mode,
                       inventory_mode_locked,
                       inventory_mode_locked_at_utc,
                       borrow_eligible,
                       mandatory_custodian,
                       active_status,
                       created_by_user_id,
                       updated_by_user_id,
                       created_at_utc,
                       updated_at_utc
                FROM asset_type
                WHERE asset_type_id IN (%s)
                ORDER BY asset_type_id ASC
                FOR UPDATE
                """.formatted(placeholders);
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sortedUnique) {
                stmt.setLong(idx++, id);
            }
            Map<Long, AssetTypeRecord> locked = new LinkedHashMap<>();
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long typeId = rs.getLong("asset_type_id");
                    locked.put(typeId, new AssetTypeRecord(
                            typeId,
                            rs.getLong("category_id"),
                            "",
                            rs.getString("type_code"),
                            rs.getString("type_code_canonical"),
                            rs.getString("type_name"),
                            rs.getString("type_name_canonical"),
                            rs.getString("manufacturer"),
                            rs.getString("manufacturer_canonical"),
                            rs.getString("model"),
                            rs.getString("model_canonical"),
                            rs.getString("description"),
                            InventoryMode.valueOf(rs.getString("inventory_mode")),
                            rs.getInt("inventory_mode_locked") == 1,
                            JdbcSupport.getUtcInstant(rs, "inventory_mode_locked_at_utc"),
                            rs.getInt("borrow_eligible") == 1,
                            rs.getInt("mandatory_custodian") == 1,
                            OrganizationStatus.valueOf(rs.getString("active_status")),
                            rs.getLong("created_by_user_id"),
                            rs.getLong("updated_by_user_id"),
                            JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                            JdbcSupport.getUtcInstant(rs, "updated_at_utc")
                    ));
                }
            }
            return Collections.unmodifiableMap(locked);
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock asset type rows.", ex);
        }
    }

    private String loadCategoryName(Connection connection, long categoryId) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT category_name FROM asset_category WHERE category_id = ?")) {
            stmt.setLong(1, categoryId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getString("category_name") : "";
            }
        }
    }

    public List<AssetTypeRecord> list(
            Connection connection,
            String searchTerm,
            Long categoryId,
            InventoryMode inventoryMode,
            Boolean borrowEligible,
            OrganizationStatus statusFilter
    ) {
        StringBuilder sql = new StringBuilder(SELECT_JOINED).append(" WHERE 1=1");
        boolean hasSearch = searchTerm != null && !searchTerm.isBlank();
        if (hasSearch) {
            sql.append("""
                     AND (LOWER(COALESCE(t.type_code, '')) LIKE ? ESCAPE '!'
                          OR LOWER(t.type_name) LIKE ? ESCAPE '!'
                          OR LOWER(COALESCE(t.manufacturer, '')) LIKE ? ESCAPE '!'
                          OR LOWER(COALESCE(t.model, '')) LIKE ? ESCAPE '!')
                    """);
        }
        if (categoryId != null) {
            sql.append(" AND t.category_id = ?");
        }
        if (inventoryMode != null) {
            sql.append(" AND t.inventory_mode = ?");
        }
        if (borrowEligible != null) {
            sql.append(" AND t.borrow_eligible = ?");
        }
        if (statusFilter != null) {
            sql.append(" AND t.active_status = ?");
        }
        sql.append(" ORDER BY c.category_name ASC, t.type_name ASC, t.asset_type_id ASC");

        List<AssetTypeRecord> results = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            if (hasSearch) {
                String pattern = CatalogueNormalizer.escapeLikePattern(searchTerm);
                stmt.setString(idx++, pattern);
                stmt.setString(idx++, pattern);
                stmt.setString(idx++, pattern);
                stmt.setString(idx++, pattern);
            }
            if (categoryId != null) {
                stmt.setLong(idx++, categoryId);
            }
            if (inventoryMode != null) {
                stmt.setString(idx++, inventoryMode.name());
            }
            if (borrowEligible != null) {
                stmt.setInt(idx++, borrowEligible ? 1 : 0);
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
            throw new DatabaseException("Failed to list asset types.", ex);
        }
    }

    public AssetTypeRecord update(
            Connection connection,
            long assetTypeId,
            long categoryId,
            String code,
            String codeCanonical,
            String name,
            String nameCanonical,
            String manufacturer,
            String manufacturerCanonical,
            String model,
            String modelCanonical,
            String description,
            InventoryMode inventoryMode,
            boolean borrowEligible,
            boolean mandatoryCustodian,
            long actorUserId,
            Instant now
    ) {
        String sql = """
                UPDATE asset_type
                SET category_id = ?,
                    type_code = ?,
                    type_code_canonical = ?,
                    type_name = ?,
                    type_name_canonical = ?,
                    manufacturer = ?,
                    manufacturer_canonical = ?,
                    model = ?,
                    model_canonical = ?,
                    description = ?,
                    inventory_mode = ?,
                    borrow_eligible = ?,
                    mandatory_custodian = ?,
                    updated_by_user_id = ?,
                    updated_at_utc = ?
                WHERE asset_type_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, categoryId);
            setNullableString(stmt, 2, code);
            setNullableString(stmt, 3, codeCanonical);
            stmt.setString(4, name);
            stmt.setString(5, nameCanonical);
            setNullableString(stmt, 6, manufacturer);
            stmt.setString(7, manufacturerCanonical);
            setNullableString(stmt, 8, model);
            stmt.setString(9, modelCanonical);
            setNullableString(stmt, 10, description);
            stmt.setString(11, inventoryMode.name());
            stmt.setInt(12, borrowEligible ? 1 : 0);
            stmt.setInt(13, mandatoryCustodian ? 1 : 0);
            stmt.setLong(14, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 15, now);
            stmt.setLong(16, assetTypeId);
            stmt.executeUpdate();
            return findById(connection, assetTypeId)
                    .orElseThrow(() -> new DatabaseException("Asset type disappeared during update.", null));
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw translateConflict(ex);
            }
            throw new DatabaseException("Failed to update asset type.", ex);
        }
    }

    public AssetTypeRecord archive(Connection connection, long assetTypeId, long actorUserId, Instant now) {
        String sql = """
                UPDATE asset_type
                SET active_status = 'ARCHIVED',
                    updated_by_user_id = ?,
                    updated_at_utc = ?
                WHERE asset_type_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, assetTypeId);
            stmt.executeUpdate();
            return findById(connection, assetTypeId)
                    .orElseThrow(() -> new DatabaseException("Asset type disappeared during archive.", null));
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to archive asset type.", ex);
        }
    }

    /**
     * Locks {@code inventory_mode_locked = 1} inside an active transaction when M04 performs
     * first actual inventory registration. Returns {@code true} if this call performed the transition
     * from unlocked (0) to locked (1).
     */
    public boolean lockInventoryModeIfUnlocked(Connection connection, long assetTypeId, Instant now) {
        String sql = """
                UPDATE asset_type
                SET inventory_mode_locked = 1,
                    inventory_mode_locked_at_utc = COALESCE(inventory_mode_locked_at_utc, ?),
                    updated_at_utc = ?
                WHERE asset_type_id = ?
                  AND inventory_mode_locked = 0
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, assetTypeId);
            return stmt.executeUpdate() > 0;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock asset type inventory mode.", ex);
        }
    }

    private static ApiException translateConflict(SQLException ex) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "";
        if (msg.contains("uk_asset_type_code_canonical")) {
            return ApiException.conflict("An asset type with this code already exists.");
        }
        if (msg.contains("uk_asset_type_identity")) {
            return ApiException.conflict(
                    "An asset type with this name, manufacturer, and model already exists in the target category.");
        }
        return ApiException.conflict("Asset type identity conflicts with an existing record.");
    }

    private static AssetTypeRecord mapRow(ResultSet rs) throws SQLException {
        return new AssetTypeRecord(
                rs.getLong("asset_type_id"),
                rs.getLong("category_id"),
                rs.getString("category_name"),
                rs.getString("type_code"),
                rs.getString("type_code_canonical"),
                rs.getString("type_name"),
                rs.getString("type_name_canonical"),
                rs.getString("manufacturer"),
                rs.getString("manufacturer_canonical"),
                rs.getString("model"),
                rs.getString("model_canonical"),
                rs.getString("description"),
                InventoryMode.valueOf(rs.getString("inventory_mode")),
                rs.getInt("inventory_mode_locked") == 1,
                JdbcSupport.getUtcInstant(rs, "inventory_mode_locked_at_utc"),
                rs.getInt("borrow_eligible") == 1,
                rs.getInt("mandatory_custodian") == 1,
                OrganizationStatus.valueOf(rs.getString("active_status")),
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
