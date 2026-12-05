package et.edu.dbu.iams.desktop.http;

import com.sun.net.httpserver.HttpServer;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.HealthStatus;
import et.edu.dbu.iams.contracts.LiveHealthResponse;
import et.edu.dbu.iams.contracts.ReadyHealthResponse;
import et.edu.dbu.iams.contracts.TransportHeaders;
import et.edu.dbu.iams.desktop.config.DesktopConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IamsHttpClientTest {

    private HttpServer server;
    private IamsHttpClient client;
    private final AtomicReference<String> receivedCookie = new AtomicReference<>();

    @BeforeEach
    void startMockServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        DesktopConfig config = new DesktopConfig(
                URI.create("http://127.0.0.1:" + port),
                Duration.ofSeconds(2),
                Duration.ofSeconds(5)
        );
        client = new IamsHttpClient(config);

        server.createContext("/api/v1/health/live", exchange -> {
            exchange.getResponseHeaders().add("Set-Cookie", "IAMSSID=opaque-test-cookie; Path=/; HttpOnly");
            exchange.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-live-1");
            exchange.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            String json = """
                    {"status":"UP","service":"iams-server","version":"1.0.0-M00","timestamp":"2026-12-04T20:00:00Z","requestId":"req-live-1"}
                    """;
            writeBytes(exchange, 200, json);
        });

        server.createContext("/api/v1/health/ready", exchange -> {
            List<String> cookies = exchange.getRequestHeaders().get("Cookie");
            if (cookies != null && !cookies.isEmpty()) {
                receivedCookie.set(String.join("; ", cookies));
            }
            exchange.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-ready-1");
            exchange.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            String json = """
                    {"status":"DOWN","service":"iams-server","version":"1.0.0-M00","timestamp":"2026-12-04T20:00:01Z","requestId":"req-ready-1","checks":{"database":{"status":"DOWN","message":"Database connection check failed."}}}
                    """;
            writeBytes(exchange, 503, json);
        });

        server.createContext("/api/v1/error-sample", exchange -> {
            exchange.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-err-403");
            exchange.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            String json = """
                    {"error":{"code":"FORBIDDEN","message":"Access denied.","requestId":"req-err-403","details":{"scope":"dept"}}}
                    """;
            writeBytes(exchange, 403, json);
        });

        server.createContext("/api/v1/delayed", exchange -> {
            try {
                Thread.sleep(350);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.getResponseHeaders().add(TransportHeaders.REQUEST_ID, "req-delay-1");
            exchange.getResponseHeaders().add("Content-Type", TransportHeaders.CONTENT_TYPE_JSON);
            String json = """
                    {"status":"UP","service":"iams-server","version":"1.0.0-M00","timestamp":"2026-12-04T20:00:02Z","requestId":"req-delay-1"}
                    """;
            writeBytes(exchange, 200, json);
        });

        server.start();
    }

    @AfterEach
    void stopMockServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void parsesLiveAndDownReadinessAndRetainsCookies() throws Exception {
        LiveHealthResponse live = client.checkLiveHealth().get(5, TimeUnit.SECONDS);
        assertEquals(HealthStatus.UP, live.status());
        assertEquals("req-live-1", live.requestId());

        ReadyHealthResponse ready = client.checkReadyHealth().get(5, TimeUnit.SECONDS);
        assertEquals(HealthStatus.DOWN, ready.status());
        assertEquals(HealthStatus.DOWN, ready.checks().get("database").status());
        assertNotNull(receivedCookie.get());
        assertTrue(receivedCookie.get().contains("IAMSSID=opaque-test-cookie"));
    }

    @Test
    void mapsStructuredApiErrorsToApiClientException() {
        CompletableFuture<LiveHealthResponse> future =
                client.sendAsync("GET", "/api/v1/error-sample", null, LiveHealthResponse.class);

        CompletionException wrapped = assertThrows(CompletionException.class, future::join);
        assertTrue(wrapped.getCause() instanceof ApiClientException);
        ApiClientException ex = (ApiClientException) wrapped.getCause();
        assertEquals(403, ex.getStatusCode());
        assertEquals(ApiErrorCodes.FORBIDDEN, ex.getApiError().code());
        assertEquals("req-err-403", ex.getRequestId());
    }

    @Test
    void sendAsyncReturnsImmediatelyWithoutBlockingCaller() throws Exception {
        long start = System.nanoTime();
        CompletableFuture<LiveHealthResponse> future =
                client.sendAsync("GET", "/api/v1/delayed", null, LiveHealthResponse.class);
        long dispatchMs = (System.nanoTime() - start) / 1_000_000L;

        assertTrue(dispatchMs < 250, "Async dispatch took unexpectedly long: " + dispatchMs + " ms");
        LiveHealthResponse response = future.get(5, TimeUnit.SECONDS);
        assertEquals(HealthStatus.UP, response.status());
    }

    private static void writeBytes(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
