package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Transport representation of a physical location's assigned Location Custodian.
 */
public record LocationCustodianDto(
        long locationId,
        Long custodianUserId,
        String custodianUsername,
        String custodianDisplayName,
        Instant updatedAtUtc
) {
}
