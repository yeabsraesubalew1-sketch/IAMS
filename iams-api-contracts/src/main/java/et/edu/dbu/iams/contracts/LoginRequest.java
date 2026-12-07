package et.edu.dbu.iams.contracts;

/**
 * Login request payload accepting username or email identifier and password.
 */
public record LoginRequest(
        String identifier,
        String password
) {
}
