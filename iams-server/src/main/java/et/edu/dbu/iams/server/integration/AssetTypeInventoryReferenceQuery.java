package et.edu.dbu.iams.server.integration;

import java.sql.Connection;

/**
 * Reverse inventory-history query SPI invoked before permitting {@code inventoryMode} changes on an {@code AssetType}.
 * M03 provides the default implementation against {@code acquisition_line}; M04 composes/overrides to check
 * {@code individual_asset} and {@code quantity_stock_ledger}.
 */
public interface AssetTypeInventoryReferenceQuery {

    /**
     * Returns {@code true} if the given asset type has ever been referenced by actual M04 inventory registration
     * (including subsequent retired/archived items).
     */
    boolean hasInventoryHistory(Connection connection, long assetTypeId);
}
