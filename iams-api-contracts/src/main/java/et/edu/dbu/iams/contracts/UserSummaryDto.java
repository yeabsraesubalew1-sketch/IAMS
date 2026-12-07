package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.util.Set;

/**
 * Safe API projection of a user account and its active governance assignments.
 * Never exposes password hashes or session digests.
 */
public record UserSummaryDto(
        long userId,
        String institutionalPersonId,
        String username,
        String email,
        String displayName,
        AccountStatus accountStatus,
        long authVersion,
        Set<AffiliationCode> affiliations,
        Set<OperationalRoleCode> roles,
        Set<Long> departmentIds,
        InventoryScopeDto inventoryScope,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
    public UserSummaryDto {
        affiliations = ContractCollections.immutableSet(affiliations);
        roles = ContractCollections.immutableSet(roles);
        departmentIds = ContractCollections.immutableSet(departmentIds);
    }
}
