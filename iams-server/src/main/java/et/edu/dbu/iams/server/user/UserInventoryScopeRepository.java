package et.edu.dbu.iams.server.user;

import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * JDBC repository for {@code asset_manager_scope}, {@code asset_manager_scope_department},
 * and V5 {@code asset_manager_scope_category}.
 */
public class UserInventoryScopeRepository {

    public Optional<InventoryScopeDto> findScope(Connection connection, long userId) {
        return Optional.ofNullable(findScopesForUsers(connection, Set.of(userId)).get(userId));
    }

    public Optional<InventoryScopeDto> findScopeForShare(Connection connection, long userId) {
        String scopeSql = """
                SELECT scope_id, scope_mode
                FROM asset_manager_scope
                WHERE user_id = ?
                FOR SHARE
                """;
        long scopeId;
        InventoryScopeMode mode;
        try (PreparedStatement stmt = connection.prepareStatement(scopeSql)) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                scopeId = rs.getLong("scope_id");
                mode = InventoryScopeMode.valueOf(rs.getString("scope_mode"));
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load asset manager scope for share.", ex);
        }

        Set<Long> depts = new LinkedHashSet<>();
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT department_id FROM asset_manager_scope_department WHERE scope_id = ? ORDER BY department_id ASC FOR SHARE")) {
            stmt.setLong(1, scopeId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    depts.add(rs.getLong("department_id"));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load asset manager department scopes for share.", ex);
        }

        Set<Long> cats = new LinkedHashSet<>();
        if (hasCategoryScopeTable(connection)) {
            try (PreparedStatement stmt = connection.prepareStatement(
                    "SELECT category_id FROM asset_manager_scope_category WHERE scope_id = ? ORDER BY category_id ASC FOR SHARE")) {
                stmt.setLong(1, scopeId);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        cats.add(rs.getLong("category_id"));
                    }
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to load asset manager category scopes for share.", ex);
            }
        }
        return Optional.of(new InventoryScopeDto(mode, depts, cats));
    }

    public Map<Long, InventoryScopeDto> findScopesForUsers(Connection connection, Set<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = userIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        String scopeSql = """
                SELECT scope_id, user_id, scope_mode
                FROM asset_manager_scope
                WHERE user_id IN (%s)
                """.formatted(placeholders);

        Map<Long, Long> scopeIdToUser = new LinkedHashMap<>();
        Map<Long, InventoryScopeMode> userModes = new LinkedHashMap<>();
        try (PreparedStatement stmt = connection.prepareStatement(scopeSql)) {
            int idx = 1;
            for (Long userId : userIds) {
                stmt.setLong(idx++, userId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long scopeId = rs.getLong("scope_id");
                    long userId = rs.getLong("user_id");
                    scopeIdToUser.put(scopeId, userId);
                    userModes.put(userId, InventoryScopeMode.valueOf(rs.getString("scope_mode")));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load asset manager scope.", ex);
        }

        if (userModes.isEmpty()) {
            return Map.of();
        }

        Map<Long, Set<Long>> userDepartments = new LinkedHashMap<>();
        String scopePlaceholders = scopeIdToUser.keySet().stream().map(id -> "?").collect(Collectors.joining(", "));
        String deptSql = """
                SELECT scope_id, department_id
                FROM asset_manager_scope_department
                WHERE scope_id IN (%s)
                ORDER BY department_id ASC
                """.formatted(scopePlaceholders);
        try (PreparedStatement stmt = connection.prepareStatement(deptSql)) {
            int idx = 1;
            for (Long scopeId : scopeIdToUser.keySet()) {
                stmt.setLong(idx++, scopeId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long scopeId = rs.getLong("scope_id");
                    long deptId = rs.getLong("department_id");
                    long userId = scopeIdToUser.get(scopeId);
                    userDepartments.computeIfAbsent(userId, k -> new LinkedHashSet<>()).add(deptId);
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load asset manager department scopes.", ex);
        }

        Map<Long, Set<Long>> userCategories = new LinkedHashMap<>();
        if (hasCategoryScopeTable(connection)) {
            String catSql = """
                    SELECT scope_id, category_id
                    FROM asset_manager_scope_category
                    WHERE scope_id IN (%s)
                    ORDER BY category_id ASC
                    """.formatted(scopePlaceholders);
            try (PreparedStatement stmt = connection.prepareStatement(catSql)) {
                int idx = 1;
                for (Long scopeId : scopeIdToUser.keySet()) {
                    stmt.setLong(idx++, scopeId);
                }
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        long scopeId = rs.getLong("scope_id");
                        long categoryId = rs.getLong("category_id");
                        long userId = scopeIdToUser.get(scopeId);
                        userCategories.computeIfAbsent(userId, k -> new LinkedHashSet<>()).add(categoryId);
                    }
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to load asset manager category scopes.", ex);
            }
        }

        Map<Long, InventoryScopeDto> result = new LinkedHashMap<>();
        userModes.forEach((uid, mode) -> result.put(
                uid,
                new InventoryScopeDto(
                        mode,
                        userDepartments.getOrDefault(uid, Set.of()),
                        userCategories.getOrDefault(uid, Set.of())
                )
        ));
        return result;
    }

    public void upsertScope(
            Connection connection,
            long userId,
            InventoryScopeDto scope,
            Long actorUserId,
            Instant now
    ) {
        Long existingScopeId = findScopeId(connection, userId);
        long scopeId;
        if (existingScopeId == null) {
            String insertSql = """
                    INSERT INTO asset_manager_scope (user_id, scope_mode, updated_by_user_id, updated_at_utc)
                    VALUES (?, ?, ?, ?)
                    """;
            try (PreparedStatement stmt = connection.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS)) {
                stmt.setLong(1, userId);
                stmt.setString(2, scope.mode().name());
                setNullableActor(stmt, 3, actorUserId);
                JdbcSupport.setUtcTimestamp(stmt, 4, now);
                stmt.executeUpdate();
                try (ResultSet keys = stmt.getGeneratedKeys()) {
                    keys.next();
                    scopeId = keys.getLong(1);
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to create asset manager scope.", ex);
            }
        } else {
            scopeId = existingScopeId;
            String updateSql = """
                    UPDATE asset_manager_scope
                    SET scope_mode = ?, updated_by_user_id = ?, updated_at_utc = ?
                    WHERE scope_id = ?
                    """;
            try (PreparedStatement stmt = connection.prepareStatement(updateSql)) {
                stmt.setString(1, scope.mode().name());
                setNullableActor(stmt, 2, actorUserId);
                JdbcSupport.setUtcTimestamp(stmt, 3, now);
                stmt.setLong(4, scopeId);
                stmt.executeUpdate();
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to update asset manager scope.", ex);
            }
        }

        clearDepartmentRows(connection, scopeId);
        if (scope.mode() == InventoryScopeMode.RESTRICTED && !scope.departmentIds().isEmpty()) {
            String insDeptSql = """
                    INSERT INTO asset_manager_scope_department (scope_id, department_id)
                    VALUES (?, ?)
                    """;
            try (PreparedStatement stmt = connection.prepareStatement(insDeptSql)) {
                for (Long deptId : scope.departmentIds()) {
                    stmt.setLong(1, scopeId);
                    stmt.setLong(2, deptId);
                    stmt.addBatch();
                }
                stmt.executeBatch();
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to store asset manager scope departments.", ex);
            }
        }

        boolean categoryScopeAvailable = hasCategoryScopeTable(connection);
        if (categoryScopeAvailable) {
            clearCategoryRows(connection, scopeId);
            if (scope.mode() == InventoryScopeMode.RESTRICTED && !scope.categoryIds().isEmpty()) {
                String insCatSql = """
                        INSERT INTO asset_manager_scope_category (scope_id, category_id)
                        VALUES (?, ?)
                        """;
                try (PreparedStatement stmt = connection.prepareStatement(insCatSql)) {
                    for (Long categoryId : scope.categoryIds()) {
                        stmt.setLong(1, scopeId);
                        stmt.setLong(2, categoryId);
                        stmt.addBatch();
                    }
                    stmt.executeBatch();
                } catch (SQLException ex) {
                    throw new DatabaseException("Failed to store asset manager scope categories.", ex);
                }
            }
        } else if (scope.mode() == InventoryScopeMode.RESTRICTED && !scope.categoryIds().isEmpty()) {
            throw new DatabaseException("Asset manager category scope table (V5) is not available.", null);
        }
    }

    public void deleteScope(Connection connection, long userId) {
        Long scopeId = findScopeId(connection, userId);
        if (scopeId == null) {
            return;
        }
        clearDepartmentRows(connection, scopeId);
        if (hasCategoryScopeTable(connection)) {
            clearCategoryRows(connection, scopeId);
        }
        try (PreparedStatement stmt = connection.prepareStatement(
                "DELETE FROM asset_manager_scope WHERE scope_id = ?")) {
            stmt.setLong(1, scopeId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to delete asset manager scope.", ex);
        }
    }

    private Long findScopeId(Connection connection, long userId) {
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT scope_id FROM asset_manager_scope WHERE user_id = ?")) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getLong(1) : null;
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to find asset manager scope row.", ex);
        }
    }

    private void clearDepartmentRows(Connection connection, long scopeId) {
        try (PreparedStatement stmt = connection.prepareStatement(
                "DELETE FROM asset_manager_scope_department WHERE scope_id = ?")) {
            stmt.setLong(1, scopeId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to clear asset manager department scope rows.", ex);
        }
    }

    private void clearCategoryRows(Connection connection, long scopeId) {
        try (PreparedStatement stmt = connection.prepareStatement(
                "DELETE FROM asset_manager_scope_category WHERE scope_id = ?")) {
            stmt.setLong(1, scopeId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to clear asset manager category scope rows.", ex);
        }
    }

    private boolean hasCategoryScopeTable(Connection connection) {
        String sql = """
                SELECT 1
                FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'asset_manager_scope_category'
                LIMIT 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            return rs.next();
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to inspect category scope table availability.", ex);
        }
    }

    private static void setNullableActor(PreparedStatement stmt, int idx, Long actorUserId) throws SQLException {
        if (actorUserId == null) {
            stmt.setNull(idx, Types.BIGINT);
        } else {
            stmt.setLong(idx, actorUserId);
        }
    }
}
