package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.AssetCondition;

import java.time.Instant;
import java.time.LocalDate;

public record AssetTransferRecord(
        long transferId,
        String transferCode,
        M05WorkflowEnums.TransferMode transferMode,
        M05WorkflowEnums.TransferMode originalTransferMode,
        long assetId,
        M05WorkflowEnums.TransferStatus status,
        long sourceDepartmentId,
        long destinationDepartmentId,
        long sourceLocationId,
        long destinationLocationId,
        Long sourceCustodianUserId,
        Long destinationCustodianUserId,
        LocalDate expectedReturnDate,
        Long returnLocationId,
        AssetCondition returnCondition,
        String returnNotes,
        M05WorkflowEnums.ConversionStatus conversionStatus,
        Long conversionRequestedByUserId,
        String conversionRequestedByPersonId,
        Instant conversionRequestedAtUtc,
        String conversionReason,
        long requestedByUserId,
        String requestedByPersonId,
        String requestReason,
        Instant requestedAtUtc,
        Instant approvedAtUtc,
        Long dispatchedByUserId,
        Instant dispatchedAtUtc,
        Long acceptedByUserId,
        Instant acceptedAtUtc,
        Long returnedByUserId,
        Instant returnedAtUtc,
        Long completedByUserId,
        Instant completedAtUtc,
        String closedReason,
        long version,
        Instant updatedAtUtc
) {
}
