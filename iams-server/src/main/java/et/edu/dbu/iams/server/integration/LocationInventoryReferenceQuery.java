package et.edu.dbu.iams.server.integration;

import java.sql.Connection;

/**
 * M02-owned transactional query SPI invoked by {@code LocationService.archiveLocation}
 * under {@code location_hierarchy_lock -> location (FOR UPDATE)} to prevent archiving
 * physical locations still referenced by active inventory.
 * <p>
 * Concrete M04 implementations must execute indexed {@code FOR UPDATE} current reads
 * in canonical order ({@code quantity_stock_bucket} before {@code individual_asset})
 * so InnoDB {@code REPEATABLE READ} cannot miss concurrently committed registrations.
 */
public interface LocationInventoryReferenceQuery {

    /**
     * Returns {@code true} if active inventory references {@code locationId}
     * (non-retired individual assets or quantity stock buckets with positive on-hand quantity).
     */
    boolean hasActiveInventory(Connection connection, long locationId);
}
