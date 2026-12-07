package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.util.List;

/**
 * Fail-closed implementation used until the owning asset custody module is implemented.
 * Prevents custodian deactivation from silently bypassing active custody checks.
 */
public final class FailClosedActiveCustodyQuery implements ActiveCustodyQuery {

    @Override
    public List<String> findAndLockActiveCustodyTags(Connection connection, long userId) {
        throw new ApiException(
                503,
                ApiErrorCodes.SERVICE_UNAVAILABLE,
                "Asset custody integration is unavailable; cannot safely verify custodian deactivation."
        );
    }
}
