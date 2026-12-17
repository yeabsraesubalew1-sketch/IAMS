package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Strictly append-only JDBC repository for {@code movement_and_custody_history}.
 * Exposes zero {@code UPDATE} or {@code DELETE} statements.
 */
public class MovementHistoryRepository {

    private static final String COLUMNS = """
            history_id, event_type, asset_id, bulk_allocation_batch_id, transfer_id,
            from_department_id, to_department_id, from_location_id, to_location_id,
            from_custodian_user_id, to_custodian_user_id, from_allocation_state,
            to_allocation_state, asset_condition_at_event, reason, acted_by_user_id,
            acted_by_person_id, request_id, occurred_at_utc
            """;

    public MovementHistoryRecord insert(
            Connection connection,
            M05WorkflowEnums.InventoryMovementEventType eventType,
            long assetId,
            Long bulkAllocationBatchId,
            Long transferId,
            Long fromDepartmentId,
            Long toDepartmentId,
            long fromLocationId,
            long toLocationId,
            Long fromCustodianUserId,
            Long toCustodianUserId,
            AllocationState fromAllocationState,
            AllocationState toAllocationState,
            AssetCondition assetConditionAtEvent,
            String reason,
            long actedByUserId,
            String actedByPersonId,
            String requestId,
            Instant occurredAtUtc
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(eventType, "eventType must not be null");
        Objects.requireNonNull(fromAllocationState, "fromAllocationState must not be null");
        Objects.requireNonNull(toAllocationState, "toAllocationState must not be null");
        Objects.requireNonNull(assetConditionAtEvent, "assetConditionAtEvent must not be null");
        Objects.requireNonNull(actedByPersonId, "actedByPersonId must not be null");
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(occurredAtUtc, "occurredAtUtc must not be null");

        String sql = """
                INSERT INTO movement_and_custody_history (
                    event_type, asset_id, bulk_allocation_batch_id, transfer_id,
                    from_department_id, to_department_id, from_location_id, to_location_id,
                    from_custodian_user_id, to_custodian_user_id, from_allocation_state,
                    to_allocation_state, asset_condition_at_event, reason, acted_by_user_id,
                    acted_by_person_id, request_id, occurred_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, eventType.name());
            stmt.setLong(2, assetId);
            MovementSqlSupport.setNullableLong(stmt, 3, bulkAllocationBatchId);
            MovementSqlSupport.setNullableLong(stmt, 4, transferId);
            MovementSqlSupport.setNullableLong(stmt, 5, fromDepartmentId);
            MovementSqlSupport.setNullableLong(stmt, 6, toDepartmentId);
            stmt.setLong(7, fromLocationId);
            stmt.setLong(8, toLocationId);
            MovementSqlSupport.setNullableLong(stmt, 9, fromCustodianUserId);
            MovementSqlSupport.setNullableLong(stmt, 10, toCustodianUserId);
            stmt.setString(11, fromAllocationState.name());
            stmt.setString(12, toAllocationState.name());
            stmt.setString(13, assetConditionAtEvent.name());
            MovementSqlSupport.setNullableString(stmt, 14, reason);
            stmt.setLong(15, actedByUserId);
            stmt.setString(16, actedByPersonId);
            stmt.setString(17, requestId);
            JdbcSupport.setUtcTimestamp(stmt, 18, occurredAtUtc);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated history_id.", null);
                }
                return new MovementHistoryRecord(
                        keys.getLong(1),
                        eventType,
                        assetId,
                        bulkAllocationBatchId,
                        transferId,
                        fromDepartmentId,
                        toDepartmentId,
                        fromLocationId,
                        toLocationId,
                        fromCustodianUserId,
                        toCustodianUserId,
                        fromAllocationState,
                        toAllocationState,
                        assetConditionAtEvent,
                        reason,
                        actedByUserId,
                        actedByPersonId,
                        requestId,
                        occurredAtUtc
                );
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to insert movement history record.", ex);
        }
    }

    public List<MovementHistoryRecord> listByAssetId(
            Connection connection,
            long assetId,
            long offset,
            int limit
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = "SELECT " + COLUMNS
                + " FROM movement_and_custody_history WHERE asset_id = ?"
                + " ORDER BY occurred_at_utc DESC, history_id DESC LIMIT ? OFFSET ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, assetId);
            stmt.setInt(2, limit);
            stmt.setLong(3, offset);
            return readRows(stmt);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load movement history for asset.", ex);
        }
    }

    public List<MovementHistoryRecord> searchHistory(
            Connection connection,
            InventoryCollectionScope scope,
            Long assetId,
            M05WorkflowEnums.InventoryMovementEventType eventType,
            Long custodianUserId,
            long offset,
            int limit
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(scope, "scope must not be null");

        StringBuilder sql = new StringBuilder("""
                SELECT m.history_id, m.event_type, m.asset_id, m.bulk_allocation_batch_id, m.transfer_id,
                       m.from_department_id, m.to_department_id, m.from_location_id, m.to_location_id,
                       m.from_custodian_user_id, m.to_custodian_user_id, m.from_allocation_state,
                       m.to_allocation_state, m.asset_condition_at_event, m.reason, m.acted_by_user_id,
                       m.acted_by_person_id, m.request_id, m.occurred_at_utc
                FROM movement_and_custody_history m
                INNER JOIN individual_asset ia ON ia.asset_id = m.asset_id
                INNER JOIN asset_type at ON at.asset_type_id = ia.asset_type_id
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        if (!scope.unrestrictedGlobal()) {
            sql.append(" AND ");
            sql.append(scope.appendSqlPredicate(
                    "ia.responsible_department_id",
                    "at.category_id",
                    "ia.individual_custodian_user_id",
                    params
            ));
        }
        if (assetId != null) {
            sql.append(" AND m.asset_id = ?");
            params.add(assetId);
        }
        if (eventType != null) {
            sql.append(" AND m.event_type = ?");
            params.add(eventType.name());
        }
        if (custodianUserId != null) {
            sql.append(" AND (m.from_custodian_user_id = ? OR m.to_custodian_user_id = ?)");
            params.add(custodianUserId);
            params.add(custodianUserId);
        }
        sql.append(" ORDER BY m.occurred_at_utc DESC, m.history_id DESC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            for (Object param : params) {
                stmt.setObject(idx++, param);
            }
            return readRows(stmt);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to search movement history.", ex);
        }
    }

    private static List<MovementHistoryRecord> readRows(PreparedStatement stmt) throws SQLException {
        List<MovementHistoryRecord> rows = new ArrayList<>();
        try (ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                rows.add(new MovementHistoryRecord(
                        rs.getLong("history_id"),
                        M05WorkflowEnums.InventoryMovementEventType.valueOf(rs.getString("event_type")),
                        rs.getLong("asset_id"),
                        rs.getObject("bulk_allocation_batch_id", Long.class),
                        rs.getObject("transfer_id", Long.class),
                        rs.getObject("from_department_id", Long.class),
                        rs.getObject("to_department_id", Long.class),
                        rs.getLong("from_location_id"),
                        rs.getLong("to_location_id"),
                        rs.getObject("from_custodian_user_id", Long.class),
                        rs.getObject("to_custodian_user_id", Long.class),
                        AllocationState.valueOf(rs.getString("from_allocation_state")),
                        AllocationState.valueOf(rs.getString("to_allocation_state")),
                        AssetCondition.valueOf(rs.getString("asset_condition_at_event")),
                        rs.getString("reason"),
                        rs.getLong("acted_by_user_id"),
                        rs.getString("acted_by_person_id"),
                        rs.getString("request_id"),
                        JdbcSupport.getUtcInstant(rs, "occurred_at_utc")
                ));
            }
        }
        return Collections.unmodifiableList(rows);
    }
}
