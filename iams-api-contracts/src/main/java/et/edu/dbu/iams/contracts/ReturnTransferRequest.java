package et.edu.dbu.iams.contracts;

/**
 * Step 1 physical temporary-transfer return arrival request
 * ({@code POST /api/v1/inventory/transfers/{transferId}/return}, {@code ACTIVE -> RETURNED},
 * OD-M05-07). Captures return location, physical condition (setting reviewer hold on {@code DAMAGED}
 * or {@code UNUSABLE}), and triggers atomic source-custodian restoration or clearing.
 */
public record ReturnTransferRequest(
        Long returnLocationId,
        AssetCondition returnCondition,
        String returnNotes,
        Long expectedVersion
) {
}
