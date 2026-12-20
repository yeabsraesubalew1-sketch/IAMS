package et.edu.dbu.iams.contracts;

import java.util.List;

public record CancelUnfulfilledRequest(
        long expectedVersion,
        String reason,
        List<LineCancellationInput> lineCancellations
) {
    public CancelUnfulfilledRequest {
        lineCancellations = lineCancellations == null ? List.of() : List.copyOf(lineCancellations);
    }

    public record LineCancellationInput(long lineId, int cancelQuantity) {
    }
}
