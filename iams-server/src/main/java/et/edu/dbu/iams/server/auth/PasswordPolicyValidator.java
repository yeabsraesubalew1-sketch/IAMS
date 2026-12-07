package et.edu.dbu.iams.server.auth;

import et.edu.dbu.iams.server.error.ApiException;

import java.util.Locale;
import java.util.Map;

/**
 * Validates passwords against configured length bounds and identity-equality rules
 * before hashing is invoked.
 */
public final class PasswordPolicyValidator {

    public static final int MAX_PASSWORD_LENGTH = 128;

    private final int minLength;

    public PasswordPolicyValidator(int minLength) {
        if (minLength < 8 || minLength > MAX_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("minLength must be between 8 and 128");
        }
        this.minLength = minLength;
    }

    public int minLength() {
        return minLength;
    }

    public void validateNewPassword(
            String password,
            String fieldName,
            String canonicalUsername,
            String canonicalEmail,
            String canonicalPersonId
    ) {
        if (password == null || password.isBlank()) {
            throw ApiException.validation("Password must not be blank.", Map.of("field", fieldName));
        }
        if (password.length() < minLength || password.length() > MAX_PASSWORD_LENGTH) {
            throw ApiException.validation(
                    "Password must be between " + minLength + " and " + MAX_PASSWORD_LENGTH + " characters.",
                    Map.of("field", fieldName)
            );
        }
        String lowerTrimmed = password.trim().toLowerCase(Locale.ROOT);
        String upperTrimmed = password.trim().toUpperCase(Locale.ROOT);
        if ((canonicalUsername != null && lowerTrimmed.equals(canonicalUsername))
                || (canonicalEmail != null && lowerTrimmed.equals(canonicalEmail))
                || (canonicalPersonId != null && upperTrimmed.equals(canonicalPersonId))) {
            throw ApiException.validation(
                    "Password must not match username, email, or Institutional Person ID.",
                    Map.of("field", fieldName)
            );
        }
    }

    public static void validateLoginPasswordBounds(String password, String fieldName) {
        if (password == null || password.isBlank()) {
            throw ApiException.validation("Password must not be blank.", Map.of("field", fieldName));
        }
        if (password.length() > MAX_PASSWORD_LENGTH) {
            throw ApiException.validation(
                    "Password must not exceed " + MAX_PASSWORD_LENGTH + " characters.",
                    Map.of("field", fieldName)
            );
        }
    }
}
