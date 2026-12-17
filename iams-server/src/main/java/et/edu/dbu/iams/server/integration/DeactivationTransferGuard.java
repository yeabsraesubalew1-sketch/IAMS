package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Unified Level 14 transactional guard invoked by {@code AccountLifecycleService.deactivateUser}
 * so all {@code asset_transfer} rows required by both dispatched destination-custodian protection
 * and supervisor Category B/C eligibility protection are locked together in a single globally
 * ascending {@code transfer_id ASC FOR UPDATE} pass before either guard evaluates its result.
 *
 * <p>Implementations MUST execute on the caller's transaction connection after
 * {@code governance_lock (Level 1)}, {@code user_account (Level 2 FOR UPDATE)}, and M04
 * {@code ActiveCustodyQuery (Level 13)}.
 */
public interface DeactivationTransferGuard {

    DeactivationTransferBlocks lockAndEvaluateTransferBlocks(
            Connection connection,
            DeactivationTransferCheck check
    );

    record DeactivationTransferCheck(
            long targetUserId,
            String targetPersonIdCanonical,
            boolean checkDispatchedDestinationCustody,
            boolean checkSupervisorResponsibilities,
            Set<Long> targetUserDepartmentIds
    ) {
        public DeactivationTransferCheck {
            targetPersonIdCanonical = Objects.requireNonNull(
                    targetPersonIdCanonical, "targetPersonIdCanonical must not be null");
            targetUserDepartmentIds = targetUserDepartmentIds == null
                    ? Set.of() : Set.copyOf(targetUserDepartmentIds);
        }
    }

    record DeactivationTransferBlocks(
            List<String> dispatchedTransferCodes,
            List<String> blockingSupervisorTransferCodes
    ) {
        public DeactivationTransferBlocks {
            dispatchedTransferCodes = dispatchedTransferCodes == null
                    ? List.of() : List.copyOf(dispatchedTransferCodes);
            blockingSupervisorTransferCodes = blockingSupervisorTransferCodes == null
                    ? List.of() : List.copyOf(blockingSupervisorTransferCodes);
        }

        public static DeactivationTransferBlocks none() {
            return new DeactivationTransferBlocks(List.of(), List.of());
        }
    }
}
