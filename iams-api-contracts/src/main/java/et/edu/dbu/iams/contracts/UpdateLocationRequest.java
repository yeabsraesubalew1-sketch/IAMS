package et.edu.dbu.iams.contracts;

/**
 * Request payload for updating a physical location, including optional reparenting.
 */
public record UpdateLocationRequest(
        Long parentLocationId,
        LocationType locationType,
        String name,
        String code,
        String description
) {
}
