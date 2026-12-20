package et.edu.dbu.iams.contracts;

public record ResolveProposedTypeRequest(
        long expectedVersion,
        ProposedTypeResolutionAction action,
        String reason,
        Long existingAssetTypeId,
        CreateAssetTypeRequest newAssetType
) {
}
