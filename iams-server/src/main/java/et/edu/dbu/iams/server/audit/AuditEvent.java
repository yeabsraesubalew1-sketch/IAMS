package et.edu.dbu.iams.server.audit;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable audit event contract persisted to {@code audit_log}.
 * Summaries are deeply copied into unmodifiable structures and sensitive
 * credential keys are rejected recursively across maps, collections, and arrays.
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
        return copyAndSanitizeMap(summary, fieldName);
    }

    private static Map<String, Object> copyAndSanitizeMap(Map<?, ?> source, String path) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            Object rawKey = entry.getKey();
            if (rawKey == null) {
                throw new IllegalArgumentException(path + " must not contain null keys");
            }
            if (!(rawKey instanceof String keyStr)) {
                throw new IllegalArgumentException(path + " map keys must be strings, found: " + rawKey.getClass().getName());
            }
            String normalizedKey = normalizeKeyForCheck(keyStr);
            if (FORBIDDEN_SUMMARY_KEYS.contains(normalizedKey)) {
                throw new IllegalArgumentException(
                        "Sensitive field '" + keyStr + "' is not permitted in audit summaries."
                );
            }
            Object sanitizedValue = copyAndSanitizeValue(entry.getValue(), path + "." + keyStr);
            copy.put(keyStr, sanitizedValue);
        }
        return Collections.unmodifiableMap(copy);
    }

    private static List<Object> copyAndSanitizeCollection(Collection<?> source, String path) {
        List<Object> copy = new ArrayList<>(source.size());
        int index = 0;
        for (Object element : source) {
            copy.add(copyAndSanitizeValue(element, path + "[" + index + "]"));
            index++;
        }
        return Collections.unmodifiableList(copy);
    }

    private static List<Object> copyAndSanitizeArray(Object array, String path) {
        int length = Array.getLength(array);
        List<Object> copy = new ArrayList<>(length);
        for (int i = 0; i < length; i++) {
            copy.add(copyAndSanitizeValue(Array.get(array, i), path + "[" + i + "]"));
        }
        return Collections.unmodifiableList(copy);
    }

    private static Object copyAndSanitizeValue(Object value, String path) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> nestedMap) {
            return copyAndSanitizeMap(nestedMap, path);
        }
        if (value instanceof Collection<?> nestedCollection) {
            return copyAndSanitizeCollection(nestedCollection, path);
        }
        if (value.getClass().isArray()) {
            return copyAndSanitizeArray(value, path);
        }
        if (isImmutableScalar(value)) {
            return value;
        }
        throw new IllegalArgumentException(
                "Unsupported audit summary value type at " + path + ": " + value.getClass().getName()
        );
    }

    private static boolean isImmutableScalar(Object value) {
        return value instanceof String
                || value instanceof Boolean
                || value instanceof Character
                || value instanceof Byte
                || value instanceof Short
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Float
                || value instanceof Double
                || value instanceof BigInteger
                || value instanceof BigDecimal
                || value instanceof Enum<?>
                || value instanceof Instant
                || value instanceof LocalDate
                || value instanceof LocalDateTime
                || value instanceof UUID;
    }

    private static String normalizeKeyForCheck(String key) {
        return key.trim()
                .toLowerCase(Locale.ROOT)
                .replace("_", "")
                .replace("-", "");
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
