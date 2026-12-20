package et.edu.dbu.iams.contracts;

public record UpdateCategoryProvisionPolicyRequest(
        Integer defaultReservationDays,
        Integer maxReservationExtensions,
        Integer maxExtensionDays
) {
}
