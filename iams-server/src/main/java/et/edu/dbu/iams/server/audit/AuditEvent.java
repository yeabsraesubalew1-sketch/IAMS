package et.edu.dbu.iams.server.audit;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable audit event contract persisted to {@code audit_log}.
 * Sensitive credential keys are rejected from before/after summaries.
 */
public record AuditEvent(
        Long eventId,
        Instant occurredAt,
        String actorType,
        Long actingUserId,
        String institutionalPersonId,
        AuditCategory category,
        String actionType,
        String targetEntityType,
        String targetEntityId,
        Map<String, Object> beforeSummary,
        Map<String, Object> afterSummary,
        String reason,
        String requestId
) {
    private static final Set<String> FORBIDDEN_SUMMARY_KEYS = Set.of(
            "password",
            "passwordhash",
            "secret",
            "sessionid",
            "sessiontoken",
            "token",
            "credential",
            "credentials"
    );

    public AuditEvent {
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        requireNonBlank(actorType, "actorType");
        Objects.requireNonNull(category, "category must not be null");
        requireNonBlank(actionType, "actionType");
        requireNonBlank(targetEntityType, "targetEntityType");
        requireNonBlank(requestId, "requestId");

        actorType = actorType.trim();
        actionType = actionType.trim();
        targetEntityType = targetEntityType.trim();
        requestId = requestId.trim();
        institutionalPersonId = normalizeBlank(institutionalPersonId);
        targetEntityId = normalizeBlank(targetEntityId);
        reason = normalizeBlank(reason);

        beforeSummary = sanitizeSummary(beforeSummary, "beforeSummary");
        afterSummary = sanitizeSummary(afterSummary, "afterSummary");
    }

    public static Builder builder() {
        return new Builder();
    }

    private static Map<String, Object> sanitizeSummary(Map<String, Object> summary, String fieldName) {
        if (summary == null) {
            return null;
        }
        validateNoSensitiveKeys(summary, fieldName);
        return Collections.unmodifiableMap(new LinkedHashMap<>(summary));
    }

    @SuppressWarnings("unchecked")
    private static void validateNoSensitiveKeys(Map<?, ?> map, String path) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() == null) {
                throw new IllegalArgumentException(path + " must not contain null keys");
            }
            String key = entry.getKey().toString().trim().toLowerCase(Locale.ROOT);
            if (FORBIDDEN_SUMMARY_KEYS.contains(key)) {
                throw new IllegalArgumentException(
                        "Sensitive field '" + entry.getKey() + "' is not permitted in audit summaries."
                );
            }
            if (entry.getValue() instanceof Map<?, ?> nested) {
                validateNoSensitiveKeys(nested, path + "." + key);
            }
        }
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    private static String normalizeBlank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public static final class Builder {
        private Long eventId;
        private Instant occurredAt = Instant.now();
        private String actorType;
        private Long actingUserId;
        private String institutionalPersonId;
        private AuditCategory category;
        private String actionType;
        private String targetEntityType;
        private String targetEntityId;
        private Map<String, Object> beforeSummary;
        private Map<String, Object> afterSummary;
        private String reason;
        private String requestId;

        private Builder() {
        }

        public Builder eventId(Long eventId) {
            this.eventId = eventId;
            return this;
        }

        public Builder occurredAt(Instant occurredAt) {
            this.occurredAt = occurredAt;
            return this;
        }

        public Builder actorType(String actorType) {
            this.actorType = actorType;
            return this;
        }

        public Builder actingUserId(Long actingUserId) {
            this.actingUserId = actingUserId;
            return this;
        }

        public Builder institutionalPersonId(String institutionalPersonId) {
            this.institutionalPersonId = institutionalPersonId;
            return this;
        }

        public Builder category(AuditCategory category) {
            this.category = category;
            return this;
        }

        public Builder actionType(String actionType) {
            this.actionType = actionType;
            return this;
        }

        public Builder targetEntityType(String targetEntityType) {
            this.targetEntityType = targetEntityType;
            return this;
        }

        public Builder targetEntityId(String targetEntityId) {
            this.targetEntityId = targetEntityId;
            return this;
        }

        public Builder beforeSummary(Map<String, Object> beforeSummary) {
            this.beforeSummary = beforeSummary;
            return this;
        }

        public Builder afterSummary(Map<String, Object> afterSummary) {
            this.afterSummary = afterSummary;
            return this;
        }

        public Builder reason(String reason) {
            this.reason = reason;
            return this;
        }

        public Builder requestId(String requestId) {
            this.requestId = requestId;
            return this;
        }

        public AuditEvent build() {
            return new AuditEvent(
                    eventId,
                    occurredAt,
                    actorType,
                    actingUserId,
                    institutionalPersonId,
                    category,
                    actionType,
                    targetEntityType,
                    targetEntityId,
                    beforeSummary,
                    afterSummary,
                    reason,
                    requestId
            );
        }
    }
}
