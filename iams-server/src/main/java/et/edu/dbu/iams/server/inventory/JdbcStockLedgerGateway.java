package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.server.catalogue.AssetCategoryRecord;
import et.edu.dbu.iams.server.catalogue.AssetCategoryRepository;
import et.edu.dbu.iams.server.catalogue.AssetTypeRecord;
import et.edu.dbu.iams.server.catalogue.AssetTypeRepository;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import et.edu.dbu.iams.server.organization.DepartmentRecord;
import et.edu.dbu.iams.server.organization.DepartmentRepository;
import et.edu.dbu.iams.server.organization.LocationRecord;
import et.edu.dbu.iams.server.organization.LocationRepository;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserAccountRepository;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Concrete M04 implementation of {@link StockLedgerGateway} enforcing global lock hierarchy
 * ({@code location (ASC) -> quantity_stock_bucket (ASC) -> quantity_stock_ledger}), active-location
 * validation for positive/retained stock, {@link Math#addExact} overflow checks, projection integrity,
 * and paired two-bucket conservation for {@code TRANSFER}, {@code ALLOCATION}, and {@code RETURN}.
 */
public final class JdbcStockLedgerGateway implements StockLedgerGateway {

    private final QuantityStockRepository quantityStockRepository;
    private final LocationRepository locationRepository;
    private final UserAccountRepository userAccountRepository;
    private final AssetCategoryRepository assetCategoryRepository;
    private final AssetTypeRepository assetTypeRepository;
    private final DepartmentRepository departmentRepository;

    public JdbcStockLedgerGateway(QuantityStockRepository quantityStockRepository) {
        this(
                quantityStockRepository,
                new LocationRepository(),
                new UserAccountRepository(),
                new AssetCategoryRepository(),
                new AssetTypeRepository(),
                new DepartmentRepository()
        );
    }

    public JdbcStockLedgerGateway(
            QuantityStockRepository quantityStockRepository,
            LocationRepository locationRepository
    ) {
        this(
                quantityStockRepository,
                locationRepository,
                new UserAccountRepository(),
                new AssetCategoryRepository(),
                new AssetTypeRepository(),
                new DepartmentRepository()
        );
    }

    public JdbcStockLedgerGateway(
            QuantityStockRepository quantityStockRepository,
            LocationRepository locationRepository,
            UserAccountRepository userAccountRepository,
            AssetCategoryRepository assetCategoryRepository,
            AssetTypeRepository assetTypeRepository,
            DepartmentRepository departmentRepository
    ) {
        this.quantityStockRepository = Objects.requireNonNull(
                quantityStockRepository, "quantityStockRepository must not be null");
        this.locationRepository = Objects.requireNonNull(
                locationRepository, "locationRepository must not be null");
        this.userAccountRepository = Objects.requireNonNull(
                userAccountRepository, "userAccountRepository must not be null");
        this.assetCategoryRepository = Objects.requireNonNull(
                assetCategoryRepository, "assetCategoryRepository must not be null");
        this.assetTypeRepository = Objects.requireNonNull(
                assetTypeRepository, "assetTypeRepository must not be null");
        this.departmentRepository = Objects.requireNonNull(
                departmentRepository, "departmentRepository must not be null");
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

        QuantityStockBucketRecord preReadBucket = quantityStockRepository
                .findBucketRecordById(connection, command.bucketId())
                .orElseThrow(() -> ApiException.notFound("Quantity stock bucket not found."));

        LocationRecord lockedLocation = locationRepository
                .lockByIdForUpdate(connection, preReadBucket.locationId())
                .orElseThrow(() -> ApiException.notFound("Physical location not found."));

        QuantityStockBucketRecord lockedBucket = quantityStockRepository
                .lockBucketByIdForUpdate(connection, command.bucketId())
                .orElseThrow(() -> ApiException.notFound("Quantity stock bucket not found."));

        if (lockedBucket.locationId() != preReadBucket.locationId()) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Stock bucket location changed concurrently; retry transaction.",
                    Map.of("bucketId", lockedBucket.bucketId())
            );
        }

        long resultingOnHand = (long) lockedBucket.onHandQuantity() + command.quantityDelta();
        long resultingReserved = (long) lockedBucket.reservedQuantity() + command.reservedDelta();
        if (lockedLocation.status() != OrganizationStatus.ACTIVE
                && (command.quantityDelta() > 0
                || command.reservedDelta() != 0
                || resultingOnHand > 0
                || resultingReserved > 0)) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Physical location is archived and cannot receive or retain active quantity stock.",
                    Map.of("locationId", lockedLocation.locationId(), "bucketId", lockedBucket.bucketId())
            );
        }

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

        Map<Long, QuantityStockBucketRecord> preReadBuckets = quantityStockRepository.findBucketRecordsByIds(
                connection,
                List.of(command.sourceBucketId(), command.destinationBucketId())
        );
        QuantityStockBucketRecord preSource = preReadBuckets.get(command.sourceBucketId());
        if (preSource == null) {
            throw ApiException.notFound("Source quantity stock bucket not found.");
        }
        QuantityStockBucketRecord preDestination = preReadBuckets.get(command.destinationBucketId());
        if (preDestination == null) {
            throw ApiException.notFound("Destination quantity stock bucket not found.");
        }

        // Canonical ascending location_id ASC -> bucket_id ASC lock order prevents deadlocks
        Set<Long> sortedLocationIds = new TreeSet<>();
        sortedLocationIds.add(preSource.locationId());
        sortedLocationIds.add(preDestination.locationId());
        Map<Long, LocationRecord> lockedLocations = new LinkedHashMap<>();
        for (Long locationId : sortedLocationIds) {
            LocationRecord lockedLoc = locationRepository.lockByIdForUpdate(connection, locationId)
                    .orElseThrow(() -> ApiException.notFound("Physical location not found."));
            lockedLocations.put(locationId, lockedLoc);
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
        if (sourceBucket.locationId() != preSource.locationId()
                || destinationBucket.locationId() != preDestination.locationId()) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Stock bucket location changed concurrently; retry transaction.",
                    Map.of(
                            "sourceBucketId", sourceBucket.bucketId(),
                            "destinationBucketId", destinationBucket.bucketId()
                    )
            );
        }

        LocationRecord destinationLocation = lockedLocations.get(destinationBucket.locationId());
        if (destinationLocation.status() != OrganizationStatus.ACTIVE) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Destination physical location is archived and cannot receive quantity stock.",
                    Map.of(
                            "locationId", destinationLocation.locationId(),
                            "bucketId", destinationBucket.bucketId()
                    )
            );
        }
        LocationRecord sourceLocation = lockedLocations.get(sourceBucket.locationId());
        if (sourceLocation.status() != OrganizationStatus.ACTIVE
                && ((long) sourceBucket.onHandQuantity() - command.quantity() > 0
                || sourceBucket.reservedQuantity() > 0)) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Source physical location is archived and cannot retain active quantity stock.",
                    Map.of(
                            "locationId", sourceLocation.locationId(),
                            "bucketId", sourceBucket.bucketId()
                    )
            );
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

    @Override
    public PreparedPairedMovement preparePairedMovement(
            Connection connection,
            PreparePairedMovementCommand command
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(command.movementType(), "movementType must not be null");
        Objects.requireNonNull(command.actor(), "actor must not be null");
        Objects.requireNonNull(command.occurredAtUtc(), "occurredAtUtc must not be null");

        try {
            if (connection.isClosed() || connection.getAutoCommit()) {
                throw new IllegalStateException(
                        "preparePairedMovement requires an active non-autocommit transaction connection.");
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to verify transaction state for paired movement preparation.", ex);
        }

        if (command.movementType() != StockMovementType.TRANSFER
                && command.movementType() != StockMovementType.ALLOCATION
                && command.movementType() != StockMovementType.RETURN) {
            throw ApiException.validation(
                    "Split-phase paired movement only supports TRANSFER, ALLOCATION, or RETURN.",
                    Map.of("field", "movementType")
            );
        }
        if (command.sourceBucketId() <= 0) {
            throw ApiException.validation("sourceBucketId must be positive.", Map.of("field", "sourceBucketId"));
        }
        if (command.destinationLocationId() <= 0) {
            throw ApiException.validation(
                    "destinationLocationId must be positive.", Map.of("field", "destinationLocationId"));
        }
        if (command.destinationDepartmentId() != null && command.destinationDepartmentId() <= 0) {
            throw ApiException.validation(
                    "destinationDepartmentId must be positive when provided.",
                    Map.of("field", "destinationDepartmentId")
            );
        }
        if (command.quantity() <= 0) {
            throw ApiException.validation("quantity must be positive.", Map.of("field", "quantity"));
        }

        // 1. Non-locking pre-reads before acquiring any FOR UPDATE locks
        QuantityStockBucketRecord preSource = quantityStockRepository
                .findBucketRecordById(connection, command.sourceBucketId())
                .orElseThrow(() -> ApiException.notFound("Source quantity stock bucket not found."));
        if (preSource.locationId() == command.destinationLocationId()
                && Objects.equals(preSource.responsibleDepartmentId(), command.destinationDepartmentId())) {
            throw ApiException.validation(
                    "Single-bucket " + command.movementType().name()
                            + " is forbidden; destination location or department must differ.",
                    Map.of("sourceBucketId", preSource.bucketId())
            );
        }
        AssetTypeRecord preAssetType = assetTypeRepository.findById(connection, preSource.assetTypeId())
                .orElseThrow(() -> ApiException.notFound("Asset type not found."));
        Optional<QuantityStockBucketRecord> preDestOpt = quantityStockRepository.findBucketByIdentity(
                connection,
                preSource.assetTypeId(),
                command.destinationLocationId(),
                command.destinationDepartmentId()
        );

        // 2. Level 2: user_account FOR UPDATE & active actor check (403)
        UserAccountRecord lockedActor = userAccountRepository.lockByIdForUpdate(connection, command.actor().userId())
                .orElseThrow(() -> ApiException.notFound("Acting user account not found."));
        if (lockedActor.accountStatus() != AccountStatus.ACTIVE) {
            throw new ApiException(
                    403,
                    ApiErrorCodes.FORBIDDEN,
                    "Acting user account is deactivated and is not permitted to mutate inventory.",
                    Map.of("userId", lockedActor.userId())
            );
        }

        // 3. Level 3: asset_category FOR UPDATE
        Map<Long, AssetCategoryRecord> lockedCategories = assetCategoryRepository.lockByIdsAscendingForUpdate(
                connection, List.of(preAssetType.categoryId()));
        if (!lockedCategories.containsKey(preAssetType.categoryId())) {
            throw ApiException.notFound("Asset category not found.");
        }

        // 4. Level 4: asset_type FOR UPDATE + category drift & QUANTITY_TRACKED check
        Map<Long, AssetTypeRecord> lockedTypes = assetTypeRepository.lockByIdsAscendingForUpdate(
                connection, List.of(preSource.assetTypeId()));
        AssetTypeRecord lockedAssetType = lockedTypes.get(preSource.assetTypeId());
        if (lockedAssetType == null) {
            throw ApiException.notFound("Asset type not found.");
        }
        if (lockedAssetType.categoryId() != preAssetType.categoryId()) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Asset type category changed concurrently; retry transaction.",
                    Map.of("assetTypeId", lockedAssetType.assetTypeId())
            );
        }
        if (lockedAssetType.inventoryMode() != InventoryMode.QUANTITY_TRACKED) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Split-phase stock movements require a QUANTITY_TRACKED asset type.",
                    Map.of("assetTypeId", lockedAssetType.assetTypeId())
            );
        }

        // 5. Level 10: location ASC FOR UPDATE + destination ACTIVE check
        Set<Long> sortedLocationIds = new TreeSet<>();
        sortedLocationIds.add(preSource.locationId());
        sortedLocationIds.add(command.destinationLocationId());
        Map<Long, LocationRecord> lockedLocations = new LinkedHashMap<>();
        for (Long locationId : sortedLocationIds) {
            lockedLocations.put(locationId, locationRepository.lockByIdForUpdate(connection, locationId)
                    .orElseThrow(() -> ApiException.notFound("Physical location not found.")));
        }
        LocationRecord destinationLocation = lockedLocations.get(command.destinationLocationId());
        if (destinationLocation.status() != OrganizationStatus.ACTIVE) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Destination physical location is archived and cannot receive quantity stock.",
                    Map.of("locationId", destinationLocation.locationId())
            );
        }

        // 6. Level 11: department ASC FOR UPDATE + active destination department check
        Set<Long> sortedDepartmentIds = new TreeSet<>();
        if (preSource.responsibleDepartmentId() != null) {
            sortedDepartmentIds.add(preSource.responsibleDepartmentId());
        }
        if (command.destinationDepartmentId() != null) {
            sortedDepartmentIds.add(command.destinationDepartmentId());
        }
        Map<Long, DepartmentRecord> lockedDepartments = new LinkedHashMap<>();
        for (Long deptId : sortedDepartmentIds) {
            lockedDepartments.put(deptId, departmentRepository.lockByIdForUpdate(connection, deptId)
                    .orElseThrow(() -> ApiException.notFound("Department not found.")));
        }
        if (command.destinationDepartmentId() != null) {
            DepartmentRecord destDept = lockedDepartments.get(command.destinationDepartmentId());
            if (destDept.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Archived department cannot receive quantity stock.",
                        Map.of("departmentId", destDept.departmentId())
                );
            }
        }

        // 7. Level 12: quantity_stock_bucket ASC FOR UPDATE (or lock source + create missing destination)
        final QuantityStockBucketRecord sourceBucket;
        final QuantityStockBucketRecord destinationBucket;
        final boolean destinationCreated;
        if (preDestOpt.isPresent()) {
            long preDestId = preDestOpt.get().bucketId();
            Map<Long, QuantityStockBucketRecord> locked = quantityStockRepository.lockBucketsByIdsAscendingForUpdate(
                    connection, List.of(preSource.bucketId(), preDestId));
            sourceBucket = locked.get(preSource.bucketId());
            destinationBucket = locked.get(preDestId);
            destinationCreated = false;
        } else {
            sourceBucket = quantityStockRepository.lockBucketByIdForUpdate(connection, preSource.bucketId())
                    .orElseThrow(() -> ApiException.notFound("Source quantity stock bucket not found."));
            QuantityStockRepository.LockedBucketResult createdOrRaced = quantityStockRepository.lockOrCreateBucket(
                    connection,
                    lockedAssetType.assetTypeId(),
                    command.destinationLocationId(),
                    command.destinationDepartmentId(),
                    command.occurredAtUtc()
            );
            destinationBucket = createdOrRaced.bucket();
            destinationCreated = createdOrRaced.created();
        }
        if (sourceBucket == null) {
            throw ApiException.notFound("Source quantity stock bucket not found.");
        }
        if (destinationBucket == null) {
            throw ApiException.notFound("Destination quantity stock bucket not found.");
        }

        // Re-verify pre-read source location/department/type against locked row
        if (sourceBucket.locationId() != preSource.locationId()
                || !Objects.equals(sourceBucket.responsibleDepartmentId(), preSource.responsibleDepartmentId())
                || sourceBucket.assetTypeId() != preSource.assetTypeId()) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Source stock bucket identity changed concurrently; retry transaction.",
                    Map.of("sourceBucketId", sourceBucket.bucketId())
            );
        }

        LocationRecord sourceLocation = lockedLocations.get(sourceBucket.locationId());
        if (sourceLocation.status() != OrganizationStatus.ACTIVE
                && ((long) sourceBucket.onHandQuantity() - command.quantity() > 0
                || sourceBucket.reservedQuantity() > 0)) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Source physical location is archived and cannot retain active quantity stock.",
                    Map.of("locationId", sourceLocation.locationId(), "bucketId", sourceBucket.bucketId())
            );
        }

        if ((long) sourceBucket.onHandQuantity() - command.quantity() < sourceBucket.reservedQuantity()) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Insufficient unreserved stock balance for paired movement.",
                    Map.of(
                            "bucketId", sourceBucket.bucketId(),
                            "onHandQuantity", sourceBucket.onHandQuantity(),
                            "reservedQuantity", sourceBucket.reservedQuantity(),
                            "availableQuantity", sourceBucket.availableQuantity()
                    )
            );
        }

        quantityStockRepository.verifyProjectionMatchesLedger(connection, sourceBucket);
        quantityStockRepository.verifyProjectionMatchesLedger(connection, destinationBucket);

        return new PreparedPairedMovement(
                connection,
                lockedAssetType.categoryId(),
                lockedAssetType.assetTypeId(),
                sourceBucket,
                destinationBucket,
                destinationCreated,
                command.movementType(),
                command.quantity(),
                trimToNull(command.reasonCode()),
                trimToNull(command.reasonText()),
                command.actor(),
                command.occurredAtUtc()
        );
    }

    @Override
    public PairedMovementResult recordPreparedPairedMovement(
            Connection connection,
            PreparedPairedMovement prepared,
            Long bulkAllocationBatchId,
            String referenceEntityType,
            String referenceEntityId,
            String requestId
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(prepared, "prepared must not be null");
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        String trimmedRefId = trimToNull(referenceEntityId);
        if (trimmedRefId == null) {
            throw ApiException.validation(
                    "referenceEntityId is required to link paired stock movements.",
                    Map.of("field", "referenceEntityId")
            );
        }

        try {
            prepared.validateAndConsumeFor(connection);
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to verify transaction state for prepared paired movement.", ex);
        }

        int negativeDelta;
        try {
            negativeDelta = Math.negateExact(prepared.quantity());
        } catch (ArithmeticException ex) {
            throw ApiException.validation("quantity exceeds supported integer bounds.", Map.of("field", "quantity"));
        }

        // Level 15: append paired ledger rows & reconcile via SELECT ... FOR SHARE with ZERO lower locks
        StockLedgerEntryRecord sourceEntry = quantityStockRepository.applyLockedBucketMovement(
                connection,
                prepared.sourceBucket(),
                prepared.movementType(),
                negativeDelta,
                0,
                null,
                prepared.reasonCode(),
                prepared.reasonText(),
                null,
                bulkAllocationBatchId,
                trimToNull(referenceEntityType),
                trimmedRefId,
                prepared.actor().userId(),
                prepared.actor().institutionalPersonId(),
                requestId,
                prepared.occurredAtUtc()
        );

        StockLedgerEntryRecord destinationEntry = quantityStockRepository.applyLockedBucketMovement(
                connection,
                prepared.destinationBucket(),
                prepared.movementType(),
                prepared.quantity(),
                0,
                null,
                prepared.reasonCode(),
                prepared.reasonText(),
                null,
                bulkAllocationBatchId,
                trimToNull(referenceEntityType),
                trimmedRefId,
                prepared.actor().userId(),
                prepared.actor().institutionalPersonId(),
                requestId,
                prepared.occurredAtUtc()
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
