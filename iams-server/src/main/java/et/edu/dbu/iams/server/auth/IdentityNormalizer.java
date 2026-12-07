package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.server.error.ApiException;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Canonicalization and syntax validation for institutional person IDs, usernames, emails,
 * and login identifiers. Matches database uniqueness rules.
 */
public final class IdentityNormalizer {

    private static final int MIN_USERNAME_LENGTH = 3;
    private static final int MAX_USERNAME_LENGTH = 64;
    private static final int MAX_PERSON_ID_LENGTH = 64;
    private static final int MAX_EMAIL_LENGTH = 255;
    private static final int MAX_DISPLAY_NAME_LENGTH = 150;

    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+$"
    );

    private IdentityNormalizer() {
    }

    public static NormalizedValue normalizeUsername(String raw) {
        if (raw == null || raw.isBlank()) {
            throw validation("username", "Username must not be blank.");
        }
        String trimmed = raw.trim();
        if (trimmed.length() < MIN_USERNAME_LENGTH || trimmed.length() > MAX_USERNAME_LENGTH) {
            throw validation("username", "Username must be between 3 and 64 characters.");
        }
        if (containsWhitespaceOrControl(trimmed)) {
            throw validation("username", "Username must not contain whitespace or control characters.");
        }
        return new NormalizedValue(trimmed, trimmed.toLowerCase(Locale.ROOT));
    }

    public static NormalizedValue normalizeEmail(String raw) {
        if (raw == null || raw.isBlank()) {
            throw validation("email", "Email address must not be blank.");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_EMAIL_LENGTH || containsWhitespaceOrControl(trimmed)
                || !EMAIL_PATTERN.matcher(trimmed).matches()) {
            throw validation("email", "Email address format is invalid.");
        }
        return new NormalizedValue(trimmed, trimmed.toLowerCase(Locale.ROOT));
    }

    public static NormalizedValue normalizePersonId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw validation("institutionalPersonId", "Institutional Person ID must not be blank.");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_PERSON_ID_LENGTH || containsControlChars(trimmed)) {
            throw validation("institutionalPersonId", "Institutional Person ID is invalid.");
        }
        return new NormalizedValue(trimmed, trimmed.toUpperCase(Locale.ROOT));
    }

    public static String normalizeDisplayName(String raw) {
        if (raw == null || raw.isBlank()) {
            throw validation("displayName", "Display name must not be blank.");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_DISPLAY_NAME_LENGTH || containsControlChars(trimmed)) {
            throw validation("displayName", "Display name must be between 1 and 150 valid characters.");
        }
        return trimmed;
    }

    public static String canonicalizeLoginIdentifier(String raw) {
        if (raw == null || raw.isBlank()) {
            throw validation("identifier", "Login identifier must not be blank.");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_EMAIL_LENGTH || containsWhitespaceOrControl(trimmed)) {
            throw validation("identifier", "Login identifier format is invalid.");
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private static boolean containsWhitespaceOrControl(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsControlChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static ApiException validation(String field, String message) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("field", field);
        return ApiException.validation(message, details);
    }

    public record NormalizedValue(String displayValue, String canonicalValue) {
    }
}
