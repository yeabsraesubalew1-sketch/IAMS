package et.edu.dbu.iams.desktop.ui;

import com.sun.net.httpserver.HttpServer;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.desktop.IamsDesktopApp;
import et.edu.dbu.iams.desktop.config.DesktopConfig;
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
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JavaFX smoke tests verifying shell initialization, asynchronous health updates,
 * UI thread responsiveness under delayed backend responses, and error presentation.
 */
class DesktopShellSmokeTest {

    private HttpServer server;

    @BeforeAll
    static void initJavaFxToolkit() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        try {
            Platform.startup(latch::countDown);
            assertTrue(latch.await(10, TimeUnit.SECONDS), "JavaFX toolkit failed to start");
        } catch (IllegalStateException alreadyStarted) {
            // Toolkit already initialized in this JVM
        }
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shellLoadsUpdatesHealthAsynchronouslyAndKeepsUiThreadResponsiveDuringDelay() throws Exception {
        CountDownLatch backendDelayGate = new CountDownLatch(1);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/api/v1/health/live", exchange -> {
            try {
                backendDelayGate.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-smoke-live");
            exchange.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            String json = """
                    {"status":"UP","service":"iams-server","version":"1.0.0-M00","timestamp":"2026-12-04T20:00:00Z","requestId":"req-smoke-live"}
                    """;
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });

        server.createContext("/api/v1/health/ready", exchange -> {
            exchange.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-smoke-ready");
            exchange.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            String json = """
                    {"status":"UP","service":"iams-server","version":"1.0.0-M00","timestamp":"2026-12-04T20:00:00Z","requestId":"req-smoke-ready","checks":{"database":{"status":"UP","message":"OK"},"migrations":{"status":"UP","message":"V1"}}}
                    """;
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();

        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + port),
                Duration.ofSeconds(2),
                Duration.ofSeconds(5)
        );
        IamsHttpClient httpClient = new IamsHttpClient(config);

        IamsDesktopApp.LoadedShell loaded = runOnFxAndWait(() -> {
            try {
                return IamsDesktopApp.loadShell(config, httpClient);
            } catch (IOException ex) {
                throw new RuntimeException(ex);
            }
        });

        MainShellController controller = loaded.controller();
        assertNotNull(loaded.root());
        assertFalse(controller.getNavigationItems().isEmpty());

        // Start async health check on FX thread while backend is blocked at backendDelayGate
        CompletableFuture<Void> refreshFuture = runOnFxAndWait(controller::refreshBackendHealth);

        // Verify FX thread processes another UI task immediately without blocking on HTTP I/O
        long pingStart = System.nanoTime();
        String badgeWhileLoading = runOnFxAndWait(() -> {
            assertTrue(controller.isLoadingIndicatorVisible());
            return controller.getConnectivityBadgeText();
        });
        long fxLatencyMs = (System.nanoTime() - pingStart) / 1_000_000L;

        assertEquals("Checking backend...", badgeWhileLoading);
        assertTrue(fxLatencyMs < 500, "FX thread was blocked while network call was in flight: " + fxLatencyMs + " ms");

        // Release backend response and wait for completion
        backendDelayGate.countDown();
        refreshFuture.get(5, TimeUnit.SECONDS);

        String finalBadge = runOnFxAndWait(controller::getConnectivityBadgeText);
        String finalLive = runOnFxAndWait(controller::getLiveStatusText);
        String finalReady = runOnFxAndWait(controller::getReadyStatusText);
        boolean loadingAfter = runOnFxAndWait(controller::isLoadingIndicatorVisible);

        assertEquals("Connected (Ready)", finalBadge);
        assertTrue(finalLive.startsWith("UP"));
        assertEquals("UP", finalReady);
        assertFalse(loadingAfter);
    }

    @Test
    void shellReportsDisconnectedGracefullyWhenBackendIsUnreachable() throws Exception {
        int unusedPort;
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }
        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + unusedPort),
                Duration.ofSeconds(1),
                Duration.ofSeconds(2)
        );
        IamsDesktopApp.LoadedShell loaded = runOnFxAndWait(() -> {
            try {
                return IamsDesktopApp.loadShell(config, new IamsHttpClient(config));
            } catch (IOException ex) {
                throw new RuntimeException(ex);
            }
        });

        MainShellController controller = loaded.controller();
        CompletableFuture<Void> refreshFuture = runOnFxAndWait(controller::refreshBackendHealth);
        refreshFuture.get(5, TimeUnit.SECONDS);

        String badge = runOnFxAndWait(controller::getConnectivityBadgeText);
        assertEquals("Disconnected", badge);
    }

    private static <T> T runOnFxAndWait(java.util.concurrent.Callable<T> action) throws Exception {
        if (Platform.isFxApplicationThread()) {
            return action.call();
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        Platform.runLater(() -> {
            try {
                result.set(action.call());
            } catch (Throwable t) {
                error.set(t);
            } finally {
                latch.countDown();
            }
        });
        assertTrue(latch.await(10, TimeUnit.SECONDS), "Timed out waiting for FX Application Thread");
        if (error.get() != null) {
            if (error.get() instanceof Exception ex) {
                throw ex;
            }
            throw new RuntimeException(error.get());
        }
        return result.get();
    }
}
