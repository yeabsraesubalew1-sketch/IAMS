package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.util.List;

public record AuditLogListResponse(
        List<AuditLogEntryDto> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public AuditLogListResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public record AuditLogEntryDto(
            long eventId,
            Instant occurredAtUtc,
            String actorType,
            Long actingUserId,
            String institutionalPersonId,
            String eventCategory,
            String actionType,
            String targetEntityType,
            String targetEntityId,
            String beforeSummaryJson,
            String afterSummaryJson,
            String reason,
            String requestId
    ) {
    }
}
