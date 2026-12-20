package et.edu.dbu.iams.contracts;

public record UpdateGlobalProvisionPolicyRequest(
        int defaultReservationDays,
        int maxReservationExtensions,
        int maxExtensionDays
) {
}
