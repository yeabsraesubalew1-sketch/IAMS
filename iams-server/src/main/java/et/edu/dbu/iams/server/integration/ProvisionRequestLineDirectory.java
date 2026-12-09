package et.edu.dbu.iams.server.integration;

import java.sql.Connection;

/**
 * Server-internal SPI for verifying optional {@code originatingProvisionRequestLineId} references
 * against M06 Resource Provision Requests (OD-M03-06).
 */
public interface ProvisionRequestLineDirectory {

    /**
     * Validates that the referenced provision request line exists, is approved/partially approved,
     * and matches the requested {@code assetTypeId}.
     */
    ProvisionRequestLineSummary validateApprovedLine(Connection connection, long lineId, long assetTypeId);
}
