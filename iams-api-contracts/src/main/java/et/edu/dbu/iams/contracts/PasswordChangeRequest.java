package et.edu.dbu.iams.contracts;

/**
 * Request payload for authenticated self-service password change.
 */
public record PasswordChangeRequest(
        String currentPassword,
        String newPassword
) {
}
