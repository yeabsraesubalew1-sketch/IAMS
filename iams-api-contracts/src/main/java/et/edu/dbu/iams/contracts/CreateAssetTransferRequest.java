package et.edu.dbu.iams.contracts;

import java.time.LocalDate;

/**
 * Interdepartmental transfer initiation request ({@code POST /api/v1/inventory/transfers},
 * SRS Table 2.4, OD-M05-03, OD-M05-04, OD-M05-07).
 * {@code expectedReturnDate} is required when {@code transferMode == TEMPORARY} and must be null
 * when {@code transferMode == PERMANENT}. {@code destinationCustodianUserId} is required when
 * {@code asset_type.mandatory_custodian == true}.
 */
public record CreateAssetTransferRequest(
        Long assetId,
        TransferMode transferMode,
        Long destinationDepartmentId,
        Long destinationLocationId,
        Long destinationCustodianUserId,
        LocalDate expectedReturnDate,
        String reason
) {
}
