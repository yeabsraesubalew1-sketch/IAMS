package et.edu.dbu.iams.contracts;

/**
 * Request payload for one-time initial Institutional Administrator bootstrap.
 */
public record BootstrapAdminRequest(
        String institutionalPersonId,
        String username,
        String email,
        String displayName,
        String password
) {
}
