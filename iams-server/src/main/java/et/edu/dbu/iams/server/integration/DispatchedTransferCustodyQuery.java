package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.util.List;

/**
 * M01-facing transactional guard invoked by {@code AccountLifecycleService.deactivateUser} and
 * {@code UserAccountService} ({@code revokeRole}/{@code replaceRoles} removing {@code ASSET_CUSTODIAN})
 * to block deactivation or custody-role removal while the user is designated
 * {@code destination_custodian_user_id} of a {@code DISPATCHED} transfer.
 *
 * <p>Implementations MUST execute on the caller's transaction connection after
 * {@code governance_lock (Level 1)}, {@code user_account (Level 2 FOR UPDATE)}, and M04
 * {@code ActiveCustodyQuery (Level 13)}, locking matching {@code asset_transfer ASC (Level 14 FOR UPDATE)}.
 */
public interface DispatchedTransferCustodyQuery {

    List<String> findAndLockDispatchedDestinationTransferCodes(Connection connection, long userId);
}
