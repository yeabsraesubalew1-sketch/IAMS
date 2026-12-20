package et.edu.dbu.iams.contracts;

public record ExtendReservationRequest(
        long expectedVersion,
        int additionalDays,
        String reason
) {
}
