package et.edu.dbu.iams.contracts;

public record CancelProvisionRequest(long expectedVersion, String reason) {
}
