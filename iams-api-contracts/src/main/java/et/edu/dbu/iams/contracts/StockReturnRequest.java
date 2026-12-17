package et.edu.dbu.iams.contracts;

/**
 * Direct paired quantity-stock return request from a department bucket back to Central Institutional Pool
 * ({@code POST /api/v1/inventory/stock-returns}, OD-M05-08).
 * Does not have {@code batchCode} duplicate-submission protection (OD-M05-12).
 */
public record StockReturnRequest(
        Long sourceBucketId,
        Long centralPoolLocationId,
        Integer quantity,
        String reason
) {
}
