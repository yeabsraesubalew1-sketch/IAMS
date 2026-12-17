package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.inventory.QuantityStockBucketRecord;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * M04-owned transactional SPI boundary through which M05–M10 post stock ledger movements.
 * Enforces {@code location_id ASC FOR UPDATE -> bucket_id ASC FOR UPDATE} lock ordering,
 * active physical-location validation for stock increases/retaining locations,
 * projection-to-ledger-sum integrity, {@link Math#addExact} overflow safety, paired
 * two-bucket conservation for {@code TRANSFER}, {@code ALLOCATION}, and {@code RETURN},
 * and additive split-phase preparation/recording for M05 batch workflows.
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

    /**
     * Split-phase Phase 1 (Level 2..12): non-locking pre-reads -> locks {@code user_account (2)},
     * {@code asset_category (3)}, {@code asset_type (4)}, {@code location ASC (10)},
     * {@code department ASC (11)}, and {@code quantity_stock_bucket ASC / lockOrCreateBucket (12)},
     * returning a single-use, transaction-connection-bound token for Phase 2 after M05 inserts its
     * {@code bulk_allocation_batch} header at Level 14.
     */
    PreparedPairedMovement preparePairedMovement(Connection connection, PreparePairedMovementCommand command);

    /**
     * Split-phase Phase 2 (Level 15): consumes {@code prepared} exactly once on the same JDBC transaction
     * connection, inserting paired {@code quantity_stock_ledger} entries (optionally referencing an already-inserted
     * {@code bulkAllocationBatchId}) and reconciling via {@code SELECT ... FOR SHARE} with zero lower-level locks.
     */
    PairedMovementResult recordPreparedPairedMovement(
            Connection connection,
            PreparedPairedMovement prepared,
            Long bulkAllocationBatchId,
            String referenceEntityType,
            String referenceEntityId,
            String requestId
    );

    record PreparePairedMovementCommand(
            long sourceBucketId,
            long destinationLocationId,
            Long destinationDepartmentId,
            StockMovementType movementType,
            int quantity,
            String reasonCode,
            String reasonText,
            AuthenticatedPrincipal actor,
            Instant occurredAtUtc
    ) {
    }

    final class PreparedPairedMovement {
        private final Connection boundConnection;
        private final AtomicBoolean consumed = new AtomicBoolean(false);
        private final long categoryId;
        private final long assetTypeId;
        private final QuantityStockBucketRecord sourceBucket;
        private final QuantityStockBucketRecord destinationBucket;
        private final boolean destinationCreated;
        private final StockMovementType movementType;
        private final int quantity;
        private final String reasonCode;
        private final String reasonText;
        private final AuthenticatedPrincipal actor;
        private final Instant occurredAtUtc;

        public PreparedPairedMovement(
                Connection boundConnection,
                long categoryId,
                long assetTypeId,
                QuantityStockBucketRecord sourceBucket,
                QuantityStockBucketRecord destinationBucket,
                boolean destinationCreated,
                StockMovementType movementType,
                int quantity,
                String reasonCode,
                String reasonText,
                AuthenticatedPrincipal actor,
                Instant occurredAtUtc
        ) {
            this.boundConnection = Objects.requireNonNull(boundConnection, "boundConnection must not be null");
            this.categoryId = categoryId;
            this.assetTypeId = assetTypeId;
            this.sourceBucket = Objects.requireNonNull(sourceBucket, "sourceBucket must not be null");
            this.destinationBucket = Objects.requireNonNull(destinationBucket, "destinationBucket must not be null");
            this.destinationCreated = destinationCreated;
            this.movementType = Objects.requireNonNull(movementType, "movementType must not be null");
            this.quantity = quantity;
            this.reasonCode = reasonCode;
            this.reasonText = reasonText;
            this.actor = Objects.requireNonNull(actor, "actor must not be null");
            this.occurredAtUtc = Objects.requireNonNull(occurredAtUtc, "occurredAtUtc must not be null");
        }

        public long categoryId() {
            return categoryId;
        }

        public long assetTypeId() {
            return assetTypeId;
        }

        public QuantityStockBucketRecord sourceBucket() {
            return sourceBucket;
        }

        public QuantityStockBucketRecord destinationBucket() {
            return destinationBucket;
        }

        public boolean destinationCreated() {
            return destinationCreated;
        }

        public StockMovementType movementType() {
            return movementType;
        }

        public int quantity() {
            return quantity;
        }

        public String reasonCode() {
            return reasonCode;
        }

        public String reasonText() {
            return reasonText;
        }

        public AuthenticatedPrincipal actor() {
            return actor;
        }

        public Instant occurredAtUtc() {
            return occurredAtUtc;
        }

        public boolean isConsumed() {
            return consumed.get();
        }

        public void validateAndConsumeFor(Connection connection) throws SQLException {
            if (connection != boundConnection) {
                throw new IllegalStateException(
                        "PreparedPairedMovement cannot be executed on a different JDBC connection.");
            }
            if (connection.isClosed() || connection.getAutoCommit()) {
                throw new IllegalStateException(
                        "PreparedPairedMovement requires an active non-autocommit JDBC transaction.");
            }
            if (!consumed.compareAndSet(false, true)) {
                throw new IllegalStateException("PreparedPairedMovement has already been consumed.");
            }
        }
    }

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
