package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.server.db.DatabaseException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Live JDBC implementation of M01's {@link AssetCategoryDirectory} backed by V4 {@code asset_category}.
 */
public final class JdbcAssetCategoryDirectory implements AssetCategoryDirectory {

    @Override
    public Set<Long> findMissingOrInactiveCategories(Connection connection, Set<Long> categoryIds) {
        if (categoryIds == null || categoryIds.isEmpty()) {
            return Set.of();
        }
        String placeholders = categoryIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = """
                SELECT category_id
                FROM asset_category
                WHERE active_status = 'ACTIVE'
                  AND category_id IN (%s)
                """.formatted(placeholders);
        Set<Long> activeIds = new LinkedHashSet<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long categoryId : categoryIds) {
                stmt.setLong(idx++, categoryId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    activeIds.add(rs.getLong("category_id"));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to validate asset categories.", ex);
        }

        Set<Long> missingOrInactive = new LinkedHashSet<>();
        for (Long categoryId : categoryIds) {
            if (!activeIds.contains(categoryId)) {
                missingOrInactive.add(categoryId);
            }
        }
        return missingOrInactive;
    }
}
