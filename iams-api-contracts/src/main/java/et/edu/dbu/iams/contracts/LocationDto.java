package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Transport representation of a physical location node including hierarchy context.
 */
public record LocationDto(
        long locationId,
        Long parentLocationId,
        String parentLocationName,
        LocationType locationType,
        String name,
        String code,
        String description,
        OrganizationStatus status,
        String hierarchyPath,
        int depth,
        int childCount,
        int activeChildCount,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
}
