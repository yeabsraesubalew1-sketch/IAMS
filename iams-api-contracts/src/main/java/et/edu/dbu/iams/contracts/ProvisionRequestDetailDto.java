package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.util.List;

public record ProvisionRequestDetailDto(
        ProvisionRequestSummaryDto summary,
        String justification,
        Long linkedParentRequestId,
        Long copiedFromRequestId,
        Long stage1ApproverUserId,
        String stage1ApproverDisplayName,
        Instant stage1DecidedAtUtc,
        Long stage2ApproverUserId,
        String stage2ApproverDisplayName,
        Instant stage2DecidedAtUtc,
        String clarificationReason,
        String rejectionReason,
        String cancellationReason,
        Long prioritizedByUserId,
        Instant prioritizedAtUtc,
        List<ProvisionRequestLineDto> lines,
        List<ProvisionApprovalHistoryDto> approvalHistory,
        List<ProvisionReservationSummaryDto> reservations,
        List<ProvisionFulfillmentDto> fulfillments
) {
    public ProvisionRequestDetailDto {
        lines = lines == null ? List.of() : List.copyOf(lines);
        approvalHistory = approvalHistory == null ? List.of() : List.copyOf(approvalHistory);
        reservations = reservations == null ? List.of() : List.copyOf(reservations);
        fulfillments = fulfillments == null ? List.of() : List.copyOf(fulfillments);
    }
}
