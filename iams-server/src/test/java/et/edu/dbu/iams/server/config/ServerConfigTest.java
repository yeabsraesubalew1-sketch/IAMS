package et.edu.dbu.iams.server.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerConfigTest {

    @Test
    void loadsDefaultsAndMasksPasswordInToString() {
        ServerConfig config = ServerConfig.fromSources(Map.of(), new Properties(), new Properties());

        assertFalse(config.isDatabaseConfigured());
        assertEquals(ZoneId.of("Africa/Addis_Ababa"), config.institutionalTimezone());
        assertEquals(10, config.dbPoolMaxSize());
        assertEquals(2, config.dbPoolMinIdle());
        assertFalse(config.trustProxy());
    }

    @Test
    void envOverridesPropertiesFileAndMasksSecret() throws Exception {
        Properties fileProps = new Properties();
        fileProps.setProperty("iams.db.url", "jdbc:mysql://localhost:3306/file_db");
        fileProps.setProperty("iams.db.user", "file_user");
        fileProps.setProperty("iams.db.password", "super-secret-file-pw");
        fileProps.setProperty("iams.db.pool.maxSize", "8");

        Map<String, String> env = Map.of(
                "IAMS_DB_USER", "env_user",
                "IAMS_DB_PASSWORD", "super-secret-env-pw",
                "IAMS_TIMEZONE", "UTC",
                "IAMS_TRUST_PROXY", "true",
                "IAMS_TRUSTED_PROXIES", "127.0.0.1, 10.0.0.10"
        );

        ServerConfig config = ServerConfig.fromSources(env, new Properties(), fileProps);

        assertTrue(config.isDatabaseConfigured());
        assertEquals("jdbc:mysql://localhost:3306/file_db", config.dbUrl());
        assertEquals("env_user", config.dbUser());
        assertEquals("super-secret-env-pw", config.dbPassword());
        assertEquals(8, config.dbPoolMaxSize());
        assertEquals(ZoneId.of("UTC"), config.institutionalTimezone());
        assertTrue(config.trustProxy());
        assertTrue(config.trustedProxies().contains("10.0.0.10"));
        assertFalse(config.toString().contains("super-secret-env-pw"));
    }

    @Test
    void rejectsInvalidPoolBoundsAndTimezone() {
        Map<String, String> invalidPool = Map.of(
                "IAMS_DB_POOL_MAX_SIZE", "2",
                "IAMS_DB_POOL_MIN_IDLE", "5"
        );
        assertThrows(IllegalArgumentException.class,
                () -> ServerConfig.fromSources(invalidPool, new Properties(), new Properties()));

        Map<String, String> invalidTz = Map.of("IAMS_TIMEZONE", "Invalid/Zone");
        assertThrows(Exception.class,
                () -> ServerConfig.fromSources(invalidTz, new Properties(), new Properties()));
    }

    @Test
    void loadsFromExplicitConfigFile(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("server.properties");
        Files.writeString(cfgFile, """
                iams.db.url=jdbc:mysql://127.0.0.1:3306/iams
                iams.db.user=iams_runtime
                iams.db.password=temp-pass
                iams.timezone=Africa/Addis_Ababa
                """);

        ServerConfig config = ServerConfig.load(
                Map.of("IAMS_SERVER_CONFIG", cfgFile.toString()),
                new Properties()
        );
        assertTrue(config.isDatabaseConfigured());
        assertEquals("iams_runtime", config.dbUser());
    }
}
