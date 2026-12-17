package et.edu.dbu.iams.contracts;

/**
 * Physical handover dispatch request ({@code POST /api/v1/inventory/transfers/{transferId}/dispatch},
 * transitioning {@code APPROVED -> DISPATCHED}).
 */
public record DispatchTransferRequest(
        String notes,
        Long expectedVersion
) {
}
