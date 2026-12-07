package et.edu.dbu.iams.server.user;

import et.edu.dbu.iams.contracts.AccountStatus;

import java.time.Instant;

/**
 * Server-internal representation of a {@code user_account} database row.
 */
public record UserAccountRecord(
        long userId,
        String institutionalPersonId,
        String institutionalPersonIdCanonical,
        String username,
        String usernameCanonical,
        String email,
        String emailCanonical,
        String displayName,
        AccountStatus accountStatus,
        long authVersion,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
}
