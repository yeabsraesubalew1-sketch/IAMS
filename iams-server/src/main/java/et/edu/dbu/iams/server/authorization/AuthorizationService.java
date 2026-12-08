package et.edu.dbu.iams.server.authorization;

import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.error.ApiException;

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
