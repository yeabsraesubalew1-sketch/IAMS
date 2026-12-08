package et.edu.dbu.iams.server.filter;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.bootstrap.AppBootstrapListener;
import et.edu.dbu.iams.server.config.ServerConfig;
import et.edu.dbu.iams.server.error.ErrorResponseWriter;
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
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Map;

/**
 * Enforces HTTPS (TLS 1.2+ at container/proxy) for all non-loopback traffic.
 * Plaintext HTTP is permitted only for loopback development or an explicitly
 * configured trusted reverse proxy forwarding HTTPS.
 */
public class TransportSecurityFilter implements Filter {

    private static final Logger log = LoggerFactory.getLogger(TransportSecurityFilter.class);

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        if (!(req instanceof HttpServletRequest request) || !(res instanceof HttpServletResponse response)) {
            chain.doFilter(req, res);
            return;
        }

        ServerConfig config = AppBootstrapListener.getConfig(request.getServletContext());
        if (config == null) {
            config = ServerConfig.load();
        }

        if (!isTransportAllowed(
                request.isSecure(),
                request.getRemoteAddr(),
                request.getServerName(),
                request.getHeader("X-Forwarded-Proto"),
                config
        )) {
            String requestId = RequestCorrelationFilter.getRequestId(request);
            log.warn("Rejected insecure non-loopback HTTP request from remoteAddr={}, serverName={}",
                    request.getRemoteAddr(), request.getServerName());
            ErrorResponseWriter.write(
                    response,
                    403,
                    ApiErrorCodes.INSECURE_TRANSPORT,
                    "HTTPS is required for non-loopback connections.",
                    requestId,
                    Map.of()
            );
            return;
        }

        chain.doFilter(request, response);
    }

    public static boolean isTransportAllowed(
            boolean isSecure,
            String remoteAddr,
            String serverName,
            String forwardedProto,
            ServerConfig config
    ) {
        if (isSecure) {
            return true;
        }
        if (isTrustedProxyHttps(remoteAddr, forwardedProto, config)) {
            return true;
        }
        return isLoopbackIp(remoteAddr) && isLoopbackServerName(serverName);
    }

    public static boolean isTrustedProxyHttps(
            String remoteAddr,
            String forwardedProto,
            ServerConfig config
    ) {
        return config != null
                && config.trustProxy()
                && remoteAddr != null
                && config.trustedProxies().contains(normalizeIp(remoteAddr))
                && "https".equalsIgnoreCase(forwardedProto != null ? forwardedProto.trim() : "");
    }

    public static boolean isLoopbackIp(String remoteAddr) {
        if (remoteAddr == null || remoteAddr.isBlank()) {
            return false;
        }
        String normalized = normalizeIp(remoteAddr);
        if (!looksLikeIpLiteral(normalized)) {
            return false;
        }
        try {
            return InetAddress.getByName(normalized).isLoopbackAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }

    public static boolean isLoopbackServerName(String serverName) {
        if (serverName == null || serverName.isBlank()) {
            return false;
        }
        String lower = normalizeIp(serverName).toLowerCase(Locale.ROOT);
        if ("localhost".equals(lower)) {
            return true;
        }
        return isLoopbackIp(lower);
    }

    private static String normalizeIp(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static boolean looksLikeIpLiteral(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean ok = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F')
                    || c == '.'
                    || c == ':';
            if (!ok) {
                return false;
            }
        }
        return value.indexOf('.') >= 0 || value.indexOf(':') >= 0;
    }
}
