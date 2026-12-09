package et.edu.dbu.iams.contracts;

/**
 * Payload for creating a new Level 2 Asset Type under an active Asset Category.
 */
public record CreateAssetTypeRequest(
        Long categoryId,
        String code,
        String name,
        String manufacturer,
        String model,
        String description,
        InventoryMode inventoryMode,
        boolean borrowEligible,
        boolean mandatoryCustodian
) {
}
