package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.SQLException;
import java.util.Map;

/**
 * Shared SQL error translation and pagination helpers for M04 inventory repositories.
 */
final class InventorySqlSupport {

    static final int MYSQL_ERR_DEADLOCK = 1213;
    static final int MYSQL_ERR_LOCK_WAIT_TIMEOUT = 1205;

    private InventorySqlSupport() {
    }

    static RuntimeException translateException(String fallbackMessage, SQLException ex) {
        if ("40001".equals(ex.getSQLState()) || ex.getErrorCode() == MYSQL_ERR_DEADLOCK) {
            return new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Concurrent transaction conflict occurred; please retry.",
                    Map.of("reason", "DEADLOCK")
            );
        }
        if (ex.getErrorCode() == MYSQL_ERR_LOCK_WAIT_TIMEOUT) {
            return new ApiException(
                    503,
                    ApiErrorCodes.SERVICE_UNAVAILABLE,
                    "Inventory lock wait timed out due to concurrent activity; please retry."
            );
        }
        return new DatabaseException(fallbackMessage, ex);
    }

    static String escapeLikePattern(String raw) {
        return raw
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
