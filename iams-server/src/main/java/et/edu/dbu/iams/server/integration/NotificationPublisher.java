package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.time.Instant;
import java.util.Collection;

/**
 * Centralized M07 notification seam invoked by domain modules (M06, M09, M10) at Lock Level 17
 * strictly before Level 18 (ledger), Level 19 (movement history), and Level 20 (audit log).
 *
 * <p>Callers MUST pre-lock candidate {@code recipientUserIds} at Level 2 ({@code user_account ASC})
 * before entering downstream levels so inserting notifications never creates lock-order inversions.
 */
public interface NotificationPublisher {

    NotificationPublisher NO_OP = (connection, command) -> {
    };

    void publish(Connection connection, NotificationCommand command);

    record NotificationCommand(
            String idempotencyKey,
            Collection<Long> recipientUserIds,
            String eventType,
            String entityType,
            Long entityId,
            String title,
            String message,
            Instant createdAtUtc
    ) {
    }
}
