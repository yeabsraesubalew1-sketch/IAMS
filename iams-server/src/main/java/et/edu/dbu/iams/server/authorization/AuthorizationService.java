package et.edu.dbu.iams.server.authorization;

import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.error.ApiException;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Centralized, non-caching authorization decision point enforcing SRS Table 3.2 permissions,
 * permanent department scope, Asset Manager inventory scope, and Separation of Duties.
 */
public class AuthorizationService {

    private final AuthorizationDenialRecorder denialRecorder;

    public AuthorizationService(AuthorizationDenialRecorder denialRecorder) {
        this.denialRecorder = Objects.requireNonNull(denialRecorder, "denialRecorder must not be null");
    }

    public InventoryCollectionScope resolveCollectionScope(
            AuthenticatedPrincipal principal,
            Permission requiredPermission
    ) {
        if (principal == null || principal.roles().isEmpty()) {
            return InventoryCollectionScope.departmentRestricted(Set.of());
        }
        Set<Long> allowedDepts = new LinkedHashSet<>();
        Set<Long> allowedCats = new LinkedHashSet<>();
        for (OperationalRoleCode role : principal.roles()) {
            RolePermissionCatalog.ScopeConstraint constraint = RolePermissionCatalog.scopeFor(role, requiredPermission);
            if (constraint == null) {
                continue;
            }
            if (constraint == RolePermissionCatalog.ScopeConstraint.GLOBAL) {
                return InventoryCollectionScope.global();
            }
            if (constraint == RolePermissionCatalog.ScopeConstraint.INVENTORY_SCOPE) {
                InventoryScopeDto scope = principal.inventoryScope();
                if (scope == null || scope.mode() == InventoryScopeMode.INSTITUTION_WIDE) {
                    return InventoryCollectionScope.global();
                }
                allowedDepts.addAll(scope.departmentIds());
                allowedCats.addAll(scope.categoryIds());
            } else if (constraint == RolePermissionCatalog.ScopeConstraint.OWN_DEPARTMENT) {
                allowedDepts.addAll(principal.departmentIds());
            }
        }
        return InventoryCollectionScope.inventoryScoped(allowedDepts, allowedCats);
    }

    public AuthorizationDecision evaluate(
            AuthenticatedPrincipal principal,
            Permission requiredPermission,
            ResourceScope resourceScope,
            SeparationOfDutiesContext sodContext
    ) {
        if (principal == null) {
            return AuthorizationDecision.deny(
                    "UNAUTHENTICATED",
                    "AUTHENTICATION_DENIED",
                    "Authentication is required."
            );
        }
        Objects.requireNonNull(requiredPermission, "requiredPermission must not be null");
        ResourceScope effectiveScope = resourceScope != null ? resourceScope : ResourceScope.global();
        SeparationOfDutiesContext effectiveSod = sodContext != null ? sodContext : SeparationOfDutiesContext.none();

        if (effectiveSod.forbidSameUserId()
                && effectiveSod.targetUserId() != null
                && SeparationOfDuties.isSelfTarget(principal, effectiveSod.targetUserId())) {
            return AuthorizationDecision.deny(
                    "SELF_ROLE_GRANT_FORBIDDEN",
                    "SELF_ROLE_GRANT_DENIED",
                    "Users cannot grant operational roles to their own account."
            );
        }

        if (SeparationOfDuties.conflictsWithAnyActor(principal, effectiveSod)) {
            return AuthorizationDecision.deny(
                    "SEPARATION_OF_DUTIES_VIOLATION",
                    "AUTHORIZATION_DENIED",
                    "Separation of duties prevents this actor from completing the operation."
            );
        }

        Set<OperationalRoleCode> roles = principal.roles();
        if (roles.isEmpty()) {
            return AuthorizationDecision.deny(
                    "NO_OPERATIONAL_ROLES",
                    "AUTHORIZATION_DENIED",
                    "Account holds no operational roles granting this permission."
            );
        }

        boolean permissionGranted = false;
        boolean scopeSatisfied = false;
        for (OperationalRoleCode role : roles) {
            RolePermissionCatalog.ScopeConstraint constraint = RolePermissionCatalog.scopeFor(role, requiredPermission);
            if (constraint == null) {
                continue;
            }
            permissionGranted = true;
            if (isScopeSatisfied(principal, constraint, effectiveScope)) {
                scopeSatisfied = true;
                break;
            }
        }

        if (!permissionGranted) {
            return AuthorizationDecision.deny(
                    "INSUFFICIENT_ROLE_PERMISSION",
                    "AUTHORIZATION_DENIED",
                    "Insufficient permissions for " + requiredPermission.name() + "."
            );
        }
        if (!scopeSatisfied) {
            return AuthorizationDecision.deny(
                    "OUT_OF_SCOPE",
                    "AUTHORIZATION_DENIED",
                    "Target resource is outside your authorized department or inventory scope."
            );
        }

        return AuthorizationDecision.allow();
    }

    public void requireAuthorized(
            AuthenticatedPrincipal principal,
            Permission requiredPermission,
            ResourceScope resourceScope,
            SeparationOfDutiesContext sodContext,
            String targetEntityType,
            String targetEntityId,
            String requestId
    ) {
        AuthorizationDecision decision = evaluate(principal, requiredPermission, resourceScope, sodContext);
        if (!decision.allowed()) {
            if (principal == null) {
                denialRecorder.recordAnonymousDenial(
                        et.edu.dbu.iams.server.audit.AuditCategory.AUTHORIZATION_DENIAL,
                        decision.auditActionType(),
                        targetEntityType,
                        targetEntityId,
                        java.util.Map.of("reasonCode", decision.reasonCode(), "permission", requiredPermission.name()),
                        decision.message(),
                        requestId
                );
                throw ApiException.unauthorized(decision.message());
            }
            denialRecorder.recordAuthorizationDenial(
                    principal,
                    decision.auditActionType(),
                    targetEntityType,
                    targetEntityId,
                    decision.reasonCode(),
                    decision.message(),
                    requestId
            );
            throw ApiException.forbidden(decision.message());
        }
    }

    public boolean hasGlobalGrant(AuthenticatedPrincipal principal, Permission permission) {
        if (principal == null) {
            return false;
        }
        for (OperationalRoleCode role : principal.roles()) {
            if (RolePermissionCatalog.scopeFor(role, permission) == RolePermissionCatalog.ScopeConstraint.GLOBAL) {
                return true;
            }
        }
        return false;
    }

    /**
     * Authorizes M04 Central Institutional Pool intake (individual asset registration or quantity stock receipt)
     * using {@link Permission#ASSET_CATALOGUE_MANAGE}. Department-only restricted Asset Managers without
     * category authorization covering {@code categoryId} are denied; granting intake here does not grant
     * unrestricted Central Pool collection read visibility.
     */
    public void authorizeCentralPoolIntake(
            AuthenticatedPrincipal principal,
            long categoryId,
            String targetEntityType,
            String targetEntityId,
            String requestId
    ) {
        if (categoryId <= 0) {
            throw ApiException.validation("categoryId must be positive.", Map.of("field", "categoryId"));
        }
        requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forInventory(null, categoryId),
                SeparationOfDutiesContext.none(),
                targetEntityType,
                targetEntityId,
                requestId
        );
    }

    /**
     * Authorizes single-item or bucket inventory read using {@link Permission#ALLOCATION_READ} against the
     * target object's actual department, category, and optional individual custodian.
     */
    public void authorizeInventoryRead(
            AuthenticatedPrincipal principal,
            Long responsibleDepartmentId,
            Long categoryId,
            Long individualCustodianUserId,
            String targetEntityType,
            String targetEntityId,
            String requestId
    ) {
        ResourceScope targetScope = new ResourceScope(
                responsibleDepartmentId != null ? Set.of(responsibleDepartmentId) : Set.of(),
                categoryId,
                individualCustodianUserId,
                false,
                true
        );
        requireAuthorized(
                principal,
                Permission.ALLOCATION_READ,
                targetScope,
                SeparationOfDutiesContext.none(),
                targetEntityType,
                targetEntityId,
                requestId
        );
    }

    /**
     * Authorizes M05 dual-boundary mutations where Central Pool source/destination requires authorized
     * category scope and departmental endpoints require authorized department scope (OD-M05-01).
     * Category permissions never imply unrestricted Central Pool withdrawals, and department-only scopes
     * never imply Central Pool withdrawal permission.
     */
    public void authorizeDualBoundaryMutation(
            AuthenticatedPrincipal principal,
            Permission requiredPermission,
            Long sourceDepartmentId,
            Long sourceCategoryId,
            Long destinationDepartmentId,
            SeparationOfDutiesContext sodContext,
            String targetEntityType,
            String targetEntityId,
            String requestId
    ) {
        Objects.requireNonNull(requiredPermission, "requiredPermission must not be null");
        if (principal == null) {
            denialRecorder.recordAnonymousDenial(
                    et.edu.dbu.iams.server.audit.AuditCategory.AUTHORIZATION_DENIAL,
                    "AUTHENTICATION_DENIED",
                    targetEntityType,
                    targetEntityId,
                    Map.of("reasonCode", "UNAUTHENTICATED", "permission", requiredPermission.name()),
                    "Authentication is required.",
                    requestId
            );
            throw ApiException.unauthorized("Authentication is required.");
        }
        SeparationOfDutiesContext effectiveSod = sodContext != null ? sodContext : SeparationOfDutiesContext.none();
        if (effectiveSod.forbidSameUserId()
                && effectiveSod.targetUserId() != null
                && SeparationOfDuties.isSelfTarget(principal, effectiveSod.targetUserId())) {
            denialRecorder.recordAuthorizationDenial(
                    principal,
                    "SELF_ROLE_GRANT_DENIED",
                    targetEntityType,
                    targetEntityId,
                    "SELF_ROLE_GRANT_FORBIDDEN",
                    "Users cannot execute this action on their own account.",
                    requestId
            );
            throw ApiException.forbidden("Users cannot execute this action on their own account.");
        }
        if (SeparationOfDuties.conflictsWithAnyActor(principal, effectiveSod)) {
            denialRecorder.recordAuthorizationDenial(
                    principal,
                    "AUTHORIZATION_DENIED",
                    targetEntityType,
                    targetEntityId,
                    "SEPARATION_OF_DUTIES_VIOLATION",
                    "Separation of duties prevents this actor from completing the operation.",
                    requestId
            );
            throw ApiException.forbidden("Separation of duties prevents this actor from completing the operation.");
        }
        Set<OperationalRoleCode> roles = principal.roles();
        if (roles.isEmpty()) {
            denialRecorder.recordAuthorizationDenial(
                    principal,
                    "AUTHORIZATION_DENIED",
                    targetEntityType,
                    targetEntityId,
                    "NO_OPERATIONAL_ROLES",
                    "Account holds no operational roles granting this permission.",
                    requestId
            );
            throw ApiException.forbidden("Account holds no operational roles granting this permission.");
        }

        boolean permissionGranted = false;
        boolean scopeSatisfied = false;
        for (OperationalRoleCode role : roles) {
            RolePermissionCatalog.ScopeConstraint constraint = RolePermissionCatalog.scopeFor(role, requiredPermission);
            if (constraint == null) {
                continue;
            }
            permissionGranted = true;
            boolean roleAllowed = switch (constraint) {
                case GLOBAL -> true;
                case OWN_DEPARTMENT -> isOwnDepartmentDualBoundarySatisfied(
                        principal.departmentIds(), requiredPermission, sourceDepartmentId, destinationDepartmentId);
                case INVENTORY_SCOPE -> isDualBoundaryInventoryScopeSatisfied(
                        principal.inventoryScope(), sourceDepartmentId, sourceCategoryId, destinationDepartmentId);
                case ASSIGNED_USER -> false;
            };
            if (roleAllowed) {
                scopeSatisfied = true;
                break;
            }
        }

        if (!permissionGranted) {
            denialRecorder.recordAuthorizationDenial(
                    principal,
                    "AUTHORIZATION_DENIED",
                    targetEntityType,
                    targetEntityId,
                    "INSUFFICIENT_ROLE_PERMISSION",
                    "Insufficient permissions for " + requiredPermission.name() + ".",
                    requestId
            );
            throw ApiException.forbidden("Insufficient permissions for " + requiredPermission.name() + ".");
        }
        if (!scopeSatisfied) {
            denialRecorder.recordAuthorizationDenial(
                    principal,
                    "AUTHORIZATION_DENIED",
                    targetEntityType,
                    targetEntityId,
                    "OUT_OF_SCOPE",
                    "Target resource is outside your authorized dual-boundary department or category scope.",
                    requestId
            );
            throw ApiException.forbidden(
                    "Target resource is outside your authorized dual-boundary department or category scope.");
        }
    }

    private static boolean isOwnDepartmentDualBoundarySatisfied(
            Set<Long> principalDepts,
            Permission requiredPermission,
            Long sourceDepartmentId,
            Long destinationDepartmentId
    ) {
        if (principalDepts.isEmpty() || sourceDepartmentId == null || destinationDepartmentId == null) {
            return false;
        }
        if (requiredPermission == Permission.ASSET_MOVEMENT_MANAGE
                || requiredPermission == Permission.INDIVIDUAL_CUSTODY_MANAGE) {
            return sourceDepartmentId.equals(destinationDepartmentId) && principalDepts.contains(sourceDepartmentId);
        }
        return principalDepts.contains(sourceDepartmentId);
    }

    private static boolean isDualBoundaryInventoryScopeSatisfied(
            InventoryScopeDto scope,
            Long sourceDepartmentId,
            Long sourceCategoryId,
            Long destinationDepartmentId
    ) {
        if (scope == null || scope.mode() == null) {
            return false;
        }
        if (isInstitutionWideValid(scope)) {
            return true;
        }
        if (!isRestrictedScopeValid(scope)) {
            return false;
        }
        Set<Long> allowedDepts = scope.departmentIds();
        Set<Long> allowedCats = scope.categoryIds();
        boolean involvesCentralPool = sourceDepartmentId == null || destinationDepartmentId == null;
        if (involvesCentralPool || !allowedCats.isEmpty()) {
            if (sourceCategoryId == null || !allowedCats.contains(sourceCategoryId)) {
                return false;
            }
        }
        if (sourceDepartmentId != null && !allowedDepts.contains(sourceDepartmentId)) {
            return false;
        }
        if (destinationDepartmentId != null && !allowedDepts.contains(destinationDepartmentId)) {
            return false;
        }
        return true;
    }

    /**
     * Resolves an authoritative SQL filtering contract for inventory/stock collection queries under
     * {@link Permission#ALLOCATION_READ}. Never relies on an unconditional {@code collectionQuery() == true}
     * shortcut: explicit filter parameters outside caller scope fail with HTTP 403 and returned scopes must be
     * enforced in SQL via {@link InventoryCollectionScope#appendSqlPredicate}.
     */
    public InventoryCollectionScope authorizeInventoryCollectionQuery(
            AuthenticatedPrincipal principal,
            Long requestedDepartmentId,
            Long requestedCategoryId,
            boolean centralPoolOnly,
            String targetEntityType,
            String requestId
    ) {
        if (requestedDepartmentId != null && requestedDepartmentId <= 0) {
            throw ApiException.validation("departmentId must be positive.", Map.of("field", "departmentId"));
        }
        if (requestedCategoryId != null && requestedCategoryId <= 0) {
            throw ApiException.validation("categoryId must be positive.", Map.of("field", "categoryId"));
        }
        if (centralPoolOnly && requestedDepartmentId != null) {
            throw ApiException.validation(
                    "centralPoolOnly and departmentId cannot both be specified.",
                    Map.of("field", "departmentId")
            );
        }

        if (principal == null) {
            denialRecorder.recordAnonymousDenial(
                    et.edu.dbu.iams.server.audit.AuditCategory.AUTHORIZATION_DENIAL,
                    "AUTHENTICATION_DENIED",
                    targetEntityType,
                    "LIST",
                    Map.of("reasonCode", "UNAUTHENTICATED", "permission", Permission.ALLOCATION_READ.name()),
                    "Authentication is required.",
                    requestId
            );
            throw ApiException.unauthorized("Authentication is required.");
        }

        Set<OperationalRoleCode> roles = principal.roles();
        if (roles.isEmpty()) {
            return denyCollectionQuery(
                    principal, targetEntityType, "NO_OPERATIONAL_ROLES",
                    "Account holds no operational roles granting this permission.", requestId);
        }

        boolean permissionGranted = false;
        boolean hasGlobal = false;
        boolean hasAnyValidScope = false;
        Set<Long> allowedDepts = new LinkedHashSet<>();
        Set<Long> allowedCats = new LinkedHashSet<>();
        Long assignedUserId = null;

        for (OperationalRoleCode role : roles) {
            RolePermissionCatalog.ScopeConstraint constraint = RolePermissionCatalog.scopeFor(
                    role, Permission.ALLOCATION_READ);
            if (constraint == null) {
                continue;
            }
            permissionGranted = true;
            switch (constraint) {
                case GLOBAL -> {
                    hasGlobal = true;
                    hasAnyValidScope = true;
                }
                case OWN_DEPARTMENT -> {
                    if (!principal.departmentIds().isEmpty()) {
                        allowedDepts.addAll(principal.departmentIds());
                        hasAnyValidScope = true;
                    }
                }
                case INVENTORY_SCOPE -> {
                    InventoryScopeDto inv = principal.inventoryScope();
                    if (isInstitutionWideValid(inv)) {
                        hasGlobal = true;
                        hasAnyValidScope = true;
                    } else if (isRestrictedScopeValid(inv)) {
                        allowedDepts.addAll(inv.departmentIds());
                        allowedCats.addAll(inv.categoryIds());
                        hasAnyValidScope = true;
                    }
                }
                case ASSIGNED_USER -> {
                    assignedUserId = principal.userId();
                    hasAnyValidScope = true;
                }
            }
        }

        if (!permissionGranted) {
            return denyCollectionQuery(
                    principal, targetEntityType, "INSUFFICIENT_ROLE_PERMISSION",
                    "Insufficient permissions for " + Permission.ALLOCATION_READ.name() + ".", requestId);
        }
        if (!hasAnyValidScope) {
            return denyCollectionQuery(
                    principal, targetEntityType, "OUT_OF_SCOPE",
                    "Target resource is outside your authorized department or inventory scope.", requestId);
        }
        if (hasGlobal) {
            return InventoryCollectionScope.global();
        }

        boolean hasDeptScope = !allowedDepts.isEmpty();
        boolean hasCatScope = !allowedCats.isEmpty();

        // Explicit filter IDOR / Central Pool boundary checks
        if (centralPoolOnly) {
            if (!hasCatScope || (requestedCategoryId != null && !allowedCats.contains(requestedCategoryId))) {
                return denyCollectionQuery(
                        principal, targetEntityType, "OUT_OF_SCOPE",
                        "Central Institutional Pool inventory is outside your authorized scope.", requestId);
            }
        }
        if (requestedDepartmentId != null) {
            boolean deptAllowed = allowedDepts.contains(requestedDepartmentId);
            boolean catAllowed = requestedCategoryId != null && allowedCats.contains(requestedCategoryId);
            if (!deptAllowed && !catAllowed) {
                return denyCollectionQuery(
                        principal, targetEntityType, "OUT_OF_SCOPE",
                        "Requested department is outside your authorized scope.", requestId);
            }
        }
        if (requestedCategoryId != null && !allowedCats.isEmpty() && !allowedCats.contains(requestedCategoryId)) {
            boolean deptCovers = requestedDepartmentId != null && allowedDepts.contains(requestedDepartmentId);
            if (!deptCovers) {
                return denyCollectionQuery(
                        principal, targetEntityType, "OUT_OF_SCOPE",
                        "Requested category is outside your authorized scope.", requestId);
            }
        }
        if (requestedDepartmentId != null && !hasDeptScope && !hasCatScope && assignedUserId != null) {
            // Asset Custodian with ASSIGNED_USER only cannot filter by arbitrary department
            return denyCollectionQuery(
                    principal, targetEntityType, "OUT_OF_SCOPE",
                    "Custodian role is restricted to assigned individual assets.", requestId);
        }

        return new InventoryCollectionScope(false, allowedDepts, allowedCats, assignedUserId);
    }

    private InventoryCollectionScope denyCollectionQuery(
            AuthenticatedPrincipal principal,
            String targetEntityType,
            String reasonCode,
            String message,
            String requestId
    ) {
        denialRecorder.recordAuthorizationDenial(
                principal,
                "AUTHORIZATION_DENIED",
                targetEntityType,
                "LIST",
                reasonCode,
                message,
                requestId
        );
        throw ApiException.forbidden(message);
    }

    private static boolean isInstitutionWideValid(InventoryScopeDto scope) {
        return scope != null
                && scope.mode() == InventoryScopeMode.INSTITUTION_WIDE
                && scope.departmentIds().isEmpty()
                && scope.categoryIds().isEmpty();
    }

    private static boolean isRestrictedScopeValid(InventoryScopeDto scope) {
        return scope != null
                && scope.mode() == InventoryScopeMode.RESTRICTED
                && (!scope.departmentIds().isEmpty() || !scope.categoryIds().isEmpty());
    }

    private static boolean isScopeSatisfied(
            AuthenticatedPrincipal principal,
            RolePermissionCatalog.ScopeConstraint constraint,
            ResourceScope target
    ) {
        return switch (constraint) {
            case GLOBAL -> true;
            case OWN_DEPARTMENT -> isDepartmentScopeSatisfied(principal.departmentIds(), target);
            case INVENTORY_SCOPE -> isInventoryScopeSatisfied(principal.inventoryScope(), target);
            case ASSIGNED_USER -> target.collectionQuery()
                    || (target.assignedUserId() != null && target.assignedUserId() == principal.userId());
        };
    }

    private static boolean isDepartmentScopeSatisfied(Set<Long> principalDepts, ResourceScope target) {
        if (principalDepts.isEmpty()) {
            return false;
        }
        if (target.collectionQuery()) {
            return true;
        }
        Set<Long> targetDepts = target.departmentIds();
        if (targetDepts.isEmpty()) {
            return false;
        }
        if (target.matchAllDepartments()) {
            return principalDepts.containsAll(targetDepts);
        }
        for (Long deptId : targetDepts) {
            if (principalDepts.contains(deptId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInventoryScopeSatisfied(InventoryScopeDto scope, ResourceScope target) {
        if (scope == null || scope.mode() == null || target == null) {
            return false;
        }
        if (scope.mode() == InventoryScopeMode.INSTITUTION_WIDE) {
            return scope.departmentIds().isEmpty() && scope.categoryIds().isEmpty();
        }
        boolean hasDeptRestriction = !scope.departmentIds().isEmpty();
        boolean hasCatRestriction = !scope.categoryIds().isEmpty();
        if (!hasDeptRestriction && !hasCatRestriction) {
            return false;
        }
        if (target.collectionQuery()) {
            return true;
        }
        boolean deptMatches = hasDeptRestriction && matchesDepartments(scope.departmentIds(), target);
        boolean catMatches = hasCatRestriction
                && target.categoryId() != null
                && scope.categoryIds().contains(target.categoryId());
        return deptMatches || catMatches;
    }

    private static boolean matchesDepartments(Set<Long> allowedDepts, ResourceScope target) {
        if (target.departmentIds().isEmpty()) {
            return false;
        }
        if (target.matchAllDepartments()) {
            return allowedDepts.containsAll(target.departmentIds());
        }
        for (Long deptId : target.departmentIds()) {
            if (allowedDepts.contains(deptId)) {
                return true;
            }
        }
        return false;
    }
}
