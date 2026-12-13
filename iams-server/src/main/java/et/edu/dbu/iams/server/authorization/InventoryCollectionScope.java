package et.edu.dbu.iams.server.authorization;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Resolved server-side SQL filtering contract for inventory and stock collection queries.
 * Guarantees that collection queries never bypass scope restrictions and that department-restricted
 * Asset Managers never gain unrestricted Central Pool visibility.
 */
public record InventoryCollectionScope(
        boolean unrestrictedGlobal,
        Set<Long> allowedDepartmentIds,
        Set<Long> allowedCategoryIds,
        Long assignedUserId
) {
    public InventoryCollectionScope {
        allowedDepartmentIds = copySet(allowedDepartmentIds);
        allowedCategoryIds = copySet(allowedCategoryIds);
    }

    public static InventoryCollectionScope global() {
        return new InventoryCollectionScope(true, Set.of(), Set.of(), null);
    }

    public static InventoryCollectionScope assignedUser(long userId) {
        return new InventoryCollectionScope(false, Set.of(), Set.of(), userId);
    }

    public static InventoryCollectionScope departmentRestricted(Set<Long> departmentIds) {
        return new InventoryCollectionScope(false, departmentIds, Set.of(), null);
    }

    public static InventoryCollectionScope inventoryScoped(Set<Long> departmentIds, Set<Long> categoryIds) {
        return new InventoryCollectionScope(false, departmentIds, categoryIds, null);
    }

    /**
     * Builds a parameterized SQL WHERE clause enforcing the caller's exact scope without
     * exposing unrestricted Central Pool rows ({@code responsible_department_id IS NULL}) unless
     * the caller is globally authorized or explicitly authorized for specific categories.
     */
    public String appendSqlPredicate(
            String departmentColumn,
            String categoryColumn,
            String custodianColumn,
            List<Object> params
    ) {
        Objects.requireNonNull(departmentColumn, "departmentColumn must not be null");
        Objects.requireNonNull(categoryColumn, "categoryColumn must not be null");
        Objects.requireNonNull(params, "params must not be null");

        if (unrestrictedGlobal) {
            return "1 = 1";
        }

        boolean hasDepts = !allowedDepartmentIds.isEmpty();
        boolean hasCats = !allowedCategoryIds.isEmpty();
        boolean hasCustodian = assignedUserId != null && custodianColumn != null;
        if (!hasDepts && !hasCats && !hasCustodian) {
            return "1 = 0";
        }

        StringBuilder sb = new StringBuilder("(");
        boolean first = true;
        if (hasDepts) {
            String deptPlaceholders = allowedDepartmentIds.stream().map(id -> "?").collect(Collectors.joining(", "));
            sb.append(departmentColumn).append(" IN (").append(deptPlaceholders).append(")");
            params.addAll(allowedDepartmentIds);
            first = false;
        }
        if (hasCats) {
            if (!first) {
                sb.append(" OR ");
            }
            String catPlaceholders = allowedCategoryIds.stream().map(id -> "?").collect(Collectors.joining(", "));
            sb.append(categoryColumn).append(" IN (").append(catPlaceholders).append(")");
            params.addAll(allowedCategoryIds);
            first = false;
        }
        if (hasCustodian) {
            if (!first) {
                sb.append(" OR ");
            }
            sb.append(custodianColumn).append(" = ?");
            params.add(assignedUserId);
        }
        sb.append(")");
        return sb.toString();
    }

    private static Set<Long> copySet(Set<Long> source) {
        if (source == null || source.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(source));
    }
}
