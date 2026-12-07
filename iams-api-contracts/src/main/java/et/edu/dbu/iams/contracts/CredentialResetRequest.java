package et.edu.dbu.iams.contracts;

/**
 * Institutional Administrator request to reset a user's password.
 */
public record CredentialResetRequest(
        String newPassword,
        String reason
) {
}
