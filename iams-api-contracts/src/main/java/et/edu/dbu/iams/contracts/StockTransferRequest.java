package et.edu.dbu.iams.contracts;

/**
 * Direct paired interdepartmental quantity-stock transfer request
 * ({@code POST /api/v1/inventory/stock-transfers}, OD-M05-08).
 * Executes atomically via M04 split-phase stock ledger without creating {@code asset_transfer} rows.
 * Does not have {@code batchCode} duplicate-submission protection (OD-M05-12).
 */
public record StockTransferRequest(
        Long sourceBucketId,
        Long destinationDepartmentId,
        Long destinationLocationId,
        Integer quantity,
        String reason
) {
}
