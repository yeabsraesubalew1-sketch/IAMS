package et.edu.dbu.iams.server.servlet;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApiErrorResponse;
import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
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
import et.edu.dbu.iams.server.integration.FailClosedActiveCustodyQuery;
import et.edu.dbu.iams.server.integration.FailClosedAssetCategoryDirectory;
import et.edu.dbu.iams.server.integration.FailClosedEscalationQueueGateway;
import et.edu.dbu.iams.server.integration.FailClosedOpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.JdbcDepartmentDirectory;
import et.edu.dbu.iams.server.json.JsonCodec;
import et.edu.dbu.iams.server.organization.DepartmentRepository;
import et.edu.dbu.iams.server.organization.DepartmentService;
import et.edu.dbu.iams.server.organization.LocationRepository;
import et.edu.dbu.iams.server.organization.LocationService;
import et.edu.dbu.iams.server.servlet.organization.DepartmentsServlet;
import et.edu.dbu.iams.server.servlet.organization.LocationsServlet;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OrganizationWebContractTest {

    @Test
    void authenticationFilterRejectsUnauthenticatedRequestsToDepartmentsAndLocations() throws Exception {
        List<AuditEvent> audits = new ArrayList<>();
        ServletContext ctx = stubServicesContext(audits);
        AuthenticationFilter filter = new AuthenticationFilter();

        for (String path : List.of("/iams-server/api/v1/departments", "/iams-server/api/v1/locations")) {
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
        assertEquals(2, audits.size());
        assertEquals("AUTHENTICATION_DENIED", audits.get(0).actionType());
        assertEquals("AUTHENTICATION_DENIED", audits.get(1).actionType());
    }

    @Test
    void nonAdminRolesAreForbiddenFromDepartmentAndLocationMutationsWithAudit() throws Exception {
        List<AuditEvent> audits = new ArrayList<>();
        ServletContext ctx = stubServicesContext(audits);
        AuthenticatedPrincipal requester = new AuthenticatedPrincipal(
                9L, 55L, "DBU-REQ-55", "dbu-req-55", "requester1", "Requester One", 1L,
                Set.of(OperationalRoleCode.REQUESTER), Set.of(), Set.of(10L),
                null, Set.of(CapabilityCode.ORG_POLICY_READ), 30
        );

        DepartmentsServlet deptServlet = new DepartmentsServlet();
        LocationsServlet locServlet = new LocationsServlet();

        assertForbidden(deptServlet, ctx, requester, "POST", "/iams-server/api/v1/departments",
                "{\"code\":\"CS\",\"name\":\"Computer Science\"}");
        assertForbidden(deptServlet, ctx, requester, "PATCH", "/iams-server/api/v1/departments/1",
                "{\"code\":\"CS\",\"name\":\"Updated\"}");
        assertForbidden(deptServlet, ctx, requester, "POST", "/iams-server/api/v1/departments/1/archive", "{}");
        assertForbidden(locServlet, ctx, requester, "POST", "/iams-server/api/v1/locations",
                "{\"locationType\":\"SITE\",\"name\":\"Main\"}");
        assertForbidden(locServlet, ctx, requester, "PATCH", "/iams-server/api/v1/locations/1",
                "{\"locationType\":\"SITE\",\"name\":\"Main\"}");
        assertForbidden(locServlet, ctx, requester, "POST", "/iams-server/api/v1/locations/1/archive", "{}");

        assertEquals(6, audits.size());
        for (AuditEvent event : audits) {
            assertEquals(AuditCategory.AUTHORIZATION_DENIAL, event.category());
            assertEquals("AUTHORIZATION_DENIED", event.actionType());
        }
    }

    @Test
    void rejectsHardDeleteUnsupportedMethodsUnknownSubpathsAndInvalidFiltersOrEnums() throws Exception {
        List<AuditEvent> audits = new ArrayList<>();
        ServletContext ctx = stubServicesContext(audits);
        AuthenticatedPrincipal admin = new AuthenticatedPrincipal(
                1L, 1L, "DBU-ADM-1", "dbu-adm-1", "admin", "Admin", 1L,
                Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), Set.of(), Set.of(),
                InventoryScopeDto.institutionWide(), Set.of(CapabilityCode.ORG_POLICY_MANAGE, CapabilityCode.ORG_POLICY_READ), 30
        );

        DepartmentsServlet deptServlet = new DepartmentsServlet();
        LocationsServlet locServlet = new LocationsServlet();

        // Hard delete is prohibited (405 Method Not Allowed)
        assertStatus(deptServlet, ctx, admin, "DELETE", "/iams-server/api/v1/departments/1", null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(locServlet, ctx, admin, "DELETE", "/iams-server/api/v1/locations/1", null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(deptServlet, ctx, admin, "PUT", "/iams-server/api/v1/departments/1", "{}", 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(locServlet, ctx, admin, "PUT", "/iams-server/api/v1/locations/1", "{}", 405, ApiErrorCodes.METHOD_NOT_ALLOWED);
        assertStatus(deptServlet, ctx, admin, "GET", "/iams-server/api/v1/departments/1/archive", null, 405, ApiErrorCodes.METHOD_NOT_ALLOWED);

        // Unknown nested endpoints return 404 Not Found
        assertStatus(deptServlet, ctx, admin, "GET", "/iams-server/api/v1/departments/1/subdepartments", null, 404, ApiErrorCodes.NOT_FOUND);
        assertStatus(locServlet, ctx, admin, "POST", "/iams-server/api/v1/locations/1/delete", null, 404, ApiErrorCodes.NOT_FOUND);

        // Invalid query parameters return 400 Validation Error
        assertStatus(deptServlet, ctx, admin, "GET", "/iams-server/api/v1/departments?status=DELETED", null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(locServlet, ctx, admin, "GET", "/iams-server/api/v1/locations?locationType=LABORATORY", null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(locServlet, ctx, admin, "GET", "/iams-server/api/v1/locations?rootOnly=invalid", null, 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(locServlet, ctx, admin, "GET", "/iams-server/api/v1/locations?rootOnly=true&parentLocationId=1", null, 400, ApiErrorCodes.VALIDATION_ERROR);

        // Unapproved location types or unknown flat-department fields fail JSON deserialization with 400 MALFORMED_JSON
        assertStatus(locServlet, ctx, admin, "POST", "/iams-server/api/v1/locations",
                "{\"locationType\":\"LABORATORY\",\"name\":\"Chem Lab\"}", 400, ApiErrorCodes.MALFORMED_JSON);
        assertStatus(locServlet, ctx, admin, "POST", "/iams-server/api/v1/locations",
                "{\"locationType\":\"WORKSHOP\",\"name\":\"Wood Shop\"}", 400, ApiErrorCodes.MALFORMED_JSON);
        assertStatus(locServlet, ctx, admin, "POST", "/iams-server/api/v1/locations",
                "{\"locationType\":\"OUTDOOR_AREA\",\"name\":\"Quad\"}", 400, ApiErrorCodes.MALFORMED_JSON);
        assertStatus(deptServlet, ctx, admin, "POST", "/iams-server/api/v1/departments",
                "{\"code\":\"SUB\",\"name\":\"Sub\",\"parentDepartmentId\":1}", 400, ApiErrorCodes.MALFORMED_JSON);
        assertStatus(locServlet, ctx, admin, "PATCH", "/iams-server/api/v1/locations/1",
                "{\"name\":\"Valid\",\"unknownField\":123}", 400, ApiErrorCodes.MALFORMED_JSON);
        assertStatus(locServlet, ctx, admin, "PATCH", "/iams-server/api/v1/locations/1",
                "{\"locationType\":null}", 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(locServlet, ctx, admin, "PATCH", "/iams-server/api/v1/locations/1",
                "{\"name\":null}", 400, ApiErrorCodes.VALIDATION_ERROR);
        assertStatus(deptServlet, ctx, admin, "PATCH", "/iams-server/api/v1/departments/1",
                "{\"code\":null}", 400, ApiErrorCodes.VALIDATION_ERROR);
    }

    private static void assertForbidden(
            HttpServlet servlet,
            ServletContext ctx,
            AuthenticatedPrincipal principal,
            String method,
            String uri,
            String body
    ) throws Exception {
        assertStatus(servlet, ctx, principal, method, uri, body, 403, ApiErrorCodes.FORBIDDEN);
    }

    private static void assertStatus(
            HttpServlet servlet,
            ServletContext ctx,
            AuthenticatedPrincipal principal,
            String method,
            String uri,
            String body,
            int expectedStatus,
            String expectedErrorCode
    ) throws Exception {
        HttpServletRequest req = ServletTestHarness.stubRequest(
                "/iams-server", method, uri, body, true, "127.0.0.1", "localhost", Map.of(), ctx);
        req.setAttribute(AuthenticationFilter.PRINCIPAL_ATTR, principal);
        ServletTestHarness.ResponseCapture res = ServletTestHarness.stubResponse();

        new RequestCorrelationFilter().doFilter(req, res.response(), servlet::service);

        assertEquals(expectedStatus, res.status(), "Unexpected status for " + method + " " + uri + ": " + res.body());
        ApiErrorResponse err = JsonCodec.mapper().readValue(res.body(), ApiErrorResponse.class);
        assertEquals(expectedErrorCode, err.error().code());
    }

    private static ServletContext stubServicesContext(List<AuditEvent> recordedAudits) {
        DataSource noopDs = (DataSource) Proxy.newProxyInstance(
                OrganizationWebContractTest.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> "getConnection".equals(method.getName())
                        ? Proxy.newProxyInstance(
                        OrganizationWebContractTest.class.getClassLoader(),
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
        DepartmentService departmentService = new DepartmentService(
                tx, new DepartmentRepository(), authz, writer, Clock.systemUTC()
        );
        LocationService locationService = new LocationService(
                tx, new LocationRepository(), authz, writer, Clock.systemUTC()
        );

        ServerServices services = new ServerServices(
                tx, writer, denialRecorder, authz, sessService, authService, bsService,
                policyRepo, userService, lifecycleService, departmentService, locationService
        );

        ServletContext ctx = ServletTestHarness.stubServletContext();
        ctx.setAttribute(AppBootstrapListener.CONFIG_ATTR, cfg);
        ctx.setAttribute(AppBootstrapListener.SERVICES_ATTR, services);
        return ctx;
    }
}
