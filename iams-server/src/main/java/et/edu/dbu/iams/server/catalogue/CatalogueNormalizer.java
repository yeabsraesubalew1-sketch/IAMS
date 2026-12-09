package et.edu.dbu.iams.server.catalogue;

import et.edu.dbu.iams.server.error.ApiException;

import java.util.Locale;
import java.util.Map;

/**
 * Input validation and canonicalization helpers for M03 Asset Catalogue entities.
 */
public final class CatalogueNormalizer {

    public static final int MAX_CODE_LENGTH = 64;
    public static final int MAX_NAME_LENGTH = 150;
    public static final int MAX_MANUFACTURER_MODEL_LENGTH = 120;
    public static final int MAX_DESCRIPTION_LENGTH = 500;
    public static final int MAX_REASON_LENGTH = 500;

    private CatalogueNormalizer() {
    }

    public static String normalizeOptionalCode(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = validateText(raw, fieldName, MAX_CODE_LENGTH, false);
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

    public static String canonicalCode(String normalizedCode) {
        return normalizedCode == null ? null : normalizedCode.toUpperCase(Locale.ROOT);
    }

    public static String normalizeRequiredName(String raw, String fieldName) {
        return collapseWhitespace(validateText(raw, fieldName, MAX_NAME_LENGTH, false), fieldName, MAX_NAME_LENGTH);
    }

    public static String canonicalName(String normalizedName) {
        return normalizedName.toUpperCase(Locale.ROOT);
    }

    public static String normalizeOptionalManufacturerOrModel(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String validated = validateText(raw, fieldName, MAX_MANUFACTURER_MODEL_LENGTH, false);
        return collapseWhitespace(validated, fieldName, MAX_MANUFACTURER_MODEL_LENGTH);
    }

    public static String canonicalManufacturerOrModel(String normalizedValue) {
        return normalizedValue == null ? "" : normalizedValue.toUpperCase(Locale.ROOT);
    }

    public static String normalizeOptionalDescription(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return validateText(raw, fieldName, MAX_DESCRIPTION_LENGTH, true);
    }

    public static String normalizeRequiredReason(String raw, String fieldName) {
        return validateText(raw, fieldName, MAX_REASON_LENGTH, true);
    }

    public static String normalizeOptionalReason(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return validateText(raw, "reason", MAX_REASON_LENGTH, true);
    }

    public static String escapeLikePattern(String searchTerm) {
        String escaped = searchTerm.trim().toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static String collapseWhitespace(String trimmed, String fieldName, int maxLength) {
        StringBuilder sb = new StringBuilder(trimmed.length());
        boolean prevSpace = false;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!prevSpace) {
                    sb.append(' ');
                    prevSpace = true;
                }
            } else {
                sb.append(c);
                prevSpace = false;
            }
        }
        String collapsed = sb.toString().trim();
        if (collapsed.isEmpty()) {
            throw ApiException.validation(fieldName + " must not be blank.", Map.of("field", fieldName));
        }
        if (collapsed.length() > maxLength) {
            throw ApiException.validation(
                    fieldName + " must not exceed " + maxLength + " characters.",
                    Map.of("field", fieldName, "maxLength", maxLength)
            );
        }
        return collapsed;
    }

    private static String validateText(String raw, String fieldName, int maxLength, boolean allowNewlines) {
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
