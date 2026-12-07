package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Response payload representing the current global session inactivity timeout policy.
 */
public record AuthPolicyResponse(
        int sessionInactivityTimeoutMinutes,
        Long updatedByUserId,
        Instant updatedAtUtc
) {
}
