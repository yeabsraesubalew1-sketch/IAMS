package et.edu.dbu.iams.contracts;

import java.time.Instant;

/**
 * Append-only quantity stock ledger movement entry projection.
 */
public record StockLedgerEntryDto(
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
}
