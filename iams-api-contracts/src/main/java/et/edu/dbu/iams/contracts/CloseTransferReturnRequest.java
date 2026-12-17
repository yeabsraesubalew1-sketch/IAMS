package et.edu.dbu.iams.contracts;

/**
 * Step 2 temporary-transfer return inspection closure request
 * ({@code POST /api/v1/inventory/transfers/{transferId}/close-return}, {@code RETURNED -> COMPLETED},
 * OD-M05-07). Finalizes return inspection and releases {@code RESERVED -> ALLOCATED}.
 */
public record CloseTransferReturnRequest(
        String closureNotes,
        Long expectedVersion
) {
}
