package et.edu.dbu.iams.desktop.config;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;

/**
 * Externalized configuration for the JavaFX desktop client.
 * Enforces HTTPS for all non-loopback backend URIs.
 */
public final class DesktopConfig {

    public static final String DEFAULT_BACKEND_URL = "http://127.0.0.1:8080/iams-server";
    public static final long DEFAULT_CONNECT_TIMEOUT_MS = 5_000L;
    public static final long DEFAULT_REQUEST_TIMEOUT_MS = 10_000L;

    private final URI backendBaseUri;
    private final Duration connectTimeout;
    private final Duration requestTimeout;

    public DesktopConfig(URI backendBaseUri, Duration connectTimeout, Duration requestTimeout) {
        this.backendBaseUri = validateAndNormalizeBackendUri(Objects.requireNonNull(backendBaseUri, "backendBaseUri must not be null"));
        Objects.requireNonNull(connectTimeout, "connectTimeout must not be null");
        Objects.requireNonNull(requestTimeout, "requestTimeout must not be null");
        if (connectTimeout.isZero() || connectTimeout.isNegative()) {
            throw new IllegalArgumentException("connectTimeout must be positive");
        }
        if (requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("requestTimeout must be positive");
        }
        this.connectTimeout = connectTimeout;
        this.requestTimeout = requestTimeout;
    }

    public static DesktopConfig load() {
        return load(System.getenv(), System.getProperties());
    }

    public static DesktopConfig load(Map<String, String> env, Properties sysProps) {
        Properties fileProps = loadPropertiesFile(resolveConfigFilePath(env, sysProps));
        return fromSources(env, sysProps, fileProps);
    }

    public static DesktopConfig fromSources(Map<String, String> env, Properties sysProps, Properties fileProps) {
        String rawUrl = lookup("IAMS_BACKEND_URL", "iams.backend.url", env, sysProps, fileProps);
        String resolvedUrl = isBlank(rawUrl) ? DEFAULT_BACKEND_URL : rawUrl.trim();

        long connectMs = parsePositiveLong(
                lookup("IAMS_CLIENT_CONNECT_TIMEOUT_MS", "iams.client.connectTimeoutMs", env, sysProps, fileProps),
                DEFAULT_CONNECT_TIMEOUT_MS,
                "IAMS_CLIENT_CONNECT_TIMEOUT_MS"
        );
        long requestMs = parsePositiveLong(
                lookup("IAMS_CLIENT_TIMEOUT_MS", "iams.client.requestTimeoutMs", env, sysProps, fileProps),
                DEFAULT_REQUEST_TIMEOUT_MS,
                "IAMS_CLIENT_TIMEOUT_MS"
        );

        return new DesktopConfig(
                URI.create(resolvedUrl),
                Duration.ofMillis(connectMs),
                Duration.ofMillis(requestMs)
        );
    }

    public static URI validateAndNormalizeBackendUri(URI uri) {
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new IllegalArgumentException("Backend URI must specify http or https scheme: " + uri);
        }
        String normalizedScheme = scheme.toLowerCase(Locale.ROOT);
        if (!"http".equals(normalizedScheme) && !"https".equals(normalizedScheme)) {
            throw new IllegalArgumentException("Unsupported backend URI scheme '" + scheme + "'. Use http (loopback only) or https.");
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Backend URI must include a host: " + uri);
        }

        if ("http".equals(normalizedScheme) && !isLoopbackHost(host)) {
            throw new IllegalArgumentException(
                    "HTTPS is required for non-loopback backend addresses (host='" + host + "')."
            );
        }

        String path = uri.getRawPath();
        if (path != null && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        try {
            return new URI(
                    normalizedScheme,
                    uri.getRawUserInfo(),
                    host,
                    uri.getPort(),
                    path == null ? "" : path,
                    null,
                    null
            );
        } catch (URISyntaxException ex) {
            throw new IllegalArgumentException("Invalid backend URI: " + uri, ex);
        }
    }

    public static boolean isLoopbackHost(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String clean = host.trim();
        if (clean.startsWith("[") && clean.endsWith("]")) {
            clean = clean.substring(1, clean.length() - 1);
        }
        if ("localhost".equalsIgnoreCase(clean)) {
            return true;
        }
        if (!looksLikeIpLiteral(clean)) {
            return false;
        }
        try {
            return InetAddress.getByName(clean).isLoopbackAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }

    public URI backendBaseUri() {
        return backendBaseUri;
    }

    public Duration connectTimeout() {
        return connectTimeout;
    }

    public Duration requestTimeout() {
        return requestTimeout;
    }

    public URI resolveEndpoint(String relativePath) {
        String normalizedPath = relativePath.startsWith("/") ? relativePath : "/" + relativePath;
        return URI.create(backendBaseUri.toString() + normalizedPath);
    }

    private static Path resolveConfigFilePath(Map<String, String> env, Properties sysProps) {
        String explicit = lookup("IAMS_DESKTOP_CONFIG", "iams.desktop.config", env, sysProps, null);
        if (!isBlank(explicit)) {
            return Path.of(explicit.trim());
        }
        Path local = Path.of("iams-desktop.properties");
        if (Files.isRegularFile(local)) {
            return local;
        }
        String userHome = System.getProperty("user.home");
        if (!isBlank(userHome)) {
            Path userConfig = Path.of(userHome, ".iams", "desktop.properties");
            if (Files.isRegularFile(userConfig)) {
                return userConfig;
            }
        }
        return null;
    }

    private static Properties loadPropertiesFile(Path path) {
        Properties props = new Properties();
        if (path == null) {
            return props;
        }
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("Configured desktop properties file does not exist: " + path);
        }
        try (InputStream in = Files.newInputStream(path)) {
            props.load(in);
            return props;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read desktop properties file: " + path, ex);
        }
    }

    private static String lookup(
            String envKey,
            String propKey,
            Map<String, String> env,
            Properties sysProps,
            Properties fileProps
    ) {
        if (env != null) {
            String v = env.get(envKey);
            if (!isBlank(v)) {
                return v.trim();
            }
        }
        if (sysProps != null) {
            String v = sysProps.getProperty(propKey);
            if (!isBlank(v)) {
                return v.trim();
            }
        }
        if (fileProps != null) {
            String v = fileProps.getProperty(propKey);
            if (isBlank(v)) {
                v = fileProps.getProperty(envKey);
            }
            if (!isBlank(v)) {
                return v.trim();
            }
        }
        return null;
    }

    private static long parsePositiveLong(String raw, long defaultVal, String key) {
        if (isBlank(raw)) {
            return defaultVal;
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            if (parsed <= 0) {
                throw new IllegalArgumentException(key + " must be > 0");
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid integer for " + key + ": " + raw, ex);
        }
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

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
