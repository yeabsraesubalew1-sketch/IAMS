package et.edu.dbu.iams.contracts;

/**
 * Temporary-to-permanent transfer conversion initiation request
 * ({@code POST /api/v1/inventory/transfers/{transferId}/convert-to-permanent}, OD-M05-11).
 * Permitted strictly while {@code status == ACTIVE} and {@code transferMode == TEMPORARY}.
 */
public record ConvertTransferRequest(
        String reason,
        Long expectedVersion
) {
}
