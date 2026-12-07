package et.edu.dbu.iams.server.servlet;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.TransportHeaders;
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
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import et.edu.dbu.iams.server.integration.FailClosedActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.FailClosedAssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.json.JsonCodec;
import et.edu.dbu.iams.server.servlet.auth.BootstrapServlet;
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
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class M01WebContractTest {

    @Test
    void bootstrapRejectsNonLoopbackSocketOriginEvenWithSpoofedForwardedHeaders() throws Exception {
        List<AuditEvent> audits = new ArrayList<>();
        ServletContext ctx = stubServicesContext(audits);

        BootstrapServlet servlet = new BootstrapServlet();
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "/iams-server",
                "GET",
                "/iams-server/api/v1/bootstrap/status",
                null,
                true,
                "192.168.10.50",
                "localhost",
                Map.of("X-Forwarded-For", "127.0.0.1"),
                ctx
        );
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();
        new RequestCorrelationFilter().doFilter(req, res.response(), servlet::service);

        assertEquals(403, res.status());
        ApiErrorResponse err = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.FORBIDDEN, err.error().code());
        assertEquals(1, audits.size());
        assertEquals("BOOTSTRAP_DENIED", audits.get(0).actionType());
    }

    @Test
    void authenticationFilterRejectsMissingSessionAndAuditsAuthenticationDenied() throws Exception {
        List<AuditEvent> audits = new ArrayList<>();
        ServletContext ctx = stubServicesContext(audits);

        AuthenticationFilter filter = new AuthenticationFilter();
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "/iams-server",
                "GET",
                "/iams-server/api/v1/users",
                null,
                false,
                "127.0.0.1",
                "localhost",
                Map.of(),
                ctx
        );
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();

        new RequestCorrelationFilter().doFilter(req, res.response(),
                (r, s) -> filter.doFilter(r, s, (rq, rs) -> {
                    throw new AssertionError("Protected chain must not run without session");
                }));

        assertEquals(401, res.status());
        ApiErrorResponse err = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.UNAUTHORIZED, err.error().code());
        assertNotNull(res.header(TransportHeaders.REQUEST_ID));
        assertEquals(1, audits.size());
        assertEquals("AUTHENTICATION_DENIED", audits.get(0).actionType());
    }

    @Test
    void baseApiServletRoutesPatchAndReturns405WhenUnsupported() throws Exception {
        BaseApiServlet servlet = new BaseApiServlet() {};
        ServletContext ctx = ServletTestHarness.stubServletContext();
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "", "PATCH", "/api/v1/health/live", "{}", false, "127.0.0.1", "localhost", Map.of(), ctx);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();

        new RequestCorrelationFilter().doFilter(req, res.response(), servlet::service);

        assertEquals(405, res.status());
        ApiErrorResponse err = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
        assertEquals(ApiErrorCodes.METHOD_NOT_ALLOWED, err.error().code());
    }

    private static ServletContext stubServicesContext(List<AuditEvent> recordedAudits) {
        DataSource noopDs = (DataSource) Proxy.newProxyInstance(
                M01WebContractTest.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> "getConnection".equals(method.getName())
                        ? Proxy.newProxyInstance(
                        M01WebContractTest.class.getClassLoader(),
                        new Class<?>[]{Connection.class},
                        (p, m, a) -> switch (m.getName()) {
                            case "getAutoCommit" -> true;
                            case "isClosed" -> false;
                            default -> null;
                        })
                        : null
        );

        TransactionManager tx = new TransactionManager(noopDs);
        AuditWriter writer = (connection, event) -> recordedAudits.add(event);
        AuthorizationDenialRecorder denialRecorder = new AuthorizationDenialRecorder(tx, writer);
        AuthorizationService authz = new AuthorizationService(denialRecorder);
        ServerConfig cfg = ServerConfig.fromSources(Map.of(), new Properties(), new Properties());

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
                writer, authz, tokGen, Clock.systemUTC()
        );
        AuthenticationService authService = new AuthenticationService(
                tx, accRepo, credRepo, sessRepo, sessService, hasher, pwdValidator,
                new LoginThrottle(), writer, denialRecorder, Clock.systemUTC()
        );
        BootstrapService bsService = new BootstrapService(
                tx, new BootstrapRepository(), accRepo, credRepo, affRepo, roleRepo,
                hasher, pwdValidator, tokGen, writer, denialRecorder, Clock.systemUTC()
        );
        UserAccountService userService = new UserAccountService(
                tx, accRepo, credRepo, affRepo, roleRepo, memRepo, scopeRepo,
                new JdbcDepartmentDirectory(), new FailClosedAssetCategoryDirectory(),
                new FailClosedActiveCustodyQuery(), hasher, pwdValidator, authz, writer, Clock.systemUTC()
        );
        AccountLifecycleService lifecycleService = new AccountLifecycleService(
                tx, accRepo, credRepo, affRepo, roleRepo, memRepo, userService,
                new JdbcDepartmentDirectory(), new FailClosedActiveCustodyQuery(),
                new FailClosedOpenWorkflowAssignmentGateway(), new FailClosedEscalationQueueGateway(),
                sessService, hasher, pwdValidator, authz, writer, Clock.systemUTC()
        );

        ServerServices services = new ServerServices(
                tx, writer, denialRecorder, authz, sessService, authService, bsService,
                policyRepo, userService, lifecycleService
        );

        ServletContext ctx = ServletTestHarness.stubServletContext();
        ctx.setAttribute(AppBootstrapListener.CONFIG_ATTR, cfg);
        ctx.setAttribute(AppBootstrapListener.SERVICES_ATTR, services);
        return ctx;
    }
}
