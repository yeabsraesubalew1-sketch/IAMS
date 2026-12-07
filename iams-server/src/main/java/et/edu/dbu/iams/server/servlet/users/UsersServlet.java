package et.edu.dbu.iams.server.servlet.users;

import et.edu.dbu.iams.contracts.AccountLifecycleRequest;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.contracts.CredentialResetRequest;
import et.edu.dbu.iams.contracts.DeactivateUserResponse;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.UpdateAffiliationsRequest;
import et.edu.dbu.iams.contracts.UpdateDepartmentsRequest;
import et.edu.dbu.iams.contracts.UpdateInventoryScopeRequest;
import et.edu.dbu.iams.contracts.UpdateRolesRequest;
import et.edu.dbu.iams.contracts.UpdateUserRequest;
import et.edu.dbu.iams.contracts.UserListResponse;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.servlet.BaseApiServlet;
import et.edu.dbu.iams.server.servlet.ServletSupport;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

/**
 * Resource servlet routing {@code /api/v1/users} and {@code /api/v1/users/{userId}/*}.
 */
public class UsersServlet extends BaseApiServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractUserSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            String search = req.getParameter("q");
            String deptParam = req.getParameter("departmentId");
            Long deptId = (deptParam != null && !deptParam.isBlank())
                    ? ServletSupport.parsePositiveId(deptParam.trim(), "departmentId")
                    : null;
            UserListResponse list = services.userAccountService().listUsers(principal, search, deptId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, list);
            return;
        }

        if (segments.length == 1) {
            long targetUserId = ServletSupport.parsePositiveId(segments[0], "userId");
            UserSummaryDto detail = services.userAccountService().getUser(principal, targetUserId, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, detail);
            return;
        }

        if (isKnownActionPath(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested user resource does not exist.");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractUserSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 0) {
            CreateUserRequest payload = readJson(req, CreateUserRequest.class);
            UserSummaryDto created = services.userAccountService().createUser(principal, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, created);
            return;
        }

        if (segments.length == 2) {
            long targetUserId = ServletSupport.parsePositiveId(segments[0], "userId");
            switch (segments[1]) {
                case "activate" -> {
                    AccountLifecycleRequest body = readOptionalJson(req, AccountLifecycleRequest.class);
                    UserSummaryDto activated = services.accountLifecycleService().activateUser(
                            principal, targetUserId, body != null ? body.reason() : null, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, activated);
                    return;
                }
                case "deactivate" -> {
                    AccountLifecycleRequest body = readOptionalJson(req, AccountLifecycleRequest.class);
                    DeactivateUserResponse deactivated = services.accountLifecycleService().deactivateUser(
                            principal, targetUserId, body != null ? body.reason() : null, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, deactivated);
                    return;
                }
                case "roles", "affiliations", "departments", "inventory-scope" -> {
                    writeMethodNotAllowed(req, resp);
                    return;
                }
                default -> throw ApiException.notFound("The requested user endpoint does not exist.");
            }
        }

        if (segments.length == 3 && "credentials".equals(segments[1]) && "reset".equals(segments[2])) {
            long targetUserId = ServletSupport.parsePositiveId(segments[0], "userId");
            CredentialResetRequest payload = readJson(req, CredentialResetRequest.class);
            services.accountLifecycleService().resetCredentials(principal, targetUserId, payload, requestId(req));
            resp.setStatus(HttpServletResponse.SC_NO_CONTENT);
            return;
        }

        if (segments.length == 3 && "roles".equals(segments[1])) {
            long targetUserId = ServletSupport.parsePositiveId(segments[0], "userId");
            OperationalRoleCode roleCode = parseRoleCode(segments[2]);
            AccountLifecycleRequest body = readOptionalJson(req, AccountLifecycleRequest.class);
            UserSummaryDto updated = services.userAccountService().grantRole(
                    principal, targetUserId, roleCode, body != null ? body.reason() : null, requestId(req));
            writeJson(resp, HttpServletResponse.SC_CREATED, updated);
            return;
        }

        if (segments.length == 1) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested user endpoint does not exist.");
    }

    @Override
    protected void doPatch(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractUserSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 1) {
            long targetUserId = ServletSupport.parsePositiveId(segments[0], "userId");
            UpdateUserRequest payload = readJson(req, UpdateUserRequest.class);
            UserSummaryDto updated = services.userAccountService().updateUserIdentity(
                    principal, targetUserId, payload, requestId(req));
            writeJson(resp, HttpServletResponse.SC_OK, updated);
            return;
        }

        if (segments.length == 0 || isKnownActionPath(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested user endpoint does not exist.");
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractUserSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 2) {
            long targetUserId = ServletSupport.parsePositiveId(segments[0], "userId");
            switch (segments[1]) {
                case "roles" -> {
                    UpdateRolesRequest payload = readJson(req, UpdateRolesRequest.class);
                    UserSummaryDto updated = services.userAccountService().replaceRoles(
                            principal, targetUserId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                    return;
                }
                case "affiliations" -> {
                    UpdateAffiliationsRequest payload = readJson(req, UpdateAffiliationsRequest.class);
                    UserSummaryDto updated = services.userAccountService().replaceAffiliations(
                            principal, targetUserId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                    return;
                }
                case "departments" -> {
                    UpdateDepartmentsRequest payload = readJson(req, UpdateDepartmentsRequest.class);
                    UserSummaryDto updated = services.userAccountService().replaceDepartments(
                            principal, targetUserId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                    return;
                }
                case "inventory-scope" -> {
                    UpdateInventoryScopeRequest payload = readJson(req, UpdateInventoryScopeRequest.class);
                    UserSummaryDto updated = services.userAccountService().updateInventoryScope(
                            principal, targetUserId, payload, requestId(req));
                    writeJson(resp, HttpServletResponse.SC_OK, updated);
                    return;
                }
                case "activate", "deactivate" -> {
                    writeMethodNotAllowed(req, resp);
                    return;
                }
                default -> throw ApiException.notFound("The requested user endpoint does not exist.");
            }
        }

        if (segments.length <= 1 || isKnownActionPath(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested user endpoint does not exist.");
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String[] segments = extractUserSegments(req);
        ServerServices services = ServletSupport.requireServices(req);
        AuthenticatedPrincipal principal = ServletSupport.requirePrincipal(req);

        if (segments.length == 3 && "roles".equals(segments[1])) {
            long targetUserId = ServletSupport.parsePositiveId(segments[0], "userId");
            OperationalRoleCode roleCode = parseRoleCode(segments[2]);
            String reason = req.getParameter("reason");
            services.userAccountService().revokeRole(principal, targetUserId, roleCode, reason, requestId(req));
            resp.setStatus(HttpServletResponse.SC_NO_CONTENT);
            return;
        }

        if (segments.length <= 1 || isKnownActionPath(segments)) {
            writeMethodNotAllowed(req, resp);
            return;
        }
        throw ApiException.notFound("The requested user endpoint does not exist.");
    }

    private static String[] extractUserSegments(HttpServletRequest req) {
        String rel = AuthenticationFilter.relativePath(req);
        if ("/api/v1/users".equals(rel) || "/api/v1/users/".equals(rel)) {
            return new String[0];
        }
        String prefix = "/api/v1/users/";
        if (!rel.startsWith(prefix)) {
            throw ApiException.notFound("The requested user endpoint does not exist.");
        }
        String tail = rel.substring(prefix.length());
        while (tail.endsWith("/")) {
            tail = tail.substring(0, tail.length() - 1);
        }
        if (tail.isEmpty()) {
            return new String[0];
        }
        return tail.split("/");
    }

    private static boolean isKnownActionPath(String[] segments) {
        if (segments.length == 2) {
            return switch (segments[1]) {
                case "activate", "deactivate", "roles", "affiliations", "departments", "inventory-scope" -> true;
                default -> false;
            };
        }
        if (segments.length == 3) {
            return ("credentials".equals(segments[1]) && "reset".equals(segments[2]))
                    || "roles".equals(segments[1]);
        }
        return false;
    }

    private static OperationalRoleCode parseRoleCode(String raw) {
        try {
            return OperationalRoleCode.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Unknown operational role code: " + raw, Map.of("field", "roleCode"));
        }
    }
}
