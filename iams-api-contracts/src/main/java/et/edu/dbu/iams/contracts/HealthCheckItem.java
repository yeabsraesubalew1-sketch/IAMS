package et.edu.dbu.iams.contracts;

import java.util.Objects;

/**
 * Status of an individual readiness dependency check.
 */
public record HealthCheckItem(
        HealthStatus status,
        String message
) {
    public HealthCheckItem {
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(message, "message must not be null");
    }
}
