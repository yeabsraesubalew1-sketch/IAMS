package et.edu.dbu.iams.contracts;

/**
 * Receiving acceptance request ({@code POST /api/v1/inventory/transfers/{transferId}/accept},
 * transitioning {@code DISPATCHED -> COMPLETED} for permanent transfers or
 * {@code DISPATCHED -> ACTIVE} for temporary transfers).
 */
public record AcceptTransferRequest(
        String notes,
        Long expectedVersion
) {
}
