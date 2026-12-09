package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;

/**
 * Pre-M06 fail-closed implementation of {@link ProvisionRequestLineDirectory} per OD-M03-06.
 * Rejects any non-null {@code originatingProvisionRequestLineId} with HTTP 503 until M06 is enabled.
 */
public final class FailClosedProvisionRequestLineDirectory implements ProvisionRequestLineDirectory {

    @Override
    public ProvisionRequestLineSummary validateApprovedLine(Connection connection, long lineId, long assetTypeId) {
        throw new ApiException(
                503,
                ApiErrorCodes.SERVICE_UNAVAILABLE,
                "Provision request verification is unavailable until M06 is enabled."
        );
    }
}
