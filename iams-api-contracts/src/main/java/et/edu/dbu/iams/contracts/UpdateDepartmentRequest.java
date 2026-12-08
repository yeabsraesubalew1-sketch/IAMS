package et.edu.dbu.iams.contracts;

/**
 * Request payload for updating mutable department metadata.
 */
public record UpdateDepartmentRequest(
        String code,
        String name
) {
}
