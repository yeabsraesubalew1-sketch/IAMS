package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.util.Set;

/**
 * Fail-closed placeholder used before the Asset Catalogue module (V4) and V5 scope-category FK exist.
 * Allows department-only scopes (empty categoryIds) while rejecting non-empty category selections.
 */
public final class FailClosedAssetCategoryDirectory implements AssetCategoryDirectory {

    @Override
    public Set<Long> findMissingOrInactiveCategories(Connection connection, Set<Long> categoryIds) {
        if (categoryIds == null || categoryIds.isEmpty()) {
            return Set.of();
        }
        throw new ApiException(
                503,
                ApiErrorCodes.SERVICE_UNAVAILABLE,
                "Asset category scope selection is unavailable until Asset Catalogue (V4/V5) is implemented."
        );
    }
}
