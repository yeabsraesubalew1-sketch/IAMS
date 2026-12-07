package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.AuthPolicyResponse;
import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriteException;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.RolePermissionCatalog;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.user.SystemPolicyRepository;
import et.edu.dbu.iams.server.user.UserAffiliationRepository;
import et.edu.dbu.iams.server.user.UserInventoryScopeRepository;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Manages server-side opaque sessions, per-request account/role/scope reloading,
 * immediate invalidation, and the configurable inactivity timeout policy.
 */
public class SessionService {

    private final TransactionManager transactionManager;
    private final SessionRepository sessionRepository;
    private final SystemPolicyRepository policyRepository;
    private final UserRoleRepository roleRepository;
    private final UserAffiliationRepository affiliationRepository;
    private final UserMembershipRepository membershipRepository;
    private final UserInventoryScopeRepository scopeRepository;
    private final AuditWriter auditWriter;
    private final AuthorizationService authorizationService;
    private final SessionTokenGenerator tokenGenerator;
    private final Clock clock;

    public SessionService(
            TransactionManager transactionManager,
            SessionRepository sessionRepository,
            SystemPolicyRepository policyRepository,
            UserRoleRepository roleRepository,
            UserAffiliationRepository affiliationRepository,
            UserMembershipRepository membershipRepository,
            UserInventoryScopeRepository scopeRepository,
            AuditWriter auditWriter,
            AuthorizationService authorizationService,
            SessionTokenGenerator tokenGenerator,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager);
        this.sessionRepository = Objects.requireNonNull(sessionRepository);
        this.policyRepository = Objects.requireNonNull(policyRepository);
        this.roleRepository = Objects.requireNonNull(roleRepository);
        this.affiliationRepository = Objects.requireNonNull(affiliationRepository);
        this.membershipRepository = Objects.requireNonNull(membershipRepository);
        this.scopeRepository = Objects.requireNonNull(scopeRepository);
        this.auditWriter = Objects.requireNonNull(auditWriter);
        this.authorizationService = Objects.requireNonNull(authorizationService);
        this.tokenGenerator = Objects.requireNonNull(tokenGenerator);
        this.clock = Objects.requireNonNull(clock);
    }

    public CreatedSession createSessionOnConnection(
            Connection connection,
            long userId,
            long authVersion,
            Instant now
    ) {
        int timeoutMinutes = policyRepository.getSessionInactivityTimeoutMinutes(connection);
        SessionTokenGenerator.GeneratedToken generated = tokenGenerator.generate();
        Instant expiresAt = now.plus(timeoutMinutes, ChronoUnit.MINUTES);
        long sessionId = sessionRepository.insertSession(
                connection,
                userId,
                generated.sha256Digest(),
                authVersion,
                now,
                expiresAt
        );
        return new CreatedSession(sessionId, generated.rawToken(), timeoutMinutes);
    }

    public AuthenticatedPrincipal loadPrincipalOnConnection(
            Connection connection,
            long sessionId,
            long userId,
            String institutionalPersonId,
            String institutionalPersonIdCanonical,
            String username,
            String displayName,
            long authVersion,
            int timeoutMinutes
    ) {
        Set<OperationalRoleCode> roles = roleRepository.findActiveRoles(connection, userId);
        Set<AffiliationCode> affiliations = affiliationRepository.findAffiliations(connection, userId);
        Set<Long> departmentIds = membershipRepository.findActiveDepartmentIds(connection, userId);
        InventoryScopeDto scope = scopeRepository.findScope(connection, userId).orElse(null);
        Set<CapabilityCode> capabilities = RolePermissionCatalog.capabilitiesForRoles(roles);

        return new AuthenticatedPrincipal(
                sessionId,
                userId,
                institutionalPersonId,
                institutionalPersonIdCanonical,
                username,
                displayName,
                authVersion,
                roles,
                affiliations,
                departmentIds,
                scope,
                capabilities,
                timeoutMinutes
        );
    }

    /**
     * Validates an opaque session token against current database state on every protected request
     * and slides the inactivity window atomically. Returns empty if missing, expired, revoked,
     * deactivated, or superseded by an auth_version increment.
     */
    public Optional<AuthenticatedPrincipal> authenticateToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        byte[] digest = SessionTokenGenerator.sha256(rawToken);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            Optional<SessionRepository.SessionAccountRow> maybeRow =
                    sessionRepository.findByTokenDigest(connection, digest);
            if (maybeRow.isEmpty()) {
                return Optional.empty();
            }
            SessionRepository.SessionAccountRow row = maybeRow.get();
            if (row.revokedAtUtc() != null
                    || !row.expiresAtUtc().isAfter(now)
                    || row.accountStatus() != AccountStatus.ACTIVE
                    || row.sessionAuthVersion() != row.currentAuthVersion()) {
                return Optional.empty();
            }

            int timeoutMinutes = policyRepository.getSessionInactivityTimeoutMinutes(connection);
            Instant newExpiresAt = now.plus(timeoutMinutes, ChronoUnit.MINUTES);
            boolean updated = sessionRepository.touchActiveSession(
                    connection,
                    row.sessionId(),
                    row.currentAuthVersion(),
                    now,
                    newExpiresAt
            );
            if (!updated) {
                return Optional.empty();
            }

            return Optional.of(loadPrincipalOnConnection(
                    connection,
                    row.sessionId(),
                    row.userId(),
                    row.institutionalPersonId(),
                    row.institutionalPersonIdCanonical(),
                    row.username(),
                    row.displayName(),
                    row.currentAuthVersion(),
                    timeoutMinutes
            ));
        });
    }

    public int invalidateAllUserSessionsOnConnection(
            Connection connection,
            long userId,
            String targetPersonId,
            String reason,
            Instant now,
            Long actingUserId,
            String actingPersonId,
            String requestId
    ) throws AuditWriteException {
        int revokedCount = sessionRepository.revokeAllActiveSessionsForUser(connection, userId, now, reason);
        if (revokedCount > 0) {
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType(actingUserId != null ? "USER" : "SYSTEM")
                    .actingUserId(actingUserId)
                    .institutionalPersonId(actingPersonId)
                    .category(AuditCategory.AUTHENTICATION)
                    .actionType("SESSION_INVALIDATED")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(userId))
                    .afterSummary(Map.of(
                            "revokedSessionCount", revokedCount,
                            "targetInstitutionalPersonId", targetPersonId != null ? targetPersonId : "",
                            "invalidationReason", reason
                    ))
                    .reason(reason)
                    .requestId(requestId)
                    .build());
        }
        return revokedCount;
    }

    public AuthPolicyResponse updateSessionPolicy(
            AuthenticatedPrincipal principal,
            int timeoutMinutes,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ORG_POLICY_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                "SYSTEM_POLICY",
                SystemPolicyRepository.SESSION_INACTIVITY_TIMEOUT_KEY,
                requestId
        );
        if (timeoutMinutes < SystemPolicyRepository.MIN_SESSION_TIMEOUT_MINUTES
                || timeoutMinutes > SystemPolicyRepository.MAX_SESSION_TIMEOUT_MINUTES) {
            throw ApiException.validation(
                    "Session inactivity timeout must be between "
                            + SystemPolicyRepository.MIN_SESSION_TIMEOUT_MINUTES
                            + " and "
                            + SystemPolicyRepository.MAX_SESSION_TIMEOUT_MINUTES
                            + " minutes.",
                    Map.of("field", "sessionInactivityTimeoutMinutes")
            );
        }

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            int previous = policyRepository.getSessionInactivityTimeoutMinutes(connection);
            policyRepository.updateSessionTimeout(connection, timeoutMinutes, principal.userId(), now);

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("AUTH_POLICY_UPDATED")
                    .targetEntityType("SYSTEM_POLICY")
                    .targetEntityId(SystemPolicyRepository.SESSION_INACTIVITY_TIMEOUT_KEY)
                    .beforeSummary(Map.of("sessionInactivityTimeoutMinutes", previous))
                    .afterSummary(Map.of("sessionInactivityTimeoutMinutes", timeoutMinutes))
                    .reason("Updated session inactivity timeout policy")
                    .requestId(requestId)
                    .build());

            return new AuthPolicyResponse(timeoutMinutes, principal.userId(), now);
        });
    }

    public record CreatedSession(long sessionId, String rawToken, int timeoutMinutes) {
    }
}
