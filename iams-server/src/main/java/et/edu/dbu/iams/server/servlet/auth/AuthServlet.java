package et.edu.dbu.iams.server.servlet.auth;

import et.edu.dbu.iams.contracts.AuthPolicyResponse;
import et.edu.dbu.iams.contracts.AuthPolicyUpdateRequest;
import et.edu.dbu.iams.contracts.LoginRequest;
import et.edu.dbu.iams.contracts.PasswordChangeRequest;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.auth.AuthenticationService;
import et.edu.dbu.iams.server.auth.SessionCookieWriter;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import et.edu.dbu.iams.server.user.SystemPolicyRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * Routes {@code /api/v1/auth/*} endpoints: login, logout, session, password change, and policy.
 */
public class AuthServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = AuthenticationFilter.relativePath(req);
        switch (path) {
            case "/api/v1/auth/session" -> {
                AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
                writeJson(resp, HttpServletResponse.SC_OK, principal.toSessionInfoResponse());
            }
            case "/api/v1/auth/policy" -> handleGetPolicy(req, resp);
            case "/api/v1/auth/login", "/api/v1/auth/logout", "/api/v1/auth/password/change" ->
                    writeMethodNotAllowed(req, resp);
            default -> throw ApiException.notFound("The requested auth endpoint does not exist.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = AuthenticationFilter.relativePath(req);
        switch (path) {
            case "/api/v1/auth/login" -> handleLogin(req, resp);
            case "/api/v1/auth/logout" -> handleLogout(req, resp);
            case "/api/v1/auth/password/change" -> handlePasswordChange(req, resp);
            case "/api/v1/auth/session", "/api/v1/auth/policy" -> writeMethodNotAllowed(req, resp);
            default -> throw ApiException.notFound("The requested auth endpoint does not exist.");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = AuthenticationFilter.relativePath(req);
        switch (path) {
            case "/api/v1/auth/policy" -> handleUpdatePolicy(req, resp);
            case "/api/v1/auth/login", "/api/v1/auth/logout",
                 "/api/v1/auth/session", "/api/v1/auth/password/change" -> writeMethodNotAllowed(req, resp);
            default -> throw ApiException.notFound("The requested auth endpoint does not exist.");
        }
    }

    private void handleLogin(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerServices services = ServletSupport.requireServices(req);
        ServerConfig config = ServletSupport.getConfig(req);
        LoginRequest payload = readJson(req, LoginRequest.class);

        AuthenticationService.LoginResult result = services.authenticationService().login(
                payload,
                req.getRemoteAddr(),
                requestId(req)
        );
        SessionCookieWriter.writeSessionCookie(req, resp, result.rawSessionToken(), config);
        writeJson(resp, HttpServletResponse.SC_OK, result.principal().toSessionInfoResponse());
    }

    private void handleLogout(HttpServletRequest req, HttpServletResponse resp) {
        ServerServices services = ServletSupport.requireServices(req);
        ServerConfig config = ServletSupport.getConfig(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        services.authenticationService().logout(principal, requestId(req));
        SessionCookieWriter.clearSessionCookie(req, resp, config);
        resp.setStatus(HttpServletResponse.SC_NO_CONTENT);
    }

    private void handlePasswordChange(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerServices services = ServletSupport.requireServices(req);
        ServerConfig config = ServletSupport.getConfig(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        PasswordChangeRequest payload = readJson(req, PasswordChangeRequest.class);

        services.authenticationService().changeOwnPassword(principal, payload, requestId(req));
        SessionCookieWriter.clearSessionCookie(req, resp, config);
        resp.setStatus(HttpServletResponse.SC_NO_CONTENT);
    }

    private void handleGetPolicy(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        services.authorizationService().requireAuthorized(
                principal,
                Permission.ORG_POLICY_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                "SYSTEM_POLICY",
                SystemPolicyRepository.SESSION_INACTIVITY_TIMEOUT_KEY,
                requestId(req)
        );

        AuthPolicyResponse response = services.transactionManager().executeInTransaction(connection ->
                services.policyRepository().findSessionPolicy(connection)
                        .map(entry -> new AuthPolicyResponse(entry.numericValue(), entry.updatedByUserId(), entry.updatedAtUtc()))
                        .orElse(new AuthPolicyResponse(SystemPolicyRepository.DEFAULT_SESSION_TIMEOUT_MINUTES, null, null))
        );
        writeJson(resp, HttpServletResponse.SC_OK, response);
    }

    private void handleUpdatePolicy(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);
        AuthPolicyUpdateRequest payload = readJson(req, AuthPolicyUpdateRequest.class);
        if (payload == null) {
            throw ApiException.malformedJson("Policy update payload is required.");
        }
        AuthPolicyResponse updated = services.sessionService().updateSessionPolicy(
                principal,
                payload.sessionInactivityTimeoutMinutes(),
                requestId(req)
        );
        writeJson(resp, HttpServletResponse.SC_OK, updated);
    }
}
