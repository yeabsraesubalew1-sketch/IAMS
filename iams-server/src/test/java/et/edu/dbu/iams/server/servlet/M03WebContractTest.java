package et.edu.dbu.iams.server.servlet;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.auth.AuthenticationService;
import et.edu.dbu.iams.server.auth.BootstrapRepository;
import et.edu.dbu.iams.server.auth.BootstrapService;
import et.edu.dbu.iams.server.auth.LoginThrottle;
import et.edu.dbu.iams.server.auth.PasswordHasher;
import et.edu.dbu.iams.server.auth.PasswordPolicyValidator;
import et.edu.dbu.iams.server.auth.SessionRepository;
import et.edu.dbu.iams.server.auth.SessionService;
import et.edu.dbu.iams.server.auth.SessionTokenGenerator;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.authorization.AuthorizationDenialRecorder;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import et.edu.dbu.iams.server.integration.DefaultAssetTypeInventoryReferenceQuery;
import et.edu.dbu.iams.server.integration.FailClosedActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.FailClosedProvisionRequestLineDirectory;
import et.edu.dbu.iams.server.integration.JdbcAssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.json.JsonCodec;
import et.edu.dbu.iams.server.servlet.acquisition.AcquisitionCorrectionsServlet;
import et.edu.dbu.iams.server.servlet.acquisition.AcquisitionsServlet;
import et.edu.dbu.iams.server.servlet.catalogue.AssetTypesServlet;
import et.edu.dbu.iams.server.servlet.catalogue.CategoriesServlet;
import et.edu.dbu.iams.server.user.AccountLifecycleService;
import et.edu.dbu.iams.server.user.SystemPolicyRepository;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserAccountService;
import et.edu.dbu.iams.server.user.UserAffiliationRepository;
import et.edu.dbu.iams.server.user.UserCredentialRepository;
import et.edu.dbu.iams.server.user.UserInventoryScopeRepository;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class M03WebContractTest {

    @Test
    void authenticationFilterRejectsUnauthenticatedRequestsToAllM03Endpoints() throws Exception {
        List<AuditEvent> audits = new ArrayList<>();
        ServletContext ctx = stubServicesContext(audits);
        AuthenticationFilter filter = new AuthenticationFilter();

        for (String path : List.of(
                "/iams-server/api/v1/catalogue/categories",
                "/iams-server/api/v1/catalogue/types",
                "/iams-server/api/v1/acquisitions",
                "/iams-server/api/v1/acquisition-corrections"
        )) {
            HttpServletRequest req = ServletTestHarness.stubRequest(
                    "/iams-server", "GET", path, null, false, "127.0.0.1", "localhost", Map.of(), ctx);
            ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();

            new RequestCorrelationFilter().doFilter(req, res.response(),
                    (r, s) -> filter.doFilter(r, s, (rq, rs) -> {
                        throw new AssertionError("Protected servlet must not execute without session");
                    }));

            assertEquals(401, res.status());
            ApiErrorResponse err = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
            assertEquals(ApiErrorCodes.UNAUTHORIZED, err.error().code());
        }
        assertEquals(4, audits.size());
    }

    @Test
    void enforcesRbacRestrictedCategoryCreationAndCostApprovalPermissionBeforeDb() throws Exception {
        List<AuditEvent> audits = new ArrayList<>();
        ServletContext ctx = stubServicesContext(audits);

        AuthenticatedPrincipal requester = new AuthenticatedPrincipal(
                9L, 55L, "DBU-REQ-55", "dbu-req-55", "requester1", "Requester One", 1L,
                Set.of(OperationalRoleCode.REQUESTER), Set.of(), Set.of(10L),
                null, Set.of(CapabilityCode.ASSET_CATALOGUE_READ), 30
        );
        AuthenticatedPrincipal restrictedMgr = new AuthenticatedPrincipal(
                2L, 20L, "DBU-MGR-20", "dbu-mgr-20", "mgr1", "Restricted Mgr", 1L,
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), Set.of(10L),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(), Set.of(1L)),
                Set.of(CapabilityCode.ASSET_CATALOGUE_READ, CapabilityCode.ASSET_CATALOGUE_MANAGE),
                30
        );

        CategoriesServlet categoriesServlet = new CategoriesServlet();
        AssetTypesServlet typesServlet = new AssetTypesServlet();
        AcquisitionsServlet acqServlet = new AcquisitionsServlet();
        AcquisitionCorrectionsServlet corrServlet = new AcquisitionCorrectionsServlet();

        // Requester denied all M03 mutations
        assertStatus(categoriesServlet, ctx, requester, "POST", "/iams-server/api/v1/catalogue/categories",
                "{\"name\":\"Computing\"}", 403, ApiErrorCodes.FORBIDDEN);
        assertStatus(typesServlet, ctx, requester, "POST", "/iams-server/api/v1/catalogue/types",
                "{\"categoryId\":1,\"name\":\"Laptop\",\"inventoryMode\":\"INDIVIDUALLY_TRACKED\"}",
                403, ApiErrorCodes.FORBIDDEN);
        assertStatus(acqServlet, ctx, requester, "POST", "/iams-server/api/v1/acquisitions",
                "{}", 403, ApiErrorCodes.FORBIDDEN);

        // OD-M03-06: Restricted Asset Manager cannot create top-level categories
        assertStatus(categoriesServlet, ctx, restrictedMgr, "POST", "/iams-server/api/v1/catalogue/categories",
                "{\"name\":\"New Category\"}", 403, ApiErrorCodes.FORBIDDEN);

        // OD-M03-07: Asset Manager cannot approve or reject cost corrections
        assertStatus(corrServlet, ctx, restrictedMgr, "POST", "/iams-server/api/v1/acquisition-corrections/1/approve",
                "{}", 403, ApiErrorCodes.FORBIDDEN);
        assertStatus(corrServlet, ctx, restrictedMgr, "POST", "/iams-server/api/v1/acquisition-corrections/1/reject",
                "{\"reason\":\"No\"}", 403, ApiErrorCodes.FORBIDDEN);

        assertEquals(6, audits.size());
        for (AuditEvent event : audits) {
            assertEquals(AuditCategory.AUTHORIZATION_DENIAL, event.category());
            assertEquals("AUTHORIZATION_DENIED", event.actionType());
        }
    }

    @Test
    void rejectsHardDeleteUnsupportedMethodsInvalidFiltersAndQuantityFlags() throws Exception {
        List<AuditEvent> audits = new ArrayList<>();
        ServletContext ctx = stubServicesContext(audits);
        AuthenticatedPrincipal manager = new AuthenticatedPrincipal(
                2L, 2L, "DBU-MGR-2", "dbu-mgr-2", "mgr", "Asset Manager", 1L,
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), Set.of(),
                InventoryScopeDto.institutionWide(),
                Set.of(CapabilityCode.ASSET_CATALOGUE_READ, CapabilityCode.ASSET_CATALOGUE_MANAGE),
                30
        );

        CategoriesServlet categoriesServlet = new CategoriesServlet();
        AssetTypesServlet typesServlet = new AssetTypesServlet();
        AcquisitionsServlet acqServlet = new AcquisitionsServlet();
        AcquisitionCorrectionsServlet corrServlet = new AcquisitionCorrectionsServlet();

        // DELETE and PUT return 405 Method Not Allowed
        assertStatus(categoriesServlet, ctx, manager, "DELETE", "/iams-server/api/v1/catalogue/categories/1",
                null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(typesServlet, ctx, manager, "DELETE", "/iams-server/api/v1/catalogue/types/1",
                null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(acqServlet, ctx, manager, "DELETE", "/iams-server/api/v1/acquisitions/1",
                null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(acqServlet, ctx, manager, "PUT", "/iams-server/api/v1/acquisitions/1/lines/1",
                "{}", 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(corrServlet, ctx, manager, "DELETE", "/iams-server/api/v1/acquisition-corrections/1",
                null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);

        // OD-M03-03: QUANTITY_TRACKED with borrowEligible=true or mandatoryCustodian=true -> 400
        assertStatus(typesServlet, ctx, manager, "POST", "/iams-server/api/v1/catalogue/types",
                """
                {"categoryId":1,"name":"Markers","inventoryMode":"QUANTITY_TRACKED","borrowEligible":true,"mandatoryCustodian":false}
                """,
                400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(typesServlet, ctx, manager, "POST", "/iams-server/api/v1/catalogue/types",
                """
                {"categoryId":1,"name":"Markers","inventoryMode":"QUANTITY_TRACKED","borrowEligible":false,"mandatoryCustodian":true}
                """,
                400, ApiErrorCodes.VALIDATION_ERROR);

        // Unknown query enum -> 400
        assertStatus(typesServlet, ctx, manager, "GET", "/iams-server/api/v1/catalogue/types?inventoryMode=BOGUS",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(acqServlet, ctx, manager, "GET", "/iams-server/api/v1/acquisitions?fromDate=not-a-date",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(corrServlet, ctx, manager, "GET", "/iams-server/api/v1/acquisition-corrections?status=BAD",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
    }

    private static void assertStatus(
            HttpServlet servlet,
            ServletContext ctx,
            AuthenticatedPrincipal actor,
            String method,
            String uri,
            String body,
            int expectedStatus,
            String expectedCode
    ) throws Exception {
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "/iams-server", method, uri, body, true, "127.0.0.1", "localhost", Map.of(), ctx);
        req.setAttribute(AuthenticationFilter.PRINCIPAL_ATTR, actor);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();
        new RequestCorrelationFilter().doFilter(req, res.response(), servlet::service);
        assertEquals(expectedStatus, res.status(), "Unexpected status for " + method + " " + uri + ": " + res.body());
        ApiErrorResponse err = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
        assertEquals(expectedCode, err.error().code());
    }

    private static ServletContext stubServicesContext(List<AuditEvent> recordedAudits) {
        DataSource noopDs = (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    if ("getConnection".equals(method.getName())) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cp, cm, ca) -> switch (cm.getName()) {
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
        AuditWriter writer = (connection, event) -> recordedAudits.add(event);
        AuthorizationDenialRecorder denialRecorder = new AuthorizationDenialRecorder(tx, writer);
        AuthorizationService authz = new AuthorizationService(denialRecorder);
        ServerConfig cfg = ServerConfig.fromSources(Map.of(), new Properties(), new Properties());
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-09T12:00:00Z"), cfg.institutionalTimezone());

        ServerServices services = createServicesWithNoopDb(cfg, tx, writer, denialRecorder, authz, fixedClock);
        ServletContext ctx = ServletTestHarness.stubServletContext();
        ctx.setAttribute(AppBootstrapListener.CONFIG_ATTR, cfg);
        ctx.setAttribute(AppBootstrapListener.SERVICES_ATTR, services);
        return ctx;
    }

    private static ServerServices createServicesWithNoopDb(
            ServerConfig cfg,
            TransactionManager tx,
            AuditWriter writer,
            AuthorizationDenialRecorder denialRecorder,
            AuthorizationService authz,
            Clock fixedClock
    ) {
        UserAccountRepository accRepo = new UserAccountRepository();
        UserCredentialRepository credRepo = new UserCredentialRepository();
        UserAffiliationRepository affRepo = new UserAffiliationRepository();
        UserRoleRepository roleRepo = new UserRoleRepository();
        UserMembershipRepository memRepo = new UserMembershipRepository();
        UserInventoryScopeRepository scopeRepo = new UserInventoryScopeRepository();
        SessionRepository sessRepo = new SessionRepository();
        SystemPolicyRepository policyRepo = new SystemPolicyRepository();
        PasswordHasher hasher = new PasswordHasher();
        PasswordPolicyValidator pwdValidator = new PasswordPolicyValidator(12);
        SessionTokenGenerator tokGen = new SessionTokenGenerator();

        SessionService sessService = new SessionService(
                tx, sessRepo, policyRepo, roleRepo, affRepo, memRepo, scopeRepo,
                writer, authz, tokGen, fixedClock
        );
        AuthenticationService authService = new AuthenticationService(
                tx, accRepo, credRepo, sessRepo, sessService, hasher, pwdValidator,
                new LoginThrottle(), writer, denialRecorder, fixedClock
        );
        BootstrapService bsService = new BootstrapService(
                tx, new BootstrapRepository(), accRepo, credRepo, affRepo, roleRepo,
                hasher, pwdValidator, tokGen, writer, denialRecorder, fixedClock
        );
        UserAccountService userService = new UserAccountService(
                tx, accRepo, credRepo, affRepo, roleRepo, memRepo, scopeRepo,
                new JdbcDepartmentDirectory(), new JdbcAssetCategoryDirectory(),
                new FailClosedActiveCustodyQuery(), hasher, pwdValidator, authz, writer, fixedClock
        );
        AccountLifecycleService lifecycleService = new AccountLifecycleService(
                tx, accRepo, credRepo, affRepo, roleRepo, memRepo, userService,
                new JdbcDepartmentDirectory(), new FailClosedActiveCustodyQuery(),
                new FailClosedOpenWorkflowAssignmentGateway(), new FailClosedEscalationQueueGateway(),
                sessService, hasher, pwdValidator, authz, writer, fixedClock
        );

        var deptService = new et.edu.dbu.iams.server.organization.DepartmentService(
                tx, new et.edu.dbu.iams.server.organization.DepartmentRepository(), authz, writer, fixedClock);
        var locService = new et.edu.dbu.iams.server.organization.LocationService(
                tx, new et.edu.dbu.iams.server.organization.LocationRepository(), authz, writer, fixedClock);
        var catRepo = new et.edu.dbu.iams.server.catalogue.AssetCategoryRepository();
        var typeRepo = new et.edu.dbu.iams.server.catalogue.AssetTypeRepository();
        var catService = new et.edu.dbu.iams.server.catalogue.AssetCategoryService(
                tx, catRepo, authz, writer, fixedClock);
        var typeService = new et.edu.dbu.iams.server.catalogue.AssetTypeService(
                tx, catRepo, typeRepo, new DefaultAssetTypeInventoryReferenceQuery(), authz, writer, fixedClock);
        var acqRepo = new et.edu.dbu.iams.server.acquisition.AcquisitionRepository();
        var corrRepo = new et.edu.dbu.iams.server.acquisition.CorrectionNoteRepository();
        var acqService = new et.edu.dbu.iams.server.acquisition.AcquisitionService(
                tx, typeRepo, acqRepo, corrRepo, new FailClosedProvisionRequestLineDirectory(),
                authz, writer, fixedClock, cfg.institutionalTimezone());
        var regGateway = new et.edu.dbu.iams.server.acquisition.JdbcAcquisitionRegistrationGateway(
                typeRepo, acqRepo, writer, fixedClock);
        var corrService = new et.edu.dbu.iams.server.acquisition.CorrectionAdjustmentService(
                tx, typeRepo, acqRepo, corrRepo, authz, writer, fixedClock, cfg.institutionalTimezone());

        return new ServerServices(
                tx, writer, denialRecorder, authz, sessService, authService, bsService,
                policyRepo, userService, lifecycleService, deptService, locService,
                catService, typeService, acqService, regGateway, corrService
        );
    }
}
