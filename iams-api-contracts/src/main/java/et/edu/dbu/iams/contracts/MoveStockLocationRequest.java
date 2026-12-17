package et.edu.dbu.iams.contracts;

/**
 * Paired quantity-stock location-only move request preserving responsible department
 * ({@code POST /api/v1/inventory/stock-buckets/{bucketId}/location-move}, OD-M05-06, OD-M05-08).
 * Does not have {@code batchCode} duplicate-submission protection (OD-M05-12).
 */
public record MoveStockLocationRequest(
        Long targetLocationId,
        Integer quantity,
        String reason
) {
}
