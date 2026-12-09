package et.edu.dbu.iams.contracts;

/**
 * Payload for creating a new top-level Asset Category.
 */
public record CreateAssetCategoryRequest(
        String code,
        String name,
        String description
) {
}
