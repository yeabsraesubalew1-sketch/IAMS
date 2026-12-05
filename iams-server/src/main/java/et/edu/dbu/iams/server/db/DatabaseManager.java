package et.edu.dbu.iams.server.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import et.edu.dbu.iams.contracts.HealthCheckItem;
import et.edu.dbu.iams.contracts.HealthStatus;
import et.edu.dbu.iams.server.config.ServerConfig;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationInfoService;
import org.flywaydb.core.api.output.ValidateResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Centralized HikariCP DataSource lifecycle manager and readiness checker.
 */
public final class DatabaseManager implements AutoCloseable {

    public static final String DEFAULT_MIGRATION_LOCATION = "classpath:db/migration";

    private static final Logger log = LoggerFactory.getLogger(DatabaseManager.class);

    private final HikariDataSource dataSource;
    private final String configurationError;
    private final String[] migrationLocations;

    private DatabaseManager(HikariDataSource dataSource, String configurationError, String... migrationLocations) {
        this.dataSource = dataSource;
        this.configurationError = configurationError;
        this.migrationLocations = migrationLocations == null || migrationLocations.length == 0
                ? new String[]{DEFAULT_MIGRATION_LOCATION}
                : migrationLocations.clone();
    }

    /**
     * Initializes the connection pool from external configuration. If database settings are
     * missing or the pool cannot connect at startup, the failure is logged without secrets and
     * captured so readiness checks report DOWN while liveness remains UP.
     */
    public static DatabaseManager initialize(ServerConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        if (!config.isDatabaseConfigured()) {
            log.warn("Database credentials/URL are not fully configured; readiness checks will report DOWN.");
            return new DatabaseManager(null, "Database configuration is incomplete.");
        }

        try {
            HikariConfig hikari = new HikariConfig();
            hikari.setPoolName("iams-hikari-pool");
            hikari.setDriverClassName("com.mysql.cj.jdbc.Driver");
            hikari.setJdbcUrl(config.dbUrl());
            hikari.setUsername(config.dbUser());
            hikari.setPassword(config.dbPassword());
            hikari.setMaximumPoolSize(config.dbPoolMaxSize());
            hikari.setMinimumIdle(config.dbPoolMinIdle());
            hikari.setConnectionTimeout(config.dbConnectionTimeoutMs());
            hikari.setIdleTimeout(config.dbIdleTimeoutMs());
            hikari.setMaxLifetime(config.dbMaxLifetimeMs());
            hikari.setConnectionTestQuery("SELECT 1");
            hikari.addDataSourceProperty("useUnicode", "true");
            hikari.addDataSourceProperty("characterEncoding", "utf8");
            hikari.addDataSourceProperty("connectionTimeZone", "UTC");
            hikari.addDataSourceProperty("cachePrepStmts", "true");
            hikari.addDataSourceProperty("prepStmtCacheSize", "250");
            hikari.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");

            HikariDataSource ds = new HikariDataSource(hikari);
            log.info("HikariCP connection pool initialized (maxPoolSize={}, minIdle={}).",
                    config.dbPoolMaxSize(), config.dbPoolMinIdle());
            return new DatabaseManager(ds, null, DEFAULT_MIGRATION_LOCATION);
        } catch (Exception ex) {
            log.error("Failed to initialize database connection pool.", ex);
            return new DatabaseManager(null, "Database connection pool initialization failed.", DEFAULT_MIGRATION_LOCATION);
        }
    }

    /**
     * Wraps an existing DataSource (primarily for integration tests).
     */
    public static DatabaseManager fromDataSource(HikariDataSource dataSource) {
        return fromDataSource(dataSource, DEFAULT_MIGRATION_LOCATION);
    }

    /**
     * Wraps an existing DataSource with custom migration locations (for isolated readiness tests).
     */
    public static DatabaseManager fromDataSource(HikariDataSource dataSource, String... migrationLocations) {
        return new DatabaseManager(
                Objects.requireNonNull(dataSource, "dataSource must not be null"),
                null,
                migrationLocations
        );
    }

    public DataSource getDataSource() {
        if (dataSource == null || dataSource.isClosed()) {
            throw new DatabaseException(configurationError != null
                    ? configurationError
                    : "Database connection pool is not available.");
        }
        return dataSource;
    }

    public Connection getConnection() throws SQLException {
        if (dataSource == null || dataSource.isClosed()) {
            throw new SQLException(configurationError != null
                    ? configurationError
                    : "Database connection pool is not available.");
        }
        return dataSource.getConnection();
    }

    public ReadinessResult checkReadiness() {
        if (dataSource == null || dataSource.isClosed()) {
            String msg = configurationError != null
                    ? configurationError
                    : "Database connection pool is unavailable.";
            Map<String, HealthCheckItem> checks = new LinkedHashMap<>();
            checks.put("database", new HealthCheckItem(HealthStatus.DOWN, msg));
            checks.put("migrations", new HealthCheckItem(HealthStatus.DOWN, "Migration check skipped; database unavailable."));
            return new ReadinessResult(false, checks);
        }

        HealthCheckItem dbCheck;
        HealthCheckItem migrationCheck;

        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ping = conn.prepareStatement("SELECT 1");
                 ResultSet rs = ping.executeQuery()) {
                if (rs.next()) {
                    dbCheck = new HealthCheckItem(HealthStatus.UP, "Database connection verified.");
                } else {
                    dbCheck = new HealthCheckItem(HealthStatus.DOWN, "Database ping returned no result.");
                }
            }

            if (dbCheck.status() == HealthStatus.UP) {
                migrationCheck = checkMigrationState();
            } else {
                migrationCheck = new HealthCheckItem(HealthStatus.DOWN, "Migration check skipped; database ping failed.");
            }
        } catch (SQLException ex) {
            log.warn("Database readiness check failed (SQLState={}).", ex.getSQLState());
            dbCheck = new HealthCheckItem(HealthStatus.DOWN, "Database connection check failed.");
            migrationCheck = new HealthCheckItem(HealthStatus.DOWN, "Migration check skipped; database unavailable.");
        }

        boolean ready = dbCheck.status() == HealthStatus.UP && migrationCheck.status() == HealthStatus.UP;
        Map<String, HealthCheckItem> checks = new LinkedHashMap<>();
        checks.put("database", dbCheck);
        checks.put("migrations", migrationCheck);
        return new ReadinessResult(ready, checks);
    }

    private HealthCheckItem checkMigrationState() {
        try {
            Flyway flyway = Flyway.configure()
                    .dataSource(dataSource)
                    .locations(migrationLocations)
                    .cleanDisabled(true)
                    .load();

            MigrationInfoService info = flyway.info();
            long failedCount = Arrays.stream(info.all())
                    .filter(migration -> migration.getState().isFailed())
                    .count();
            if (failedCount > 0) {
                log.warn("Migration readiness check failed: {} failed migration(s) present.", failedCount);
                return new HealthCheckItem(HealthStatus.DOWN, "Database migration history contains failed entries.");
            }
            if (info.pending().length > 0) {
                log.warn("Migration readiness check failed: {} pending migration(s) detected.", info.pending().length);
                return new HealthCheckItem(HealthStatus.DOWN, "Required database migrations are pending.");
            }
            if (info.applied().length == 0) {
                log.warn("Migration readiness check failed: no applied migrations found.");
                return new HealthCheckItem(HealthStatus.DOWN, "Required database migrations have not been applied.");
            }

            ValidateResult validation = flyway.validateWithResult();
            if (!validation.validationSuccessful) {
                log.warn("Migration readiness validation failed (invalid count={}).",
                        validation.invalidMigrations != null ? validation.invalidMigrations.size() : 0);
                return new HealthCheckItem(HealthStatus.DOWN, "Database migration state is invalid.");
            }

            return new HealthCheckItem(HealthStatus.UP, "Database schema migrations are current and valid.");
        } catch (FlywayException ex) {
            log.warn("Migration readiness check failed: {}", ex.getMessage());
            return new HealthCheckItem(HealthStatus.DOWN, "Database migration state check failed.");
        } catch (RuntimeException ex) {
            log.warn("Unexpected error during migration readiness check.");
            return new HealthCheckItem(HealthStatus.DOWN, "Database migration state check failed.");
        }
    }

    @Override
    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            log.info("Shutting down HikariCP connection pool.");
            dataSource.close();
        }
    }

    public record ReadinessResult(boolean ready, Map<String, HealthCheckItem> checks) {
    }
}
