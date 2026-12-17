package et.edu.dbu.iams.contracts;

/**
 * Pre-dispatch transfer cancellation request ({@code POST /api/v1/inventory/transfers/{transferId}/cancel},
 * OD-M05-11). Cancellation is rejected once the transfer reaches {@link TransferStatus#DISPATCHED}.
 */
public record CancelTransferRequest(
        String reason,
        Long expectedVersion
) {
}
