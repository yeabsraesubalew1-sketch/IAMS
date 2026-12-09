package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Transport representation of a Level 2 Asset Type definition.
 */
public record AssetTypeDto(
        long assetTypeId,
        long categoryId,
        String categoryName,
        String code,
        String name,
        String manufacturer,
        String model,
        String description,
        InventoryMode inventoryMode,
        boolean inventoryModeLocked,
        boolean borrowEligible,
        boolean mandatoryCustodian,
        OrganizationStatus status,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
}
