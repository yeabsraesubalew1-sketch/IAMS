package et.edu.dbu.iams.contracts;

public record CancelReservationRequest(long expectedVersion, String reason) {
}
