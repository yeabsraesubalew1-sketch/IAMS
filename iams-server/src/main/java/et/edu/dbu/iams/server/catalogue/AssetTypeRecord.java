package et.edu.dbu.iams.server.catalogue;

import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OrganizationStatus;

import java.time.Instant;

/**
 * Internal persistence projection for {@code asset_type} joined with its parent category name.
 */
public record AssetTypeRecord(
        long assetTypeId,
        long categoryId,
        String categoryName,
        String code,
        String codeCanonical,
        String name,
        String nameCanonical,
        String manufacturer,
        String manufacturerCanonical,
        String model,
        String modelCanonical,
        String description,
        InventoryMode inventoryMode,
        boolean inventoryModeLocked,
        Instant inventoryModeLockedAtUtc,
        boolean borrowEligible,
        boolean mandatoryCustodian,
        OrganizationStatus status,
        long createdByUserId,
        long updatedByUserId,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
    public AssetTypeDto toDto() {
        return new AssetTypeDto(
                assetTypeId,
                categoryId,
                categoryName,
                code,
                name,
                manufacturer,
                model,
                description,
                inventoryMode,
                inventoryModeLocked,
                borrowEligible,
                mandatoryCustodian,
                status,
                createdAtUtc,
                updatedAtUtc
        );
    }
}
