package et.edu.dbu.iams.contracts;

/**
 * Request payload to assign or clear an optional active Location Custodian on a room/storage/other location.
 */
public record AssignLocationCustodianRequest(
        Long custodianUserId,
        String reason
) {
}
