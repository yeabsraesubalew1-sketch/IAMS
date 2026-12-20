package et.edu.dbu.iams.server.notification;

import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.integration.NotificationPublisher;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.TreeSet;

/**
 * M07 centralized idempotent notification writer backed by {@code notification} (V10).
 * Uses {@code INSERT IGNORE} on {@code (idempotency_key, recipient_user_id)} so retries
 * never duplicate alerts.
 */
public final class JdbcNotificationPublisher implements NotificationPublisher {

    @Override
    public void publish(Connection connection, NotificationCommand command) {
        if (command == null || command.recipientUserIds() == null || command.recipientUserIds().isEmpty()) {
            return;
        }
        String sql = """
                INSERT IGNORE INTO notification (
                    idempotency_key, recipient_user_id, event_type, entity_type,
                    entity_id, title, message, created_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            for (Long recipientId : new TreeSet<>(command.recipientUserIds())) {
                if (recipientId == null || recipientId <= 0) continue;
                stmt.setString(1, command.idempotencyKey());
                stmt.setLong(2, recipientId);
                stmt.setString(3, command.eventType());
                stmt.setString(4, command.entityType());
                if (command.entityId() == null) stmt.setNull(5, Types.BIGINT);
                else stmt.setLong(5, command.entityId());
                stmt.setString(6, command.title());
                stmt.setString(7, command.message());
                JdbcSupport.setUtcTimestamp(stmt, 8, command.createdAtUtc());
                stmt.executeUpdate();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to persist in-app notification.", ex);
        }
    }
}
