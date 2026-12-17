package et.edu.dbu.iams.contracts;

import java.time.Instant;
import java.util.List;

/**
 * Detailed interdepartmental transfer projection including return inspection metadata,
 * permanent-conversion metadata, initial and conversion 3-party approvals, and movement timeline.
 */
public record AssetTransferDetailDto(
        AssetTransferDto transfer,
        Long returnLocationId,
        String returnLocationName,
        AssetCondition returnCondition,
        String returnNotes,
        Long conversionRequestedByUserId,
        String conversionRequestedByPersonId,
        Instant conversionRequestedAtUtc,
        String conversionReason,
        Long dispatchedByUserId,
        Long acceptedByUserId,
        Long returnedByUserId,
        Long completedByUserId,
        String closedReason,
        List<AssetTransferApprovalDto> initialApprovals,
        List<AssetTransferApprovalDto> conversionApprovals,
        List<MovementHistoryDto> movements
) {
    public AssetTransferDetailDto {
        initialApprovals = ContractCollections.immutableList(initialApprovals);
        conversionApprovals = ContractCollections.immutableList(conversionApprovals);
        movements = ContractCollections.immutableList(movements);
    }
}
