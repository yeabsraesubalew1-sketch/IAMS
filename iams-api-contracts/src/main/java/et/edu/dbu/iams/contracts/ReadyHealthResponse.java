package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Readiness probe response returned by {@code GET /api/v1/health/ready}.
 */
public record ReadyHealthResponse(
        HealthStatus status,
        String service,
        String version,
        Instant timestamp,
        String requestId,
        Map<String, HealthCheckItem> checks
) {
    public ReadyHealthResponse {
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(service, "service must not be null");
        Objects.requireNonNull(version, "version must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        checks = checks == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(checks));
    }
}
