package et.edu.dbu.iams.contracts;

/**
 * Optional reason payload for account activation/deactivation/role actions.
 */
public record AccountLifecycleRequest(String reason) {
}
