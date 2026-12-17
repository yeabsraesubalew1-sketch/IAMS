package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.util.List;
import java.util.Set;

/**
 * M01-facing transactional guard invoked by {@code UserAccountService.replaceDepartments}
 * to prevent removing a user's department membership while current individual custody,
 * restored custody, or dispatched/active destination custody depends on that membership.
 *
 * <p>Implementations MUST execute on the caller's transaction connection after
 * {@code governance_lock (Level 1)} and target {@code user_account (Level 2 FOR UPDATE)}
 * locks are held, acquiring {@code individual_asset ASC (Level 13 FOR UPDATE)} before
 * {@code asset_transfer ASC (Level 14 FOR UPDATE)}, and must never block solely because a
 * user appears as an immutable {@code source_custodian_user_id} snapshot.
 */
public interface DepartmentCustodyReferenceQuery {

    DepartmentCustodyReferences findAndLockBlockingReferences(
            Connection connection,
            long userId,
            Set<Long> removedDepartmentIds
    );

    record DepartmentCustodyReferences(
            List<String> currentIndividualCustodyTags,
            List<String> restoredCustodyTags,
            List<String> dispatchedDestinationTransferCodes,
            List<String> activeTemporaryDestinationTransferCodes
    ) {
        public DepartmentCustodyReferences {
            currentIndividualCustodyTags = currentIndividualCustodyTags == null
                    ? List.of() : List.copyOf(currentIndividualCustodyTags);
            restoredCustodyTags = restoredCustodyTags == null
                    ? List.of() : List.copyOf(restoredCustodyTags);
            dispatchedDestinationTransferCodes = dispatchedDestinationTransferCodes == null
                    ? List.of() : List.copyOf(dispatchedDestinationTransferCodes);
            activeTemporaryDestinationTransferCodes = activeTemporaryDestinationTransferCodes == null
                    ? List.of() : List.copyOf(activeTemporaryDestinationTransferCodes);
        }

        public static DepartmentCustodyReferences empty() {
            return new DepartmentCustodyReferences(List.of(), List.of(), List.of(), List.of());
        }

        public boolean isEmpty() {
            return currentIndividualCustodyTags.isEmpty()
                    && restoredCustodyTags.isEmpty()
                    && dispatchedDestinationTransferCodes.isEmpty()
                    && activeTemporaryDestinationTransferCodes.isEmpty();
        }
    }
}
