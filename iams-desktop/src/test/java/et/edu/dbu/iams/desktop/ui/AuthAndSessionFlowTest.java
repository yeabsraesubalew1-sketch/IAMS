package et.edu.dbu.iams.desktop.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpServer;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.SessionInfoResponse;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.desktop.IamsDesktopApp;
import et.edu.dbu.iams.desktop.config.DesktopConfig;
import et.edu.dbu.iams.desktop.http.ApiClientException;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.application.Platform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies desktop bootstrap setup, cookie-backed login/logout lifecycle, 401 session-expiry UI transitions,
 * capability-scoped navigation, and absence of database/hashing dependencies in iams-desktop.
 */
class AuthAndSessionFlowTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private HttpServer server;

    @BeforeAll
    static void initFx() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        try {
            Platform.startup(latch::countDown);
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (IllegalStateException ignored) {
        }
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void bootstrapLoginLogoutAndSessionExpiryFlowWorksEndToEndOverHttp() throws Exception {
        AtomicBoolean bootstrapAvail = new AtomicBoolean(true);
        AtomicBoolean sessionValid = new AtomicBoolean(false);
        AtomicReference<String> receivedAuthCookie = new AtomicReference<>();

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/api/v1/bootstrap/status", ex -> {
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-bs-status");
            writeJson(ex, 200, "{\"available\":" + bootstrapAvail.get() + "}");
        });

        server.createContext("/api/v1/bootstrap", ex -> {
            String challenge = ex.getRequestHeaders().getFirst(TransportHeaders.BOOTSTRAP_CHALLENGE);
            if (!"valid-challenge-1".equals(challenge) || !bootstrapAvail.compareAndSet(true, false)) {
                ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
                ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-bs-deny");
                writeJson(ex, 403, "{\"error\":{\"code\":\"FORBIDDEN\",\"message\":\"Denied\",\"requestId\":\"req-bs-deny\",\"details\":{}}}");
                return;
            }
            UserSummaryDto created = new UserSummaryDto(
                    1L, "DBU-ADM-1", "rootadmin", "rootadmin@dbu.edu.et", "Root Admin",
                    AccountStatus.ACTIVE, 1L, Set.of(AffiliationCode.EMPLOYEE),
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), Set.of(), null,
                    Instant.now(), Instant.now()
            );
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-bs-ok");
            writeJson(ex, 201, MAPPER.writeValueAsString(created));
        });

        server.createContext("/api/v1/auth/login", ex -> {
            sessionValid.set(true);
            ex.getResponseHeaders().add("Set-Cookie", "IAMS_SESSION=tok-abc-123; Path=/api/v1; HttpOnly; SameSite=Strict");
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-login-ok");
            SessionInfoResponse info = new SessionInfoResponse(
                    1L, "DBU-ADM-1", "rootadmin", "Root Admin",
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                    Set.of(AffiliationCode.EMPLOYEE),
                    Set.of(),
                    null,
                    Set.of(CapabilityCode.USER_ACCOUNT_MANAGE, CapabilityCode.USER_ACCOUNT_READ),
                    30
            );
            writeJson(ex, 200, MAPPER.writeValueAsString(info));
        });

        server.createContext("/api/v1/auth/session", ex -> {
            String cookie = ex.getRequestHeaders().getFirst("Cookie");
            receivedAuthCookie.set(cookie);
            ex.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            if (!sessionValid.get() || cookie == null || !cookie.contains("IAMS_SESSION=tok-abc-123")) {
                ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-401");
                writeJson(ex, 401, "{\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"Expired\",\"requestId\":\"req-401\",\"details\":{}}}");
                return;
            }
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-sess-ok");
            SessionInfoResponse info = new SessionInfoResponse(
                    1L, "DBU-ADM-1", "rootadmin", "Root Admin",
                    Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR),
                    Set.of(AffiliationCode.EMPLOYEE),
                    Set.of(),
                    null,
                    Set.of(CapabilityCode.USER_ACCOUNT_MANAGE, CapabilityCode.USER_ACCOUNT_READ),
                    30
            );
            writeJson(ex, 200, MAPPER.writeValueAsString(info));
        });

        server.createContext("/api/v1/auth/logout", ex -> {
            sessionValid.set(false);
            ex.getResponseHeaders().add("Set-Cookie", "IAMS_SESSION=; Path=/api/v1; HttpOnly; Max-Age=0");
            ex.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-logout");
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });

        server.start();

        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(2), Duration.ofSeconds(5));
        IamsHttpClient client = new IamsHttpClient(config);

        var loaded = runOnFxAndWait(() -> IamsDesktopApp.loadShell(config, client));
        MainShellController controller = loaded.controller();

        // 1. Startup sees unauthenticated -> checks bootstrap availability
        SessionInfoResponse initial = runOnFxAndWait(controller::initializeSessionAsync).get(5, TimeUnit.SECONDS);
        assertNull(initial);
        Thread.sleep(100);
        assertTrue(controller.isBootstrapAvailable());

        // 2. Execute bootstrap
        UserSummaryDto createdAdmin = runOnFxAndWait(() -> controller.bootstrapAsync(
                "valid-challenge-1",
                new BootstrapAdminRequest("DBU-ADM-1", "rootadmin", "rootadmin@dbu.edu.et", "Root Admin", "StrongPassw0rd123")
        )).get(5, TimeUnit.SECONDS);
        assertEquals("rootadmin", createdAdmin.username());
        assertFalse(controller.isBootstrapAvailable());

        // 3. Login stores session cookie & reveals capability-gated navigation
        SessionInfoResponse loggedIn = runOnFxAndWait(() -> controller.loginAsync("rootadmin", "StrongPassw0rd123"))
                .get(5, TimeUnit.SECONDS);
        assertEquals("rootadmin", loggedIn.username());
        assertNotNull(runOnFxAndWait(controller::getCurrentSession));
        assertTrue(runOnFxAndWait(() -> controller.getNavigationItems().stream()
                .anyMatch(i -> MainShellController.NAV_USERS_ID.equals(i.id()))));

        // 4. Shared CookieManager attaches IAMS_SESSION on subsequent protected call
        SessionInfoResponse refreshed = client.getCurrentSession().get(5, TimeUnit.SECONDS);
        assertEquals("rootadmin", refreshed.username());
        assertTrue(receivedAuthCookie.get().contains("IAMS_SESSION=tok-abc-123"));

        // 5. Simulate server-side session invalidation -> 401 transitions controller back to unauthenticated login view
        sessionValid.set(false);
        CompletionException ex = assertThrows(CompletionException.class,
                () -> client.getCurrentSession().join());
        assertEquals(401, ((ApiClientException) ex.getCause()).getStatusCode());
        assertNull(runOnFxAndWait(controller::getCurrentSession));
        assertEquals(MainShellController.NAV_ACCESS_ID, runOnFxAndWait(controller::getSelectedNavigationId));

        // 6. Re-login then explicit logout clears cookie
        runOnFxAndWait(() -> controller.loginAsync("rootadmin", "StrongPassw0rd123")).get(5, TimeUnit.SECONDS);
        assertNotNull(runOnFxAndWait(controller::getCurrentSession));
        runOnFxAndWait(controller::logoutAsync).get(5, TimeUnit.SECONDS);
        assertNull(runOnFxAndWait(controller::getCurrentSession));
        assertTrue(client.cookieManager().getCookieStore().getCookies().isEmpty());
    }

    @Test
    void desktopModuleContainsNoDatabaseDriverOrPasswordHashingLibrary() throws IOException {
        Path pomPath = Path.of("pom.xml");
        if (!Files.isRegularFile(pomPath)) {
            pomPath = Path.of("iams-desktop/pom.xml");
        }
        String pom = Files.readString(pomPath);
        assertFalse(pom.contains("mysql-connector-j"));
        assertFalse(pom.contains("bcprov-jdk18on"));
        assertFalse(pom.contains("HikariCP"));

        assertThrows(ClassNotFoundException.class, () -> Class.forName("com.mysql.cj.jdbc.Driver"));
        assertThrows(ClassNotFoundException.class, () -> Class.forName("org.bouncycastle.crypto.generators.Argon2BytesGenerator"));
    }

    private static void writeJson(com.sun.net.httpserver.HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static <T> T runOnFxAndWait(java.util.concurrent.Callable<T> action) throws Exception {
        if (Platform.isFxApplicationThread()) {
            return action.call();
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<T> res = new AtomicReference<>();
        AtomicReference<Throwable> err = new AtomicReference<>();
        Platform.runLater(() -> {
            try {
                res.set(action.call());
            } catch (Throwable t) {
                err.set(t);
            } finally {
                latch.countDown();
            }
        });
        assertTrue(latch.await(10, TimeUnit.SECONDS));
        if (err.get() != null) {
            throw err.get() instanceof Exception e ? e : new RuntimeException(err.get());
        }
        return res.get();
    }
}
