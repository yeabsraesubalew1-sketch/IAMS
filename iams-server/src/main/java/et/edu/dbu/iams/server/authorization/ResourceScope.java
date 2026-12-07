package et.edu.dbu.iams.server.authorization;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Authoritative target resource scope attributes resolved server-side before authorizing an action.
 */
public record ResourceScope(
        Set<Long> departmentIds,
        Long categoryId,
        Long assignedUserId,
        boolean collectionQuery,
        boolean matchAllDepartments
) {
    public ResourceScope {
        departmentIds = departmentIds == null || departmentIds.isEmpty()
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(departmentIds));
    }

    public static ResourceScope global() {
        return new ResourceScope(Set.of(), null, null, false, true);
    }

    public static ResourceScope forCollectionQuery() {
        return new ResourceScope(Set.of(), null, null, true, false);
    }

    public static ResourceScope forDepartment(long departmentId) {
        return new ResourceScope(Set.of(departmentId), null, null, false, true);
    }

    public static ResourceScope forDepartments(Set<Long> departmentIds) {
        return new ResourceScope(departmentIds, null, null, false, true);
    }

    public static ResourceScope forAnyMatchingDepartment(Set<Long> departmentIds) {
        return new ResourceScope(departmentIds, null, null, false, false);
    }

    public static ResourceScope forInventory(Long departmentId, Long categoryId) {
        return new ResourceScope(
                departmentId != null ? Set.of(departmentId) : Set.of(),
                categoryId,
                null,
                false,
                true
        );
    }

    public static ResourceScope forAssignedUser(long assignedUserId) {
        return new ResourceScope(Set.of(), null, assignedUserId, false, true);
    }
}
