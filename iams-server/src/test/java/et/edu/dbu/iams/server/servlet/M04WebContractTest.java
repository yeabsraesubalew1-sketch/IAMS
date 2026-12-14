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
import et.edu.dbu.iams.server.servlet.inventory.InventoryAssetsServlet;
import et.edu.dbu.iams.server.servlet.inventory.StockBucketsServlet;
import et.edu.dbu.iams.server.servlet.inventory.StockReceiptsServlet;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

class M04WebContractTest {

    @Test
    void authenticationFilterRejectsUnauthenticatedRequestsToAllM04Endpoints() throws Exception {
        List<AuditEvent> audits = new ArrayList<>();
        ServletContext ctx = stubServicesContext(audits);
        AuthenticationFilter filter = new AuthenticationFilter();

        for (String path : List.of(
                "/iams-server/api/v1/inventory/assets",
                "/iams-server/api/v1/inventory/stock-buckets",
                "/iams-server/api/v1/inventory/stock-receipts"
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
        assertEquals(3, audits.size());
    }

    @Test
    void validatesRequestsRejectsDerivedAvailabilityAndEnforcesMethodsAndScopeBeforeDb() throws Exception {
        List<AuditEvent> audits = new ArrayList<>();
        ServletContext ctx = stubServicesContext(audits);

        AuthenticatedPrincipal requester = new AuthenticatedPrincipal(
                9L, 55L, "DBU-REQ-55", "dbu-req-55", "requester1", "Requester One", 1L,
                Set.of(OperationalRoleCode.REQUESTER), Set.of(), Set.of(10L),
                null, Set.of(CapabilityCode.ASSET_CATALOGUE_READ), 30
        );
        AuthenticatedPrincipal deptRestrictedMgr = new AuthenticatedPrincipal(
                2L, 20L, "DBU-MGR-20", "dbu-mgr-20", "mgr1", "Dept Restricted Mgr", 1L,
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.RESTRICTED, Set.of(10L), Set.of()),
                Set.of(CapabilityCode.ASSET_CATALOGUE_MANAGE, CapabilityCode.ALLOCATION_READ), 30
        );
        AuthenticatedPrincipal wideMgr = new AuthenticatedPrincipal(
                3L, 30L, "DBU-MGR-30", "dbu-mgr-30", "wide1", "Wide Mgr", 1L,
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(), Set.of(),
                new InventoryScopeDto(InventoryScopeMode.INSTITUTION_WIDE, Set.of(), Set.of()),
                Set.of(CapabilityCode.ASSET_CATALOGUE_MANAGE, CapabilityCode.ALLOCATION_READ), 30
        );

        InventoryAssetsServlet assetsServlet = new InventoryAssetsServlet();
        StockBucketsServlet bucketsServlet = new StockBucketsServlet();
        StockReceiptsServlet receiptsServlet = new StockReceiptsServlet();

        // Requester lacks ASSET_CATALOGUE_MANAGE -> 403
        assertStatus(assetsServlet, ctx, requester, "POST", "/iams-server/api/v1/inventory/assets",
                "{\"acquisitionId\":1,\"acquisitionLineId\":1,\"assetTypeId\":1,\"items\":[{\"assetTag\":\"AST-1\",\"locationId\":1}]}",
                403, ApiErrorCodes.FORBIDDEN);
        assertStatus(receiptsServlet, ctx, requester, "POST", "/iams-server/api/v1/inventory/stock-receipts",
                "{\"acquisitionId\":1,\"acquisitionLineId\":1,\"assetTypeId\":1,\"locationId\":1,\"quantityDelta\":5}",
                403, ApiErrorCodes.FORBIDDEN);
        assertTrue(audits.stream().anyMatch(e -> e.category() == AuditCategory.AUTHORIZATION_DENIAL));

        // Department-only Asset Manager cannot query centralPoolOnly=true -> 403
        assertStatus(assetsServlet, ctx, deptRestrictedMgr, "GET",
                "/iams-server/api/v1/inventory/assets?centralPoolOnly=true",
                null, 403, ApiErrorCodes.FORBIDDEN);
        assertStatus(bucketsServlet, ctx, deptRestrictedMgr, "GET",
                "/iams-server/api/v1/inventory/stock-buckets?centralPoolOnly=true",
                null, 403, ApiErrorCodes.FORBIDDEN);

        // DerivedAvailability overwrite -> 400 VALIDATION_ERROR
        assertStatus(assetsServlet, ctx, wideMgr, "POST", "/iams-server/api/v1/inventory/assets",
                """
                {
                  "acquisitionId": 1,
                  "acquisitionLineId": 1,
                  "assetTypeId": 1,
                  "items": [
                    {
                      "assetTag": "AST-001",
                      "locationId": 1,
                      "derivedAvailability": { "allocationEligibility": "AVAILABLE" }
                    }
                  ]
                }
                """,
                400, ApiErrorCodes.VALIDATION_ERROR);

        // Intra-batch canonical duplicate tag (case-insensitive / trimmed) -> 409 CONFLICT
        assertStatus(assetsServlet, ctx, wideMgr, "POST", "/iams-server/api/v1/inventory/assets",
                """
                {
                  "acquisitionId": 1,
                  "acquisitionLineId": 1,
                  "assetTypeId": 1,
                  "items": [
                    { "assetTag": "AST-001", "locationId": 1 },
                    { "assetTag": " ast-001 ", "locationId": 2 }
                  ]
                }
                """,
                409, ApiErrorCodes.CONFLICT);

        // Invalid tag / pagination / receipt delta -> 400 VALIDATION_ERROR
        assertStatus(assetsServlet, ctx, wideMgr, "POST", "/iams-server/api/v1/inventory/assets",
                """
                {
                  "acquisitionId": 1,
                  "acquisitionLineId": 1,
                  "assetTypeId": 1,
                  "items": [ { "assetTag": "BAD TAG!", "locationId": 1 } ]
                }
                """,
                400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(assetsServlet, ctx, wideMgr, "GET", "/iams-server/api/v1/inventory/assets?page=-1",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(assetsServlet, ctx, wideMgr, "GET", "/iams-server/api/v1/inventory/assets?size=101",
                null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(receiptsServlet, ctx, wideMgr, "POST", "/iams-server/api/v1/inventory/stock-receipts",
                "{\"acquisitionId\":1,\"acquisitionLineId\":1,\"assetTypeId\":1,\"locationId\":1,\"quantityDelta\":0}",
                400, ApiErrorCodes.VALIDATION_ERROR);

        // Unsupported HTTP methods -> 405 METHOD_NOT_ALLOWED
        assertStatus(assetsServlet, ctx, wideMgr, "DELETE", "/iams-server/api/v1/inventory/assets/1",
                null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(bucketsServlet, ctx, wideMgr, "POST", "/iams-server/api/v1/inventory/stock-buckets",
                "{}", 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(receiptsServlet, ctx, wideMgr, "GET", "/iams-server/api/v1/inventory/stock-receipts",
                null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
    }

    private static void assertStatus(
            HttpServlet servlet,
            ServletContext ctx,
            AuthenticatedPrincipal principal,
            String method,
            String pathWithQuery,
            String body,
            int expectedStatus,
            String expectedErrorCode
    ) throws Exception {
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "/iams-server", method, pathWithQuery, body, false, "127.0.0.1", "localhost", Map.of(), ctx);
        req.setAttribute(AuthenticationFilter.PRINCIPAL_ATTR, principal);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();
        new RequestCorrelationFilter().doFilter(req, res.response(), servlet::service);
        assertEquals(expectedStatus, res.status(), "Unexpected status for " + method + " " + pathWithQuery + ": " + res.body());
        if (expectedErrorCode != null) {
            ApiErrorResponse err = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
            assertEquals(expectedErrorCode, err.error().code());
        }
    }

    private static ServletContext stubServicesContext(List<AuditEvent> auditEvents) {
        ServletContext ctx = ServletTestHarness.stubServletContext();
        ServerConfig config = ServerConfig.fromSources(Map.of(), new Properties(), new Properties());
        ServerServices services = buildDummyServices(config, auditEvents);
        ctx.setAttribute(AppBootstrapListener.CONFIG_ATTR, config);
        ctx.setAttribute(AppBootstrapListener.SERVICES_ATTR, services);
        return ctx;
    }

    private static ServerServices buildDummyServices(ServerConfig config, List<AuditEvent> auditEvents) {
        DataSource noOpDataSource = (DataSource) Proxy.newProxyInstance(
                M04WebContractTest.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    if ("getConnection".equals(method.getName())) {
                        return Proxy.newProxyInstance(
                                M04WebContractTest.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cp, cm, ca) -> switch (cm.getName()) {
                                    case "getAutoCommit" -> false;
                                    case "isClosed" -> false;
                                    case "setAutoCommit", "commit", "rollback", "close" -> null;
                                    default -> throw new UnsupportedOperationException("DB call in contract test: " + cm.getName());
                                }
                        );
                    }
                    throw new UnsupportedOperationException("DataSource method: " + method.getName());
                }
        );

        TransactionManager txManager = new TransactionManager(noOpDataSource);
        AuditWriter auditWriter = (conn, event) -> auditEvents.add(event);
        AuthorizationDenialRecorder denialRecorder = new AuthorizationDenialRecorder(txManager, auditWriter);
        AuthorizationService authService = new AuthorizationService(denialRecorder);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-14T01:00:00Z"), config.institutionalTimezone());

        SessionRepository sessionRepo = new SessionRepository();
        SystemPolicyRepository policyRepo = new SystemPolicyRepository();
        UserRoleRepository roleRepo = new UserRoleRepository();
        UserAffiliationRepository affRepo = new UserAffiliationRepository();
        UserMembershipRepository memRepo = new UserMembershipRepository();
        UserInventoryScopeRepository scopeRepo = new UserInventoryScopeRepository();
        UserAccountRepository accountRepo = new UserAccountRepository();
        UserCredentialRepository credRepo = new UserCredentialRepository();

        SessionService sessionService = new SessionService(
                txManager, sessionRepo, policyRepo, roleRepo, affRepo, memRepo, scopeRepo,
                auditWriter, authService, new SessionTokenGenerator(), fixedClock
        );
        AuthenticationService authnService = new AuthenticationService(
                txManager, accountRepo, credRepo, sessionRepo, sessionService,
                new PasswordHasher(), new PasswordPolicyValidator(12),
                new LoginThrottle(5, java.time.Duration.ofMinutes(15), fixedClock),
                auditWriter, denialRecorder, fixedClock
        );
        BootstrapService bootstrapService = new BootstrapService(
                txManager, new BootstrapRepository(), accountRepo, credRepo, affRepo, roleRepo,
                new PasswordHasher(), new PasswordPolicyValidator(12), new SessionTokenGenerator(),
                auditWriter, denialRecorder, fixedClock
        );
        UserAccountService userService = new UserAccountService(
                txManager, accountRepo, credRepo, affRepo, roleRepo, memRepo, scopeRepo,
                new JdbcDepartmentDirectory(), new JdbcAssetCategoryDirectory(),
                new FailClosedActiveCustodyQuery(), new PasswordHasher(), new PasswordPolicyValidator(12),
                authService, auditWriter, fixedClock
        );
        AccountLifecycleService lifecycleService = new AccountLifecycleService(
                txManager, accountRepo, credRepo, affRepo, roleRepo, memRepo, userService,
                new JdbcDepartmentDirectory(), new FailClosedActiveCustodyQuery(),
                new FailClosedOpenWorkflowAssignmentGateway(), new FailClosedEscalationQueueGateway(),
                sessionService, new PasswordHasher(), new PasswordPolicyValidator(12),
                authService, auditWriter, fixedClock
        );
        return new ServerServices(
                txManager, auditWriter, denialRecorder, authService,
                sessionService, authnService, bootstrapService, policyRepo, userService, lifecycleService
        );
    }
}
