package et.edu.dbu.iams.server.user;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.UpdateAffiliationsRequest;
import et.edu.dbu.iams.contracts.UpdateDepartmentsRequest;
import et.edu.dbu.iams.contracts.UpdateInventoryScopeRequest;
import et.edu.dbu.iams.contracts.UpdateRolesRequest;
import et.edu.dbu.iams.contracts.UpdateUserRequest;
import et.edu.dbu.iams.contracts.UserListResponse;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.auth.IdentityNormalizer;
import et.edu.dbu.iams.server.auth.PasswordHasher;
import et.edu.dbu.iams.server.auth.PasswordPolicyValidator;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.ActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.AssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.DefaultDepartmentCustodyReferenceQuery;
import et.edu.dbu.iams.server.integration.DefaultDispatchedTransferCustodyQuery;
import et.edu.dbu.iams.server.integration.DepartmentCustodyReferenceQuery;
import et.edu.dbu.iams.server.integration.DepartmentDirectory;
import et.edu.dbu.iams.server.integration.DispatchedTransferCustodyQuery;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Coordinates user provisioning, scoped reading, identity updates, and role/affiliation/
 * department/inventory-scope assignments inside explicit JDBC transactions.
 */
public class UserAccountService {

    private final TransactionManager transactionManager;
    private final UserAccountRepository accountRepository;
    private final UserCredentialRepository credentialRepository;
    private final UserAffiliationRepository affiliationRepository;
    private final UserRoleRepository roleRepository;
    private final UserMembershipRepository membershipRepository;
    private final UserInventoryScopeRepository scopeRepository;
    private final DepartmentDirectory departmentDirectory;
    private final AssetCategoryDirectory categoryDirectory;
    private final ActiveCustodyQuery activeCustodyQuery;
    private final DepartmentCustodyReferenceQuery departmentCustodyReferenceQuery;
    private final DispatchedTransferCustodyQuery dispatchedTransferCustodyQuery;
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

    public UserAccountService(
            TransactionManager transactionManager,
            UserAccountRepository accountRepository,
            UserCredentialRepository credentialRepository,
            UserAffiliationRepository affiliationRepository,
            UserRoleRepository roleRepository,
            UserMembershipRepository membershipRepository,
            UserInventoryScopeRepository scopeRepository,
            DepartmentDirectory departmentDirectory,
            AssetCategoryDirectory categoryDirectory,
            ActiveCustodyQuery activeCustodyQuery,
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
                scopeRepository,
                departmentDirectory,
                categoryDirectory,
                activeCustodyQuery,
                new DefaultDepartmentCustodyReferenceQuery(),
                new DefaultDispatchedTransferCustodyQuery(),
                passwordHasher,
                passwordPolicyValidator,
                authorizationService,
                auditWriter,
                clock
        );
    }

    public UserAccountService(
            TransactionManager transactionManager,
            UserAccountRepository accountRepository,
            UserCredentialRepository credentialRepository,
            UserAffiliationRepository affiliationRepository,
            UserRoleRepository roleRepository,
            UserMembershipRepository membershipRepository,
            UserInventoryScopeRepository scopeRepository,
            DepartmentDirectory departmentDirectory,
            AssetCategoryDirectory categoryDirectory,
            ActiveCustodyQuery activeCustodyQuery,
            DepartmentCustodyReferenceQuery departmentCustodyReferenceQuery,
            DispatchedTransferCustodyQuery dispatchedTransferCustodyQuery,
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
        this.scopeRepository = Objects.requireNonNull(scopeRepository);
        this.departmentDirectory = Objects.requireNonNull(departmentDirectory);
        this.categoryDirectory = Objects.requireNonNull(categoryDirectory);
        this.activeCustodyQuery = Objects.requireNonNull(activeCustodyQuery);
        this.departmentCustodyReferenceQuery = Objects.requireNonNull(departmentCustodyReferenceQuery);
        this.dispatchedTransferCustodyQuery = Objects.requireNonNull(dispatchedTransferCustodyQuery);
        this.passwordHasher = Objects.requireNonNull(passwordHasher);
        this.passwordPolicyValidator = Objects.requireNonNull(passwordPolicyValidator);
        this.authorizationService = Objects.requireNonNull(authorizationService);
        this.auditWriter = Objects.requireNonNull(auditWriter);
        this.clock = Objects.requireNonNull(clock);
    }

    public UserListResponse listUsers(
            AuthenticatedPrincipal principal,
            String searchQuery,
            Long filterDepartmentId,
            String requestId
    ) {
        if (filterDepartmentId != null) {
            if (filterDepartmentId <= 0) {
                throw ApiException.validation("departmentId must be positive.", Map.of("field", "departmentId"));
            }
            authorizationService.requireAuthorized(
                    principal,
                    Permission.USER_ACCOUNT_READ,
                    ResourceScope.forDepartment(filterDepartmentId),
                    SeparationOfDutiesContext.none(),
                    "USER_COLLECTION",
                    "DEPT:" + filterDepartmentId,
                    requestId
            );
        } else {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.USER_ACCOUNT_READ,
                    ResourceScope.forCollectionQuery(),
                    SeparationOfDutiesContext.none(),
                    "USER_COLLECTION",
                    "LIST",
                    requestId
            );
        }

        boolean globalRead = authorizationService.hasGlobalGrant(principal, Permission.USER_ACCOUNT_READ);
        Set<Long> effectiveDepts;
        if (filterDepartmentId != null) {
            effectiveDepts = Set.of(filterDepartmentId);
        } else {
            effectiveDepts = principal.departmentIds();
        }
        boolean useInstitutionWideQuery = globalRead && filterDepartmentId == null;

        return transactionManager.executeInTransaction(connection -> {
            List<UserAccountRecord> accounts = accountRepository.searchUsers(
                    connection,
                    searchQuery,
                    useInstitutionWideQuery,
                    effectiveDepts
            ).stream()
                    .filter(a -> !et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway
                            .SYSTEM_SCHEDULER_USERNAME.equals(a.usernameCanonical()))
                    .toList();
            return new UserListResponse(assembleSummaries(connection, accounts));
        });
    }

    public UserSummaryDto getUser(AuthenticatedPrincipal principal, long targetUserId, String requestId) {
        authorizationService.requireAuthorized(
                principal,
                Permission.USER_ACCOUNT_READ,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "USER_ACCOUNT",
                String.valueOf(targetUserId),
                requestId
        );

        UserSummaryDto summary = transactionManager.executeInTransaction(connection -> {
            UserAccountRecord record = accountRepository.findById(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));
            return assembleSummary(connection, record);
        });

        // Re-verify per-resource scope (IDOR defense for department-scoped readers)
        authorizationService.requireAuthorized(
                principal,
                Permission.USER_ACCOUNT_READ,
                ResourceScope.forAnyMatchingDepartment(summary.departmentIds()),
                SeparationOfDutiesContext.none(),
                "USER_ACCOUNT",
                String.valueOf(targetUserId),
                requestId
        );
        return summary;
    }

    public UserSummaryDto createUser(AuthenticatedPrincipal principal, CreateUserRequest request, String requestId) {
        authorizationService.requireAuthorized(
                principal,
                Permission.USER_ACCOUNT_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                "USER_ACCOUNT",
                "NEW",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("User provisioning request payload is required.");
        }

        IdentityNormalizer.NormalizedValue personId = IdentityNormalizer.normalizePersonId(request.institutionalPersonId());
        IdentityNormalizer.NormalizedValue username = IdentityNormalizer.normalizeUsername(request.username());
        IdentityNormalizer.NormalizedValue email = IdentityNormalizer.normalizeEmail(request.email());
        String displayName = IdentityNormalizer.normalizeDisplayName(request.displayName());
        passwordPolicyValidator.validateNewPassword(
                request.password(),
                "password",
                username.canonicalValue(),
                email.canonicalValue(),
                personId.canonicalValue()
        );

        if (request.affiliations().isEmpty()) {
            throw ApiException.validation(
                    "At least one descriptive affiliation is required.",
                    Map.of("field", "affiliations")
            );
        }

        Set<OperationalRoleCode> roles = request.roles();
        Set<Long> departmentIds = normalizePositiveIds(request.departmentIds(), "departmentIds");
        validateDepartmentMinimums(roles, departmentIds);

        InventoryScopeDto validatedScope = validateScopeForRoles(roles, request.inventoryScope());

        char[] rawPassword = request.password().toCharArray();
        String passwordHash;
        try {
            passwordHash = passwordHasher.hash(rawPassword);
        } finally {
            java.util.Arrays.fill(rawPassword, '\0');
        }
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            validateDepartmentsExistAndActive(connection, departmentIds, "departmentIds");
            if (validatedScope != null && validatedScope.mode() == InventoryScopeMode.RESTRICTED) {
                validateDepartmentsExistAndActive(connection, validatedScope.departmentIds(), "inventoryScope.departmentIds");
                validateCategoriesExistAndActive(connection, validatedScope.categoryIds());
            }

            UserAccountRecord created = accountRepository.insert(
                    connection,
                    personId.displayValue(),
                    personId.canonicalValue(),
                    username.displayValue(),
                    username.canonicalValue(),
                    email.displayValue(),
                    email.canonicalValue(),
                    displayName,
                    AccountStatus.ACTIVE,
                    now
            );
            credentialRepository.insertCredential(connection, created.userId(), passwordHash, now);
            affiliationRepository.replaceAffiliations(connection, created.userId(), request.affiliations(), now);
            if (!roles.isEmpty()) {
                roleRepository.replaceRoles(
                        connection, created.userId(), roles, principal.userId(), now, "Initial provisioning");
            }
            if (!departmentIds.isEmpty()) {
                membershipRepository.replaceMemberships(
                        connection, created.userId(), departmentIds, principal.userId(), now);
            }
            if (validatedScope != null) {
                scopeRepository.upsertScope(connection, created.userId(), validatedScope, principal.userId(), now);
            }

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACCOUNT_CREATED")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(created.userId()))
                    .afterSummary(Map.of(
                            "institutionalPersonId", created.institutionalPersonId(),
                            "username", created.username(),
                            "affiliations", toNameSet(request.affiliations()),
                            "roles", toNameSet(roles),
                            "departmentIds", departmentIds
                    ))
                    .reason("User account provisioned")
                    .requestId(requestId)
                    .build());

            return assembleSummary(connection, created);
        });
    }

    public UserSummaryDto updateUserIdentity(
            AuthenticatedPrincipal principal,
            long targetUserId,
            UpdateUserRequest request,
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
            throw ApiException.malformedJson("User update payload is required.");
        }

        IdentityNormalizer.NormalizedValue username = IdentityNormalizer.normalizeUsername(request.username());
        IdentityNormalizer.NormalizedValue email = IdentityNormalizer.normalizeEmail(request.email());
        String displayName = IdentityNormalizer.normalizeDisplayName(request.displayName());
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            UserAccountRecord existing = accountRepository.lockByIdForUpdate(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));

            accountRepository.updateIdentityFields(
                    connection,
                    targetUserId,
                    username.displayValue(),
                    username.canonicalValue(),
                    email.displayValue(),
                    email.canonicalValue(),
                    displayName,
                    now
            );

            UserAccountRecord updated = accountRepository.findById(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACCOUNT_UPDATED")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(targetUserId))
                    .beforeSummary(Map.of(
                            "username", existing.username(),
                            "email", existing.email(),
                            "displayName", existing.displayName()
                    ))
                    .afterSummary(Map.of(
                            "username", updated.username(),
                            "email", updated.email(),
                            "displayName", updated.displayName()
                    ))
                    .reason("Updated account identity metadata")
                    .requestId(requestId)
                    .build());

            return assembleSummary(connection, updated);
        });
    }

    public UserSummaryDto grantRole(
            AuthenticatedPrincipal principal,
            long targetUserId,
            OperationalRoleCode roleCode,
            String reason,
            String requestId
    ) {
        Objects.requireNonNull(roleCode, "roleCode must not be null");
        authorizationService.requireAuthorized(
                principal,
                Permission.USER_ACCOUNT_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.forbidSelfTarget(targetUserId),
                "USER_ACCOUNT",
                String.valueOf(targetUserId),
                requestId
        );

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            UserAccountRecord target = accountRepository.lockByIdForUpdate(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));

            Set<OperationalRoleCode> currentRoles = roleRepository.findActiveRoles(connection, targetUserId);
            Set<OperationalRoleCode> desiredRoles = new LinkedHashSet<>(currentRoles);
            desiredRoles.add(roleCode);

            Set<Long> activeDepts = membershipRepository.findActiveDepartmentIds(connection, targetUserId);
            validateDepartmentMinimums(desiredRoles, activeDepts);

            boolean added = roleRepository.grantRole(connection, targetUserId, roleCode, principal.userId(), now);
            if (!added) {
                throw ApiException.conflict("Role " + roleCode.name() + " is already active on user.");
            }
            if (roleCode == OperationalRoleCode.ASSET_MANAGER && scopeRepository.findScope(connection, targetUserId).isEmpty()) {
                scopeRepository.upsertScope(connection, targetUserId, InventoryScopeDto.institutionWide(), principal.userId(), now);
            }

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ROLE_GRANTED")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(targetUserId))
                    .beforeSummary(Map.of("roles", toNameSet(currentRoles)))
                    .afterSummary(Map.of("roles", toNameSet(desiredRoles), "grantedRole", roleCode.name()))
                    .reason(normalizeOptionalReason(reason, "Role granted"))
                    .requestId(requestId)
                    .build());

            return assembleSummary(connection, target);
        });
    }

    public UserSummaryDto revokeRole(
            AuthenticatedPrincipal principal,
            long targetUserId,
            OperationalRoleCode roleCode,
            String reason,
            String requestId
    ) {
        Objects.requireNonNull(roleCode, "roleCode must not be null");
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

            Set<OperationalRoleCode> currentRoles = roleRepository.findActiveRoles(connection, targetUserId);
            if (!currentRoles.contains(roleCode)) {
                throw ApiException.conflict("Role " + roleCode.name() + " is not currently active on user.");
            }

            enforceLastAdminAndCustodyRemovalGuards(connection, target, roleCode);

            roleRepository.revokeRole(connection, targetUserId, roleCode, principal.userId(), now, reason);
            if (roleCode == OperationalRoleCode.ASSET_MANAGER) {
                scopeRepository.deleteScope(connection, targetUserId);
            }

            Set<OperationalRoleCode> remaining = new LinkedHashSet<>(currentRoles);
            remaining.remove(roleCode);

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ROLE_REVOKED")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(targetUserId))
                    .beforeSummary(Map.of("roles", toNameSet(currentRoles)))
                    .afterSummary(Map.of("roles", toNameSet(remaining), "revokedRole", roleCode.name()))
                    .reason(normalizeOptionalReason(reason, "Role revoked"))
                    .requestId(requestId)
                    .build());

            return assembleSummary(connection, target);
        });
    }

    public UserSummaryDto replaceRoles(
            AuthenticatedPrincipal principal,
            long targetUserId,
            UpdateRolesRequest request,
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
            throw ApiException.malformedJson("Role replacement payload is required.");
        }

        Instant now = clock.instant();
        Set<OperationalRoleCode> targetRoles = request.roles();

        return transactionManager.executeInTransaction(connection -> {
            accountRepository.lockGovernanceSingleton(connection);
            UserAccountRecord target = accountRepository.lockByIdForUpdate(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));

            Set<OperationalRoleCode> currentRoles = roleRepository.findActiveRoles(connection, targetUserId);
            List<OperationalRoleCode> newlyAdded = targetRoles.stream()
                    .filter(role -> !currentRoles.contains(role))
                    .toList();
            if (!newlyAdded.isEmpty() && principal.userId() == targetUserId) {
                // Evaluate through centralized AuthorizationService so SELF_ROLE_GRANT_DENIED audit runs safely.
                authorizationService.requireAuthorized(
                        principal,
                        Permission.USER_ACCOUNT_MANAGE,
                        ResourceScope.global(),
                        SeparationOfDutiesContext.forbidSelfTarget(targetUserId),
                        "USER_ACCOUNT",
                        String.valueOf(targetUserId),
                        requestId
                );
            }

            Set<Long> activeDepts = membershipRepository.findActiveDepartmentIds(connection, targetUserId);
            validateDepartmentMinimums(targetRoles, activeDepts);

            for (OperationalRoleCode removed : currentRoles) {
                if (!targetRoles.contains(removed)) {
                    enforceLastAdminAndCustodyRemovalGuards(connection, target, removed);
                }
            }

            roleRepository.replaceRoles(connection, targetUserId, targetRoles, principal.userId(), now, request.reason());
            if (targetRoles.contains(OperationalRoleCode.ASSET_MANAGER)
                    && scopeRepository.findScope(connection, targetUserId).isEmpty()) {
                scopeRepository.upsertScope(connection, targetUserId, InventoryScopeDto.institutionWide(), principal.userId(), now);
            } else if (!targetRoles.contains(OperationalRoleCode.ASSET_MANAGER)) {
                scopeRepository.deleteScope(connection, targetUserId);
            }

            for (OperationalRoleCode added : newlyAdded) {
                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(now)
                        .actorType("USER")
                        .actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS)
                        .actionType("ROLE_GRANTED")
                        .targetEntityType("USER_ACCOUNT")
                        .targetEntityId(String.valueOf(targetUserId))
                        .beforeSummary(Map.of("roles", toNameSet(currentRoles)))
                        .afterSummary(Map.of("roles", toNameSet(targetRoles), "grantedRole", added.name()))
                        .reason(normalizeOptionalReason(request.reason(), "Role granted"))
                        .requestId(requestId)
                        .build());
            }
            for (OperationalRoleCode removed : currentRoles) {
                if (!targetRoles.contains(removed)) {
                    auditWriter.append(connection, AuditEvent.builder()
                            .occurredAt(now)
                            .actorType("USER")
                            .actingUserId(principal.userId())
                            .institutionalPersonId(principal.institutionalPersonId())
                            .category(AuditCategory.BUSINESS)
                            .actionType("ROLE_REVOKED")
                            .targetEntityType("USER_ACCOUNT")
                            .targetEntityId(String.valueOf(targetUserId))
                            .beforeSummary(Map.of("roles", toNameSet(currentRoles)))
                            .afterSummary(Map.of("roles", toNameSet(targetRoles), "revokedRole", removed.name()))
                            .reason(normalizeOptionalReason(request.reason(), "Role revoked"))
                            .requestId(requestId)
                            .build());
                }
            }

            return assembleSummary(connection, target);
        });
    }

    public UserSummaryDto replaceAffiliations(
            AuthenticatedPrincipal principal,
            long targetUserId,
            UpdateAffiliationsRequest request,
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
            throw ApiException.malformedJson("Affiliations payload is required.");
        }
        if (request.affiliations().isEmpty()) {
            throw ApiException.validation(
                    "At least one descriptive affiliation is required.",
                    Map.of("field", "affiliations")
            );
        }

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            UserAccountRecord target = accountRepository.lockByIdForUpdate(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));
            Set<AffiliationCode> previous = affiliationRepository.findAffiliations(connection, targetUserId);
            affiliationRepository.replaceAffiliations(connection, targetUserId, request.affiliations(), now);

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("AFFILIATION_CHANGED")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(targetUserId))
                    .beforeSummary(Map.of("affiliations", toNameSet(previous)))
                    .afterSummary(Map.of("affiliations", toNameSet(request.affiliations())))
                    .reason(normalizeOptionalReason(request.reason(), "Updated descriptive affiliations"))
                    .requestId(requestId)
                    .build());

            return assembleSummary(connection, target);
        });
    }

    public UserSummaryDto replaceDepartments(
            AuthenticatedPrincipal principal,
            long targetUserId,
            UpdateDepartmentsRequest request,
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
            throw ApiException.malformedJson("Department memberships payload is required.");
        }

        Set<Long> departmentIds = normalizePositiveIds(request.departmentIds(), "departmentIds");
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            accountRepository.lockGovernanceSingleton(connection);
            UserAccountRecord target = accountRepository.lockByIdForUpdate(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));
            Set<OperationalRoleCode> activeRoles = roleRepository.findActiveRoles(connection, targetUserId);
            validateDepartmentMinimums(activeRoles, departmentIds);
            validateDepartmentsExistAndActive(connection, departmentIds, "departmentIds");

            Set<Long> previous = membershipRepository.findActiveDepartmentIds(connection, targetUserId);
            Set<Long> removedDepartmentIds = previous.stream()
                    .filter(existingId -> !departmentIds.contains(existingId))
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            if (!removedDepartmentIds.isEmpty()) {
                DepartmentCustodyReferenceQuery.DepartmentCustodyReferences refs =
                        departmentCustodyReferenceQuery.findAndLockBlockingReferences(
                                connection, targetUserId, removedDepartmentIds);
                if (refs != null && !refs.isEmpty()) {
                    throw new ApiException(
                            409,
                            et.edu.dbu.iams.contracts.ApiErrorCodes.CONFLICT,
                            "Cannot remove department membership while active or in-transit custody depends on it.",
                            Map.of(
                                    "currentCustodyTags", refs.currentIndividualCustodyTags(),
                                    "restoredCustodyTags", refs.restoredCustodyTags(),
                                    "dispatchedTransferCodes", refs.dispatchedDestinationTransferCodes(),
                                    "activeTransferCodes", refs.activeTemporaryDestinationTransferCodes()
                            )
                    );
                }
                List<String> blockingRequests = provisionDeactivationGuard.findAndLockBlockingProvisionRequestCodes(
                        connection, targetUserId, target.institutionalPersonIdCanonical(), removedDepartmentIds);
                if (!blockingRequests.isEmpty()) {
                    throw new ApiException(
                            409,
                            et.edu.dbu.iams.contracts.ApiErrorCodes.CONFLICT,
                            "Cannot remove department membership while user is the sole eligible supervisor for open provision requests.",
                            Map.of("provisionRequestCodes", blockingRequests)
                    );
                }
            }
            membershipRepository.replaceMemberships(connection, targetUserId, departmentIds, principal.userId(), now);

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("DEPARTMENT_MEMBERSHIP_CHANGED")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(targetUserId))
                    .beforeSummary(Map.of("departmentIds", previous))
                    .afterSummary(Map.of("departmentIds", departmentIds))
                    .reason(normalizeOptionalReason(request.reason(), "Updated permanent department memberships"))
                    .requestId(requestId)
                    .build());

            return assembleSummary(connection, target);
        });
    }

    public UserSummaryDto updateInventoryScope(
            AuthenticatedPrincipal principal,
            long targetUserId,
            UpdateInventoryScopeRequest request,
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
        if (request == null || request.inventoryScope() == null) {
            throw ApiException.malformedJson("Inventory scope payload is required.");
        }

        InventoryScopeDto validated = validateScopeShape(request.inventoryScope());
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            UserAccountRecord target = accountRepository.lockByIdForUpdate(connection, targetUserId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));
            Set<OperationalRoleCode> roles = roleRepository.findActiveRoles(connection, targetUserId);
            if (!roles.contains(OperationalRoleCode.ASSET_MANAGER)) {
                throw ApiException.conflict("Inventory scope applies only to users holding the ASSET_MANAGER role.");
            }
            if (validated.mode() == InventoryScopeMode.RESTRICTED) {
                validateDepartmentsExistAndActive(connection, validated.departmentIds(), "inventoryScope.departmentIds");
                validateCategoriesExistAndActive(connection, validated.categoryIds());
            }

            InventoryScopeDto previous = scopeRepository.findScope(connection, targetUserId).orElse(null);
            scopeRepository.upsertScope(connection, targetUserId, validated, principal.userId(), now);

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("INVENTORY_SCOPE_CHANGED")
                    .targetEntityType("USER_ACCOUNT")
                    .targetEntityId(String.valueOf(targetUserId))
                    .beforeSummary(scopeSummaryMap(previous))
                    .afterSummary(scopeSummaryMap(validated))
                    .reason(normalizeOptionalReason(request.reason(), "Updated Asset Manager inventory scope"))
                    .requestId(requestId)
                    .build());

            return assembleSummary(connection, target);
        });
    }

    public UserSummaryDto assembleSummary(Connection connection, UserAccountRecord record) {
        return assembleSummaries(connection, List.of(record)).get(0);
    }

    private List<UserSummaryDto> assembleSummaries(Connection connection, List<UserAccountRecord> accounts) {
        if (accounts.isEmpty()) {
            return List.of();
        }
        Set<Long> userIds = accounts.stream().map(UserAccountRecord::userId).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, Set<AffiliationCode>> affiliations = affiliationRepository.findAffiliationsForUsers(connection, userIds);
        Map<Long, Set<OperationalRoleCode>> roles = roleRepository.findActiveRolesForUsers(connection, userIds);
        Map<Long, Set<Long>> departments = membershipRepository.findActiveDepartmentsForUsers(connection, userIds);
        Map<Long, InventoryScopeDto> scopes = scopeRepository.findScopesForUsers(connection, userIds);

        List<UserSummaryDto> summaries = new ArrayList<>(accounts.size());
        for (UserAccountRecord r : accounts) {
            summaries.add(new UserSummaryDto(
                    r.userId(),
                    r.institutionalPersonId(),
                    r.username(),
                    r.email(),
                    r.displayName(),
                    r.accountStatus(),
                    r.authVersion(),
                    affiliations.getOrDefault(r.userId(), Set.of()),
                    roles.getOrDefault(r.userId(), Set.of()),
                    departments.getOrDefault(r.userId(), Set.of()),
                    scopes.get(r.userId()),
                    r.createdAtUtc(),
                    r.updatedAtUtc()
            ));
        }
        return summaries;
    }

    private void enforceLastAdminAndCustodyRemovalGuards(
            Connection connection,
            UserAccountRecord target,
            OperationalRoleCode roleBeingRemoved
    ) {
        if (roleBeingRemoved == OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR
                && target.accountStatus() == AccountStatus.ACTIVE) {
            int remainingAdmins = accountRepository.countActiveUsersWithRole(
                    connection, OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR);
            if (remainingAdmins <= 1) {
                throw ApiException.conflict("Cannot revoke the last active Institutional Administrator role.");
            }
        }
        if (roleBeingRemoved == OperationalRoleCode.ASSET_CUSTODIAN) {
            List<String> tags = activeCustodyQuery.findAndLockActiveCustodyTags(connection, target.userId());
            if (!tags.isEmpty()) {
                throw new ApiException(
                        409,
                        et.edu.dbu.iams.contracts.ApiErrorCodes.CONFLICT,
                        "Cannot remove ASSET_CUSTODIAN role while active individual custody remains.",
                        Map.of("assetTags", tags)
                );
            }
            List<String> dispatchedTransferCodes = dispatchedTransferCustodyQuery
                    .findAndLockDispatchedDestinationTransferCodes(connection, target.userId());
            if (dispatchedTransferCodes != null && !dispatchedTransferCodes.isEmpty()) {
                throw new ApiException(
                        409,
                        et.edu.dbu.iams.contracts.ApiErrorCodes.CONFLICT,
                        "Cannot remove ASSET_CUSTODIAN role while designated as destination custodian on a dispatched transfer.",
                        Map.of("transferCodes", dispatchedTransferCodes)
                );
            }
        }
    }

    public static void validateDepartmentMinimums(Set<OperationalRoleCode> roles, Set<Long> departmentIds) {
        boolean requiresDepartment = roles.contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR)
                || roles.contains(OperationalRoleCode.REQUESTER);
        if (requiresDepartment && (departmentIds == null || departmentIds.isEmpty())) {
            throw ApiException.validation(
                    "Department Supervisor and Requester roles require at least one permanent department membership.",
                    Map.of("field", "departmentIds")
            );
        }
    }

    private void validateDepartmentsExistAndActive(Connection connection, Set<Long> departmentIds, String fieldName) {
        if (departmentIds == null || departmentIds.isEmpty()) {
            return;
        }
        Set<Long> missing = departmentDirectory.findMissingOrInactiveDepartments(connection, departmentIds);
        if (!missing.isEmpty()) {
            throw ApiException.validation(
                    "One or more department IDs do not exist or are archived.",
                    Map.of("field", fieldName, "invalidDepartmentIds", missing)
            );
        }
    }

    private void validateCategoriesExistAndActive(Connection connection, Set<Long> categoryIds) {
        if (categoryIds == null || categoryIds.isEmpty()) {
            return;
        }
        Set<Long> missing = categoryDirectory.findMissingOrInactiveCategories(connection, categoryIds);
        if (!missing.isEmpty()) {
            throw ApiException.validation(
                    "One or more asset category IDs do not exist or are inactive.",
                    Map.of("field", "inventoryScope.categoryIds", "invalidCategoryIds", missing)
            );
        }
    }

    private static InventoryScopeDto validateScopeForRoles(
            Set<OperationalRoleCode> roles,
            InventoryScopeDto suppliedScope
    ) {
        boolean isAssetManager = roles.contains(OperationalRoleCode.ASSET_MANAGER);
        if (!isAssetManager) {
            if (suppliedScope != null) {
                throw ApiException.validation(
                        "inventoryScope must be absent when ASSET_MANAGER role is not assigned.",
                        Map.of("field", "inventoryScope")
                );
            }
            return null;
        }
        if (suppliedScope == null) {
            return InventoryScopeDto.institutionWide();
        }
        return validateScopeShape(suppliedScope);
    }

    public static InventoryScopeDto validateScopeShape(InventoryScopeDto scope) {
        if (scope.mode() == null) {
            throw ApiException.validation("Inventory scope mode is required.", Map.of("field", "inventoryScope.mode"));
        }
        Set<Long> deptIds = normalizePositiveIds(scope.departmentIds(), "inventoryScope.departmentIds");
        Set<Long> catIds = normalizePositiveIds(scope.categoryIds(), "inventoryScope.categoryIds");
        if (scope.mode() == InventoryScopeMode.INSTITUTION_WIDE) {
            if (!deptIds.isEmpty() || !catIds.isEmpty()) {
                throw ApiException.validation(
                        "INSTITUTION_WIDE scope must not include restricted departmentIds or categoryIds.",
                        Map.of("field", "inventoryScope")
                );
            }
            return InventoryScopeDto.institutionWide();
        }
        if (deptIds.isEmpty() && catIds.isEmpty()) {
            throw ApiException.validation(
                    "RESTRICTED inventory scope requires at least one department or category selection.",
                    Map.of("field", "inventoryScope")
            );
        }
        return new InventoryScopeDto(InventoryScopeMode.RESTRICTED, deptIds, catIds);
    }

    private static Set<Long> normalizePositiveIds(Set<Long> ids, String fieldName) {
        if (ids == null || ids.isEmpty()) {
            return Set.of();
        }
        Set<Long> out = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id == null || id <= 0) {
                throw ApiException.validation("Identifiers must be positive integers.", Map.of("field", fieldName));
            }
            out.add(id);
        }
        return out;
    }

    private static Map<String, Object> scopeSummaryMap(InventoryScopeDto scope) {
        if (scope == null) {
            return Map.of("mode", "NONE");
        }
        return Map.of(
                "mode", scope.mode().name(),
                "departmentIds", scope.departmentIds(),
                "categoryIds", scope.categoryIds()
        );
    }

    private static Set<String> toNameSet(Set<? extends Enum<?>> enums) {
        return enums.stream().map(Enum::name).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String normalizeOptionalReason(String reason, String fallback) {
        return reason == null || reason.isBlank() ? fallback : reason.trim();
    }
}
