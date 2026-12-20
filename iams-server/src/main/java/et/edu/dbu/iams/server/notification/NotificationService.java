package et.edu.dbu.iams.server.notification;

import et.edu.dbu.iams.contracts.NotificationListResponse;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class NotificationService {

    private final TransactionManager txManager;
    private final Clock clock;

    public NotificationService(TransactionManager txManager, Clock clock) {
        this.txManager = Objects.requireNonNull(txManager);
        this.clock = Objects.requireNonNull(clock);
    }

    public NotificationListResponse listMine(
            AuthenticatedPrincipal principal,
            boolean unreadOnly,
            int page,
            int size
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 100));
        return txManager.executeInTransaction(conn -> {
            String where = " WHERE recipient_user_id = ? " + (unreadOnly ? " AND acknowledged_at_utc IS NULL " : "");
            List<NotificationListResponse.NotificationDto> items = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT * FROM notification " + where + " ORDER BY created_at_utc DESC, notification_id DESC LIMIT ? OFFSET ?")) {
                ps.setLong(1, principal.userId());
                ps.setInt(2, safeSize);
                ps.setInt(3, safePage * safeSize);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long entId = rs.getLong("entity_id");
                        Long nullableEntId = rs.wasNull() ? null : entId;
                        items.add(new NotificationListResponse.NotificationDto(
                                rs.getLong("notification_id"),
                                rs.getString("event_type"),
                                rs.getString("entity_type"),
                                nullableEntId,
                                rs.getString("title"),
                                rs.getString("message"),
                                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                                JdbcSupport.getUtcInstant(rs, "acknowledged_at_utc")
                        ));
                    }
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to list notifications.", ex);
            }
            long total = count(conn, "SELECT COUNT(*) FROM notification " + where, principal.userId());
            long unread = count(conn, "SELECT COUNT(*) FROM notification WHERE recipient_user_id = ? AND acknowledged_at_utc IS NULL", principal.userId());
            return new NotificationListResponse(items, unread, safePage, safeSize, total);
        });
    }

    public void markRead(AuthenticatedPrincipal principal, long notificationId) {
        Instant now = clock.instant();
        txManager.executeInTransaction(conn -> {
            long ownerId;
            try (PreparedStatement check = conn.prepareStatement(
                    "SELECT recipient_user_id FROM notification WHERE notification_id = ? FOR UPDATE")) {
                check.setLong(1, notificationId);
                try (ResultSet rs = check.executeQuery()) {
                    if (!rs.next()) {
                        throw ApiException.notFound("Notification not found.");
                    }
                    ownerId = rs.getLong(1);
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to inspect notification.", ex);
            }
            if (ownerId != principal.userId()) {
                throw ApiException.forbidden("You may only acknowledge your own notifications.");
            }
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE notification SET acknowledged_at_utc = COALESCE(acknowledged_at_utc, ?) WHERE notification_id = ?")) {
                JdbcSupport.setUtcTimestamp(upd, 1, now);
                upd.setLong(2, notificationId);
                upd.executeUpdate();
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to acknowledge notification.", ex);
            }
            return null;
        });
    }

    public int markAllRead(AuthenticatedPrincipal principal) {
        Instant now = clock.instant();
        return txManager.executeInTransaction(conn -> {
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE notification SET acknowledged_at_utc = ? WHERE recipient_user_id = ? AND acknowledged_at_utc IS NULL")) {
                JdbcSupport.setUtcTimestamp(upd, 1, now);
                upd.setLong(2, principal.userId());
                return upd.executeUpdate();
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to mark all notifications read.", ex);
            }
        });
    }

    private static long count(java.sql.Connection conn, String sql, long userId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }
}
