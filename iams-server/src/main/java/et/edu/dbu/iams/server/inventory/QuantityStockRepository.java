package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.QuantityStockBucketListResponse;
import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockLedgerListResponse;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.error.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Exclusive writer of {@code quantity_stock_bucket.on_hand_quantity} / {@code reserved_quantity}
 * and append-only {@code quantity_stock_ledger}.
 *
 * <p>All balance updates execute under {@code bucket_id FOR UPDATE}, perform {@link Math#addExact}
 * overflow checks, verify projection-to-ledger-sum consistency (failing closed on mismatch),
 * and insert corresponding append-only ledger rows atomically.
 */
public class QuantityStockRepository {

    private static final Logger log = LoggerFactory.getLogger(QuantityStockRepository.class);

    private static final String BUCKET_COLUMNS = """
            bucket_id, asset_type_id, location_id, responsible_department_id, department_scope_key,
            on_hand_quantity, reserved_quantity, verification_state, last_verified_at_utc,
            created_at_utc, updated_at_utc
            """;

    private static final String BUCKET_DTO_FROM_JOINS = """
            FROM quantity_stock_bucket qsb
            JOIN asset_type at ON at.asset_type_id = qsb.asset_type_id
            JOIN asset_category ac ON ac.category_id = at.category_id
            JOIN location loc ON loc.location_id = qsb.location_id
            LEFT JOIN department dept ON dept.department_id = qsb.responsible_department_id
            """;

    private static final String BUCKET_DTO_SELECT = """
            SELECT qsb.bucket_id,
                   qsb.asset_type_id,
                   at.type_name AS asset_type_name,
                   at.category_id,
                   ac.category_name,
                   qsb.location_id,
                   loc.location_name,
                   qsb.responsible_department_id,
                   dept.department_name AS responsible_department_name,
                   qsb.on_hand_quantity,
                   qsb.reserved_quantity,
                   qsb.verification_state,
                   qsb.last_verified_at_utc,
                   qsb.created_at_utc,
                   qsb.updated_at_utc
            """ + BUCKET_DTO_FROM_JOINS;

    private static final String LEDGER_COLUMNS = """
            ledger_entry_id, bucket_id, movement_type, quantity_delta, reserved_delta,
            acquisition_line_id, reason_code, reason_text, discrepancy_reference_id,
            bulk_allocation_batch_id, reference_entity_type, reference_entity_id,
            acted_by_user_id, acted_by_person_id, request_id, occurred_at_utc
            """;

    public LockedBucketResult lockOrCreateBucket(
            Connection connection,
            long assetTypeId,
            long locationId,
            Long responsibleDepartmentId,
            Instant now
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(now, "now must not be null");

        long scopeKey = responsibleDepartmentId != null ? responsibleDepartmentId : 0L;
        Optional<QuantityStockBucketRecord> existing = lockBucketByIdentityForUpdate(
                connection, assetTypeId, locationId, scopeKey);
        if (existing.isPresent()) {
            return new LockedBucketResult(existing.get(), false);
        }

        String insertSql = """
                INSERT INTO quantity_stock_bucket (
                    asset_type_id, location_id, responsible_department_id,
                    on_hand_quantity, reserved_quantity, verification_state,
                    last_verified_at_utc, created_at_utc, updated_at_utc
                ) VALUES (?, ?, ?, 0, 0, 'PENDING', NULL, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setLong(1, assetTypeId);
            stmt.setLong(2, locationId);
            setNullableLong(stmt, 3, responsibleDepartmentId);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            JdbcSupport.setUtcTimestamp(stmt, 5, now);
            stmt.executeUpdate();
            QuantityStockBucketRecord created = lockBucketByIdentityForUpdate(
                    connection, assetTypeId, locationId, scopeKey)
                    .orElseThrow(() -> new DatabaseException("Created stock bucket disappeared.", null));
            return new LockedBucketResult(created, true);
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                QuantityStockBucketRecord raced = lockBucketByIdentityForUpdate(
                        connection, assetTypeId, locationId, scopeKey)
                        .orElseThrow(() -> new DatabaseException("Raced stock bucket could not be locked.", ex));
                return new LockedBucketResult(raced, false);
            }
            throw InventorySqlSupport.translateException("Failed to create quantity stock bucket.", ex);
        }
    }

    /**
     * Non-locking lookup of a quantity stock bucket by its natural identity key, used as a pre-read hint
     * before acquiring {@code location ASC -> department ASC -> bucket ASC} locks.
     */
    public Optional<QuantityStockBucketRecord> findBucketByIdentity(
            Connection connection,
            long assetTypeId,
            long locationId,
            Long responsibleDepartmentId
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        long scopeKey = responsibleDepartmentId != null ? responsibleDepartmentId : 0L;
        String sql = "SELECT " + BUCKET_COLUMNS
                + " FROM quantity_stock_bucket WHERE asset_type_id = ? AND location_id = ? AND department_scope_key = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, assetTypeId);
            stmt.setLong(2, locationId);
            stmt.setLong(3, scopeKey);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapBucketRecord(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to load quantity stock bucket by identity.", ex);
        }
    }

    /**
     * Non-locking lookup of a quantity stock bucket by ID, used strictly as a pre-read hint to
     * determine affected {@code location_id}s before acquiring locks in global hierarchy order
     * ({@code location ASC -> quantity_stock_bucket ASC}). Callers MUST re-verify {@code locationId}
     * after locking both location and bucket.
     */
    public Optional<QuantityStockBucketRecord> findBucketRecordById(Connection connection, long bucketId) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = "SELECT " + BUCKET_COLUMNS + " FROM quantity_stock_bucket WHERE bucket_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, bucketId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapBucketRecord(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to load quantity stock bucket.", ex);
        }
    }

    /**
     * Non-locking batch lookup of quantity stock buckets by ID, used strictly as a pre-read hint to
     * determine affected {@code location_id}s before acquiring {@code location ASC -> bucket ASC} locks.
     */
    public Map<Long, QuantityStockBucketRecord> findBucketRecordsByIds(
            Connection connection,
            List<Long> bucketIds
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (bucketIds == null || bucketIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> sortedUnique = new LinkedHashSet<>(bucketIds.stream().sorted().toList());
        String placeholders = sortedUnique.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = "SELECT " + BUCKET_COLUMNS + " FROM quantity_stock_bucket WHERE bucket_id IN ("
                + placeholders + ") ORDER BY bucket_id ASC";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sortedUnique) {
                stmt.setLong(idx++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                Map<Long, QuantityStockBucketRecord> found = new LinkedHashMap<>();
                while (rs.next()) {
                    QuantityStockBucketRecord record = mapBucketRecord(rs);
                    found.put(record.bucketId(), record);
                }
                return Collections.unmodifiableMap(found);
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to load quantity stock buckets.", ex);
        }
    }

    public Optional<QuantityStockBucketRecord> lockBucketByIdForUpdate(Connection connection, long bucketId) {
        String sql = "SELECT " + BUCKET_COLUMNS + " FROM quantity_stock_bucket WHERE bucket_id = ? FOR UPDATE";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, bucketId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapBucketRecord(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to lock quantity stock bucket.", ex);
        }
    }

    public Map<Long, QuantityStockBucketRecord> lockBucketsByIdsAscendingForUpdate(
            Connection connection,
            List<Long> bucketIds
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (bucketIds == null || bucketIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> sortedUnique = new LinkedHashSet<>(bucketIds.stream().sorted().toList());
        String placeholders = sortedUnique.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = "SELECT " + BUCKET_COLUMNS + " FROM quantity_stock_bucket WHERE bucket_id IN ("
                + placeholders + ") ORDER BY bucket_id ASC FOR UPDATE";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sortedUnique) {
                stmt.setLong(idx++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                Map<Long, QuantityStockBucketRecord> locked = new LinkedHashMap<>();
                while (rs.next()) {
                    QuantityStockBucketRecord record = mapBucketRecord(rs);
                    locked.put(record.bucketId(), record);
                }
                return Collections.unmodifiableMap(locked);
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to lock quantity stock buckets.", ex);
        }
    }

    /**
     * Verifies {@code bucket.onHandQuantity} and {@code bucket.reservedQuantity} match the exact
     * {@code BIGINT} ledger sums before applying an update, failing closed without silent auto-repair.
     *
     * <p>Uses {@code SELECT ... FOR SHARE} ordered by {@code ledger_entry_id ASC} (an InnoDB locking
     * current read permitted under {@code iams_runtime}'s least-privilege {@code SELECT, INSERT}
     * grant on append-only {@code quantity_stock_ledger}) rather than an ordinary non-locking
     * {@code SUM(...)} aggregate so that even if the transaction established an earlier
     * {@code REPEATABLE READ} consistent-read snapshot before acquiring the bucket lock, every
     * committed ledger row for the bucket is observed accurately without false projection-mismatch
     * conflicts. Because {@code quantity_stock_bucket} is already locked exclusively prior to this
     * call, concurrent movements on the same bucket remain serialized in canonical
     * {@code bucket -> ledger} order.
     */
    public void verifyProjectionMatchesLedger(Connection connection, QuantityStockBucketRecord lockedBucket) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(lockedBucket, "lockedBucket must not be null");
        verifyProjectionMatchesLedgerExpected(
                connection,
                lockedBucket.bucketId(),
                lockedBucket.onHandQuantity(),
                lockedBucket.reservedQuantity()
        );
    }

    private void verifyProjectionMatchesLedgerExpected(
            Connection connection,
            long bucketId,
            int expectedOnHand,
            int expectedReserved
    ) {
        String sql = """
                SELECT quantity_delta, reserved_delta
                FROM quantity_stock_ledger
                WHERE bucket_id = ?
                ORDER BY ledger_entry_id ASC
                FOR SHARE
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, bucketId);
            long ledgerOnHand = 0L;
            long ledgerReserved = 0L;
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    ledgerOnHand = Math.addExact(ledgerOnHand, rs.getLong("quantity_delta"));
                    ledgerReserved = Math.addExact(ledgerReserved, rs.getLong("reserved_delta"));
                }
            }
            if (ledgerOnHand != expectedOnHand || ledgerReserved != expectedReserved) {
                log.error(
                        "Quantity stock projection mismatch on bucketId={}: expected(onHand={}, reserved={}) vs ledger(sumQty={}, sumRes={})",
                        bucketId,
                        expectedOnHand,
                        expectedReserved,
                        ledgerOnHand,
                        ledgerReserved
                );
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Quantity stock projection integrity check failed; manual administrator reconciliation is required.",
                        Map.of("bucketId", bucketId)
                );
            }
        } catch (ArithmeticException ex) {
            throw new DatabaseException(
                    "Stock ledger sum overflowed BIGINT bounds for bucket " + bucketId, ex);
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to verify quantity stock projection integrity.", ex);
        }
    }

    /**
     * Exclusively applies a validated projection delta to a locked {@code quantity_stock_bucket}
     * and appends the corresponding row into {@code quantity_stock_ledger} atomically.
     *
     * <p>Appends the new ledger row first and immediately performs the {@code FOR SHARE} current-read
     * sum check against {@code (newOnHand, newReserved)} before updating the bucket row so that no
     * ledger {@code INSERT} ever executes while holding a {@code FOR SHARE} gap lock, eliminating
     * cross-bucket InnoDB tail/supremum gap-lock deadlocks while still rolling back atomically on any
     * projection drift.
     */
    public StockLedgerEntryRecord applyLockedBucketMovement(
            Connection connection,
            QuantityStockBucketRecord lockedBucket,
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
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(lockedBucket, "lockedBucket must not be null");
        Objects.requireNonNull(movementType, "movementType must not be null");
        Objects.requireNonNull(occurredAtUtc, "occurredAtUtc must not be null");

        final int newOnHand;
        final int newReserved;
        try {
            newOnHand = Math.addExact(lockedBucket.onHandQuantity(), quantityDelta);
            newReserved = Math.addExact(lockedBucket.reservedQuantity(), reservedDelta);
        } catch (ArithmeticException ex) {
            throw ApiException.validation(
                    "Stock quantity delta exceeds supported integer bounds.",
                    Map.of("bucketId", lockedBucket.bucketId())
            );
        }

        if (newOnHand < 0) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Insufficient on-hand stock balance for movement.",
                    Map.of(
                            "bucketId", lockedBucket.bucketId(),
                            "onHandQuantity", lockedBucket.onHandQuantity(),
                            "requestedDelta", quantityDelta
                    )
            );
        }
        if (newReserved < 0 || newReserved > newOnHand) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Stock movement violates unreserved balance invariant (0 <= reserved <= onHand).",
                    Map.of(
                            "bucketId", lockedBucket.bucketId(),
                            "onHandQuantity", lockedBucket.onHandQuantity(),
                            "reservedQuantity", lockedBucket.reservedQuantity(),
                            "availableQuantity", lockedBucket.availableQuantity()
                    )
            );
        }

        String insertLedgerSql = """
                INSERT INTO quantity_stock_ledger (
                    bucket_id, movement_type, quantity_delta, reserved_delta,
                    acquisition_line_id, reason_code, reason_text, discrepancy_reference_id,
                    bulk_allocation_batch_id, reference_entity_type, reference_entity_id,
                    acted_by_user_id, acted_by_person_id, request_id, occurred_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        final StockLedgerEntryRecord insertedEntry;
        try (PreparedStatement insertStmt = connection.prepareStatement(insertLedgerSql, Statement.RETURN_GENERATED_KEYS)) {
            insertStmt.setLong(1, lockedBucket.bucketId());
            insertStmt.setString(2, movementType.name());
            insertStmt.setInt(3, quantityDelta);
            insertStmt.setInt(4, reservedDelta);
            setNullableLong(insertStmt, 5, acquisitionLineId);
            setNullableString(insertStmt, 6, reasonCode);
            setNullableString(insertStmt, 7, reasonText);
            setNullableLong(insertStmt, 8, discrepancyReferenceId);
            setNullableLong(insertStmt, 9, bulkAllocationBatchId);
            setNullableString(insertStmt, 10, referenceEntityType);
            setNullableString(insertStmt, 11, referenceEntityId);
            insertStmt.setLong(12, actedByUserId);
            insertStmt.setString(13, actedByPersonId);
            insertStmt.setString(14, requestId);
            JdbcSupport.setUtcTimestamp(insertStmt, 15, occurredAtUtc);
            insertStmt.executeUpdate();
            try (ResultSet keys = insertStmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated ledger_entry_id.", null);
                }
                long ledgerEntryId = keys.getLong(1);
                insertedEntry = new StockLedgerEntryRecord(
                        ledgerEntryId,
                        lockedBucket.bucketId(),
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
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to append quantity stock ledger entry.", ex);
        }

        verifyProjectionMatchesLedgerExpected(connection, lockedBucket.bucketId(), newOnHand, newReserved);

        String updateSql = """
                UPDATE quantity_stock_bucket
                SET on_hand_quantity = ?,
                    reserved_quantity = ?,
                    updated_at_utc = ?
                WHERE bucket_id = ?
                """;
        try (PreparedStatement updateStmt = connection.prepareStatement(updateSql)) {
            updateStmt.setInt(1, newOnHand);
            updateStmt.setInt(2, newReserved);
            JdbcSupport.setUtcTimestamp(updateStmt, 3, occurredAtUtc);
            updateStmt.setLong(4, lockedBucket.bucketId());
            int rows = updateStmt.executeUpdate();
            if (rows != 1) {
                throw new DatabaseException("Expected 1 bucket row updated for bucketId=" + lockedBucket.bucketId(), null);
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to update quantity stock bucket balance.", ex);
        }

        return insertedEntry;
    }

    public Optional<QuantityStockBucketDto> findBucketDtoById(Connection connection, long bucketId) {
        String sql = BUCKET_DTO_SELECT + " WHERE qsb.bucket_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, bucketId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapBucketDto(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to load quantity stock bucket.", ex);
        }
    }

    public QuantityStockBucketListResponse searchBucketDtos(
            Connection connection,
            InventoryCollectionScope scope,
            BucketSearchCriteria criteria,
            int page,
            int size
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(criteria, "criteria must not be null");

        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE ");
        where.append(scope.appendSqlPredicate(
                "qsb.responsible_department_id",
                "at.category_id",
                null,
                params
        ));

        if (criteria.centralPoolOnly()) {
            where.append(" AND qsb.responsible_department_id IS NULL");
        } else if (criteria.departmentId() != null) {
            where.append(" AND qsb.responsible_department_id = ?");
            params.add(criteria.departmentId());
        }
        if (criteria.categoryId() != null) {
            where.append(" AND at.category_id = ?");
            params.add(criteria.categoryId());
        }
        if (criteria.assetTypeId() != null) {
            where.append(" AND qsb.asset_type_id = ?");
            params.add(criteria.assetTypeId());
        }
        if (criteria.locationId() != null) {
            where.append(" AND qsb.location_id = ?");
            params.add(criteria.locationId());
        }
        if (criteria.verificationState() != null) {
            where.append(" AND qsb.verification_state = ?");
            params.add(criteria.verificationState().name());
        }
        if (criteria.nonZeroOnly()) {
            where.append(" AND qsb.on_hand_quantity > 0");
        }

        long totalElements = executeCount(connection, "SELECT COUNT(*) " + BUCKET_DTO_FROM_JOINS + where, params);
        int totalPages = totalElements == 0 ? 0 : (int) ((totalElements + size - 1) / size);
        long offset = (long) page * (long) size;

        String querySql = BUCKET_DTO_SELECT + where + " ORDER BY qsb.bucket_id ASC LIMIT ? OFFSET ?";
        List<QuantityStockBucketDto> buckets = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(querySql)) {
            int idx = bindParams(stmt, params);
            stmt.setInt(idx++, size);
            stmt.setLong(idx, offset);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    buckets.add(mapBucketDto(rs));
                }
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to search quantity stock buckets.", ex);
        }
        return new QuantityStockBucketListResponse(buckets, page, size, totalElements, totalPages);
    }

    public StockLedgerListResponse findLedgerByBucketId(
            Connection connection,
            QuantityStockBucketDto bucket,
            StockMovementType movementTypeFilter,
            boolean sortAscending,
            int page,
            int size
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(bucket, "bucket must not be null");

        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE bucket_id = ?");
        params.add(bucket.bucketId());
        if (movementTypeFilter != null) {
            where.append(" AND movement_type = ?");
            params.add(movementTypeFilter.name());
        }

        long totalElements = executeCount(
                connection,
                "SELECT COUNT(*) FROM quantity_stock_ledger" + where,
                params
        );
        int totalPages = totalElements == 0 ? 0 : (int) ((totalElements + size - 1) / size);
        long offset = (long) page * (long) size;
        String orderBy = sortAscending
                ? " ORDER BY occurred_at_utc ASC, ledger_entry_id ASC"
                : " ORDER BY occurred_at_utc DESC, ledger_entry_id DESC";

        String sql = "SELECT " + LEDGER_COLUMNS + " FROM quantity_stock_ledger" + where + orderBy + " LIMIT ? OFFSET ?";
        List<StockLedgerEntryDto> entries = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = bindParams(stmt, params);
            stmt.setInt(idx++, size);
            stmt.setLong(idx, offset);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    entries.add(mapLedgerRecord(rs).toDto());
                }
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to load quantity stock ledger.", ex);
        }
        return new StockLedgerListResponse(bucket, entries, page, size, totalElements, totalPages);
    }

    private Optional<QuantityStockBucketRecord> lockBucketByIdentityForUpdate(
            Connection connection,
            long assetTypeId,
            long locationId,
            long departmentScopeKey
    ) {
        String sql = "SELECT " + BUCKET_COLUMNS + """
                 FROM quantity_stock_bucket
                WHERE asset_type_id = ?
                  AND location_id = ?
                  AND department_scope_key = ?
                FOR UPDATE
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, assetTypeId);
            stmt.setLong(2, locationId);
            stmt.setLong(3, departmentScopeKey);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapBucketRecord(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to lock quantity stock bucket by identity.", ex);
        }
    }

    private static long executeCount(Connection connection, String sql, List<Object> params) {
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            bindParams(stmt, params);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (SQLException ex) {
            throw InventorySqlSupport.translateException("Failed to count quantity stock rows.", ex);
        }
    }

    private static int bindParams(PreparedStatement stmt, List<Object> params) throws SQLException {
        int idx = 1;
        for (Object param : params) {
            stmt.setObject(idx++, param);
        }
        return idx;
    }

    private static void setNullableString(PreparedStatement stmt, int idx, String value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.VARCHAR);
        } else {
            stmt.setString(idx, value);
        }
    }

    private static void setNullableLong(PreparedStatement stmt, int idx, Long value) throws SQLException {
        if (value == null) {
            stmt.setNull(idx, Types.BIGINT);
        } else {
            stmt.setLong(idx, value);
        }
    }

    private static QuantityStockBucketRecord mapBucketRecord(ResultSet rs) throws SQLException {
        return new QuantityStockBucketRecord(
                rs.getLong("bucket_id"),
                rs.getLong("asset_type_id"),
                rs.getLong("location_id"),
                rs.getObject("responsible_department_id", Long.class),
                rs.getLong("department_scope_key"),
                rs.getInt("on_hand_quantity"),
                rs.getInt("reserved_quantity"),
                VerificationState.valueOf(rs.getString("verification_state")),
                JdbcSupport.getUtcInstant(rs, "last_verified_at_utc"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }

    private static QuantityStockBucketDto mapBucketDto(ResultSet rs) throws SQLException {
        int onHand = rs.getInt("on_hand_quantity");
        int reserved = rs.getInt("reserved_quantity");
        return new QuantityStockBucketDto(
                rs.getLong("bucket_id"),
                rs.getLong("asset_type_id"),
                rs.getString("asset_type_name"),
                rs.getLong("category_id"),
                rs.getString("category_name"),
                rs.getLong("location_id"),
                rs.getString("location_name"),
                rs.getObject("responsible_department_id", Long.class),
                rs.getString("responsible_department_name"),
                onHand,
                reserved,
                onHand - reserved,
                VerificationState.valueOf(rs.getString("verification_state")),
                JdbcSupport.getUtcInstant(rs, "last_verified_at_utc"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }

    private static StockLedgerEntryRecord mapLedgerRecord(ResultSet rs) throws SQLException {
        return new StockLedgerEntryRecord(
                rs.getLong("ledger_entry_id"),
                rs.getLong("bucket_id"),
                StockMovementType.valueOf(rs.getString("movement_type")),
                rs.getInt("quantity_delta"),
                rs.getInt("reserved_delta"),
                rs.getObject("acquisition_line_id", Long.class),
                rs.getString("reason_code"),
                rs.getString("reason_text"),
                rs.getObject("discrepancy_reference_id", Long.class),
                rs.getObject("bulk_allocation_batch_id", Long.class),
                rs.getString("reference_entity_type"),
                rs.getString("reference_entity_id"),
                rs.getLong("acted_by_user_id"),
                rs.getString("acted_by_person_id"),
                rs.getString("request_id"),
                JdbcSupport.getUtcInstant(rs, "occurred_at_utc")
        );
    }

    public record LockedBucketResult(QuantityStockBucketRecord bucket, boolean created) {
    }

    public record BucketSearchCriteria(
            Long departmentId,
            Long categoryId,
            Long assetTypeId,
            Long locationId,
            boolean centralPoolOnly,
            VerificationState verificationState,
            boolean nonZeroOnly
    ) {
    }
}
