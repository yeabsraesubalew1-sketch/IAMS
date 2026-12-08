package et.edu.dbu.iams.server.organization;

import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.OrganizationStatus;

import java.time.Instant;

/**
 * Persistence record mapped to the canonical {@code department} table.
 */
public record DepartmentRecord(
        long departmentId,
        String code,
        String name,
        OrganizationStatus status,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
    public DepartmentDto toDto() {
        return new DepartmentDto(departmentId, code, name, status, createdAtUtc, updatedAtUtc);
    }
}
