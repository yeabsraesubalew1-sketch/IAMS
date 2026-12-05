package et.edu.dbu.iams.desktop.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DesktopConfigTest {

    @Test
    void loadsDefaultsAndPermitsLoopbackHttpAndNonLoopbackHttps() {
        DesktopConfig defaults = DesktopConfig.fromSources(Map.of(), new Properties(), new Properties());
        assertEquals("http://127.0.0.1:8080/iams-server", defaults.backendBaseUri().toString());
        assertEquals(Duration.ofMillis(5_000), defaults.connectTimeout());
        assertEquals(Duration.ofMillis(10_000), defaults.requestTimeout());

        DesktopConfig localhost = DesktopConfig.fromSources(
                Map.of("IAMS_BACKEND_URL", "http://localhost:8080/iams-server/"),
                new Properties(),
                new Properties()
        );
        assertEquals("http://localhost:8080/iams-server", localhost.backendBaseUri().toString());

        DesktopConfig ipv6Loopback = DesktopConfig.fromSources(
                Map.of("IAMS_BACKEND_URL", "http://[::1]:8080/iams-server"),
                new Properties(),
                new Properties()
        );
        assertEquals("http://[::1]:8080/iams-server", ipv6Loopback.backendBaseUri().toString());

        DesktopConfig httpsRemote = DesktopConfig.fromSources(
                Map.of("IAMS_BACKEND_URL", "https://iams.dbu.edu.et:8443/iams-server"),
                new Properties(),
                new Properties()
        );
        assertEquals("https://iams.dbu.edu.et:8443/iams-server", httpsRemote.backendBaseUri().toString());
    }

    @Test
    void rejectsNonLoopbackHttpAndInvalidSchemes() {
        assertThrows(IllegalArgumentException.class, () -> DesktopConfig.fromSources(
                Map.of("IAMS_BACKEND_URL", "http://iams.dbu.edu.et:8080/iams-server"),
                new Properties(),
                new Properties()
        ));

        assertThrows(IllegalArgumentException.class, () -> DesktopConfig.fromSources(
                Map.of("IAMS_BACKEND_URL", "http://192.168.1.50:8080/iams-server"),
                new Properties(),
                new Properties()
        ));

        assertThrows(IllegalArgumentException.class, () -> DesktopConfig.fromSources(
                Map.of("IAMS_BACKEND_URL", "ftp://localhost:8080"),
                new Properties(),
                new Properties()
        ));
    }

    @Test
    void loadsFromExternalPropertiesFile(@TempDir Path tempDir) throws Exception {
        Path cfg = tempDir.resolve("desktop.properties");
        Files.writeString(cfg, """
                iams.backend.url=https://assets.dbu.edu.et/iams-server
                iams.client.connectTimeoutMs=3000
                iams.client.requestTimeoutMs=7500
                """);

        DesktopConfig loaded = DesktopConfig.load(
                Map.of("IAMS_DESKTOP_CONFIG", cfg.toString()),
                new Properties()
        );
        assertEquals("https://assets.dbu.edu.et/iams-server", loaded.backendBaseUri().toString());
        assertEquals(Duration.ofMillis(3_000), loaded.connectTimeout());
        assertEquals(Duration.ofMillis(7_500), loaded.requestTimeout());
    }
}
