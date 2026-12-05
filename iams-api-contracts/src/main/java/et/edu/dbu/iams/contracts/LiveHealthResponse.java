package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.util.Objects;

/**
 * Liveness probe response returned by {@code GET /api/v1/health/live}.
 */
public record LiveHealthResponse(
        HealthStatus status,
        String service,
        String version,
        Instant timestamp,
        String requestId
) {
    public LiveHealthResponse {
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(service, "service must not be null");
        Objects.requireNonNull(version, "version must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
    }
}
