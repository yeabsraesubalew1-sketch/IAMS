package et.edu.dbu.iams.server.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;

/**
 * Externalized backend configuration loaded from environment variables, system properties,
 * and an optional external properties file. Never embeds hardcoded credentials.
 */
public final class ServerConfig {

    public static final String DEFAULT_TIMEZONE = "Africa/Addis_Ababa";
    public static final String DEFAULT_SERVICE_NAME = "iams-server";
    public static final String DEFAULT_APP_VERSION = "1.0.0-M00";
    public static final int DEFAULT_POOL_MAX_SIZE = 10;
    public static final int DEFAULT_POOL_MIN_IDLE = 2;
    public static final long DEFAULT_CONN_TIMEOUT_MS = 5_000L;
    public static final long DEFAULT_IDLE_TIMEOUT_MS = 600_000L;
    public static final long DEFAULT_MAX_LIFETIME_MS = 1_800_000L;
    public static final int DEFAULT_PASSWORD_MIN_LENGTH = 12;

    private final String dbUrl;
    private final String dbUser;
    private final String dbPassword;
    private final int dbPoolMaxSize;
    private final int dbPoolMinIdle;
    private final long dbConnectionTimeoutMs;
    private final long dbIdleTimeoutMs;
    private final long dbMaxLifetimeMs;
    private final ZoneId institutionalTimezone;
    private final boolean trustProxy;
    private final Set<String> trustedProxies;
    private final String serviceName;
    private final String appVersion;
    private final int passwordMinLength;

    public ServerConfig(
            String dbUrl,
            String dbUser,
            String dbPassword,
            int dbPoolMaxSize,
            int dbPoolMinIdle,
            long dbConnectionTimeoutMs,
            long dbIdleTimeoutMs,
            long dbMaxLifetimeMs,
            ZoneId institutionalTimezone,
            boolean trustProxy,
            Set<String> trustedProxies,
            String serviceName,
            String appVersion
    ) {
        this(
                dbUrl,
                dbUser,
                dbPassword,
                dbPoolMaxSize,
                dbPoolMinIdle,
                dbConnectionTimeoutMs,
                dbIdleTimeoutMs,
                dbMaxLifetimeMs,
                institutionalTimezone,
                trustProxy,
                trustedProxies,
                serviceName,
                appVersion,
                DEFAULT_PASSWORD_MIN_LENGTH
        );
    }

    public ServerConfig(
            String dbUrl,
            String dbUser,
            String dbPassword,
            int dbPoolMaxSize,
            int dbPoolMinIdle,
            long dbConnectionTimeoutMs,
            long dbIdleTimeoutMs,
            long dbMaxLifetimeMs,
            ZoneId institutionalTimezone,
            boolean trustProxy,
            Set<String> trustedProxies,
            String serviceName,
            String appVersion,
            int passwordMinLength
    ) {
        if (dbPoolMaxSize < 1) {
            throw new IllegalArgumentException("IAMS_DB_POOL_MAX_SIZE must be >= 1");
        }
        if (dbPoolMinIdle < 0 || dbPoolMinIdle > dbPoolMaxSize) {
            throw new IllegalArgumentException("IAMS_DB_POOL_MIN_IDLE must be between 0 and max pool size");
        }
        if (dbConnectionTimeoutMs < 250L) {
            throw new IllegalArgumentException("IAMS_DB_CONN_TIMEOUT_MS must be >= 250");
        }
        if (dbIdleTimeoutMs < 0L || dbMaxLifetimeMs < 0L) {
            throw new IllegalArgumentException("Pool idle/max lifetime timeouts must be >= 0");
        }
        this.dbUrl = normalizeBlankToNull(dbUrl);
        this.dbUser = normalizeBlankToNull(dbUser);
        this.dbPassword = dbPassword == null || dbPassword.isEmpty() ? null : dbPassword;
        this.dbPoolMaxSize = dbPoolMaxSize;
        this.dbPoolMinIdle = dbPoolMinIdle;
        this.dbConnectionTimeoutMs = dbConnectionTimeoutMs;
        this.dbIdleTimeoutMs = dbIdleTimeoutMs;
        this.dbMaxLifetimeMs = dbMaxLifetimeMs;
        this.institutionalTimezone = Objects.requireNonNull(institutionalTimezone, "institutionalTimezone must not be null");
        this.trustProxy = trustProxy;
        this.trustedProxies = trustedProxies == null
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(trustedProxies));
        this.serviceName = isBlank(serviceName) ? DEFAULT_SERVICE_NAME : serviceName.trim();
        this.appVersion = isBlank(appVersion) ? DEFAULT_APP_VERSION : appVersion.trim();
        if (passwordMinLength < 8 || passwordMinLength > 128) {
            throw new IllegalArgumentException("IAMS_PASSWORD_MIN_LENGTH must be between 8 and 128");
        }
        this.passwordMinLength = passwordMinLength;
    }

    public static ServerConfig load() {
        return load(System.getenv(), System.getProperties());
    }

    public static ServerConfig load(Map<String, String> env, Properties sysProps) {
        Properties fileProps = loadPropertiesFile(resolveConfigFilePath(env, sysProps));
        return fromSources(env, sysProps, fileProps);
    }

    public static ServerConfig fromSources(Map<String, String> env, Properties sysProps, Properties fileProps) {
        String dbUrl = lookup("IAMS_DB_URL", "iams.db.url", env, sysProps, fileProps);
        String dbUser = lookup("IAMS_DB_USER", "iams.db.user", env, sysProps, fileProps);
        String dbPassword = lookup("IAMS_DB_PASSWORD", "iams.db.password", env, sysProps, fileProps);

        int maxPool = parseInt(lookup("IAMS_DB_POOL_MAX_SIZE", "iams.db.pool.maxSize", env, sysProps, fileProps),
                DEFAULT_POOL_MAX_SIZE, "IAMS_DB_POOL_MAX_SIZE");
        int minIdle = parseInt(lookup("IAMS_DB_POOL_MIN_IDLE", "iams.db.pool.minIdle", env, sysProps, fileProps),
                DEFAULT_POOL_MIN_IDLE, "IAMS_DB_POOL_MIN_IDLE");
        long connTimeout = parseLong(lookup("IAMS_DB_CONN_TIMEOUT_MS", "iams.db.pool.connectionTimeoutMs", env, sysProps, fileProps),
                DEFAULT_CONN_TIMEOUT_MS, "IAMS_DB_CONN_TIMEOUT_MS");
        long idleTimeout = parseLong(lookup("IAMS_DB_IDLE_TIMEOUT_MS", "iams.db.pool.idleTimeoutMs", env, sysProps, fileProps),
                DEFAULT_IDLE_TIMEOUT_MS, "IAMS_DB_IDLE_TIMEOUT_MS");
        long maxLifetime = parseLong(lookup("IAMS_DB_MAX_LIFETIME_MS", "iams.db.pool.maxLifetimeMs", env, sysProps, fileProps),
                DEFAULT_MAX_LIFETIME_MS, "IAMS_DB_MAX_LIFETIME_MS");

        String tzRaw = lookup("IAMS_TIMEZONE", "iams.timezone", env, sysProps, fileProps);
        ZoneId timezone = ZoneId.of(isBlank(tzRaw) ? DEFAULT_TIMEZONE : tzRaw.trim());

        String trustProxyRaw = lookup("IAMS_TRUST_PROXY", "iams.transport.trustProxy", env, sysProps, fileProps);
        boolean trustProxy = Boolean.parseBoolean(trustProxyRaw);

        String trustedProxiesRaw = lookup("IAMS_TRUSTED_PROXIES", "iams.transport.trustedProxies", env, sysProps, fileProps);
        Set<String> trustedProxies = parseCsvSet(trustedProxiesRaw);

        String serviceName = lookup("IAMS_SERVICE_NAME", "iams.service.name", env, sysProps, fileProps);
        String appVersion = lookup("IAMS_APP_VERSION", "iams.app.version", env, sysProps, fileProps);
        int passwordMinLength = parseInt(
                lookup("IAMS_PASSWORD_MIN_LENGTH", "iams.password.minLength", env, sysProps, fileProps),
                DEFAULT_PASSWORD_MIN_LENGTH,
                "IAMS_PASSWORD_MIN_LENGTH"
        );

        return new ServerConfig(
                dbUrl,
                dbUser,
                dbPassword,
                maxPool,
                minIdle,
                connTimeout,
                idleTimeout,
                maxLifetime,
                timezone,
                trustProxy,
                trustedProxies,
                serviceName,
                appVersion,
                passwordMinLength
        );
    }

    public boolean isDatabaseConfigured() {
        return !isBlank(dbUrl) && !isBlank(dbUser) && dbPassword != null;
    }

    public String dbUrl() {
        return dbUrl;
    }

    public String dbUser() {
        return dbUser;
    }

    public String dbPassword() {
        return dbPassword;
    }

    public int dbPoolMaxSize() {
        return dbPoolMaxSize;
    }

    public int dbPoolMinIdle() {
        return dbPoolMinIdle;
    }

    public long dbConnectionTimeoutMs() {
        return dbConnectionTimeoutMs;
    }

    public long dbIdleTimeoutMs() {
        return dbIdleTimeoutMs;
    }

    public long dbMaxLifetimeMs() {
        return dbMaxLifetimeMs;
    }

    public ZoneId institutionalTimezone() {
        return institutionalTimezone;
    }

    public boolean trustProxy() {
        return trustProxy;
    }

    public Set<String> trustedProxies() {
        return trustedProxies;
    }

    public String serviceName() {
        return serviceName;
    }

    public String appVersion() {
        return appVersion;
    }

    public int passwordMinLength() {
        return passwordMinLength;
    }

    @Override
    public String toString() {
        return "ServerConfig{"
                + "serviceName='" + serviceName + '\''
                + ", appVersion='" + appVersion + '\''
                + ", databaseConfigured=" + isDatabaseConfigured()
                + ", dbPoolMaxSize=" + dbPoolMaxSize
                + ", dbPoolMinIdle=" + dbPoolMinIdle
                + ", institutionalTimezone=" + institutionalTimezone
                + ", trustProxy=" + trustProxy
                + '}';
    }

    private static Path resolveConfigFilePath(Map<String, String> env, Properties sysProps) {
        String explicit = lookup("IAMS_SERVER_CONFIG", "iams.server.config", env, sysProps, null);
        if (!isBlank(explicit)) {
            return Path.of(explicit.trim());
        }
        Path workingDirDefault = Path.of("iams-server.properties");
        return Files.isRegularFile(workingDirDefault) ? workingDirDefault : null;
    }

    private static Properties loadPropertiesFile(Path path) {
        Properties props = new Properties();
        if (path == null) {
            return props;
        }
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("Configured server properties file does not exist: " + path);
        }
        try (InputStream in = Files.newInputStream(path)) {
            props.load(in);
            return props;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read server properties file: " + path, ex);
        }
    }

    public static String lookup(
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

    private static int parseInt(String raw, int defaultVal, String key) {
        if (isBlank(raw)) {
            return defaultVal;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid integer for " + key + ": " + raw, ex);
        }
    }

    private static long parseLong(String raw, long defaultVal, String key) {
        if (isBlank(raw)) {
            return defaultVal;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid long for " + key + ": " + raw, ex);
        }
    }

    private static Set<String> parseCsvSet(String raw) {
        if (isBlank(raw)) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .forEach(result::add);
        return result;
    }

    private static String normalizeBlankToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
