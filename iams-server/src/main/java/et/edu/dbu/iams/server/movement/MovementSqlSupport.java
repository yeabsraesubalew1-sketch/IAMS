package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Map;

final class MovementSqlSupport {

    static final int MYSQL_ERR_DEADLOCK = 1213;
    static final int MYSQL_ERR_LOCK_WAIT_TIMEOUT = 1205;

    private MovementSqlSupport() {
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
                    "Movement lock wait timed out due to concurrent activity; please retry."
            );
        }
        return new DatabaseException(fallbackMessage, ex);
    }

    static void setNullableLong(PreparedStatement stmt, int idx, Long value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.BIGINT);
        } else {
            stmt.setLong(idx, value);
        }
    }

    static void setNullableString(PreparedStatement stmt, int idx, String value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.VARCHAR);
        } else {
            stmt.setString(idx, value);
        }
    }
}
