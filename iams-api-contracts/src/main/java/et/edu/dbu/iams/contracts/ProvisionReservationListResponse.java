package et.edu.dbu.iams.contracts;

import java.util.List;

public record ProvisionReservationListResponse(
        List<ProvisionReservationSummaryDto> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public ProvisionReservationListResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
