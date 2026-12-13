package et.edu.dbu.iams.server.integration;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable M03 pending audit descriptor produced by
 * {@link AcquisitionRegistrationGateway#lockAndConsumeRegistrableQuantity} and consumed exclusively by
 * {@link AcquisitionRegistrationGateway#appendRegistrationAudits}.
 */
public record PendingRegistrationAudit(
        Instant occurredAt,
        String actionType,
        String targetEntityType,
        String targetEntityId,
        Map<String, Object> beforeSummary,
        Map<String, Object> afterSummary,
        String reason
) {
    public PendingRegistrationAudit {
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        if (actionType == null || actionType.isBlank()) {
            throw new IllegalArgumentException("actionType must not be blank");
        }
        if (targetEntityType == null || targetEntityType.isBlank()) {
            throw new IllegalArgumentException("targetEntityType must not be blank");
        }
        Objects.requireNonNull(targetEntityId, "targetEntityId must not be null");
        beforeSummary = copyMap(beforeSummary);
        afterSummary = copyMap(afterSummary);
    }

    private static Map<String, Object> copyMap(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
