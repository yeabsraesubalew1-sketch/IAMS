package et.edu.dbu.iams.server.organization;

import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.server.error.ApiException;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Authoritative server-side location hierarchy compatibility policy.
 * Enforces the approved M02 parent-child matrix:
 * SITE -> None
 * BUILDING -> SITE or None
 * FLOOR -> BUILDING only
 * ROOM -> FLOOR or BUILDING
 * STORAGE_AREA -> SITE, BUILDING, FLOOR, or None
 * OTHER -> SITE, BUILDING, FLOOR, ROOM, or None
 */
public final class LocationHierarchyPolicy {

    private static final Set<LocationType> ROOT_PERMITTED_TYPES = Collections.unmodifiableSet(EnumSet.of(
            LocationType.SITE,
            LocationType.BUILDING,
            LocationType.STORAGE_AREA,
            LocationType.OTHER
    ));

    private static final Map<LocationType, Set<LocationType>> PERMITTED_PARENTS = buildMatrix();

    private LocationHierarchyPolicy() {
    }

    public static boolean isRootPermitted(LocationType childType) {
        Objects.requireNonNull(childType, "childType must not be null");
        return ROOT_PERMITTED_TYPES.contains(childType);
    }

    public static Set<LocationType> permittedParentTypes(LocationType childType) {
        Objects.requireNonNull(childType, "childType must not be null");
        return PERMITTED_PARENTS.getOrDefault(childType, Set.of());
    }

    public static boolean isParentTypePermitted(LocationType childType, LocationType parentTypeOrNull) {
        Objects.requireNonNull(childType, "childType must not be null");
        if (parentTypeOrNull == null) {
            return ROOT_PERMITTED_TYPES.contains(childType);
        }
        return PERMITTED_PARENTS.getOrDefault(childType, Set.of()).contains(parentTypeOrNull);
    }

    public static void validateParentChildTypes(LocationType childType, LocationType parentTypeOrNull) {
        if (!isParentTypePermitted(childType, parentTypeOrNull)) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("field", "parentLocationId");
            details.put("childType", childType.name());
            details.put("parentType", parentTypeOrNull != null ? parentTypeOrNull.name() : null);

            String message = parentTypeOrNull == null
                    ? "Location type " + childType.name() + " cannot be created as a root location without a parent."
                    : "Location type " + childType.name() + " cannot be placed under a " + parentTypeOrNull.name() + " parent.";
            throw ApiException.validation(message, details);
        }
    }

    private static Map<LocationType, Set<LocationType>> buildMatrix() {
        EnumMap<LocationType, Set<LocationType>> map = new EnumMap<>(LocationType.class);
        map.put(LocationType.SITE, Set.of());
        map.put(LocationType.BUILDING, Collections.unmodifiableSet(EnumSet.of(LocationType.SITE)));
        map.put(LocationType.FLOOR, Collections.unmodifiableSet(EnumSet.of(LocationType.BUILDING)));
        map.put(LocationType.ROOM, Collections.unmodifiableSet(EnumSet.of(LocationType.FLOOR, LocationType.BUILDING)));
        map.put(LocationType.STORAGE_AREA, Collections.unmodifiableSet(EnumSet.of(
                LocationType.SITE, LocationType.BUILDING, LocationType.FLOOR)));
        map.put(LocationType.OTHER, Collections.unmodifiableSet(EnumSet.of(
                LocationType.SITE, LocationType.BUILDING, LocationType.FLOOR, LocationType.ROOM)));
        return Collections.unmodifiableMap(map);
    }
}
