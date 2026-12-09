package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Transport representation of a Level 1 Asset Category.
 */
public record AssetCategoryDto(
        long categoryId,
        String code,
        String name,
        String description,
        OrganizationStatus status,
        int assetTypeCount,
        int activeAssetTypeCount,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
}
