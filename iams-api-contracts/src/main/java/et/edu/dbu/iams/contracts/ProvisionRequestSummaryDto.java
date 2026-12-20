package et.edu.dbu.iams.contracts;

import java.time.Instant;

public record ProvisionRequestSummaryDto(
        long requestId,
        String requestCode,
        long primaryDepartmentId,
        String primaryDepartmentName,
        String title,
        ProvisionApprovalState approvalState,
        ProvisionFulfillmentState fulfillmentState,
        int approvalCycle,
        long requesterUserId,
        String requesterDisplayName,
        boolean hasPendingProposedTypes,
        Integer priorityRank,
        String priorityJustification,
        int totalRequestedQuantity,
        int totalApprovedQuantity,
        int totalReservedQuantity,
        int totalFulfilledQuantity,
        int totalCancelledQuantity,
        int totalRemainingQuantity,
        long version,
        Instant submittedAtUtc,
        Instant updatedAtUtc
) {
}
