package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Detailed projection of a bulk allocation batch. {@code items} is populated for
 * {@link BulkBatchKind#INDIVIDUAL_ASSETS} batches; {@code ledgerEntries} is populated for
 * {@link BulkBatchKind#QUANTITY_STOCK} batches (never mixed per OD-M05-13).
 */
public record BulkAllocationBatchDetailDto(
        BulkAllocationBatchSummaryDto batch,
        List<BulkAllocationBatchItemDto> items,
        List<StockLedgerEntryDto> ledgerEntries
) {
    public BulkAllocationBatchDetailDto {
        items = ContractCollections.immutableList(items);
        ledgerEntries = ContractCollections.immutableList(ledgerEntries);
    }
}
