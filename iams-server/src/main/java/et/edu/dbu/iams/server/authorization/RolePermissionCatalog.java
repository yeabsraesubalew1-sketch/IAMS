package et.edu.dbu.iams.server.authorization;

import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Authoritative Role x Permission and scope-rule catalogue derived directly from SRS Table 3.2.
 * Descriptive affiliations are excluded and grant zero permissions.
 */
public final class RolePermissionCatalog {

    public enum ScopeConstraint {
        GLOBAL,
        OWN_DEPARTMENT,
        INVENTORY_SCOPE,
        ASSIGNED_USER
    }

    private static final Map<OperationalRoleCode, Map<Permission, ScopeConstraint>> MATRIX = buildMatrix();

    private RolePermissionCatalog() {
    }

    public static Set<Permission> permissionsFor(OperationalRoleCode role) {
        Map<Permission, ScopeConstraint> grants = MATRIX.get(role);
        if (grants == null || grants.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(EnumSet.copyOf(grants.keySet()));
    }

    public static Set<Permission> permissionsForRoles(Set<OperationalRoleCode> roles) {
        if (roles == null || roles.isEmpty()) {
            return Set.of();
        }
        EnumSet<Permission> union = EnumSet.noneOf(Permission.class);
        for (OperationalRoleCode role : roles) {
            union.addAll(permissionsFor(role));
        }
        return Collections.unmodifiableSet(union);
    }

    public static Set<CapabilityCode> capabilitiesForRoles(Set<OperationalRoleCode> roles) {
        Set<Permission> permissions = permissionsForRoles(roles);
        if (permissions.isEmpty()) {
            return Set.of();
        }
        EnumSet<CapabilityCode> caps = EnumSet.noneOf(CapabilityCode.class);
        for (Permission permission : permissions) {
            caps.add(permission.capabilityCode());
        }
        return Collections.unmodifiableSet(caps);
    }

    public static ScopeConstraint scopeFor(OperationalRoleCode role, Permission permission) {
        Map<Permission, ScopeConstraint> grants = MATRIX.get(role);
        return grants == null ? null : grants.get(permission);
    }

    private static Map<OperationalRoleCode, Map<Permission, ScopeConstraint>> buildMatrix() {
        EnumMap<OperationalRoleCode, Map<Permission, ScopeConstraint>> map = new EnumMap<>(OperationalRoleCode.class);

        EnumMap<Permission, ScopeConstraint> admin = new EnumMap<>(Permission.class);
        admin.put(Permission.ORG_POLICY_MANAGE, ScopeConstraint.GLOBAL);
        admin.put(Permission.ORG_POLICY_READ, ScopeConstraint.GLOBAL);
        admin.put(Permission.USER_ACCOUNT_MANAGE, ScopeConstraint.GLOBAL);
        admin.put(Permission.USER_ACCOUNT_READ, ScopeConstraint.GLOBAL);
        admin.put(Permission.ESCALATION_QUEUE_REASSIGN, ScopeConstraint.GLOBAL);
        admin.put(Permission.ASSET_CATALOGUE_READ, ScopeConstraint.GLOBAL);
        admin.put(Permission.ACQUISITION_COST_CORRECTION_APPROVE, ScopeConstraint.GLOBAL);
        admin.put(Permission.ALLOCATION_READ, ScopeConstraint.GLOBAL);
        admin.put(Permission.PROVISION_READ, ScopeConstraint.GLOBAL);
        admin.put(Permission.BORROWING_READ, ScopeConstraint.GLOBAL);
        admin.put(Permission.VERIFICATION_POLICY_MANAGE, ScopeConstraint.GLOBAL);
        admin.put(Permission.VERIFICATION_READ, ScopeConstraint.GLOBAL);
        admin.put(Permission.INCIDENT_HOLD_RELEASE, ScopeConstraint.GLOBAL);
        admin.put(Permission.MAINTENANCE_READ, ScopeConstraint.GLOBAL);
        admin.put(Permission.DISPOSAL_APPROVE, ScopeConstraint.GLOBAL);
        admin.put(Permission.DISPOSAL_READ, ScopeConstraint.GLOBAL);
        admin.put(Permission.AUDIT_READ_ALL, ScopeConstraint.GLOBAL);
        admin.put(Permission.REPORT_VIEW, ScopeConstraint.GLOBAL);
        map.put(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR, Collections.unmodifiableMap(admin));

        EnumMap<Permission, ScopeConstraint> assetMgr = new EnumMap<>(Permission.class);
        assetMgr.put(Permission.ORG_POLICY_READ, ScopeConstraint.GLOBAL);
        assetMgr.put(Permission.USER_ACCOUNT_READ, ScopeConstraint.GLOBAL);
        assetMgr.put(Permission.ASSET_CATALOGUE_MANAGE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.ASSET_CATALOGUE_READ, ScopeConstraint.GLOBAL);
        assetMgr.put(Permission.ALLOCATION_MANAGE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.ALLOCATION_READ, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.ASSET_MOVEMENT_MANAGE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.INDIVIDUAL_CUSTODY_MANAGE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.LOCATION_CUSTODIAN_CHANGE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.TRANSFER_REQUEST, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.TRANSFER_APPROVE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.PROVISION_STAGE2_APPROVE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.PROVISION_READ, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.BORROWING_APPROVE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.BORROWING_READ, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.VERIFICATION_SCHEDULE_RECONCILE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.VERIFICATION_READ, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.INCIDENT_REPORT, ScopeConstraint.GLOBAL);
        assetMgr.put(Permission.INCIDENT_REVIEW_HOLD, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.INCIDENT_HOLD_RELEASE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.MAINTENANCE_MANAGE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.MAINTENANCE_READ, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.DISPOSAL_PROPOSE_COMPLETE, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.DISPOSAL_READ, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.AUDIT_READ_INVENTORY_WORKFLOW, ScopeConstraint.INVENTORY_SCOPE);
        assetMgr.put(Permission.REPORT_VIEW, ScopeConstraint.INVENTORY_SCOPE);
        map.put(OperationalRoleCode.ASSET_MANAGER, Collections.unmodifiableMap(assetMgr));

        EnumMap<Permission, ScopeConstraint> deptSup = new EnumMap<>(Permission.class);
        deptSup.put(Permission.ORG_POLICY_READ, ScopeConstraint.GLOBAL);
        deptSup.put(Permission.USER_ACCOUNT_READ, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.ASSET_CATALOGUE_READ, ScopeConstraint.GLOBAL);
        deptSup.put(Permission.ALLOCATION_READ, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.ASSET_MOVEMENT_MANAGE, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.INDIVIDUAL_CUSTODY_MANAGE, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.LOCATION_CUSTODIAN_CHANGE, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.TRANSFER_REQUEST, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.TRANSFER_APPROVE, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.PROVISION_STAGE1_APPROVE, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.PROVISION_READ, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.BORROWING_APPROVE, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.BORROWING_READ, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.VERIFICATION_READ, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.INCIDENT_REPORT, ScopeConstraint.GLOBAL);
        deptSup.put(Permission.INCIDENT_REVIEW_HOLD, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.MAINTENANCE_READ, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.DISPOSAL_PROPOSE_COMPLETE, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.DISPOSAL_READ, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.AUDIT_READ_DEPARTMENT, ScopeConstraint.OWN_DEPARTMENT);
        deptSup.put(Permission.REPORT_VIEW, ScopeConstraint.OWN_DEPARTMENT);
        map.put(OperationalRoleCode.DEPARTMENT_SUPERVISOR, Collections.unmodifiableMap(deptSup));

        EnumMap<Permission, ScopeConstraint> custodian = new EnumMap<>(Permission.class);
        custodian.put(Permission.ORG_POLICY_READ, ScopeConstraint.GLOBAL);
        custodian.put(Permission.ASSET_CATALOGUE_READ, ScopeConstraint.GLOBAL);
        custodian.put(Permission.ALLOCATION_READ, ScopeConstraint.ASSIGNED_USER);
        custodian.put(Permission.TRANSFER_REQUEST, ScopeConstraint.OWN_DEPARTMENT);
        custodian.put(Permission.TRANSFER_HANDOVER, ScopeConstraint.ASSIGNED_USER);
        custodian.put(Permission.PROVISION_READ, ScopeConstraint.OWN_DEPARTMENT);
        custodian.put(Permission.BORROWING_HANDOVER, ScopeConstraint.ASSIGNED_USER);
        custodian.put(Permission.BORROWING_READ, ScopeConstraint.ASSIGNED_USER);
        custodian.put(Permission.VERIFICATION_READ, ScopeConstraint.ASSIGNED_USER);
        custodian.put(Permission.INCIDENT_REPORT, ScopeConstraint.GLOBAL);
        custodian.put(Permission.MAINTENANCE_READ, ScopeConstraint.ASSIGNED_USER);
        custodian.put(Permission.REPORT_VIEW, ScopeConstraint.ASSIGNED_USER);
        map.put(OperationalRoleCode.ASSET_CUSTODIAN, Collections.unmodifiableMap(custodian));

        EnumMap<Permission, ScopeConstraint> tech = new EnumMap<>(Permission.class);
        tech.put(Permission.ORG_POLICY_READ, ScopeConstraint.GLOBAL);
        tech.put(Permission.ASSET_CATALOGUE_READ, ScopeConstraint.GLOBAL);
        tech.put(Permission.INCIDENT_REPORT, ScopeConstraint.GLOBAL);
        tech.put(Permission.MAINTENANCE_EXECUTE, ScopeConstraint.ASSIGNED_USER);
        tech.put(Permission.MAINTENANCE_READ, ScopeConstraint.ASSIGNED_USER);
        tech.put(Permission.REPORT_VIEW, ScopeConstraint.ASSIGNED_USER);
        map.put(OperationalRoleCode.TECHNICIAN, Collections.unmodifiableMap(tech));

        EnumMap<Permission, ScopeConstraint> inspector = new EnumMap<>(Permission.class);
        inspector.put(Permission.ORG_POLICY_READ, ScopeConstraint.GLOBAL);
        inspector.put(Permission.ASSET_CATALOGUE_READ, ScopeConstraint.GLOBAL);
        inspector.put(Permission.VERIFICATION_EXECUTE, ScopeConstraint.ASSIGNED_USER);
        inspector.put(Permission.VERIFICATION_READ, ScopeConstraint.ASSIGNED_USER);
        inspector.put(Permission.INCIDENT_REPORT, ScopeConstraint.GLOBAL);
        inspector.put(Permission.REPORT_VIEW, ScopeConstraint.ASSIGNED_USER);
        map.put(OperationalRoleCode.INSPECTOR, Collections.unmodifiableMap(inspector));

        EnumMap<Permission, ScopeConstraint> requester = new EnumMap<>(Permission.class);
        requester.put(Permission.ORG_POLICY_READ, ScopeConstraint.GLOBAL);
        requester.put(Permission.ASSET_CATALOGUE_READ, ScopeConstraint.GLOBAL);
        requester.put(Permission.PROVISION_CREATE, ScopeConstraint.OWN_DEPARTMENT);
        requester.put(Permission.PROVISION_READ, ScopeConstraint.OWN_DEPARTMENT);
        requester.put(Permission.BORROWING_REQUEST, ScopeConstraint.GLOBAL);
        requester.put(Permission.BORROWING_READ, ScopeConstraint.ASSIGNED_USER);
        requester.put(Permission.INCIDENT_REPORT, ScopeConstraint.GLOBAL);
        requester.put(Permission.REPORT_VIEW, ScopeConstraint.ASSIGNED_USER);
        map.put(OperationalRoleCode.REQUESTER, Collections.unmodifiableMap(requester));

        return Collections.unmodifiableMap(map);
    }
}
