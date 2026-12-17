package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.util.List;
import java.util.Objects;

/**
 * Safe pre-M05 {@link DeactivationTransferGuard} used before V8 transfer tables exist:
 * returns empty blocks when V8 is absent for dispatched-custodian checks and fails closed
 * ({@code 503 SERVICE_UNAVAILABLE}) for supervisor deactivation checks when configured fail-closed.
 */
public final class PreM05DeactivationTransferGuard implements DeactivationTransferGuard {

    private final DispatchedTransferCustodyQuery dispatchedTransferCustodyQuery;
    private final boolean failClosedOnSupervisor;

    public PreM05DeactivationTransferGuard(
            DispatchedTransferCustodyQuery dispatchedTransferCustodyQuery,
            boolean failClosedOnSupervisor
    ) {
        this.dispatchedTransferCustodyQuery = Objects.requireNonNull(
                dispatchedTransferCustodyQuery, "dispatchedTransferCustodyQuery must not be null");
        this.failClosedOnSupervisor = failClosedOnSupervisor;
    }

    @Override
    public DeactivationTransferBlocks lockAndEvaluateTransferBlocks(
            Connection connection,
            DeactivationTransferCheck check
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(check, "check must not be null");
        if (check.checkSupervisorResponsibilities() && failClosedOnSupervisor) {
            throw new ApiException(
                    503,
                    ApiErrorCodes.SERVICE_UNAVAILABLE,
                    "Workflow assignment integration is unavailable; cannot safely verify supervisor deactivation."
            );
        }
        List<String> dispatchedCodes = check.checkDispatchedDestinationCustody()
                ? dispatchedTransferCustodyQuery.findAndLockDispatchedDestinationTransferCodes(
                        connection, check.targetUserId())
                : List.of();
        return new DeactivationTransferBlocks(dispatchedCodes, List.of());
    }
}
