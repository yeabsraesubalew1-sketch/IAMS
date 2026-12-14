package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockMovementType;

import java.time.Instant;

/**
 * Persistence record mirroring a row in append-only {@code quantity_stock_ledger}.
 */
public record StockLedgerEntryRecord(
        long ledgerEntryId,
        long bucketId,
        StockMovementType movementType,
        int quantityDelta,
        int reservedDelta,
        Long acquisitionLineId,
        String reasonCode,
        String reasonText,
        Long discrepancyReferenceId,
        Long bulkAllocationBatchId,
        String referenceEntityType,
        String referenceEntityId,
        long actedByUserId,
        String actedByPersonId,
        String requestId,
        Instant occurredAtUtc
) {
    public StockLedgerEntryDto toDto() {
        return new StockLedgerEntryDto(
                ledgerEntryId,
                bucketId,
                movementType,
                quantityDelta,
                reservedDelta,
                acquisitionLineId,
                reasonCode,
                reasonText,
                discrepancyReferenceId,
                bulkAllocationBatchId,
                referenceEntityType,
                referenceEntityId,
                actedByUserId,
                actedByPersonId,
                requestId,
                occurredAtUtc
        );
    }
}
