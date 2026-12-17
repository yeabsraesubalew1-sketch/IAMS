package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Strictly insert-only JDBC repository for {@code bulk_allocation_batch} and
 * {@code bulk_allocation_batch_item}. Exposes zero {@code UPDATE} or {@code DELETE} statements.
 */
public class BulkAllocationRepository {

    private static final String BATCH_COLUMNS = """
            batch_id, batch_code, batch_kind, target_department_id, target_location_id,
            target_custodian_user_id, item_count, total_quantity, status, reason,
            acted_by_user_id, acted_by_person_id, request_id, created_at_utc
            """;

    private static final String ITEM_COLUMNS = """
            batch_item_id, batch_id, item_order, asset_id, source_location_id,
            target_location_id, assigned_custodian_user_id
            """;

    public BulkAllocationRecord insertBatch(
            Connection connection,
            String batchCode,
            M05WorkflowEnums.BulkBatchKind batchKind,
            long targetDepartmentId,
            long targetLocationId,
            Long targetCustodianUserId,
            int itemCount,
            int totalQuantity,
            String reason,
            long actedByUserId,
            String actedByPersonId,
            String requestId,
            Instant createdAtUtc
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(batchCode, "batchCode must not be null");
        Objects.requireNonNull(batchKind, "batchKind must not be null");
        Objects.requireNonNull(actedByPersonId, "actedByPersonId must not be null");
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(createdAtUtc, "createdAtUtc must not be null");

        String sql = """
                INSERT INTO bulk_allocation_batch (
                    batch_code, batch_kind, target_department_id, target_location_id,
                    target_custodian_user_id, item_count, total_quantity, status, reason,
                    acted_by_user_id, acted_by_person_id, request_id, created_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'COMPLETED', ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, batchCode);
            stmt.setString(2, batchKind.name());
            stmt.setLong(3, targetDepartmentId);
            stmt.setLong(4, targetLocationId);
            MovementSqlSupport.setNullableLong(stmt, 5, targetCustodianUserId);
            stmt.setInt(6, itemCount);
            stmt.setInt(7, totalQuantity);
            MovementSqlSupport.setNullableString(stmt, 8, reason);
            stmt.setLong(9, actedByUserId);
            stmt.setString(10, actedByPersonId);
            stmt.setString(11, requestId);
            JdbcSupport.setUtcTimestamp(stmt, 12, createdAtUtc);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated batch_id.", null);
                }
                return new BulkAllocationRecord(
                        keys.getLong(1),
                        batchCode,
                        batchKind,
                        targetDepartmentId,
                        targetLocationId,
                        targetCustodianUserId,
                        itemCount,
                        totalQuantity,
                        "COMPLETED",
                        reason,
                        actedByUserId,
                        actedByPersonId,
                        requestId,
                        createdAtUtc
                );
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Bulk allocation batch code already exists: " + batchCode,
                        Map.of("batchCode", batchCode)
                );
            }
            throw MovementSqlSupport.translateException("Failed to insert bulk allocation batch.", ex);
        }
    }

    public List<BulkAllocationItemRecord> insertItems(
            Connection connection,
            long batchId,
            List<NewBatchItem> items
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(items, "items must not be null");
        if (items.isEmpty()) {
            return List.of();
        }
        String sql = """
                INSERT INTO bulk_allocation_batch_item (
                    batch_id, item_order, asset_id, source_location_id,
                    target_location_id, assigned_custodian_user_id
                ) VALUES (?, ?, ?, ?, ?, ?)
                """;
        List<BulkAllocationItemRecord> created = new ArrayList<>(items.size());
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            for (NewBatchItem item : items) {
                stmt.setLong(1, batchId);
                stmt.setInt(2, item.itemOrder());
                stmt.setLong(3, item.assetId());
                stmt.setLong(4, item.sourceLocationId());
                stmt.setLong(5, item.targetLocationId());
                MovementSqlSupport.setNullableLong(stmt, 6, item.assignedCustodianUserId());
                stmt.executeUpdate();
                try (ResultSet keys = stmt.getGeneratedKeys()) {
                    if (!keys.next()) {
                        throw new DatabaseException("Failed to retrieve generated batch_item_id.", null);
                    }
                    created.add(new BulkAllocationItemRecord(
                            keys.getLong(1),
                            batchId,
                            item.itemOrder(),
                            item.assetId(),
                            item.sourceLocationId(),
                            item.targetLocationId(),
                            item.assignedCustodianUserId()
                    ));
                }
            }
            return Collections.unmodifiableList(created);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to insert bulk allocation batch items.", ex);
        }
    }

    public Optional<BulkAllocationRecord> findBatchById(Connection connection, long batchId) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = "SELECT " + BATCH_COLUMNS + " FROM bulk_allocation_batch WHERE batch_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, batchId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapBatch(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load bulk allocation batch.", ex);
        }
    }

    public List<BulkAllocationItemRecord> findItemsByBatchId(Connection connection, long batchId) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = "SELECT " + ITEM_COLUMNS
                + " FROM bulk_allocation_batch_item WHERE batch_id = ? ORDER BY item_order ASC";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, batchId);
            List<BulkAllocationItemRecord> items = new ArrayList<>();
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    items.add(new BulkAllocationItemRecord(
                            rs.getLong("batch_item_id"),
                            rs.getLong("batch_id"),
                            rs.getInt("item_order"),
                            rs.getLong("asset_id"),
                            rs.getLong("source_location_id"),
                            rs.getLong("target_location_id"),
                            rs.getObject("assigned_custodian_user_id", Long.class)
                    ));
                }
            }
            return Collections.unmodifiableList(items);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load bulk allocation batch items.", ex);
        }
    }

    public List<BulkAllocationRecord> listBatches(
            Connection connection,
            InventoryCollectionScope scope,
            Long targetDepartmentId,
            M05WorkflowEnums.BulkBatchKind batchKind,
            long offset,
            int limit
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(scope, "scope must not be null");

        StringBuilder sql = new StringBuilder("SELECT b.").append(BATCH_COLUMNS.trim().replace(", ", ", b."))
                .append(" FROM bulk_allocation_batch b WHERE 1=1");
        List<Object> params = new ArrayList<>();

        if (!scope.unrestrictedGlobal()) {
            if (!scope.allowedDepartmentIds().isEmpty()) {
                String placeholders = String.join(", ", Collections.nCopies(scope.allowedDepartmentIds().size(), "?"));
                sql.append(" AND b.target_department_id IN (").append(placeholders).append(")");
                params.addAll(scope.allowedDepartmentIds());
            } else if (scope.assignedUserId() != null) {
                sql.append(" AND (b.target_custodian_user_id = ? OR EXISTS (SELECT 1 FROM bulk_allocation_batch_item bi "
                        + "WHERE bi.batch_id = b.batch_id AND bi.assigned_custodian_user_id = ?))");
                params.add(scope.assignedUserId());
                params.add(scope.assignedUserId());
            } else {
                return List.of();
            }
        }
        if (targetDepartmentId != null) {
            sql.append(" AND b.target_department_id = ?");
            params.add(targetDepartmentId);
        }
        if (batchKind != null) {
            sql.append(" AND b.batch_kind = ?");
            params.add(batchKind.name());
        }
        sql.append(" ORDER BY b.created_at_utc DESC, b.batch_id DESC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            for (Object param : params) {
                stmt.setObject(idx++, param);
            }
            List<BulkAllocationRecord> rows = new ArrayList<>();
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    rows.add(mapBatch(rs));
                }
            }
            return Collections.unmodifiableList(rows);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to list bulk allocation batches.", ex);
        }
    }

    private static BulkAllocationRecord mapBatch(ResultSet rs) throws SQLException {
        return new BulkAllocationRecord(
                rs.getLong("batch_id"),
                rs.getString("batch_code"),
                M05WorkflowEnums.BulkBatchKind.valueOf(rs.getString("batch_kind")),
                rs.getLong("target_department_id"),
                rs.getLong("target_location_id"),
                rs.getObject("target_custodian_user_id", Long.class),
                rs.getInt("item_count"),
                rs.getInt("total_quantity"),
                rs.getString("status"),
                rs.getString("reason"),
                rs.getLong("acted_by_user_id"),
                rs.getString("acted_by_person_id"),
                rs.getString("request_id"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc")
        );
    }

    public record NewBatchItem(
            int itemOrder,
            long assetId,
            long sourceLocationId,
            long targetLocationId,
            Long assignedCustodianUserId
    ) {
    }
}
