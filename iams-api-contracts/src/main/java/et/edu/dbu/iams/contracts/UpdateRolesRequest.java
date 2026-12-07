package et.edu.dbu.iams.contracts;

import java.util.Set;

/**
 * Request payload replacing a user's active operational role assignments.
 */
public record UpdateRolesRequest(
        Set<OperationalRoleCode> roles,
        String reason
) {
    public UpdateRolesRequest {
        roles = ContractCollections.immutableSet(roles);
    }
}
