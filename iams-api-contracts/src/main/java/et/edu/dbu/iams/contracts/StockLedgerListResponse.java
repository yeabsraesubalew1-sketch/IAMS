package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Paginated collection response for deterministic stock ledger history queries.
 */
public record StockLedgerListResponse(
        QuantityStockBucketDto bucket,
        List<StockLedgerEntryDto> entries,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public StockLedgerListResponse {
        entries = ContractCollections.immutableList(entries);
    }
}
