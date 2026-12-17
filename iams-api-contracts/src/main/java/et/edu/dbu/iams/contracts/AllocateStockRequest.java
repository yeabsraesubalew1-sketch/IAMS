package et.edu.dbu.iams.contracts;

/**
 * Atomic Central Pool allocation request for quantity-tracked stock
 * ({@code POST /api/v1/inventory/stock-allocations}, separated from individual assets per OD-M05-13).
 *
 * <p><b>Duplicate Submission Boundary (OD-M05-12):</b> Optional {@code batchCode} provides
 * duplicate-submission conflict protection only (returning HTTP {@code 409 CONFLICT} on collision
 * with an existing {@code bulk_allocation_batch.batch_code}). It does <em>not</em> provide full
 * response-replay idempotency.
 *
 * @param batchCode optional normalized batch code ({@code 409 CONFLICT} duplicate rejection only)
 * @param sourceBucketId Central Pool quantity-stock bucket ID
 * @param targetDepartmentId active destination department ID
 * @param targetLocationId active physical destination location ID
 * @param quantity positive quantity ({@code >= 1}) to allocate
 * @param reason optional allocation justification
 */
public record AllocateStockRequest(
        String batchCode,
        Long sourceBucketId,
        Long targetDepartmentId,
        Long targetLocationId,
        Integer quantity,
        String reason
) {
}
