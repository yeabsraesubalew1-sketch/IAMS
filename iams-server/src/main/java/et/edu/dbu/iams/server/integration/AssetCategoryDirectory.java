package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.util.Set;

/**
 * Cross-module read-only boundary for validating Asset Catalogue categories
 * once V4/V5 migrations are implemented.
 */
public interface AssetCategoryDirectory {

    /**
     * Returns any requested category identifiers that do not exist or are not active.
     */
    Set<Long> findMissingOrInactiveCategories(Connection connection, Set<Long> categoryIds);
}
