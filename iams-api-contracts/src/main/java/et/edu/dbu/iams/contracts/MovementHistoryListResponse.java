package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Paginated response for per-asset or cross-asset movement and custody history queries.
 */
public record MovementHistoryListResponse(
        List<MovementHistoryDto> movements,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public MovementHistoryListResponse {
        movements = ContractCollections.immutableList(movements);
    }
}
