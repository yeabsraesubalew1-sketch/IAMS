package et.edu.dbu.iams.server.authorization;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.auth.SessionCookieWriter;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.error.ErrorResponseWriter;
import et.edu.dbu.iams.server.filter.RequestCorrelationFilter;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Enforces opaque session authentication on all protected {@code /api/v1/*} endpoints,
 * reloading authoritative principal state per request and auditing authentication denials.
 */
public class AuthenticationFilter implements Filter {

    public static final String PRINCIPAL_ATTR = "iams.authenticatedPrincipal";

    private static final Logger log = LoggerFactory.getLogger(AuthenticationFilter.class);

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/v1/health/live",
            "/api/v1/health/ready",
            "/api/v1/bootstrap",
            "/api/v1/bootstrap/status",
            "/api/v1/auth/login"
    );

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        if (!(req instanceof HttpServletRequest request) || !(res instanceof HttpServletResponse response)) {
            chain.doFilter(req, res);
            return;
        }

        String path = relativePath(request);
        if (PUBLIC_PATHS.contains(path)) {
            chain.doFilter(request, response);
            return;
        }

        String requestId = RequestCorrelationFilter.getRequestId(request);
        ServerServices services = AppBootstrapListener.getServices(request.getServletContext());
        if (services == null) {
            ErrorResponseWriter.write(
                    response,
                    503,
                    ApiErrorCodes.SERVICE_UNAVAILABLE,
                    "Authentication service is unavailable.",
                    requestId,
                    Map.of()
            );
            return;
        }

        String rawToken = SessionCookieWriter.extractToken(request);
        Optional<AuthenticatedPrincipal> authenticated;
        try {
            authenticated = services.sessionService().authenticateToken(rawToken);
        } catch (DatabaseException ex) {
            log.error("Session validation failed due to database error (requestId={}).", requestId, ex);
            ErrorResponseWriter.write(
                    response,
                    503,
                    ApiErrorCodes.SERVICE_UNAVAILABLE,
                    "Authentication service is temporarily unavailable.",
                    requestId,
                    Map.of()
            );
            return;
        }

        if (authenticated.isEmpty()) {
            if (rawToken != null) {
                ServerConfig config = AppBootstrapListener.getConfig(request.getServletContext());
                SessionCookieWriter.clearSessionCookie(request, response, config);
            }
            try {
                services.denialRecorder().recordAnonymousDenial(
                        AuditCategory.AUTHORIZATION_DENIAL,
                        "AUTHENTICATION_DENIED",
                        "HTTP_ENDPOINT",
                        path,
                        Map.of("reasonCode", rawToken == null ? "MISSING_SESSION" : "INVALID_OR_EXPIRED_SESSION"),
                        "Authentication is required.",
                        requestId
                );
            } catch (RuntimeException ex) {
                log.error("Failed to audit authentication denial (requestId={}).", requestId, ex);
                ErrorResponseWriter.write(
                        response,
                        500,
                        ApiErrorCodes.INTERNAL_SERVER_ERROR,
                        "An unexpected internal server error occurred.",
                        requestId,
                        Map.of()
                );
                return;
            }

            ErrorResponseWriter.write(
                    response,
                    401,
                    ApiErrorCodes.UNAUTHORIZED,
                    "Authentication is required.",
                    requestId,
                    Map.of()
            );
            return;
        }

        request.setAttribute(PRINCIPAL_ATTR, authenticated.get());
        chain.doFilter(request, response);
    }

    public static AuthenticatedPrincipal getPrincipal(HttpServletRequest request) {
        Object attr = request.getAttribute(PRINCIPAL_ATTR);
        return attr instanceof AuthenticatedPrincipal principal ? principal : null;
    }

    public static String relativePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return "";
        }
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri;
    }
}
