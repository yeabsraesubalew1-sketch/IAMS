package et.edu.dbu.iams.server.db;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Calendar;
import java.util.TimeZone;

/**
 * Shared UTC timestamp and MySQL constraint helpers for JDBC repositories.
 */
public final class JdbcSupport {

    private static final TimeZone UTC_TZ = TimeZone.getTimeZone("UTC");
    public static final int MYSQL_ERR_DUPLICATE_KEY = 1062;

    private JdbcSupport() {
    }

    public static Calendar utcCalendar() {
        return Calendar.getInstance(UTC_TZ);
    }

    public static void setUtcTimestamp(PreparedStatement stmt, int idx, Instant instant) throws SQLException {
        if (instant == null) {
            stmt.setNull(idx, Types.TIMESTAMP);
        } else {
            stmt.setTimestamp(idx, Timestamp.from(instant), utcCalendar());
        }
    }

    public static Instant getUtcInstant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column, utcCalendar());
        return ts != null ? ts.toInstant() : null;
    }

    public static Instant getUtcTimestamp(ResultSet rs, String column) throws SQLException {
        return getUtcInstant(rs, column);
    }

    public static boolean isDuplicateKey(SQLException ex) {
        return "23000".equals(ex.getSQLState()) && ex.getErrorCode() == MYSQL_ERR_DUPLICATE_KEY;
    }
}
