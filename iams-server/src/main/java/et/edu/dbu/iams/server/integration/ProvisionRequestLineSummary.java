package et.edu.dbu.iams.server.integration;

/**
 * Minimal approved provision-request line summary returned by {@link ProvisionRequestLineDirectory}.
 */
public record ProvisionRequestLineSummary(
        long provisionRequestLineId,
        long assetTypeId,
        String status
) {
}
