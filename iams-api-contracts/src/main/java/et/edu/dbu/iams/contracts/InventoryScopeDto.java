package et.edu.dbu.iams.contracts;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Asset Manager inventory scope configuration.
 */
public record InventoryScopeDto(
        InventoryScopeMode mode,
        Set<Long> departmentIds,
        Set<Long> categoryIds
) {
    public InventoryScopeDto {
        departmentIds = immutableSet(departmentIds);
        categoryIds = immutableSet(categoryIds);
    }

    public static InventoryScopeDto institutionWide() {
        return new InventoryScopeDto(InventoryScopeMode.INSTITUTION_WIDE, Set.of(), Set.of());
    }

    private static Set<Long> immutableSet(Set<Long> source) {
        if (source == null || source.isEmpty()) {
            return Set.of();
        }
        Set<Long> copy = new LinkedHashSet<>();
        for (Long id : source) {
            copy.add(Objects.requireNonNull(id, "Scope identifier must not be null"));
        }
        return Collections.unmodifiableSet(copy);
    }
}
