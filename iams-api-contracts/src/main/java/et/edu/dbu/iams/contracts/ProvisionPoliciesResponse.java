package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.util.List;

public record ProvisionPoliciesResponse(
        GlobalProvisionPolicyDto global,
        List<CategoryProvisionPolicyDto> categoryOverrides
) {
    public ProvisionPoliciesResponse {
        categoryOverrides = categoryOverrides == null ? List.of() : List.copyOf(categoryOverrides);
    }

    public record GlobalProvisionPolicyDto(
            int defaultReservationDays,
            int maxReservationExtensions,
            int maxExtensionDays,
            Instant updatedAtUtc
    ) {
    }

    public record CategoryProvisionPolicyDto(
            long categoryId,
            String categoryName,
            Integer defaultReservationDays,
            Integer maxReservationExtensions,
            Integer maxExtensionDays,
            int effectiveDefaultReservationDays,
            int effectiveMaxReservationExtensions,
            int effectiveMaxExtensionDays,
            Instant updatedAtUtc
    ) {
    }
}
