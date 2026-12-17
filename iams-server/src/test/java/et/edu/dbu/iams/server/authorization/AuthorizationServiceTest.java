package et.edu.dbu.iams.server.authorization;

import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.user.UserAccountService;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthorizationServiceTest {

    @Test
    void rolePermissionCatalogMatchesSrsTable32() {
        // Admin: full user/policy/audit/cost/disposal approval, NO operational Stage 1/2/transfer/borrowing approval
        Set<Permission> adminPerms = RolePermissionCatalog.permissionsFor(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR);
        assertTrue(adminPerms.contains(Permission.USER_ACCOUNT_MANAGE));
        assertTrue(adminPerms.contains(Permission.ORG_POLICY_MANAGE));
        assertTrue(adminPerms.contains(Permission.ESCALATION_QUEUE_REASSIGN));
        assertTrue(adminPerms.contains(Permission.ACQUISITION_COST_CORRECTION_APPROVE));
        assertTrue(adminPerms.contains(Permission.INCIDENT_HOLD_RELEASE));
        assertTrue(adminPerms.contains(Permission.DISPOSAL_APPROVE));
        assertTrue(adminPerms.contains(Permission.AUDIT_READ_ALL));
        assertFalse(adminPerms.contains(Permission.PROVISION_STAGE1_APPROVE));
        assertFalse(adminPerms.contains(Permission.PROVISION_STAGE2_APPROVE));
        assertFalse(adminPerms.contains(Permission.TRANSFER_APPROVE));
        assertFalse(adminPerms.contains(Permission.BORROWING_APPROVE));

        // Custodian: zero operational approvals, zero user management, zero audit log reading
        Set<Permission> custodianPerms = RolePermissionCatalog.permissionsFor(OperationalRoleCode.ASSET_CUSTODIAN);
        assertTrue(custodianPerms.contains(Permission.TRANSFER_HANDOVER));
        assertTrue(custodianPerms.contains(Permission.BORROWING_HANDOVER));
        assertFalse(custodianPerms.contains(Permission.PROVISION_STAGE1_APPROVE));
        assertFalse(custodianPerms.contains(Permission.PROVISION_STAGE2_APPROVE));
        assertFalse(custodianPerms.contains(Permission.BORROWING_APPROVE));
        assertFalse(custodianPerms.contains(Permission.TRANSFER_APPROVE));
        assertFalse(custodianPerms.contains(Permission.USER_ACCOUNT_READ));
        assertFalse(custodianPerms.contains(Permission.AUDIT_READ_ALL));

        // Requester / Technician / Inspector audit isolation
        assertFalse(RolePermissionCatalog.permissionsFor(OperationalRoleCode.REQUESTER).contains(Permission.AUDIT_READ_DEPARTMENT));
        assertFalse(RolePermissionCatalog.permissionsFor(OperationalRoleCode.TECHNICIAN).contains(Permission.PROVISION_STAGE1_APPROVE));
        assertFalse(RolePermissionCatalog.permissionsFor(OperationalRoleCode.INSPECTOR).contains(Permission.ALLOCATION_MANAGE));
        assertTrue(RolePermissionCatalog.permissionsFor(OperationalRoleCode.INSPECTOR).contains(Permission.VERIFICATION_EXECUTE));

        // M05 permission separation (OD-M05-02 / OD-M05-03): never overload LOCATION_CUSTODIAN_CHANGE
        assertTrue(RolePermissionCatalog.permissionsFor(OperationalRoleCode.ASSET_MANAGER)
                .containsAll(Set.of(Permission.ASSET_MOVEMENT_MANAGE, Permission.INDIVIDUAL_CUSTODY_MANAGE, Permission.TRANSFER_REQUEST)));
        assertTrue(RolePermissionCatalog.permissionsFor(OperationalRoleCode.DEPARTMENT_SUPERVISOR)
                .containsAll(Set.of(Permission.ASSET_MOVEMENT_MANAGE, Permission.INDIVIDUAL_CUSTODY_MANAGE, Permission.TRANSFER_REQUEST)));
        assertTrue(RolePermissionCatalog.permissionsFor(OperationalRoleCode.ASSET_CUSTODIAN)
                .contains(Permission.TRANSFER_REQUEST));
        assertFalse(RolePermissionCatalog.permissionsFor(OperationalRoleCode.ASSET_CUSTODIAN)
                .contains(Permission.LOCATION_CUSTODIAN_CHANGE));
        assertFalse(RolePermissionCatalog.permissionsFor(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR)
                .contains(Permission.ASSET_MOVEMENT_MANAGE));
    }

    @Test
    void affiliationsGrantZeroPermissionsAndMultiRoleScopeDoesNotLeakGlobalScope() {
        List<AuditEvent> recordedDenials = new ArrayList<>();
        AuthorizationService authService = newAuthorizationService(recordedDenials);

        // User with descriptive affiliations only and zero operational roles
        AuthenticatedPrincipal affiliationOnly = principal(10L, "DBU-10", Set.of(), Set.of(1L), null);
        AuthorizationDecision noRoleDecision = authService.evaluate(
                affiliationOnly, Permission.INCIDENT_REPORT, ResourceScope.global(), SeparationOfDutiesContext.none());
        assertFalse(noRoleDecision.allowed());

        // Multi-role user: INSTITUTIONAL_ADMINISTRATOR (global) + DEPARTMENT_SUPERVISOR (dept 1 only)
        AuthenticatedPrincipal adminAndSup = principal(
                20L,
                "DBU-20",
                Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR, OperationalRoleCode.DEPARTMENT_SUPERVISOR),
                Set.of(1L),
                null
        );
        // Allowed to manage users globally via Admin role
        assertTrue(authService.evaluate(
                adminAndSup, Permission.USER_ACCOUNT_MANAGE, ResourceScope.forDepartment(99L), SeparationOfDutiesContext.none()
        ).allowed());
        // Allowed Stage 1 approval ONLY in permanent department 1, NEVER in department 2!
        assertTrue(authService.evaluate(
                adminAndSup, Permission.PROVISION_STAGE1_APPROVE, ResourceScope.forDepartment(1L), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                adminAndSup, Permission.PROVISION_STAGE1_APPROVE, ResourceScope.forDepartment(2L), SeparationOfDutiesContext.none()
        ).allowed());
    }

    @Test
    void selfRoleGrantAndSodAndInventoryScopeChecksWorkAndRecordDenials() {
        List<AuditEvent> recordedDenials = new ArrayList<>();
        AuthorizationService authService = newAuthorizationService(recordedDenials);

        AuthenticatedPrincipal admin = principal(
                1L, "DBU-ADM-1", Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), Set.of(), null);
        assertThrows(ApiException.class, () -> authService.requireAuthorized(
                admin,
                Permission.USER_ACCOUNT_MANAGE,
                ResourceScope.global(),
                SeparationOfDutiesContext.forbidSelfTarget(1L),
                "USER_ACCOUNT",
                "1",
                "req-self-grant"
        ));
        assertEquals(1, recordedDenials.size());
        assertEquals("SELF_ROLE_GRANT_DENIED", recordedDenials.get(0).actionType());

        // Same Person ID across distinct user IDs still violates SoD
        AuthenticatedPrincipal stage2Actor = principal(
                55L, "DBU-SAME-PERSON", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), InventoryScopeDto.institutionWide());
        AuthorizationDecision sodDeny = authService.evaluate(
                stage2Actor,
                Permission.PROVISION_STAGE2_APPROVE,
                ResourceScope.forInventory(1L, null),
                SeparationOfDutiesContext.distinctFromActors(Set.of(44L), Set.of("dbu-same-person"))
        );
        assertFalse(sodDeny.allowed());
        assertEquals("SEPARATION_OF_DUTIES_VIOLATION", sodDeny.reasonCode());

        // Restricted Asset Manager scope allows dept 10 only, rejects dept 20 and rejects empty restricted scope
        AuthenticatedPrincipal restrictedMgr = principal(
                70L,
                "DBU-MGR-70",
                Set.of(OperationalRoleCode.ASSET_MANAGER),
                Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L), Set.of())
        );
        assertTrue(authService.evaluate(
                restrictedMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(10L, null), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                restrictedMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(20L, null), SeparationOfDutiesContext.none()
        ).allowed());

        assertThrows(ApiException.class, () -> UserAccountService.validateScopeShape(
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(), Set.of())
        ));
    }

    @Test
    void assetManagerInventoryScopeEnforcesExplicitModesAndIndependentDimensions() {
        List<AuditEvent> recordedDenials = new ArrayList<>();
        AuthorizationService authService = newAuthorizationService(recordedDenials);

        // 1. Missing scope denies access (never implies institution-wide)
        AuthenticatedPrincipal missingScopeMgr = principal(
                101L, "DBU-MGR-NONE", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), null);
        assertFalse(authService.evaluate(
                missingScopeMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(10L, 5L), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                missingScopeMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forCollectionQuery(), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                missingScopeMgr, Permission.ALLOCATION_MANAGE, ResourceScope.global(), SeparationOfDutiesContext.none()
        ).allowed());

        // Malformed scopes (null mode, empty restricted, or institution-wide carrying restricted sets) also deny
        AuthenticatedPrincipal nullModeMgr = principal(
                102L, "DBU-MGR-NULLMODE", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(null, Set.of(10L), Set.of()));
        assertFalse(authService.evaluate(
                nullModeMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(10L, 5L), SeparationOfDutiesContext.none()
        ).allowed());

        AuthenticatedPrincipal emptyRestrictedMgr = principal(
                103L, "DBU-MGR-EMPTY", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(), Set.of()));
        assertFalse(authService.evaluate(
                emptyRestrictedMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(10L, 5L), SeparationOfDutiesContext.none()
        ).allowed());

        AuthenticatedPrincipal malformedWideMgr = principal(
                104L, "DBU-MGR-BADWIDE", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.INSTITUTION_WIDE, Set.of(10L), Set.of()));
        assertFalse(authService.evaluate(
                malformedWideMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(10L, 5L), SeparationOfDutiesContext.none()
        ).allowed());

        // 2. Explicit INSTITUTION_WIDE scope permits access
        AuthenticatedPrincipal wideMgr = principal(
                105L, "DBU-MGR-WIDE", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                InventoryScopeDto.institutionWide());
        assertTrue(authService.evaluate(
                wideMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(99L, 88L), SeparationOfDutiesContext.none()
        ).allowed());
        assertTrue(authService.evaluate(
                wideMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(null, null), SeparationOfDutiesContext.none()
        ).allowed());

        // 3. Department-only restricted scope allows matching dept even when resource has a category; denies other depts or missing dept
        AuthenticatedPrincipal deptOnlyMgr = principal(
                106L, "DBU-MGR-DEPT", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L), Set.of()));
        assertTrue(authService.evaluate(
                deptOnlyMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(10L, 5L), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                deptOnlyMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(20L, 5L), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                deptOnlyMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(null, 5L), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                deptOnlyMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(null, null), SeparationOfDutiesContext.none()
        ).allowed());

        // 4. Category-only restricted scope allows matching category regardless of department (including unallocated); denies other categories or missing category
        AuthenticatedPrincipal catOnlyMgr = principal(
                107L, "DBU-MGR-CAT", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(), Set.of(5L)));
        assertTrue(authService.evaluate(
                catOnlyMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(20L, 5L), SeparationOfDutiesContext.none()
        ).allowed());
        assertTrue(authService.evaluate(
                catOnlyMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(null, 5L), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                catOnlyMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(20L, 99L), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                catOnlyMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(20L, null), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                catOnlyMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(null, null), SeparationOfDutiesContext.none()
        ).allowed());

        // 5-8. Both dimensions configured: asset qualifies if department OR category matches; neither or missing attributes denies
        AuthenticatedPrincipal bothMgr = principal(
                108L, "DBU-MGR-BOTH", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L), Set.of(5L)));
        // Department match only
        assertTrue(authService.evaluate(
                bothMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(10L, 99L), SeparationOfDutiesContext.none()
        ).allowed());
        assertTrue(authService.evaluate(
                bothMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(10L, null), SeparationOfDutiesContext.none()
        ).allowed());
        // Category match only
        assertTrue(authService.evaluate(
                bothMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(20L, 5L), SeparationOfDutiesContext.none()
        ).allowed());
        assertTrue(authService.evaluate(
                bothMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(null, 5L), SeparationOfDutiesContext.none()
        ).allowed());
        // Neither dimension matches
        assertFalse(authService.evaluate(
                bothMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(20L, 99L), SeparationOfDutiesContext.none()
        ).allowed());
        // Missing resource attributes
        assertFalse(authService.evaluate(
                bothMgr, Permission.ALLOCATION_MANAGE, ResourceScope.forInventory(null, null), SeparationOfDutiesContext.none()
        ).allowed());
        assertFalse(authService.evaluate(
                bothMgr, Permission.ALLOCATION_MANAGE, ResourceScope.global(), SeparationOfDutiesContext.none()
        ).allowed());

        // 9. Empty restricted scope is rejected by scope validation
        assertThrows(ApiException.class, () -> UserAccountService.validateScopeShape(
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(), Set.of())
        ));
    }

    @Test
    void odM0413CentralPoolIntakeVsCollectionQueryScopePreventsUnrestrictedCentralPoolLeakage() {
        List<AuditEvent> denials = new ArrayList<>();
        AuthorizationService authService = newAuthorizationService(denials);

        AuthenticatedPrincipal admin = principal(
                201L, "DBU-ADM-201", Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), Set.of(), null);
        AuthenticatedPrincipal wideMgr = principal(
                202L, "DBU-WIDE-202", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), InventoryScopeDto.institutionWide());
        AuthenticatedPrincipal catOnlyMgr = principal(
                203L, "DBU-CAT-203", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(), Set.of(5L)));
        AuthenticatedPrincipal deptOnlyMgr = principal(
                204L, "DBU-DEPT-204", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L), Set.of()));
        AuthenticatedPrincipal bothMgr = principal(
                205L, "DBU-BOTH-205", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L), Set.of(5L)));
        AuthenticatedPrincipal deptSup = principal(
                206L, "DBU-SUP-206", Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(10L), null);
        AuthenticatedPrincipal custodian = principal(
                207L, "DBU-CUST-207", Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(10L), null);

        // 1. Central Pool intake requires ASSET_CATALOGUE_MANAGE + category authorization
        authService.authorizeCentralPoolIntake(wideMgr, 5L, "ACQUISITION_LINE", "1", "req-1");
        authService.authorizeCentralPoolIntake(catOnlyMgr, 5L, "ACQUISITION_LINE", "1", "req-2");
        authService.authorizeCentralPoolIntake(bothMgr, 5L, "ACQUISITION_LINE", "1", "req-3");
        // Category outside scope, dept-only mgr without category scope, admin (read-only on catalogue), and sup are denied
        assertThrows(ApiException.class, () ->
                authService.authorizeCentralPoolIntake(catOnlyMgr, 99L, "ACQUISITION_LINE", "1", "req-4"));
        assertThrows(ApiException.class, () ->
                authService.authorizeCentralPoolIntake(deptOnlyMgr, 5L, "ACQUISITION_LINE", "1", "req-5"));
        assertThrows(ApiException.class, () ->
                authService.authorizeCentralPoolIntake(admin, 5L, "ACQUISITION_LINE", "1", "req-6"));
        assertThrows(ApiException.class, () ->
                authService.authorizeCentralPoolIntake(deptSup, 5L, "ACQUISITION_LINE", "1", "req-7"));

        // 2. Global / INSTITUTION_WIDE retain global visibility
        InventoryCollectionScope adminScope = authService.authorizeInventoryCollectionQuery(
                admin, null, null, true, "INDIVIDUAL_ASSET", "req-8");
        assertTrue(adminScope.unrestrictedGlobal());
        assertTrue(authService.authorizeInventoryCollectionQuery(
                wideMgr, null, null, false, "INDIVIDUAL_ASSET", "req-9").unrestrictedGlobal());

        // 3. Dept-only Asset Manager gets department SQL predicate only (zero Central Pool) and 403 on centralPoolOnly
        InventoryCollectionScope deptOnlyRead = authService.authorizeInventoryCollectionQuery(
                deptOnlyMgr, null, null, false, "INDIVIDUAL_ASSET", "req-10");
        assertFalse(deptOnlyRead.unrestrictedGlobal());
        List<Object> params = new ArrayList<>();
        assertEquals("(a.responsible_department_id IN (?))",
                deptOnlyRead.appendSqlPredicate("a.responsible_department_id", "t.category_id", "a.custodian_id", params));
        assertEquals(List.of(10L), params);
        assertThrows(ApiException.class, () -> authService.authorizeInventoryCollectionQuery(
                deptOnlyMgr, null, null, true, "INDIVIDUAL_ASSET", "req-11"));
        assertThrows(ApiException.class, () -> authService.authorizeInventoryCollectionQuery(
                deptOnlyMgr, 20L, null, false, "INDIVIDUAL_ASSET", "req-12"));

        // 4. Category-authorized Asset Manager cannot query outside allowed categories or gain unrestricted Central Pool
        InventoryCollectionScope bothRead = authService.authorizeInventoryCollectionQuery(
                bothMgr, null, null, false, "INDIVIDUAL_ASSET", "req-13");
        List<Object> bothParams = new ArrayList<>();
        assertEquals("(a.responsible_department_id IN (?) OR t.category_id IN (?))",
                bothRead.appendSqlPredicate("a.responsible_department_id", "t.category_id", "a.custodian_id", bothParams));
        assertEquals(List.of(10L, 5L), bothParams);
        assertThrows(ApiException.class, () -> authService.authorizeInventoryCollectionQuery(
                catOnlyMgr, null, 99L, true, "INDIVIDUAL_ASSET", "req-14"));

        // 5. Department Supervisor is limited to own dept; Custodian is limited to assigned user
        assertThrows(ApiException.class, () -> authService.authorizeInventoryCollectionQuery(
                deptSup, null, null, true, "INDIVIDUAL_ASSET", "req-15"));
        assertThrows(ApiException.class, () -> authService.authorizeInventoryCollectionQuery(
                custodian, null, null, true, "INDIVIDUAL_ASSET", "req-16"));
        InventoryCollectionScope custScope = authService.authorizeInventoryCollectionQuery(
                custodian, null, null, false, "INDIVIDUAL_ASSET", "req-17");
        List<Object> custParams = new ArrayList<>();
        assertEquals("(a.custodian_id = ?)",
                custScope.appendSqlPredicate("a.responsible_department_id", "t.category_id", "a.custodian_id", custParams));
        assertEquals(List.of(207L), custParams);
    }

    @Test
    void dualBoundaryMutationEnforcesCategoryAndDepartmentBoundariesWithoutLeakingCentralPool() {
        List<AuditEvent> recorded = new ArrayList<>();
        AuthorizationService authService = newAuthorizationService(recorded);

        AuthenticatedPrincipal catOnlyMgr = principal(
                301L, "DBU-301", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(), Set.of(1L))
        );
        AuthenticatedPrincipal deptOnlyMgr = principal(
                302L, "DBU-302", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L), Set.of())
        );
        AuthenticatedPrincipal dualScopedMgr = principal(
                303L, "DBU-303", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L, 20L), Set.of(1L))
        );
        AuthenticatedPrincipal wideMgr = principal(
                304L, "DBU-304", Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(),
                InventoryScopeDto.institutionWide()
        );
        AuthenticatedPrincipal deptSup = principal(
                305L, "DBU-305", Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), Set.of(10L), null
        );
        AuthenticatedPrincipal custodianDept10 = principal(
                306L, "DBU-306", Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(10L), null
        );
        AuthenticatedPrincipal custodianNoDept = principal(
                307L, "DBU-307", Set.of(OperationalRoleCode.ASSET_CUSTODIAN), Set.of(), null
        );

        // Category-only or department-only Asset Managers cannot bridge Central Pool -> Dept 10
        assertThrows(ApiException.class, () -> authService.authorizeDualBoundaryMutation(
                catOnlyMgr, Permission.ALLOCATION_MANAGE, null, 1L, 10L,
                SeparationOfDutiesContext.none(), "BATCH", "B-1", "req-db-1"));
        assertThrows(ApiException.class, () -> authService.authorizeDualBoundaryMutation(
                deptOnlyMgr, Permission.ALLOCATION_MANAGE, null, 1L, 10L,
                SeparationOfDutiesContext.none(), "BATCH", "B-2", "req-db-2"));

        // Dual-scoped manager succeeds ONLY when BOTH category & destination department match
        authService.authorizeDualBoundaryMutation(
                dualScopedMgr, Permission.ALLOCATION_MANAGE, null, 1L, 10L,
                SeparationOfDutiesContext.none(), "BATCH", "B-3", "req-db-3");
        assertThrows(ApiException.class, () -> authService.authorizeDualBoundaryMutation(
                dualScopedMgr, Permission.ALLOCATION_MANAGE, null, 2L, 10L,
                SeparationOfDutiesContext.none(), "BATCH", "B-4", "req-db-4"));
        assertThrows(ApiException.class, () -> authService.authorizeDualBoundaryMutation(
                dualScopedMgr, Permission.ALLOCATION_MANAGE, null, 1L, 99L,
                SeparationOfDutiesContext.none(), "BATCH", "B-5", "req-db-5"));

        // Dept Supervisor cannot touch Central Pool; succeeds on own-department move
        assertThrows(ApiException.class, () -> authService.authorizeDualBoundaryMutation(
                deptSup, Permission.ASSET_MOVEMENT_MANAGE, null, 1L, 10L,
                SeparationOfDutiesContext.none(), "ASSET", "1", "req-db-6"));
        authService.authorizeDualBoundaryMutation(
                deptSup, Permission.ASSET_MOVEMENT_MANAGE, 10L, 1L, 10L,
                SeparationOfDutiesContext.none(), "ASSET", "1", "req-db-7");

        // Asset Custodian with Dept 10 membership can request transfer from Dept 10; custodian without dept cannot
        authService.authorizeDualBoundaryMutation(
                custodianDept10, Permission.TRANSFER_REQUEST, 10L, 1L, 20L,
                SeparationOfDutiesContext.none(), "TRANSFER", "1", "req-db-8");
        assertThrows(ApiException.class, () -> authService.authorizeDualBoundaryMutation(
                custodianNoDept, Permission.TRANSFER_REQUEST, 10L, 1L, 20L,
                SeparationOfDutiesContext.none(), "TRANSFER", "2", "req-db-9"));

        // SoD conflict still rejects institution-wide manager
        assertThrows(ApiException.class, () -> authService.authorizeDualBoundaryMutation(
                wideMgr, Permission.ALLOCATION_MANAGE, null, 1L, 10L,
                SeparationOfDutiesContext.distinctFromActors(Set.of(), Set.of("DBU-304")),
                "BATCH", "B-6", "req-db-10"));
    }

    private static AuthorizationService newAuthorizationService(List<AuditEvent> recorded) {
        DataSource noopDs = (DataSource) Proxy.newProxyInstance(
                AuthorizationServiceTest.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    if ("getConnection".equals(method.getName())) {
                        return Proxy.newProxyInstance(
                                AuthorizationServiceTest.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (p, m, a) -> switch (m.getName()) {
                                    case "getAutoCommit" -> true;
                                    case "isClosed" -> false;
                                    default -> null;
                                }
                        );
                    }
                    return null;
                }
        );
        TransactionManager tx = new TransactionManager(noopDs);
        AuditWriter writer = (connection, event) -> recorded.add(event);
        return new AuthorizationService(new AuthorizationDenialRecorder(tx, writer));
    }

    private static AuthenticatedPrincipal principal(
            long userId,
            String personId,
            Set<OperationalRoleCode> roles,
            Set<Long> depts,
            InventoryScopeDto scope
    ) {
        return new AuthenticatedPrincipal(
                100L,
                userId,
                personId,
                personId.toUpperCase(),
                "user" + userId,
                "User " + userId,
                1L,
                roles,
                Set.of(AffiliationCode.EMPLOYEE),
                depts,
                scope,
                RolePermissionCatalog.capabilitiesForRoles(roles),
                30
        );
    }
}
