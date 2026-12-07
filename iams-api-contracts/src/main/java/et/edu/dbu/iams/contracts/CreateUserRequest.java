package et.edu.dbu.iams.contracts;

import java.util.Set;

/**
 * Institutional Administrator request to provision a new user account.
 */
public record CreateUserRequest(
        String institutionalPersonId,
        String username,
        String email,
        String displayName,
        String password,
        Set<AffiliationCode> affiliations,
        Set<OperationalRoleCode> roles,
        Set<Long> departmentIds,
        InventoryScopeDto inventoryScope
) {
    public CreateUserRequest {
        affiliations = ContractCollections.immutableSet(affiliations);
        roles = ContractCollections.immutableSet(roles);
        departmentIds = ContractCollections.immutableSet(departmentIds);
    }
}
