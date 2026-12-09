package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Collection wrapper for asset category queries.
 */
public record AssetCategoryListResponse(List<AssetCategoryDto> categories) {
    public AssetCategoryListResponse {
        categories = ContractCollections.immutableList(categories);
    }
}
