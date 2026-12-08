package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Transport representation of an institutional department.
 */
public record DepartmentDto(
        long departmentId,
        String code,
        String name,
        OrganizationStatus status,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
}
