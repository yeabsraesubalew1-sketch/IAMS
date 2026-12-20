package et.edu.dbu.iams.server.user;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.CredentialResetRequest;
import et.edu.dbu.iams.contracts.DeactivateUserResponse;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.auth.PasswordHasher;
import et.edu.dbu.iams.server.auth.PasswordPolicyValidator;
import et.edu.dbu.iams.server.auth.SessionService;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.ActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.DeactivationTransferGuard;
import et.edu.dbu.iams.server.integration.DefaultDispatchedTransferCustodyQuery;
import et.edu.dbu.iams.server.integration.DepartmentDirectory;
import et.edu.dbu.iams.server.integration.EscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.OpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.PreM05DeactivationTransferGuard;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Coordinates safe account activation, deactivation (last-admin lock, active custody guard,
 * atomic workflow escalation), and administrator-initiated credential resets.
 */
public class AccountLifecycleService {

    private static final Set<OperationalRoleCode> ESCALATED_WORKFLOW_ROLES = EnumSet.of(
            OperationalRoleCode.TECHNICIAN,
            OperationalRoleCode.INSPECTOR
    );

    private final TransactionManager transactionManager;
    private final UserAccountRepository accountRepository;
    private final UserCredentialRepository credentialRepository;
    private final UserAffiliationRepository affiliationRepository;
    private final UserRoleRepository roleRepository;
    private final UserMembershipRepository membershipRepository;
    private final UserAccountService userAccountService;
    private final DepartmentDirectory departmentDirectory;
    private final ActiveCustodyQuery activeCustodyQuery;
    private final DeactivationTransferGuard deactivationTransferGuard;
    private final OpenWorkflowAssignmentGateway openWorkflowAssignmentGateway;
    private final EscalationQueueGateway escalationQueueGateway;
    private final SessionService sessionService;
    private final PasswordHasher passwordHasher;
    private final PasswordPolicyValidator passwordPolicyValidator;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;
    private volatile et.edu.dbu.iams.server.integration.ProvisionDeactivationGuard provisionDeactivationGuard =
            et.edu.dbu.iams.server.integration.ProvisionDeactivationGuard.NO_OP;

    public void setProvisionDeactivationGuard(
            et.edu.dbu.iams.server.integration.ProvisionDeactivationGuard guard
    ) {
        this.provisionDeactivationGuard = guard != null
                ? guard
                : et.edu.dbu.iams.server.integration.ProvisionDeactivationGuard.NO_OP;
    }

    public AccountLifecycleService(
            TransactionManager transactionManager,
            UserAccountRepository accountRepository,
            UserCredentialRepository credentialRepository,
            UserAffiliationRepository affiliationRepository,
            UserRoleRepository roleRepository,
            UserMembershipRepository membershipRepository,
            UserAccountService userAccountService,
            DepartmentDirectory departmentDirectory,
            ActiveCustodyQuery activeCustodyQuery,
            OpenWorkflowAssignmentGateway openWorkflowAssignmentGateway,
            EscalationQueueGateway escalationQueueGateway,
            SessionService sessionService,
            PasswordHasher passwordHasher,
            PasswordPolicyValidator passwordPolicyValidator,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this(
                transactionManager,
                accountRepository,
                credentialRepository,
                affiliationRepository,
                roleRepository,
                membershipRepository,
                userAccountService,
                departmentDirectory,
                activeCustodyQuery,
                new PreM05DeactivationTransferGuard(
                        new DefaultDispatchedTransferCustodyQuery(),
                        openWorkflowAssignmentGateway instanceof FailClosedOpenWorkflowAssignmentGateway),
                openWorkflowAssignmentGateway,
                escalationQueueGateway,
                sessionService,
                passwordHasher,
                passwordPolicyValidator,
                authorizationService,
                auditWriter,
                clock
        );
    }

    public AccountLifecycleService(
            TransactionManager transactionManager,
            UserAccountRepository accountRepository,
            UserCredentialRepository credentialRepository,
            UserAffiliationRepository affiliationRepository,
            UserRoleRepository roleRepository,
            UserMembershipRepository membershipRepository,
            UserAccountService userAccountService,
            DepartmentDirectory departmentDirectory,
            ActiveCustodyQuery activeCustodyQuery,
            DeactivationTransferGuard deactivationTransferGuard,
            OpenWorkflowAssignmentGateway openWorkflowAssignmentGateway,
            EscalationQueueGateway escalationQueueGateway,
            SessionService sessionService,
            PasswordHasher passwordHasher,
            PasswordPolicyValidator passwordPolicyValidator,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager);
        this.accountRepository = Objects.requireNonNull(accountRepository);
        this.credentialRepository = Objects.requireNonNull(credentialRepository);
        this.affiliationRepository = Objects.requireNonNull(affiliationRepository);
        this.roleRepository = Objects.requireNonNull(roleRepository);
        this.membershipRepository = Objects.requireNonNull(membershipRepository);
        this.userAccountService = Objects.requireNonNull(userAccountService);
        this.departmentDirectory = Objects.requireNonNull(departmentDirectory);
        this.activeCustodyQuery = Objects.requireNonNull(activeCustodyQuery);
        this.deactivationTransferGuard = Objects.requireNonNull(deactivationTransferGuard);
        this.openWorkflowAssignmentGateway = Objects.requireNonNull(openWorkflowAssignmentGateway);
        this.escalationQueueGateway = Objects.requireNonNull(escalationQueueGateway);
        this.sessionService = Objects.requireNonNull(sessionService);
        this.passwordHasher = Objects.requireNonNull(passwordHasher);
        this.passwordPolicyValidator = Objects.requireNonNull(passwordPolicyValidator);
        this.authorizationService = Objects.requireNonNull(authorizationService);
        this.auditWriter = Objects.requireNonNull(auditWriter);
        this.clock = Objects.requireNonNull(clock);
    }

    public DeactivateUserResponse deactivateUser(
            AuthenticatedPrincipal principal,
            long targetUserId,
            String reason,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.USER_ACCOUNT_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                "USER_ACCOUNT",
                String.valueOf(targetUserId),
                requestId
        );

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            // Mandatory uniform parent-to-child lock order:
            // 1. Lock governance_lock
            accountRepository.lockGovernanceSingleton(connection);
            // 2. Lock target user_account row FOR UPDATE
            UserAccountRecord target = accountRepository.lockByIdForUpdate(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));

            if (target.accountStatus() == AccountStatus.DEACTIVATED) {
                throw ApiException.conflict("User account is already deactivated.");
            }

            Set<OperationalRoleCode> activeRoles = roleRepository.findActiveRoles(connection, targetUserId);
            if (activeRoles.contains(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR)) {
                int activeAdmins = accountRepository.countActiveUsersWithRole(
                        connection, OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR);
                if (activeAdmins <= 1) {
                    throw ApiException.conflict("Cannot deactivate the last active Institutional Administrator.");
                }
            }

            // 3. Active custody guard (Level 13) before any Level 14 asset_transfer locks
            boolean checkDispatchedCustodian = activeRoles.contains(OperationalRoleCode.ASSET_CUSTODIAN);
            boolean checkSupervisor = activeRoles.contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR);
            if (checkDispatchedCustodian) {
                List<String> custodyTags = activeCustodyQuery.findAndLockActiveCustodyTags(connection, targetUserId);
                if (custodyTags != null && !custodyTags.isEmpty()) {
                    throw new ApiException(
                            409,
                            ApiErrorCodes.CONFLICT,
                            "Cannot deactivate Asset Custodian holding active individual custody.",
                            Map.of("assetTags", custodyTags)
                    );
                }
            }

            // 4. Unified Level 14 guard: lock all dispatched-custodian and supervisor pending-party
            // asset_transfer rows in one globally ascending transfer_id ASC order before evaluating either check
            if (checkDispatchedCustodian || checkSupervisor) {
                Set<Long> targetDepartments = checkSupervisor
                        ? membershipRepository.findActiveDepartmentIds(connection, targetUserId)
                        : Set.of();
                DeactivationTransferGuard.DeactivationTransferBlocks transferBlocks =
                        deactivationTransferGuard.lockAndEvaluateTransferBlocks(
                                connection,
                                new DeactivationTransferGuard.DeactivationTransferCheck(
                                        targetUserId,
                                        target.institutionalPersonIdCanonical(),
                                        checkDispatchedCustodian,
                                        checkSupervisor,
                                        targetDepartments
                                )
                        );
                if (!transferBlocks.dispatchedTransferCodes().isEmpty()) {
                    throw new ApiException(
                            409,
                            ApiErrorCodes.CONFLICT,
                            "Cannot deactivate user designated as destination custodian on a dispatched transfer.",
                            Map.of("transferCodes", transferBlocks.dispatchedTransferCodes())
                    );
                }
                if (!transferBlocks.blockingSupervisorTransferCodes().isEmpty()) {
                    throw new ApiException(
                            409,
                            ApiErrorCodes.CONFLICT,
                            "Cannot deactivate Department Supervisor with unresolved exclusive transfer approval responsibilities.",
                            Map.of("transferCodes", transferBlocks.blockingSupervisorTransferCodes())
                    );
                }
                if (!targetDepartments.isEmpty()) {
                    List<String> blockingRequests = provisionDeactivationGuard.findAndLockBlockingProvisionRequestCodes(
                            connection, targetUserId, target.institutionalPersonIdCanonical(), targetDepartments);
                    if (!blockingRequests.isEmpty()) {
                        throw new ApiException(
                                409,
                                ApiErrorCodes.CONFLICT,
                                "Cannot deactivate sole eligible Department Supervisor for open provision requests.",
                                Map.of("provisionRequestCodes", blockingRequests)
                        );
                    }
                }
            }

            // 5. Technician / Inspector workflow reassignment / escalation in the same transaction
            int escalatedCount = 0;
            EnumSet<OperationalRoleCode> workflowRoles = EnumSet.noneOf(OperationalRoleCode.class);
            for (OperationalRoleCode role : activeRoles) {
                if (ESCALATED_WORKFLOW_ROLES.contains(role)) {
                    workflowRoles.add(role);
                }
            }
            if (!workflowRoles.isEmpty()) {
                List<String> openAssignments = openWorkflowAssignmentGateway.findAndLockOpenAssignments(
                        connection, targetUserId, workflowRoles);
                if (openAssignments != null && !openAssignments.isEmpty()) {
                    escalatedCount = escalationQueueGateway.escalateOpenAssignments(
                            connection, targetUserId, openAssignments, requestId);
                    if (escalatedCount < openAssignments.size()) {
                        throw new IllegalStateException("Escalation gateway failed to reroute all open workflow assignments.");
                    }
                }
            }

            // 5. Update account state, increment auth_version, and revoke all active sessions
            accountRepository.updateStatusAndIncrementAuthVersion(
                    connection, targetUserId, AccountStatus.DEACTIVATED, now);
            sessionService.invalidateAllUserSessionsOnConnection(
                    connection,
                    targetUserId,
                    target.institutionalPersonId(),
                    "ACCOUNT_DEACTIVATED",
                    now,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId
            );

            // 6. Append required business audit event
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACCOUNT_DEACTIVATED")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(targetUserId))
                    .beforeSummary(Map.of("accountStatus", AccountStatus.ACTIVE.name()))
                    .afterSummary(Map.of(
                            "accountStatus", AccountStatus.DEACTIVATED.name(),
                            "escalatedWorkflowItemCount", escalatedCount
                    ))
                    .reason(normalizeReason(reason, "Account deactivated"))
                    .requestId(requestId)
                    .build());

            UserAccountRecord updated = accountRepository.findById(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));
            UserSummaryDto summary = userAccountService.assembleSummary(connection, updated);
            return new DeactivateUserResponse(summary, escalatedCount);
        });
    }

    public UserSummaryDto activateUser(
            AuthenticatedPrincipal principal,
            long targetUserId,
            String reason,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.USER_ACCOUNT_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                "USER_ACCOUNT",
                String.valueOf(targetUserId),
                requestId
        );

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            accountRepository.lockGovernanceSingleton(connection);
            UserAccountRecord target = accountRepository.lockByIdForUpdate(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));

            if (et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway
                    .SYSTEM_SCHEDULER_USERNAME.equals(target.usernameCanonical())) {
                throw ApiException.forbidden("The non-login system scheduler account cannot be activated.");
            }
            if (target.accountStatus() == AccountStatus.ACTIVE) {
                throw ApiException.conflict("User account is already active.");
            }

            Set<AffiliationCode> affiliations = affiliationRepository.findAffiliations(connection, targetUserId);
            if (affiliations.isEmpty()) {
                throw ApiException.validation(
                        "Cannot activate an account without at least one descriptive affiliation.",
                        Map.of("field", "affiliations")
                );
            }

            Set<OperationalRoleCode> roles = roleRepository.findActiveRoles(connection, targetUserId);
            Set<Long> departmentIds = membershipRepository.findActiveDepartmentIds(connection, targetUserId);
            UserAccountService.validateDepartmentMinimums(roles, departmentIds);
            if (!departmentIds.isEmpty()) {
                Set<Long> missing = departmentDirectory.findMissingOrInactiveDepartments(connection, departmentIds);
                if (!missing.isEmpty()) {
                    throw ApiException.conflict("Cannot reactivate account with archived/missing department membership(s): " + missing);
                }
            }

            accountRepository.updateStatusAndIncrementAuthVersion(
                    connection, targetUserId, AccountStatus.ACTIVE, now);

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACCOUNT_ACTIVATED")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(targetUserId))
                    .beforeSummary(Map.of("accountStatus", AccountStatus.DEACTIVATED.name()))
                    .afterSummary(Map.of("accountStatus", AccountStatus.ACTIVE.name()))
                    .reason(normalizeReason(reason, "Account activated"))
                    .requestId(requestId)
                    .build());

            UserAccountRecord updated = accountRepository.findById(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));
            return userAccountService.assembleSummary(connection, updated);
        });
    }

    public void resetCredentials(
            AuthenticatedPrincipal principal,
            long targetUserId,
            CredentialResetRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.USER_ACCOUNT_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                "USER_ACCOUNT",
                String.valueOf(targetUserId),
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Credential reset payload is required.");
        }

        UserAccountRecord snapshot = transactionManager.executeInTransaction(connection ->
                accountRepository.findById(connection, targetUserId)
                        .orElseThrow(() -> ApiException.notFound("User account not found."))
        );

        passwordPolicyValidator.validateNewPassword(
                request.newPassword(),
                "newPassword",
                snapshot.usernameCanonical(),
                snapshot.emailCanonical(),
                snapshot.institutionalPersonIdCanonical()
        );

        char[] rawPassword = request.newPassword().toCharArray();
        String newHash;
        try {
            newHash = passwordHasher.hash(rawPassword);
        } finally {
            java.util.Arrays.fill(rawPassword, '\0');
        }
        Instant now = clock.instant();

        transactionManager.executeVoid(connection -> {
            UserAccountRecord locked = accountRepository.lockByIdForUpdate(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));

            credentialRepository.updatePasswordHash(connection, targetUserId, newHash, now);
            accountRepository.incrementAuthVersion(connection, targetUserId, now);

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.AUTHENTICATION)
                    .actionType("CREDENTIAL_RESET")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(targetUserId))
                    .afterSummary(Map.of(
                            "resetType", "ADMINISTRATOR",
                            "targetInstitutionalPersonId", locked.institutionalPersonId()
                    ))
                    .reason(normalizeReason(request.reason(), "Administrator reset credentials"))
                    .requestId(requestId)
                    .build());

            sessionService.invalidateAllUserSessionsOnConnection(
                    connection,
                    targetUserId,
                    locked.institutionalPersonId(),
                    "CREDENTIAL_RESET",
                    now,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId
            );
        });
    }

    private static String normalizeReason(String reason, String fallback) {
        return reason == null || reason.isBlank() ? fallback : reason.trim();
    }
}
