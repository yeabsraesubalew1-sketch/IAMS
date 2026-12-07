package et.edu.dbu.iams.contracts;

import java.util.Set;

/**
 * Safe current-session projection returned by login and current-session endpoints.
 * Never exposes session tokens, token digests, or password hashes.
 */
public record SessionInfoResponse(
        long userId,
        String institutionalPersonId,
        String username,
        String displayName,
        Set<OperationalRoleCode> roles,
        Set<AffiliationCode> affiliations,
        Set<Long> departmentIds,
        InventoryScopeDto inventoryScope,
        Set<CapabilityCode> capabilities,
        int sessionInactivityTimeoutMinutes
) {
    public SessionInfoResponse {
        roles = ContractCollections.immutableSet(roles);
        affiliations = ContractCollections.immutableSet(affiliations);
        departmentIds = ContractCollections.immutableSet(departmentIds);
        capabilities = ContractCollections.immutableSet(capabilities);
    }
}
