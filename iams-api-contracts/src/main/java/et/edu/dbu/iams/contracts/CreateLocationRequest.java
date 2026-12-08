package et.edu.dbu.iams.contracts;

/**
 * Request payload for creating a physical location.
 */
public record CreateLocationRequest(
        Long parentLocationId,
        LocationType locationType,
        String name,
        String code,
        String description
) {
}
