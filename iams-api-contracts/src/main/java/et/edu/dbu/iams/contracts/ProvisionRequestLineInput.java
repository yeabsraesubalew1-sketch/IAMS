package et.edu.dbu.iams.contracts;

public record ProvisionRequestLineInput(
        Long lineId,
        ProvisionLineKind lineKind,
        Long assetTypeId,
        Long proposedCategoryId,
        String proposedTypeName,
        String proposedManufacturer,
        String proposedModel,
        InventoryMode proposedInventoryMode,
        String proposedSpecifications,
        int requestedQuantity,
        String lineNotes
) {
}
