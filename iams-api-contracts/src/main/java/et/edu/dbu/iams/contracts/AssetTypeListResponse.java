package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Collection wrapper for asset type queries.
 */
public record AssetTypeListResponse(List<AssetTypeDto> assetTypes) {
    public AssetTypeListResponse {
        assetTypes = ContractCollections.immutableList(assetTypes);
    }
}
