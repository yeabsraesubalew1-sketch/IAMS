package et.edu.dbu.iams.server.organization;

import et.edu.dbu.iams.server.error.ApiException;

import java.util.Locale;
import java.util.Map;

/**
 * Input validation and normalization helpers for M02 department and physical location fields.
 */
public final class OrganizationNormalizer {

    public static final int MAX_CODE_LENGTH = 64;
    public static final int MAX_NAME_LENGTH = 150;
    public static final int MAX_DESCRIPTION_LENGTH = 500;
    public static final int MAX_REASON_LENGTH = 500;

    private OrganizationNormalizer() {
    }

    public static String normalizeRequiredCode(String raw, String fieldName) {
        String trimmed = normalizeRequired(raw, fieldName, MAX_CODE_LENGTH, false);
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isWhitespace(trimmed.charAt(i))) {
                throw ApiException.validation(
                        fieldName + " must not contain whitespace.",
                        Map.of("field", fieldName)
                );
            }
        }
        return trimmed;
    }

    public static String normalizeOptionalCode(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return normalizeRequiredCode(raw, fieldName);
    }

    public static String normalizeRequiredName(String raw, String fieldName) {
        return normalizeRequired(raw, fieldName, MAX_NAME_LENGTH, false);
    }

    public static String normalizeOptionalDescription(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return normalizeRequired(raw, fieldName, MAX_DESCRIPTION_LENGTH, true);
    }

    public static String normalizeOptionalReason(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return normalizeRequired(raw, "reason", MAX_REASON_LENGTH, true);
    }

    public static String escapeLikePattern(String searchTerm) {
        String escaped = searchTerm.trim().toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static String normalizeRequired(String raw, String fieldName, int maxLength, boolean allowNewlines) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.validation(fieldName + " must not be blank.", Map.of("field", fieldName));
        }
        String trimmed = raw.trim();
        if (trimmed.length() > maxLength) {
            throw ApiException.validation(
                    fieldName + " must not exceed " + maxLength + " characters.",
                    Map.of("field", fieldName, "maxLength", maxLength)
            );
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (allowNewlines && (c == '\n' || c == '\r')) {
                continue;
            }
            if (Character.isISOControl(c)) {
                throw ApiException.validation(
                        fieldName + " contains unsupported control characters.",
                        Map.of("field", fieldName)
                );
            }
        }
        return trimmed;
    }
}
