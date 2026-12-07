package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.SessionInfoResponse;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Server-constructed authenticated principal loaded from authoritative database state
 * on every protected request. Never deserialized from client payloads.
 */
public record AuthenticatedPrincipal(
        long sessionId,
        long userId,
        String institutionalPersonId,
        String institutionalPersonIdCanonical,
        String username,
        String displayName,
        long authVersion,
        Set<OperationalRoleCode> roles,
        Set<AffiliationCode> affiliations,
        Set<Long> departmentIds,
        InventoryScopeDto inventoryScope,
        Set<CapabilityCode> capabilities,
        int sessionInactivityTimeoutMinutes
) {
    public AuthenticatedPrincipal {
        Objects.requireNonNull(institutionalPersonId, "institutionalPersonId must not be null");
        Objects.requireNonNull(institutionalPersonIdCanonical, "institutionalPersonIdCanonical must not be null");
        Objects.requireNonNull(username, "username must not be null");
        Objects.requireNonNull(displayName, "displayName must not be null");
        roles = copySet(roles);
        affiliations = copySet(affiliations);
        departmentIds = copySet(departmentIds);
        capabilities = copySet(capabilities);
    }

    public SessionInfoResponse toSessionInfoResponse() {
        return new SessionInfoResponse(
                userId,
                institutionalPersonId,
                username,
                displayName,
                roles,
                affiliations,
                departmentIds,
                inventoryScope,
                capabilities,
                sessionInactivityTimeoutMinutes
        );
    }

    private static <T> Set<T> copySet(Set<T> source) {
        if (source == null || source.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(source));
    }
}
