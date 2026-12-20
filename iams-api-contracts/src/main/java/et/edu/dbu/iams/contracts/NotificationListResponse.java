package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.util.List;

public record NotificationListResponse(
        List<NotificationDto> items,
        long unreadCount,
        int page,
        int size,
        long totalElements
) {
    public NotificationListResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public record NotificationDto(
            long notificationId,
            String eventType,
            String entityType,
            Long entityId,
            String title,
            String message,
            Instant createdAtUtc,
            Instant acknowledgedAtUtc
    ) {
    }
}
