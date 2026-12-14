package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;

import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Concrete M04 implementation of {@link StockLedgerGateway} enforcing movement-specific rules,
 * {@code bucket_id ASC} locking, {@link Math#addExact} overflow checks, projection integrity,
 * and paired two-bucket conservation for {@code TRANSFER}, {@code ALLOCATION}, and {@code RETURN}.
 */
public final class JdbcStockLedgerGateway implements StockLedgerGateway {

    private final QuantityStockRepository quantityStockRepository;

    public JdbcStockLedgerGateway(QuantityStockRepository quantityStockRepository) {
        this.quantityStockRepository = Objects.requireNonNull(
                quantityStockRepository, "quantityStockRepository must not be null");
    }

    @Override
    public StockLedgerEntryDto recordSingleBucketMovement(Connection connection, SingleBucketMovementCommand command) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(command.movementType(), "movementType must not be null");
        Objects.requireNonNull(command.actor(), "actor must not be null");
        Objects.requireNonNull(command.occurredAtUtc(), "occurredAtUtc must not be null");

        if (command.requestId() == null || command.requestId().isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        if (command.bucketId() <= 0) {
            throw ApiException.validation("bucketId must be positive.", Map.of("field", "bucketId"));
        }

        validateSingleMovementRules(command);

        QuantityStockBucketRecord lockedBucket = quantityStockRepository
                .lockBucketByIdForUpdate(connection, command.bucketId())
                .orElseThrow(() -> ApiException.notFound("Quantity stock bucket not found."));

        StockLedgerEntryRecord entry = quantityStockRepository.applyLockedBucketMovement(
                connection,
                lockedBucket,
                command.movementType(),
                command.quantityDelta(),
                command.reservedDelta(),
                command.acquisitionLineId(),
                trimToNull(command.reasonCode()),
                trimToNull(command.reasonText()),
                command.discrepancyReferenceId(),
                null,
                trimToNull(command.referenceEntityType()),
                trimToNull(command.referenceEntityId()),
                command.actor().userId(),
                command.actor().institutionalPersonId(),
                command.requestId(),
                command.occurredAtUtc()
        );
        return entry.toDto();
    }

    @Override
    public PairedMovementResult recordPairedMovement(Connection connection, PairedMovementCommand command) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(command.movementType(), "movementType must not be null");
        Objects.requireNonNull(command.actor(), "actor must not be null");
        Objects.requireNonNull(command.occurredAtUtc(), "occurredAtUtc must not be null");

        if (command.requestId() == null || command.requestId().isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        if (command.movementType() != StockMovementType.TRANSFER
                && command.movementType() != StockMovementType.ALLOCATION
                && command.movementType() != StockMovementType.RETURN) {
            throw ApiException.validation(
                    "Paired movement only supports TRANSFER, ALLOCATION, or RETURN.",
                    Map.of("field", "movementType")
            );
        }
        if (command.sourceBucketId() <= 0 || command.destinationBucketId() <= 0) {
            throw ApiException.validation("Source and destination bucketIds must be positive.", Map.of("field", "bucketId"));
        }
        if (command.sourceBucketId() == command.destinationBucketId()) {
            throw ApiException.validation(
                    "Single-bucket " + command.movementType().name() + " is forbidden; source and destination buckets must differ.",
                    Map.of("sourceBucketId", command.sourceBucketId(), "destinationBucketId", command.destinationBucketId())
            );
        }
        if (command.quantity() <= 0) {
            throw ApiException.validation("quantity must be positive.", Map.of("field", "quantity"));
        }
        String referenceEntityId = trimToNull(command.referenceEntityId());
        if (referenceEntityId == null) {
            throw ApiException.validation(
                    "referenceEntityId is required to link paired stock movements.",
                    Map.of("field", "referenceEntityId")
            );
        }

        // Canonical ascending bucket_id lock order prevents lock-order inversions
        Map<Long, QuantityStockBucketRecord> locked = quantityStockRepository.lockBucketsByIdsAscendingForUpdate(
                connection,
                List.of(command.sourceBucketId(), command.destinationBucketId())
        );

        QuantityStockBucketRecord sourceBucket = locked.get(command.sourceBucketId());
        if (sourceBucket == null) {
            throw ApiException.notFound("Source quantity stock bucket not found.");
        }
        QuantityStockBucketRecord destinationBucket = locked.get(command.destinationBucketId());
        if (destinationBucket == null) {
            throw ApiException.notFound("Destination quantity stock bucket not found.");
        }

        if (sourceBucket.assetTypeId() != destinationBucket.assetTypeId()) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Paired stock movement requires source and destination buckets of the same asset type.",
                    Map.of(
                            "sourceAssetTypeId", sourceBucket.assetTypeId(),
                            "destinationAssetTypeId", destinationBucket.assetTypeId()
                    )
            );
        }

        int negativeDelta;
        try {
            negativeDelta = Math.negateExact(command.quantity());
        } catch (ArithmeticException ex) {
            throw ApiException.validation("quantity exceeds supported integer bounds.", Map.of("field", "quantity"));
        }

        StockLedgerEntryRecord sourceEntry = quantityStockRepository.applyLockedBucketMovement(
                connection,
                sourceBucket,
                command.movementType(),
                negativeDelta,
                0,
                null,
                trimToNull(command.reasonCode()),
                trimToNull(command.reasonText()),
                null,
                command.bulkAllocationBatchId(),
                trimToNull(command.referenceEntityType()),
                referenceEntityId,
                command.actor().userId(),
                command.actor().institutionalPersonId(),
                command.requestId(),
                command.occurredAtUtc()
        );

        StockLedgerEntryRecord destinationEntry = quantityStockRepository.applyLockedBucketMovement(
                connection,
                destinationBucket,
                command.movementType(),
                command.quantity(),
                0,
                null,
                trimToNull(command.reasonCode()),
                trimToNull(command.reasonText()),
                null,
                command.bulkAllocationBatchId(),
                trimToNull(command.referenceEntityType()),
                referenceEntityId,
                command.actor().userId(),
                command.actor().institutionalPersonId(),
                command.requestId(),
                command.occurredAtUtc()
        );

        return new PairedMovementResult(sourceEntry.toDto(), destinationEntry.toDto());
    }

    private static void validateSingleMovementRules(SingleBucketMovementCommand command) {
        switch (command.movementType()) {
            case TRANSFER, ALLOCATION, RETURN -> throw ApiException.validation(
                    command.movementType().name() + " requires paired source and destination buckets via recordPairedMovement.",
                    Map.of("field", "movementType")
            );
            case RECEIPT -> {
                if (command.quantityDelta() <= 0 || command.reservedDelta() != 0 || command.acquisitionLineId() == null) {
                    throw ApiException.validation(
                            "RECEIPT requires quantityDelta > 0, reservedDelta == 0, and acquisitionLineId.",
                            Map.of("field", "movementType")
                    );
                }
            }
            case RESERVATION -> {
                if (command.quantityDelta() != 0 || command.reservedDelta() == 0
                        || trimToNull(command.referenceEntityId()) == null) {
                    throw ApiException.validation(
                            "RESERVATION requires quantityDelta == 0, reservedDelta != 0, and referenceEntityId.",
                            Map.of("field", "movementType")
                    );
                }
            }
            case DISPOSAL -> {
                if (command.quantityDelta() >= 0 || command.reservedDelta() != 0
                        || trimToNull(command.referenceEntityId()) == null
                        || trimToNull(command.reasonText()) == null) {
                    throw ApiException.validation(
                            "DISPOSAL requires quantityDelta < 0, reservedDelta == 0, referenceEntityId, and reasonText.",
                            Map.of("field", "movementType")
                    );
                }
            }
            case ADJUSTMENT -> {
                if (command.quantityDelta() == 0 || command.reservedDelta() != 0
                        || trimToNull(command.reasonCode()) == null
                        || trimToNull(command.reasonText()) == null) {
                    throw ApiException.validation(
                            "ADJUSTMENT requires quantityDelta != 0, reservedDelta == 0, reasonCode, and reasonText.",
                            Map.of("field", "movementType")
                    );
                }
                if (command.reportingInspectorUserId() != null
                        && command.reportingInspectorUserId() == command.actor().userId()) {
                    throw ApiException.forbidden(
                            "Separation of Duties violation: the reporting Inspector cannot post a stock adjustment for their own discrepancy.");
                }
            }
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
