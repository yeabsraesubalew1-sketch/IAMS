package et.edu.dbu.iams.server.acquisition;

import et.edu.dbu.iams.server.error.ApiException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Validation and normalization helpers for M03 acquisitions, deliveries, and corrections.
 */
public final class AcquisitionNormalizer {

    public static final LocalDate MIN_BUSINESS_DATE = LocalDate.of(1970, 1, 1);
    public static final int MAX_CODE_LENGTH = 64;
    public static final int MAX_SOURCE_DETAILS_LENGTH = 500;
    public static final int MAX_NOTES_LENGTH = 1000;
    public static final int MAX_LINE_NOTES_LENGTH = 500;
    public static final int MAX_DELIVERY_REF_LENGTH = 120;
    public static final int MAX_REASON_LENGTH = 500;

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{2,63}$");

    private AcquisitionNormalizer() {
    }

    public static String normalizeOptionalManualCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim().toUpperCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(trimmed).matches()) {
            throw ApiException.validation(
                    "acquisitionCode must be 3-64 uppercase alphanumeric, hyphen, or underscore characters.",
                    Map.of("field", "acquisitionCode")
            );
        }
        return trimmed;
    }

    public static String normalizeRequiredSourceDetails(String raw) {
        return validateText(raw, "sourceDetails", MAX_SOURCE_DETAILS_LENGTH, true);
    }

    public static String normalizeOptionalHeaderNotes(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return validateText(raw, "notes", MAX_NOTES_LENGTH, true);
    }

    public static String normalizeOptionalLineNotes(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return validateText(raw, fieldName, MAX_LINE_NOTES_LENGTH, true);
    }

    public static String normalizeOptionalDeliveryReference(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return validateText(raw, "deliveryReference", MAX_DELIVERY_REF_LENGTH, false);
    }

    public static String normalizeRequiredReason(String raw) {
        return validateText(raw, "reason", MAX_REASON_LENGTH, true);
    }

    public static String normalizeOptionalReviewNotes(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return validateText(raw, "reviewNotes", MAX_REASON_LENGTH, true);
    }

    public static BigDecimal normalizeUnitCost(BigDecimal raw, String fieldName) {
        if (raw == null) {
            throw ApiException.validation(fieldName + " is required.", Map.of("field", fieldName));
        }
        if (raw.compareTo(BigDecimal.ZERO) < 0) {
            throw ApiException.validation(fieldName + " must not be negative.", Map.of("field", fieldName));
        }
        BigDecimal stripped = raw.stripTrailingZeros();
        if (stripped.scale() > 2) {
            throw ApiException.validation(
                    fieldName + " must have at most 2 decimal places.",
                    Map.of("field", fieldName)
            );
        }
        BigDecimal scaled = raw.setScale(2, RoundingMode.UNNECESSARY);
        if (scaled.precision() > 15) {
            throw ApiException.validation(
                    fieldName + " exceeds supported monetary precision.",
                    Map.of("field", fieldName)
            );
        }
        return scaled;
    }

    public static String normalizeCurrency(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.validation(fieldName + " is required.", Map.of("field", fieldName));
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.length() != 3) {
            throw ApiException.validation(fieldName + " must be a 3-letter ISO-4217 currency code.",
                    Map.of("field", fieldName));
        }
        try {
            Currency currency = Currency.getInstance(upper);
            if (!Currency.getAvailableCurrencies().contains(currency)) {
                throw ApiException.validation(fieldName + " is not a recognized ISO-4217 currency code.",
                        Map.of("field", fieldName));
            }
            return currency.getCurrencyCode();
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation(fieldName + " is not a valid ISO-4217 currency code.",
                    Map.of("field", fieldName));
        }
    }

    public static LocalDate validateBusinessDate(LocalDate date, LocalDate institutionalToday, String fieldName) {
        if (date == null) {
            throw ApiException.validation(fieldName + " is required.", Map.of("field", fieldName));
        }
        if (date.isBefore(MIN_BUSINESS_DATE)) {
            throw ApiException.validation(
                    fieldName + " must not be earlier than " + MIN_BUSINESS_DATE + ".",
                    Map.of("field", fieldName)
            );
        }
        if (date.isAfter(institutionalToday)) {
            throw ApiException.validation(
                    fieldName + " cannot be in the future (institutional date: " + institutionalToday + ").",
                    Map.of("field", fieldName, "institutionalToday", institutionalToday.toString())
            );
        }
        return date;
    }

    public static String escapeLikePattern(String searchTerm) {
        String escaped = searchTerm.trim().toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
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
