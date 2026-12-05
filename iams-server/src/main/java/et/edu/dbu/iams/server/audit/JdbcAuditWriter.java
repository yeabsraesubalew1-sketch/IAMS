package et.edu.dbu.iams.server.audit;

import et.edu.dbu.iams.server.json.JsonCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.Calendar;
import java.util.Objects;
import java.util.TimeZone;

/**
 * JDBC implementation of {@link AuditWriter} persisting append-only audit rows
 * inside the caller's active database transaction.
 */
public final class JdbcAuditWriter implements AuditWriter {

    private static final Logger log = LoggerFactory.getLogger(JdbcAuditWriter.class);
    private static final TimeZone UTC_TZ = TimeZone.getTimeZone("UTC");

    private static final String INSERT_SQL = """
            INSERT INTO audit_log (
                occurred_at_utc,
                actor_type,
                acting_user_id,
                institutional_person_id,
                event_category,
                action_type,
                target_entity_type,
                target_entity_id,
                before_summary,
                after_summary,
                reason,
                request_id
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    @Override
    public void append(Connection connection, AuditEvent event) throws AuditWriteException {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(event, "event must not be null");

        String beforeJson = event.beforeSummary() == null ? null : JsonCodec.toJson(event.beforeSummary());
        String afterJson = event.afterSummary() == null ? null : JsonCodec.toJson(event.afterSummary());

        try (PreparedStatement stmt = connection.prepareStatement(INSERT_SQL)) {
            stmt.setTimestamp(1, Timestamp.from(event.occurredAt()), Calendar.getInstance(UTC_TZ));
            stmt.setString(2, event.actorType());

            if (event.actingUserId() != null) {
                stmt.setLong(3, event.actingUserId());
            } else {
                stmt.setNull(3, Types.BIGINT);
            }

            setNullableString(stmt, 4, event.institutionalPersonId());
            stmt.setString(5, event.category().name());
            stmt.setString(6, event.actionType());
            stmt.setString(7, event.targetEntityType());
            setNullableString(stmt, 8, event.targetEntityId());
            setNullableJson(stmt, 9, beforeJson);
            setNullableJson(stmt, 10, afterJson);
            setNullableString(stmt, 11, event.reason());
            stmt.setString(12, event.requestId());

            stmt.executeUpdate();
        } catch (SQLException ex) {
            log.error("Failed to append audit log entry (category={}, actionType={}, requestId={}).",
                    event.category(), event.actionType(), event.requestId(), ex);
            throw new AuditWriteException("Failed to persist audit log entry.", ex);
        }
    }

    private static void setNullableString(PreparedStatement stmt, int idx, String value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.VARCHAR);
        } else {
            stmt.setString(idx, value);
        }
    }

    private static void setNullableJson(PreparedStatement stmt, int idx, String json) throws SQLException {
        if (json == null) {
            stmt.setNull(idx, Types.NULL);
        } else {
            stmt.setString(idx, json);
        }
    }
}
