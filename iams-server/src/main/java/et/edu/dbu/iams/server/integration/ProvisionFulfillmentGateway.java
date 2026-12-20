package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.BulkAllocationBatchSummaryDto;
import et.edu.dbu.iams.contracts.BulkBatchKind;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * M05-owned split-phase transactional SPI used by M06 staged fulfillment so M06 never writes
 * directly to M05 tables ({@code m05_code_sequence}, {@code bulk_allocation_batch*},
 * {@code movement_and_custody_history}).
 */
public interface ProvisionFulfillmentGateway {

    /**
     * Level 14: inserts {@code bulk_allocation_batch} (and {@code bulk_allocation_batch_item} for individual assets)
     * after caller has already locked inventory Levels 2..12 or 2..13.
     */
    PreparedFulfillmentBatch createFulfillmentBatchHeader(Connection connection, FulfillmentBatchHeaderCommand command);

    /**
     * Level 19: consumes {@code prepared} exactly once on the same non-autocommit JDBC connection
     * and appends {@code movement_and_custody_history} rows for individual assets.
     */
    void appendFulfillmentHistory(
            Connection connection,
            PreparedFulfillmentBatch prepared,
            String reason,
            String requestId
    );

    record FulfillmentBatchHeaderCommand(
            BulkBatchKind batchKind,
            String optionalManualBatchCode,
            long targetDepartmentId,
            long targetLocationId,
            Long targetCustodianUserId,
            int totalQuantity,
            String reason,
            AuthenticatedPrincipal actor,
            String requestId,
            Instant occurredAtUtc,
            List<IndividualAssetRecord> individualAssets
    ) {
        public FulfillmentBatchHeaderCommand {
            individualAssets = individualAssets == null ? List.of() : List.copyOf(individualAssets);
        }
    }

    final class PreparedFulfillmentBatch {
        private final Connection boundConnection;
        private final AtomicBoolean consumed = new AtomicBoolean(false);
        private final BulkAllocationBatchSummaryDto batchSummary;
        private final long targetDepartmentId;
        private final long targetLocationId;
        private final Long targetCustodianUserId;
        private final AuthenticatedPrincipal actor;
        private final Instant occurredAtUtc;
        private final List<IndividualAssetRecord> beforeAssets;

        public PreparedFulfillmentBatch(
                Connection boundConnection,
                BulkAllocationBatchSummaryDto batchSummary,
                long targetDepartmentId,
                long targetLocationId,
                Long targetCustodianUserId,
                AuthenticatedPrincipal actor,
                Instant occurredAtUtc,
                List<IndividualAssetRecord> beforeAssets
        ) {
            this.boundConnection = Objects.requireNonNull(boundConnection, "boundConnection must not be null");
            this.batchSummary = Objects.requireNonNull(batchSummary, "batchSummary must not be null");
            this.targetDepartmentId = targetDepartmentId;
            this.targetLocationId = targetLocationId;
            this.targetCustodianUserId = targetCustodianUserId;
            this.actor = Objects.requireNonNull(actor, "actor must not be null");
            this.occurredAtUtc = Objects.requireNonNull(occurredAtUtc, "occurredAtUtc must not be null");
            this.beforeAssets = beforeAssets == null ? List.of() : List.copyOf(beforeAssets);
        }

        public BulkAllocationBatchSummaryDto batchSummary() {
            return batchSummary;
        }

        public long targetDepartmentId() {
            return targetDepartmentId;
        }

        public long targetLocationId() {
            return targetLocationId;
        }

        public Long targetCustodianUserId() {
            return targetCustodianUserId;
        }

        public AuthenticatedPrincipal actor() {
            return actor;
        }

        public Instant occurredAtUtc() {
            return occurredAtUtc;
        }

        public List<IndividualAssetRecord> beforeAssets() {
            return beforeAssets;
        }

        public void validateAndConsumeFor(Connection connection) throws SQLException {
            if (connection != boundConnection) {
                throw new IllegalStateException(
                        "PreparedFulfillmentBatch cannot be executed on a different JDBC connection.");
            }
            if (connection.isClosed() || connection.getAutoCommit()) {
                throw new IllegalStateException(
                        "PreparedFulfillmentBatch requires an active non-autocommit JDBC transaction.");
            }
            if (!consumed.compareAndSet(false, true)) {
                throw new IllegalStateException("PreparedFulfillmentBatch has already been consumed.");
            }
        }
    }
}
