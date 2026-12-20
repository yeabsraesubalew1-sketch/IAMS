package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

public record ProvisionReservationSummaryDto(
        long reservationId,
        String reservationCode,
        long requestId,
        String requestCode,
        long provisionRequestLineId,
        long primaryDepartmentId,
        String primaryDepartmentName,
        ProvisionReservationKind reservationKind,
        Long sourceBucketId,
        int reservedQuantity,
        int fulfilledQuantity,
        int releasedQuantity,
        int unfulfilledReservedQuantity,
        ProvisionReservationState state,
        int policyDurationDays,
        int maxExtensionsSnapshot,
        int maxExtensionDaysSnapshot,
        int extensionCount,
        Instant expiresAtUtc,
        @JsonProperty("isExpired") boolean isExpired,
        long reservedByUserId,
        Instant reservedAtUtc,
        Instant closedAtUtc,
        String closeReason,
        long version
) {
}
