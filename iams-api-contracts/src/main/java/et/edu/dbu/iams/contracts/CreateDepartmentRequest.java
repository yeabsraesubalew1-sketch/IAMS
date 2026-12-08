package et.edu.dbu.iams.contracts;

/**
 * Request payload for creating a new institutional department.
 */
public record CreateDepartmentRequest(
        String code,
        String name
) {
}
