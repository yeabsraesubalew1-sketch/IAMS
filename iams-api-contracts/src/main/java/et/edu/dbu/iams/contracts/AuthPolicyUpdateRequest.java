package et.edu.dbu.iams.contracts;

/**
 * Request payload to update the global session inactivity timeout policy (5-120 minutes).
 */
public record AuthPolicyUpdateRequest(int sessionInactivityTimeoutMinutes) {
}
