package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.VerificationState;

import java.time.Instant;

/**
 * Persistence record mirroring a row in {@code quantity_stock_bucket}.
 */
public record QuantityStockBucketRecord(
        long bucketId,
        long assetTypeId,
        long locationId,
        Long responsibleDepartmentId,
        long departmentScopeKey,
        int onHandQuantity,
        int reservedQuantity,
        VerificationState verificationState,
        Instant lastVerifiedAtUtc,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
    public int availableQuantity() {
        return onHandQuantity - reservedQuantity;
    }
}
