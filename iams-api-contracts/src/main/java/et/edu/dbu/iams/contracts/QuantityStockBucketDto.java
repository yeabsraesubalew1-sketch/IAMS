package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Authoritative quantity-tracked stock bucket projection for (AssetType, Location, Department/Central Pool).
 */
public record QuantityStockBucketDto(
        long bucketId,
        long assetTypeId,
        String assetTypeName,
        long categoryId,
        String categoryName,
        long locationId,
        String locationName,
        Long responsibleDepartmentId,
        String responsibleDepartmentName,
        int onHandQuantity,
        int reservedQuantity,
        int availableQuantity,
        VerificationState verificationState,
        Instant lastVerifiedAtUtc,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
}
