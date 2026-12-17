package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Immutable summary projection of an interdepartmental individual-asset transfer,
 * including immutable initial snapshot attributes and dynamically evaluated {@code isOverdue}
 * status (OD-M05-07, OD-M05-11).
 */
public record AssetTransferDto(
        long transferId,
        String transferCode,
        TransferMode transferMode,
        TransferMode originalTransferMode,
        long assetId,
        String assetTag,
        TransferStatus status,
        long sourceDepartmentId,
        String sourceDepartmentName,
        long destinationDepartmentId,
        String destinationDepartmentName,
        long sourceLocationId,
        String sourceLocationName,
        long destinationLocationId,
        String destinationLocationName,
        Long sourceCustodianUserId,
        String sourceCustodianName,
        Long destinationCustodianUserId,
        String destinationCustodianName,
        LocalDate expectedReturnDate,
        @JsonProperty("isOverdue")
        boolean isOverdue,
        ConversionStatus conversionStatus,
        long requestedByUserId,
        String requestedByPersonId,
        String requestReason,
        Instant requestedAtUtc,
        Instant approvedAtUtc,
        Instant dispatchedAtUtc,
        Instant acceptedAtUtc,
        Instant returnedAtUtc,
        Instant completedAtUtc,
        long version,
        Instant updatedAtUtc
) {
}
