package et.edu.dbu.iams.server.integration;

import java.sql.Connection;

/**
 * Safe fallback implementation used in isolated tests without M04/M05 wired.
 */
public final class DefaultMandatoryCustodianChangeGuardQuery implements MandatoryCustodianChangeGuardQuery {

    @Override
    public boolean hasUncustodiedActiveInventoryOrOpenTransfers(Connection connection, long assetTypeId) {
        return false;
    }
}
