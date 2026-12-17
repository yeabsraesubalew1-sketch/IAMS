package et.edu.dbu.iams.server.integration;

import java.sql.Connection;

/**
 * Approved M03 coordination guard (OD-M05-P01) invoked by {@code AssetTypeService.updateAssetType}
 * strictly when {@code mandatory_custodian} changes from {@code false} to {@code true}.
 *
 * <p>Implementations MUST run inside M03's existing {@code TransactionManager} connection after
 * {@code asset_category ASC (Level 3)} and {@code asset_type (Level 4 FOR UPDATE)}, acquiring
 * {@code individual_asset ASC (Level 13 FOR UPDATE)} before {@code asset_transfer ASC (Level 14 FOR UPDATE)}.
 */
public interface MandatoryCustodianChangeGuardQuery {

    boolean hasUncustodiedActiveInventoryOrOpenTransfers(Connection connection, long assetTypeId);
}
