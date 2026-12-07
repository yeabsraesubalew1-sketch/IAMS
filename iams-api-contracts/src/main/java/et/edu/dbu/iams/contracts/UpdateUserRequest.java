package et.edu.dbu.iams.contracts;

/**
 * Request payload for updating mutable account identity/display attributes.
 */
public record UpdateUserRequest(
        String username,
        String email,
        String displayName
) {
}
