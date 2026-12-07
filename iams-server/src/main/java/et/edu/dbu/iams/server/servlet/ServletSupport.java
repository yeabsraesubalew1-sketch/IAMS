package et.edu.dbu.iams.server.servlet;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthenticationFilter;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.bootstrap.ServerServices;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;

import java.util.Map;

/**
 * Shared helpers for API servlets resolving explicit context services and path segments.
 */
public final class ServletSupport {

    private ServletSupport() {
    }

    public static ServerServices requireServices(HttpServletRequest request) {
        ServerServices services = AppBootstrapListener.getServices(request.getServletContext());
        if (services == null) {
            throw new ApiException(
                    503,
                    ApiErrorCodes.SERVICE_UNAVAILABLE,
                    "Backend services are unavailable."
            );
        }
        return services;
    }

    public static ServerConfig getConfig(HttpServletRequest request) {
        return AppBootstrapListener.getConfig(request.getServletContext());
    }

    public static AuthenticatedPrincipal requirePrincipal(HttpServletRequest request) {
        AuthenticatedPrincipal principal = AuthenticationFilter.getPrincipal(request);
        if (principal == null) {
            throw ApiException.unauthorized("Authentication is required.");
        }
        return principal;
    }

    public static long parsePositiveId(String segment, String fieldName) {
        try {
            long id = Long.parseLong(segment);
            if (id <= 0) {
                throw ApiException.validation("Identifier must be positive.", Map.of("field", fieldName));
            }
            return id;
        } catch (NumberFormatException ex) {
            throw ApiException.validation("Identifier must be a numeric ID.", Map.of("field", fieldName));
        }
    }
}
