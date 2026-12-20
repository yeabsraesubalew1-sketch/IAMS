package et.edu.dbu.iams.contracts;

import java.util.List;

public record ProvisionRequestListResponse(
        List<ProvisionRequestSummaryDto> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public ProvisionRequestListResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
