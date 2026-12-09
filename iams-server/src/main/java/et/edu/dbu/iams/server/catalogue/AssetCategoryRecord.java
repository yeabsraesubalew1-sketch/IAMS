package et.edu.dbu.iams.server.catalogue;

import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.OrganizationStatus;

import java.time.Instant;

/**
 * Internal persistence projection for {@code asset_category}.
 */
public record AssetCategoryRecord(
        long categoryId,
        String code,
        String codeCanonical,
        String name,
        String nameCanonical,
        String description,
        OrganizationStatus status,
        int assetTypeCount,
        int activeAssetTypeCount,
        long createdByUserId,
        long updatedByUserId,
        Instant createdAtUtc,
        Instant updatedAtUtc
) {
    public AssetCategoryDto toDto() {
        return new AssetCategoryDto(
                categoryId,
                code,
                name,
                description,
                status,
                assetTypeCount,
                activeAssetTypeCount,
                createdAtUtc,
                updatedAtUtc
        );
    }
}
