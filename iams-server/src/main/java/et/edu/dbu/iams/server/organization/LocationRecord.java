package et.edu.dbu.iams.server.organization;

import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.OrganizationStatus;

import java.time.Instant;

/**
 * Persistence record mapped to the canonical {@code location} table.
 */
public record LocationRecord(
        long locationId,
        Long parentLocationId,
        LocationType locationType,
        String name,
        String code,
        String description,
        OrganizationStatus status,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
}
