package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.server.config.ServerConfig;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Reads and writes the {@code IAMS_SESSION} opaque session cookie with
 * dynamic context path, {@code HttpOnly}, {@code SameSite=Strict}, and HTTPS {@code Secure}.
 */
public final class SessionCookieWriter {

    public static final String COOKIE_NAME = "IAMS_SESSION";

    private SessionCookieWriter() {
    }

    public static String extractToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (COOKIE_NAME.equals(cookie.getName())) {
                    String value = cookie.getValue();
                    if (value != null && !value.isBlank()) {
                        return value.trim();
                    }
                }
            }
        }
        // Fallback header parsing for test harnesses that pass raw Cookie header directly.
        String cookieHeader = request.getHeader("Cookie");
        if (cookieHeader == null || cookieHeader.isBlank()) {
            return null;
        }
        for (String pair : cookieHeader.split(";")) {
            String trimmed = pair.trim();
            int eq = trimmed.indexOf('=');
            if (eq > 0 && COOKIE_NAME.equals(trimmed.substring(0, eq).trim())) {
                String val = trimmed.substring(eq + 1).trim();
                return val.isEmpty() ? null : val;
            }
        }
        return null;
    }

    public static void writeSessionCookie(
            HttpServletRequest request,
            HttpServletResponse response,
            String rawToken,
            ServerConfig config
    ) {
        String header = buildSetCookieHeader(rawToken, computeCookiePath(request), isSecureRequest(request, config), false);
        response.addHeader("Set-Cookie", header);
    }

    public static void clearSessionCookie(
            HttpServletRequest request,
            HttpServletResponse response,
            ServerConfig config
    ) {
        String header = buildSetCookieHeader("", computeCookiePath(request), isSecureRequest(request, config), true);
        response.addHeader("Set-Cookie", header);
    }

    public static String computeCookiePath(HttpServletRequest request) {
        String contextPath = request.getContextPath();
        if (contextPath == null || contextPath.isBlank() || "/".equals(contextPath)) {
            return "/api/v1";
        }
        String normalized = contextPath.endsWith("/")
                ? contextPath.substring(0, contextPath.length() - 1)
                : contextPath;
        return normalized + "/api/v1";
    }

    public static String buildSetCookieHeader(String value, String path, boolean secure, boolean clear) {
        StringBuilder sb = new StringBuilder();
        sb.append(COOKIE_NAME).append('=').append(value == null ? "" : value);
        sb.append("; Path=").append(path);
        sb.append("; HttpOnly; SameSite=Strict");
        if (secure) {
            sb.append("; Secure");
        }
        if (clear) {
            sb.append("; Max-Age=0");
        }
        return sb.toString();
    }

    private static boolean isSecureRequest(HttpServletRequest request, ServerConfig config) {
        if (request.isSecure()) {
            return true;
        }
        if (config != null && config.trustProxy() && request.getRemoteAddr() != null) {
            String proto = request.getHeader("X-Forwarded-Proto");
            return proto != null && "https".equalsIgnoreCase(proto.trim());
        }
        return false;
    }
}
