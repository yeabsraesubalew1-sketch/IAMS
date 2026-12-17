package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.server.integration.DepartmentCustodyReferenceQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Safe pre-M05 M04 implementation of {@link DepartmentCustodyReferenceQuery} locking
 * {@code individual_asset (Level 13 ASC FOR UPDATE)} filtered strictly by
 * {@code responsible_department_id IN (removedDepartmentIds)}.
 */
public final class JdbcM04DepartmentCustodyReferenceQuery implements DepartmentCustodyReferenceQuery {

    @Override
    public DepartmentCustodyReferences findAndLockBlockingReferences(
            Connection connection,
            long userId,
            Set<Long> removedDepartmentIds
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (removedDepartmentIds == null || removedDepartmentIds.isEmpty()) {
            return DepartmentCustodyReferences.empty();
        }
        TreeSet<Long> sortedDeptIds = new TreeSet<>(removedDepartmentIds);
        String placeholders = sortedDeptIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = """
                SELECT asset_tag
                FROM individual_asset
                WHERE individual_custodian_user_id = ?
                  AND operational_state <> 'RETIRED'
                  AND responsible_department_id IN (%s)
                ORDER BY asset_id ASC
                FOR UPDATE
                """.formatted(placeholders);
        List<String> tags = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, userId);
            int idx = 2;
            for (Long deptId : sortedDeptIds) {
                stmt.setLong(idx++, deptId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    tags.add(rs.getString("asset_tag"));
                }
            }
            return new DepartmentCustodyReferences(
                    Collections.unmodifiableList(tags),
                    List.of(),
                    List.of(),
                    List.of()
            );
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException(
                    "Failed to verify department-scoped individual asset custody.", ex);
        }
    }
}
