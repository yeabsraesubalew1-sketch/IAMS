package et.edu.dbu.iams.server.db;

import et.edu.dbu.iams.server.config.ServerConfig;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.output.MigrateResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;

/**
 * Explicit Flyway migration CLI runner using dedicated migration credentials
 * separate from runtime application credentials.
 */
public final class MigrationRunner {

    private static final Logger log = LoggerFactory.getLogger(MigrationRunner.class);
    private static final String MIGRATION_LOCATIONS = "classpath:db/migration";

    private MigrationRunner() {
    }

    public static void main(String[] args) {
        String command = args.length > 0 ? args[0].trim().toLowerCase() : "migrate";
        try {
            MigrationConfig config = loadConfig();
            Flyway flyway = buildFlyway(config);
            switch (command) {
                case "migrate" -> {
                    MigrateResult result = flyway.migrate();
                    log.info("Flyway migration completed: migrationsExecuted={}, targetSchemaVersion={}",
                            result.migrationsExecuted, result.targetSchemaVersion);
                }
                case "validate" -> {
                    flyway.validate();
                    log.info("Flyway schema validation succeeded.");
                }
                case "info" -> {
                    for (MigrationInfo info : flyway.info().all()) {
                        log.info("Migration {} ({}) -> state={}",
                                info.getVersion(), info.getDescription(), info.getState());
                    }
                }
                default -> {
                    log.error("Unsupported migration command '{}'. Supported: migrate, validate, info", command);
                    System.exit(2);
                }
            }
        } catch (Exception ex) {
            log.error("Flyway execution failed for command '{}'.", command, ex);
            System.exit(1);
        }
    }

    public static Flyway buildFlyway(MigrationConfig config) {
        return Flyway.configure()
                .dataSource(config.url(), config.user(), config.password())
                .locations(MIGRATION_LOCATIONS)
                .baselineOnMigrate(false)
                .validateOnMigrate(true)
                .cleanDisabled(true)
                .load();
    }

    public static MigrateResult migrate(String url, String user, String password) {
        return buildFlyway(new MigrationConfig(url, user, password)).migrate();
    }

    public static MigrationConfig loadConfig() {
        Map<String, String> env = System.getenv();
        Properties sysProps = System.getProperties();
        Properties fileProps = loadOptionalFile(env, sysProps);

        String url = ServerConfig.lookup("IAMS_MIGRATION_DB_URL", "iams.migration.db.url", env, sysProps, fileProps);
        String user = ServerConfig.lookup("IAMS_MIGRATION_DB_USER", "iams.migration.db.user", env, sysProps, fileProps);
        String password = ServerConfig.lookup("IAMS_MIGRATION_DB_PASSWORD", "iams.migration.db.password", env, sysProps, fileProps);

        if (isBlank(url) || isBlank(user) || password == null) {
            throw new IllegalStateException(
                    "Missing migration credentials. Set IAMS_MIGRATION_DB_URL, "
                            + "IAMS_MIGRATION_DB_USER, and IAMS_MIGRATION_DB_PASSWORD."
            );
        }
        return new MigrationConfig(url, user, password);
    }

    private static Properties loadOptionalFile(Map<String, String> env, Properties sysProps) {
        Properties props = new Properties();
        String explicit = ServerConfig.lookup("IAMS_MIGRATION_CONFIG", "iams.migration.config", env, sysProps, null);
        if (isBlank(explicit)) {
            explicit = ServerConfig.lookup("IAMS_SERVER_CONFIG", "iams.server.config", env, sysProps, null);
        }
        Path path = !isBlank(explicit) ? Path.of(explicit) : Path.of("iams-migration.properties");
        if (!Files.isRegularFile(path)) {
            return props;
        }
        try (InputStream in = Files.newInputStream(path)) {
            props.load(in);
            return props;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read migration properties file: " + path, ex);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    public record MigrationConfig(String url, String user, String password) {
    }
}
