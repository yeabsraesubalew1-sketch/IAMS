package et.edu.dbu.iams.server.organization;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.server.error.ApiException;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocationHierarchyPolicyTest {

    @Test
    void enforcesEveryPermittedAndProhibitedParentChildCombinationInMatrix() {
        Map<LocationType, Boolean> rootAllowed = new EnumMap<>(LocationType.class);
        rootAllowed.put(LocationType.SITE, true);
        rootAllowed.put(LocationType.BUILDING, true);
        rootAllowed.put(LocationType.FLOOR, false);
        rootAllowed.put(LocationType.ROOM, false);
        rootAllowed.put(LocationType.STORAGE_AREA, true);
        rootAllowed.put(LocationType.OTHER, true);

        Map<LocationType, Set<LocationType>> parentAllowed = new EnumMap<>(LocationType.class);
        parentAllowed.put(LocationType.SITE, Set.of());
        parentAllowed.put(LocationType.BUILDING, Set.of(LocationType.SITE));
        parentAllowed.put(LocationType.FLOOR, Set.of(LocationType.BUILDING));
        parentAllowed.put(LocationType.ROOM, Set.of(LocationType.FLOOR, LocationType.BUILDING));
        parentAllowed.put(LocationType.STORAGE_AREA, Set.of(LocationType.SITE, LocationType.BUILDING, LocationType.FLOOR));
        parentAllowed.put(LocationType.OTHER, Set.of(LocationType.SITE, LocationType.BUILDING, LocationType.FLOOR, LocationType.ROOM));

        for (LocationType child : LocationType.values()) {
            boolean expectRoot = rootAllowed.get(child);
            assertEquals(expectRoot, LocationHierarchyPolicy.isRootPermitted(child), "root check for " + child);
            assertEquals(expectRoot, LocationHierarchyPolicy.isParentTypePermitted(child, null), "null parent check for " + child);
            if (expectRoot) {
                LocationHierarchyPolicy.validateParentChildTypes(child, null);
            } else {
                ApiException ex = assertThrows(ApiException.class,
                        () -> LocationHierarchyPolicy.validateParentChildTypes(child, null),
                        "Expected root rejection for " + child);
                assertEquals(400, ex.getHttpStatus());
                assertEquals(ApiErrorCodes.VALIDATION_ERROR, ex.getErrorCode());
            }

            Set<LocationType> permitted = parentAllowed.get(child);
            assertEquals(permitted, LocationHierarchyPolicy.permittedParentTypes(child));

            for (LocationType parent : LocationType.values()) {
                boolean expected = permitted.contains(parent);
                assertEquals(expected, LocationHierarchyPolicy.isParentTypePermitted(child, parent),
                        child + " under " + parent);
                if (expected) {
                    LocationHierarchyPolicy.validateParentChildTypes(child, parent);
                } else {
                    ApiException ex = assertThrows(ApiException.class,
                            () -> LocationHierarchyPolicy.validateParentChildTypes(child, parent),
                            "Expected rejection for " + child + " under " + parent);
                    assertEquals(400, ex.getHttpStatus());
                    assertEquals(ApiErrorCodes.VALIDATION_ERROR, ex.getErrorCode());
                    assertEquals(child.name(), ex.getDetails().get("childType"));
                    assertEquals(parent.name(), ex.getDetails().get("parentType"));
                }
            }
        }
    }

    @Test
    void explicitlyRejectsFloorAndRoomDirectlyUnderSite() {
        assertFalse(LocationHierarchyPolicy.isParentTypePermitted(LocationType.FLOOR, LocationType.SITE));
        assertFalse(LocationHierarchyPolicy.isParentTypePermitted(LocationType.ROOM, LocationType.SITE));
        assertTrue(LocationHierarchyPolicy.isParentTypePermitted(LocationType.ROOM, LocationType.BUILDING));
        assertTrue(LocationHierarchyPolicy.isParentTypePermitted(LocationType.ROOM, LocationType.FLOOR));
    }
}
