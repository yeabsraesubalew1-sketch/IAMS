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

    /**
     * M06 Split-phase Phase 1 (Levels 2..12): locks user, category, type, location, department,
     * and Central Pool {@code quantity_stock_bucket} for a reservation delta (+Q to reserve, -Q to release).
     * When {@code systemActorRelease} is true, only negative {@code reservedDelta} is permitted
     * and {@code actorUserId} must be the dedicated non-login scheduler row.
     */
    PreparedReservationChange prepareReservationChange(Connection connection, PrepareReservationCommand command);

    /**
     * M06 Split-phase Phase 2 (Level 18): consumes {@code prepared} once and inserts the {@code RESERVATION} ledger row.
     */
    StockLedgerEntryDto recordPreparedReservationChange(
            Connection connection,
            PreparedReservationChange prepared,
            String referenceEntityType,
            String referenceEntityId,
            String reasonText,
            String requestId
    );

    /**
     * M06 Split-phase Phase 1 (Levels 2..12) for fulfilling FROM an existing Central Pool reservation:
     * allows consuming {@code reservedQuantity} directly (requiring {@code reserved >= quantity} and {@code onHand >= quantity}).
     */
    PreparedPairedMovement prepareReservedFulfillmentPairedMovement(
            Connection connection,
            PreparePairedMovementCommand command
    );

    /**
     * M06 Split-phase Phase 2 (Level 18): atomically posts {@code RESERVATION -Q} on source bucket
     * followed by paired {@code ALLOCATION -Q/+Q} entries with {@code FOR SHARE} reconciliation.
     */
    PairedMovementResult recordPreparedReservedFulfillment(
            Connection connection,
            PreparedPairedMovement prepared,
            long bulkAllocationBatchId,
            String reservationCode,
            String batchCode,
            String requestId
    );

    /**
     * Batch variant of {@link #prepareReservationChange} acquiring ALL Level 2..12 locks across
     * multiple stock buckets in ONE strictly top-down pass (preventing L12->L2 inversions).
     */
    default java.util.List<PreparedReservationChange> prepareReservationChanges(
            Connection connection,
            java.util.List<PrepareReservationCommand> commands
    ) {
        java.util.List<PreparedReservationChange> out = new java.util.ArrayList<>(commands.size());
        for (PrepareReservationCommand cmd : commands) {
            out.add(prepareReservationChange(connection, cmd));
        }
        return out;
    }

    record PrepareReservationCommand(
            long bucketId,
            int reservedDelta,
            long actorUserId,
            String actorPersonId,
            boolean systemActorRelease,
            Instant occurredAtUtc,
            java.util.List<Long> extraUserIds,
            java.util.List<Long> extraDepartmentIds
    ) {
        public PrepareReservationCommand {
            extraUserIds = extraUserIds == null ? java.util.List.of() : java.util.List.copyOf(extraUserIds);
            extraDepartmentIds = extraDepartmentIds == null ? java.util.List.of() : java.util.List.copyOf(extraDepartmentIds);
        }

        public PrepareReservationCommand(
                long bucketId,
                int reservedDelta,
                long actorUserId,
                String actorPersonId,
                boolean systemActorRelease,
                Instant occurredAtUtc
        ) {
            this(bucketId, reservedDelta, actorUserId, actorPersonId, systemActorRelease,
                    occurredAtUtc, java.util.List.of(), java.util.List.of());
        }
    }

    final class PreparedReservationChange {
        private final Connection boundConnection;
        private final AtomicBoolean consumed = new AtomicBoolean(false);
        private final long categoryId;
        private final long assetTypeId;
        private final QuantityStockBucketRecord bucket;
        private final int reservedDelta;
        private final long actorUserId;
        private final String actorPersonId;
        private final Instant occurredAtUtc;

        public PreparedReservationChange(
                Connection boundConnection,
                long categoryId,
                long assetTypeId,
                QuantityStockBucketRecord bucket,
                int reservedDelta,
                long actorUserId,
                String actorPersonId,
                Instant occurredAtUtc
        ) {
            this.boundConnection = Objects.requireNonNull(boundConnection, "boundConnection must not be null");
            this.categoryId = categoryId;
            this.assetTypeId = assetTypeId;
            this.bucket = Objects.requireNonNull(bucket, "bucket must not be null");
            this.reservedDelta = reservedDelta;
            this.actorUserId = actorUserId;
            this.actorPersonId = Objects.requireNonNull(actorPersonId, "actorPersonId must not be null");
            this.occurredAtUtc = Objects.requireNonNull(occurredAtUtc, "occurredAtUtc must not be null");
        }

        public long categoryId() { return categoryId; }
        public long assetTypeId() { return assetTypeId; }
        public QuantityStockBucketRecord bucket() { return bucket; }
        public int reservedDelta() { return reservedDelta; }
        public long actorUserId() { return actorUserId; }
        public String actorPersonId() { return actorPersonId; }
        public Instant occurredAtUtc() { return occurredAtUtc; }

        public void validateAndConsumeFor(Connection connection) throws SQLException {
            if (connection != boundConnection) {
                throw new IllegalStateException("PreparedReservationChange cannot be used on a different connection.");
            }
            if (connection.isClosed() || connection.getAutoCommit()) {
                throw new IllegalStateException("PreparedReservationChange requires an active transaction.");
            }
            if (!consumed.compareAndSet(false, true)) {
                throw new IllegalStateException("PreparedReservationChange has already been consumed.");
            }
        }
    }

    record PreparePairedMovementCommand(
            long sourceBucketId,
            long destinationLocationId,
            Long destinationDepartmentId,
            StockMovementType movementType,
            int quantity,
            String reasonCode,
            String reasonText,
            AuthenticatedPrincipal actor,
            Instant occurredAtUtc,
            java.util.List<Long> extraUserIds
    ) {
        public PreparePairedMovementCommand {
            extraUserIds = extraUserIds == null ? java.util.List.of() : java.util.List.copyOf(extraUserIds);
        }

        public PreparePairedMovementCommand(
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
            this(sourceBucketId, destinationLocationId, destinationDepartmentId, movementType,
                    quantity, reasonCode, reasonText, actor, occurredAtUtc, java.util.List.of());
        }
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
