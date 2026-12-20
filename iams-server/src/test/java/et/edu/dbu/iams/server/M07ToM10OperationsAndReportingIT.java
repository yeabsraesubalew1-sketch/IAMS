package et.edu.dbu.iams.server;

import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.AuditLogListResponse;
import et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.NotificationListResponse;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.OperationsContracts;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetItemRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.RolePermissionCatalog;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseManager;
import et.edu.dbu.iams.server.db.MigrationRunner;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.NotificationPublisher;
import et.edu.dbu.iams.server.notification.JdbcNotificationPublisher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real MySQL 8.0 integration tests for M07 Notifications & Read-Only Audit Inspector,
 * M09 Incidents / Reviewer Holds / 5-State Maintenance, M10 Controlled Disposal, and Reporting/CSV exports.
 */
class M07ToM10OperationsAndReportingIT {

    private static DatabaseManager runtimeDb;
    private static ServerServices services;
    private static AuthenticatedPrincipal admin;
    private static AuthenticatedPrincipal mgr;
    private static AuthenticatedPrincipal tech;
    private static AuthenticatedPrincipal otherTech;
    private static AuthenticatedPrincipal requester;
    private static long locPoolId;
    private static long acqId;
    private static long typeId;
    private static long acqLineId;
    private static String tagPrefix;

    @BeforeAll
    static void init() throws Exception {
        String dbUrl = envOrProp("IAMS_IT_DB_URL", "iams.it.db.url",
                "jdbc:mysql://127.0.0.1:3306/iams_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8");
        String migUser = envOrProp("IAMS_IT_MIGRATION_USER", "iams.it.migration.user", "iams_migrator");
        String migPass = envOrProp("IAMS_IT_MIGRATION_PASSWORD", "iams.it.migration.password", null);
        String rtUser = envOrProp("IAMS_IT_RUNTIME_USER", "iams.it.runtime.user", "iams_runtime");
        String rtPass = envOrProp("IAMS_IT_RUNTIME_PASSWORD", "iams.it.runtime.password", null);
        if (migPass == null || rtPass == null) {
            throw new IllegalStateException("IAMS_IT_MIGRATION_PASSWORD and IAMS_IT_RUNTIME_PASSWORD required.");
        }

        MigrationRunner.migrate(dbUrl, migUser, migPass);
        ServerConfig cfg = ServerConfig.fromSources(
                java.util.Map.of(
                        "IAMS_DB_URL", dbUrl,
                        "IAMS_DB_USER", rtUser,
                        "IAMS_DB_PASSWORD", rtPass
                ),
                new java.util.Properties(),
                new java.util.Properties()
        );
        runtimeDb = DatabaseManager.initialize(cfg);
        services = ServerServices.createDefault(cfg, runtimeDb);

        tagPrefix = String.valueOf(System.currentTimeMillis() % 1_000_000);
        admin = findOrBootstrapAdmin(tagPrefix);
        var dept = services.departmentService().createDepartment(
                admin, new CreateDepartmentRequest("OPS-" + tagPrefix, "Ops Dept " + tagPrefix), reqId());
        locPoolId = services.locationService().createLocation(
                admin, new CreateLocationRequest(null, LocationType.STORAGE_AREA, "Ops-Pool-" + tagPrefix, "OP-" + tagPrefix, null), reqId()).locationId();

        mgr = createUser("opsmgr" + tagPrefix, "OPSP-MGR-" + tagPrefix, Set.of(OperationalRoleCode.ASSET_MANAGER),
                Set.of(), new InventoryScopeDto(InventoryScopeMode.INSTITUTION_WIDE, Set.of(), Set.of()));
        tech = createUser("opstech" + tagPrefix, "OPSP-TEC-" + tagPrefix, Set.of(OperationalRoleCode.TECHNICIAN), Set.of(), null);
        otherTech = createUser("opsot" + tagPrefix, "OPSP-OT-" + tagPrefix, Set.of(OperationalRoleCode.TECHNICIAN), Set.of(), null);
        requester = createUser("opsreq" + tagPrefix, "OPSP-REQ-" + tagPrefix, Set.of(OperationalRoleCode.REQUESTER), Set.of(dept.departmentId()), null);

        AssetCategoryDto cat = services.assetCategoryService().createCategory(
                mgr, new CreateAssetCategoryRequest("OCAT-" + tagPrefix, "Ops Cat " + tagPrefix, "IT cat"), reqId());
        AssetTypeDto type = services.assetTypeService().createAssetType(
                mgr, new CreateAssetTypeRequest(cat.categoryId(), "OTYP-" + tagPrefix, "Ops PC " + tagPrefix, "HP", "P-" + tagPrefix,
                        "PC", InventoryMode.INDIVIDUALLY_TRACKED, true, false), reqId());
        AcquisitionDetailDto acq = services.acquisitionService().createAcquisition(
                mgr, new CreateAcquisitionRequest(null, AcquisitionType.PURCHASE, LocalDate.now(),
                        "Ops Vendor", "Test", List.of(new CreateAcquisitionLineRequest(
                        type.assetTypeId(), new BigDecimal("40000.00"), "ETB", 5, 5, LocalDate.now(), "D1", null, null, null))), reqId());
        typeId = type.assetTypeId();
        acqId = acq.acquisitionId();
        acqLineId = acq.lines().get(0).acquisitionLineId();
    }

    @AfterAll
    static void tearDown() {
        if (runtimeDb != null) runtimeDb.close();
    }

    @Test
    void incidentsHoldsMaintenanceFiveStateAndControlledDisposalEndToEnd() {
        String tag = "OPS-AST-" + tagPrefix + "-1";
        long assetId = services.inventoryRegistrationService().registerIndividualAssets(
                mgr, new RegisterIndividualAssetsRequest(acqId, acqLineId, typeId,
                        List.of(new RegisterIndividualAssetItemRequest(tag, "SN-" + tag, locPoolId, AssetCondition.NEW))), reqId())
                .assets().get(0).assetId();

        // 1. Report incident -> Operational State remains IN_SERVICE
        var inc = services.operationsService().createIncident(requester,
                new OperationsContracts.CreateIncidentRequest(assetId, "MALFUNCTION", LocalDate.now(), locPoolId, "Won't boot", "REF-1"), reqId());
        assertEquals("OPEN", inc.status());
        assertEquals(OperationalState.IN_SERVICE, services.inventoryQueryService().getIndividualAsset(mgr, assetId, reqId()).operationalState());

        // 2. Place Reviewer Hold -> blocks active commitment & disposal
        inc = services.operationsService().actOnIncident(mgr, inc.incidentId(),
                new OperationsContracts.IncidentActionRequest(inc.version(), "PLACE_HOLD", "Hardware fault review"), reqId());
        assertTrue(inc.reviewerHoldPlaced());
        assertTrue(services.inventoryQueryService().getIndividualAsset(mgr, assetId, reqId()).reviewerHoldActive());
        ApiException holdBlock = assertThrows(ApiException.class, () ->
                services.operationsService().proposeDisposal(mgr,
                        new OperationsContracts.CreateDisposalRequest("INDIVIDUAL_ASSET", assetId, null, 1,
                                "BEYOND_REPAIR", "Write-off", null, "ETB", "Try while held"), reqId()));
        assertEquals(409, holdBlock.getHttpStatus());

        // 3. Create 5-state maintenance task -> SCHEDULED sets asset UNDER_MAINTENANCE
        var task = services.operationsService().createMaintenanceTask(mgr,
                new OperationsContracts.CreateMaintenanceTaskRequest(assetId, inc.incidentId(),
                        "Replace PSU", "Dead power supply", tech.userId(), LocalDate.now()), reqId());
        assertEquals("SCHEDULED", task.status());
        assertEquals(OperationalState.UNDER_MAINTENANCE,
                services.inventoryQueryService().getIndividualAsset(mgr, assetId, reqId()).operationalState());

        // Unassigned tech cannot start task (403)
        ApiException wrongTech = assertThrows(ApiException.class, () ->
                services.operationsService().actOnMaintenanceTask(otherTech, task.taskId(),
                        new OperationsContracts.MaintenanceActionRequest(task.version(), "START", null, null, null, null, null, null, null), reqId()));
        assertEquals(403, wrongTech.getHttpStatus());

        // Assigned tech starts -> manager completes as BEYOND_REPAIR (UNUSABLE, IN_SERVICE, hold cleared)
        var started = services.operationsService().actOnMaintenanceTask(tech, task.taskId(),
                new OperationsContracts.MaintenanceActionRequest(task.version(), "START", null, null, null, null, null, null, null), reqId());
        assertEquals("IN_PROGRESS", started.status());
        var done = services.operationsService().actOnMaintenanceTask(mgr, started.taskId(),
                new OperationsContracts.MaintenanceActionRequest(started.version(), "COMPLETE", null, null,
                        "Motherboard shorted", new BigDecimal("0.00"), "BEYOND_REPAIR", AssetCondition.UNUSABLE, null), reqId());
        assertEquals("COMPLETED", done.status());
        assertEquals(AssetCondition.UNUSABLE, services.inventoryQueryService().getIndividualAsset(mgr, assetId, reqId()).condition());

        // 4. Controlled Disposal: propose -> self-approve blocked (403) -> admin approve -> physical complete -> RETIRED
        var dsp = services.operationsService().proposeDisposal(mgr,
                new OperationsContracts.CreateDisposalRequest("INDIVIDUAL_ASSET", assetId, null, 1,
                        "BEYOND_REPAIR", "Certified E-Waste", new BigDecimal("500.00"), "ETB", "Beyond repair"), reqId());
        assertEquals("PROPOSED", dsp.status());
        var mgrWithAdminAttempt = new AuthenticatedPrincipal(
                0L, mgr.userId(), mgr.institutionalPersonId(), mgr.institutionalPersonIdCanonical(),
                mgr.username(), mgr.displayName(), 1L,
                Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                Set.of(AffiliationCode.EMPLOYEE), Set.of(), null,
                RolePermissionCatalog.capabilitiesForRoles(Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR)), 30);
        var proposedDsp = dsp;
        ApiException sodFail = assertThrows(ApiException.class, () ->
                services.operationsService().actOnDisposal(mgrWithAdminAttempt, proposedDsp.disposalId(),
                        new OperationsContracts.DisposalActionRequest(proposedDsp.version(), "APPROVE", "Self"), reqId()));
        assertEquals(403, sodFail.getHttpStatus());

        // H-01 hardening regression: unauthorized REQUESTER cannot cancel PROPOSED disposal
        ApiException unauthCancel = assertThrows(ApiException.class, () ->
                services.operationsService().actOnDisposal(requester, proposedDsp.disposalId(),
                        new OperationsContracts.DisposalActionRequest(proposedDsp.version(), "CANCEL", "Unauthorized cancel"), reqId()));
        assertEquals(403, unauthCancel.getHttpStatus());

        dsp = services.operationsService().actOnDisposal(admin, dsp.disposalId(),
                new OperationsContracts.DisposalActionRequest(dsp.version(), "APPROVE", "Approved by Admin"), reqId());
        assertEquals("APPROVED", dsp.status());
        // H-01 hardening regression: non-approver cannot cancel APPROVED disposal
        var approvedDsp = dsp;
        ApiException unauthCancelApproved = assertThrows(ApiException.class, () ->
                services.operationsService().actOnDisposal(requester, approvedDsp.disposalId(),
                        new OperationsContracts.DisposalActionRequest(approvedDsp.version(), "CANCEL", "Unauthorized"), reqId()));
        assertEquals(403, unauthCancelApproved.getHttpStatus());
        dsp = services.operationsService().actOnDisposal(mgr, dsp.disposalId(),
                new OperationsContracts.DisposalActionRequest(dsp.version(), "COMPLETE", "Handed to e-waste"), reqId());
        assertEquals("COMPLETED", dsp.status());
        assertEquals(OperationalState.RETIRED,
                services.inventoryQueryService().getIndividualAsset(mgr, assetId, reqId()).operationalState());
        // H-08 hardening regression: scoped user dashboard excludes unrelated assets/disposals
        var reqDash = services.reportingService().dashboardSummary(requester);
        assertEquals(0L, reqDash.pendingDisposals());
        assertEquals(0L, reqDash.openMaintenanceTasks());
    }

    @Test
    void maintenanceCompletionPreservesSeparateActiveIncidentHold() {
        String tag = "OPS-HOLD-" + tagPrefix + "-2";
        long assetId = services.inventoryRegistrationService().registerIndividualAssets(
                mgr, new RegisterIndividualAssetsRequest(acqId, acqLineId, typeId,
                        List.of(new RegisterIndividualAssetItemRequest(tag, "SN-" + tag, locPoolId, AssetCondition.NEW))), reqId())
                .assets().get(0).assetId();
        var inc1 = services.operationsService().createIncident(requester,
                new OperationsContracts.CreateIncidentRequest(assetId, "MALFUNCTION", LocalDate.now(), locPoolId, "Fault 1", null), reqId());
        inc1 = services.operationsService().actOnIncident(mgr, inc1.incidentId(),
                new OperationsContracts.IncidentActionRequest(inc1.version(), "PLACE_HOLD", "Hold 1"), reqId());
        var inc2 = services.operationsService().createIncident(requester,
                new OperationsContracts.CreateIncidentRequest(assetId, "DAMAGED_ASSET", LocalDate.now(), locPoolId, "Fault 2", null), reqId());
        services.operationsService().actOnIncident(mgr, inc2.incidentId(),
                new OperationsContracts.IncidentActionRequest(inc2.version(), "PLACE_HOLD", "Hold 2"), reqId());

        // Maintenance linked ONLY to inc1; completing it must preserve inc2's Reviewer Hold!
        var task = services.operationsService().createMaintenanceTask(mgr,
                new OperationsContracts.CreateMaintenanceTaskRequest(assetId, inc1.incidentId(),
                        "Fix fault 1", "Only fault 1", tech.userId(), LocalDate.now()), reqId());
        var started = services.operationsService().actOnMaintenanceTask(tech, task.taskId(),
                new OperationsContracts.MaintenanceActionRequest(task.version(), "START", null, null, null, null, null, null, null), reqId());
        services.operationsService().actOnMaintenanceTask(mgr, started.taskId(),
                new OperationsContracts.MaintenanceActionRequest(started.version(), "COMPLETE", null, null,
                        "Fixed fault 1", BigDecimal.ZERO, "REPAIRED", AssetCondition.GOOD, null), reqId());
        assertTrue(services.inventoryQueryService().getIndividualAsset(mgr, assetId, reqId()).reviewerHoldActive(),
                "Separate open incident hold must remain active after closing unrelated maintenance task.");
    }

    @Test
    void centralizedNotificationsAuditScopeAndCsvReports() {
        // Idempotent publish
        String key = "IT-NTF-" + UUID.randomUUID();
        services.transactionManager().executeInTransaction(conn -> {
            JdbcNotificationPublisher pub = new JdbcNotificationPublisher();
            var cmd = new NotificationPublisher.NotificationCommand(
                    key, List.of(requester.userId()), "TEST_EVENT", "PROVISION_REQUEST", 1L,
                    "Hello", "Test message", Instant.now());
            pub.publish(conn, cmd);
            pub.publish(conn, cmd); // Duplicate ignored by unique key
            return null;
        });
        NotificationListResponse inbox = services.notificationService().listMine(requester, true, 0, 20);
        assertTrue(inbox.items().stream().filter(n -> "TEST_EVENT".equals(n.eventType())).count() >= 1);
        long nid = inbox.items().get(0).notificationId();

        // Cross-user mark-read blocked (403)
        ApiException crossRead = assertThrows(ApiException.class, () ->
                services.notificationService().markRead(tech, nid));
        assertEquals(403, crossRead.getHttpStatus());
        services.notificationService().markRead(requester, nid);

        // Audit inspector scoping
        AuditLogListResponse adminLogs = services.auditLogQueryService().search(admin, null, null, null, null, null, null, null, 0, 20, reqId());
        assertFalse(adminLogs.items().isEmpty());
        ApiException reqAuditDenied = assertThrows(ApiException.class, () ->
                services.auditLogQueryService().search(requester, null, null, null, null, null, null, null, 0, 20, reqId()));
        assertEquals(403, reqAuditDenied.getHttpStatus());

        // Reporting dashboard & CSV exports
        var dash = services.reportingService().dashboardSummary(admin);
        assertTrue(dash.totalIndividualAssets() >= 1);
        String invCsv = services.reportingService().exportCsvReport(admin, "inventory", null);
        assertTrue(invCsv.startsWith("asset_tag,"));
        ApiException reqAcqCsv = assertThrows(ApiException.class, () ->
                services.reportingService().exportCsvReport(requester, "acquisitions", null));
        assertEquals(403, reqAcqCsv.getHttpStatus());
    }

    private static AuthenticatedPrincipal findOrBootstrapAdmin(String tag) throws Exception {
        if (services.bootstrapService().isBootstrapAvailable()) {
            String tok = services.bootstrapService().issueChallenge().rawChallenge();
            UserSummaryDto u = services.bootstrapService().bootstrapInitialAdmin(
                    new et.edu.dbu.iams.contracts.BootstrapAdminRequest(
                            "OPS-ADM-" + tag, "opsadm" + tag, "opsadm" + tag + "@dbu.edu.et",
                            "Ops Admin", "StrongPass!2026"), tok, true, reqId());
            return new AuthenticatedPrincipal(
                    0L, u.userId(), u.institutionalPersonId(), u.institutionalPersonId().toUpperCase(),
                    u.username(), u.displayName(), 1L,
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                    Set.of(AffiliationCode.EMPLOYEE), Set.of(), null,
                    RolePermissionCatalog.capabilitiesForRoles(Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR)), 30);
        }
        try (Connection c = runtimeDb.getDataSource().getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT u.user_id, u.institutional_person_id_canonical, u.username, u.display_name "
                             + "FROM user_account u JOIN user_role_assignment ura ON ura.user_id=u.user_id AND ura.revoked_at_utc IS NULL "
                             + "JOIN operational_role r ON r.role_id=ura.role_id AND r.role_code='INSTITUTIONAL_ADMINISTRATOR' "
                             + "WHERE u.account_status='ACTIVE' LIMIT 1");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return new AuthenticatedPrincipal(
                    0L, rs.getLong(1), rs.getString(2), rs.getString(2),
                    rs.getString(3), rs.getString(4), 1L,
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                    Set.of(AffiliationCode.EMPLOYEE), Set.of(), null,
                    RolePermissionCatalog.capabilitiesForRoles(Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR)), 30);
        }
    }

    private static AuthenticatedPrincipal createUser(
            String username, String personId, Set<OperationalRoleCode> roles, Set<Long> depts, InventoryScopeDto scope
    ) {
        UserSummaryDto u = services.userAccountService().createUser(
                admin, new CreateUserRequest(personId, username, username + "@dbu.edu.et",
                        "User " + username, "StrongPass!2026", Set.of(AffiliationCode.EMPLOYEE), roles, depts, scope), reqId());
        return new AuthenticatedPrincipal(
                0L, u.userId(), u.institutionalPersonId(), u.institutionalPersonId().toUpperCase(),
                u.username(), u.displayName(), 1L,
                roles, Set.of(AffiliationCode.EMPLOYEE), depts, scope,
                RolePermissionCatalog.capabilitiesForRoles(roles), 30);
    }

    private static String reqId() { return "m09it-" + UUID.randomUUID(); }
    private static String envOrProp(String env, String prop, String fb) {
        String v = System.getProperty(prop);
        if (v != null && !v.isBlank()) return v;
        v = System.getenv(env);
        return (v != null && !v.isBlank()) ? v : fb;
    }
}
