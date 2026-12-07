package et.edu.dbu.iams.contracts;

/**
 * Request payload configuring an Asset Manager's assigned inventory scope.
 */
public record UpdateInventoryScopeRequest(
        InventoryScopeDto inventoryScope,
        String reason
) {
}
