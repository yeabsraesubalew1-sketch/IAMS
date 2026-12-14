package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;

import java.sql.Connection;
import java.time.Instant;

/**
 * M04-owned transactional SPI boundary through which M05–M10 post stock ledger movements.
 * Enforces {@code location_id ASC FOR UPDATE -> bucket_id ASC FOR UPDATE} lock ordering,
 * active physical-location validation for stock increases/retaining locations,
 * projection-to-ledger-sum integrity, {@link Math#addExact} overflow safety, and paired
 * two-bucket conservation for {@code TRANSFER}, {@code ALLOCATION}, and {@code RETURN}.
 */
public interface StockLedgerGateway {

    /**
     * Records a single-bucket movement ({@code RECEIPT}, {@code RESERVATION}, {@code DISPOSAL}, or {@code ADJUSTMENT}).
     * Paired movement types ({@code TRANSFER}, {@code ALLOCATION}, {@code RETURN}) are rejected here and must use
     * {@link #recordPairedMovement}.
     */
    StockLedgerEntryDto recordSingleBucketMovement(Connection connection, SingleBucketMovementCommand command);

    /**
     * Atomically records a paired two-bucket movement ({@code TRANSFER}, {@code ALLOCATION}, or {@code RETURN})
     * locking both buckets in deterministic {@code bucket_id ASC} order, conserving total institutional stock
     * ({@code -N} source / {@code +N} destination), and rejecting single-bucket transfers.
     */
    PairedMovementResult recordPairedMovement(Connection connection, PairedMovementCommand command);

    record SingleBucketMovementCommand(
            long bucketId,
            StockMovementType movementType,
            int quantityDelta,
            int reservedDelta,
            Long acquisitionLineId,
            String reasonCode,
            String reasonText,
            Long discrepancyReferenceId,
            Long reportingInspectorUserId,
            String referenceEntityType,
            String referenceEntityId,
            AuthenticatedPrincipal actor,
            String requestId,
            Instant occurredAtUtc
    ) {
    }

    record PairedMovementCommand(
            long sourceBucketId,
            long destinationBucketId,
            StockMovementType movementType,
            int quantity,
            Long bulkAllocationBatchId,
            String referenceEntityType,
            String referenceEntityId,
            String reasonCode,
            String reasonText,
            AuthenticatedPrincipal actor,
            String requestId,
            Instant occurredAtUtc
    ) {
    }

    record PairedMovementResult(
            StockLedgerEntryDto sourceEntry,
            StockLedgerEntryDto destinationEntry
    ) {
    }
}
