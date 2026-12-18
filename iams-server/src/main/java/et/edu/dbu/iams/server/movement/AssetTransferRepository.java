package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC repository for {@code asset_transfer} and append-only {@code asset_transfer_approval}.
 *
 * <p>Snapshot immutability is application-enforced: no generic {@code updateRow} method exists,
 * every update method targets a single whitelisted state transition guarded by {@code version = ?}
 * and required pre-state, and snapshot columns never appear in any {@code SET} clause. Zero
 * {@code DELETE} statements exist on either table.
 */
public class AssetTransferRepository {

    private static final String COLUMNS = """
            transfer_id, transfer_code, transfer_mode, original_transfer_mode, asset_id, status,
            source_department_id, destination_department_id, source_location_id, destination_location_id,
            source_custodian_user_id, destination_custodian_user_id, expected_return_date,
            return_location_id, return_condition, return_notes, conversion_status,
            conversion_requested_by_user_id, conversion_requested_by_person_id,
            conversion_requested_at_utc, conversion_reason, requested_by_user_id,
            requested_by_person_id, request_reason, requested_at_utc, approved_at_utc,
            dispatched_by_user_id, dispatched_at_utc, accepted_by_user_id, accepted_at_utc,
            returned_by_user_id, returned_at_utc, completed_by_user_id, completed_at_utc,
            closed_reason, version, updated_at_utc
            """;

    private static final String APPROVAL_COLUMNS = """
            approval_id, transfer_id, approval_phase, required_party, decision,
            decided_by_user_id, decided_by_person_id, decision_notes, request_id, decided_at_utc
            """;

    public AssetTransferRecord insertRequested(
            Connection connection,
            String transferCode,
            M05WorkflowEnums.TransferMode transferMode,
            long assetId,
            long sourceDepartmentId,
            long destinationDepartmentId,
            long sourceLocationId,
            long destinationLocationId,
            Long sourceCustodianUserId,
            Long destinationCustodianUserId,
            LocalDate expectedReturnDate,
            long requestedByUserId,
            String requestedByPersonId,
            String requestReason,
            Instant requestedAtUtc
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(transferCode, "transferCode must not be null");
        Objects.requireNonNull(transferMode, "transferMode must not be null");
        Objects.requireNonNull(requestedByPersonId, "requestedByPersonId must not be null");
        Objects.requireNonNull(requestReason, "requestReason must not be null");
        Objects.requireNonNull(requestedAtUtc, "requestedAtUtc must not be null");

        String sql = """
                INSERT INTO asset_transfer (
                    transfer_code, transfer_mode, original_transfer_mode, asset_id, status,
                    source_department_id, destination_department_id, source_location_id, destination_location_id,
                    source_custodian_user_id, destination_custodian_user_id, expected_return_date,
                    conversion_status, requested_by_user_id, requested_by_person_id,
                    request_reason, requested_at_utc, version, updated_at_utc
                ) VALUES (?, ?, ?, ?, 'REQUESTED', ?, ?, ?, ?, ?, ?, ?, 'NONE', ?, ?, ?, ?, 0, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, transferCode);
            stmt.setString(2, transferMode.name());
            stmt.setString(3, transferMode.name());
            stmt.setLong(4, assetId);
            stmt.setLong(5, sourceDepartmentId);
            stmt.setLong(6, destinationDepartmentId);
            stmt.setLong(7, sourceLocationId);
            stmt.setLong(8, destinationLocationId);
            MovementSqlSupport.setNullableLong(stmt, 9, sourceCustodianUserId);
            MovementSqlSupport.setNullableLong(stmt, 10, destinationCustodianUserId);
            if (expectedReturnDate == null) {
                stmt.setNull(11, Types.DATE);
            } else {
                stmt.setObject(11, expectedReturnDate);
            }
            stmt.setLong(12, requestedByUserId);
            stmt.setString(13, requestedByPersonId);
            stmt.setString(14, requestReason);
            JdbcSupport.setUtcTimestamp(stmt, 15, requestedAtUtc);
            JdbcSupport.setUtcTimestamp(stmt, 16, requestedAtUtc);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated transfer_id.", null);
                }
                return lockByIdForUpdate(connection, keys.getLong(1))
                        .orElseThrow(() -> new DatabaseException("Inserted transfer disappeared.", null));
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                String msg = ex.getMessage() != null ? ex.getMessage() : "";
                if (msg.contains("uk_asset_transfer_open_asset")) {
                    throw new ApiException(
                            409,
                            ApiErrorCodes.CONFLICT,
                            "Individual asset already has an open transfer workflow.",
                            Map.of("assetId", assetId)
                    );
                }
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Transfer code already exists: " + transferCode,
                        Map.of("transferCode", transferCode)
                );
            }
            throw MovementSqlSupport.translateException("Failed to insert asset transfer.", ex);
        }
    }

    public AssetTransferApprovalRecord insertApproval(
            Connection connection,
            long transferId,
            M05WorkflowEnums.TransferApprovalPhase approvalPhase,
            M05WorkflowEnums.TransferApprovalParty requiredParty,
            M05WorkflowEnums.ApprovalDecision decision,
            long decidedByUserId,
            String decidedByPersonId,
            String decisionNotes,
            String requestId,
            Instant decidedAtUtc
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(approvalPhase, "approvalPhase must not be null");
        Objects.requireNonNull(requiredParty, "requiredParty must not be null");
        Objects.requireNonNull(decision, "decision must not be null");
        Objects.requireNonNull(decidedByPersonId, "decidedByPersonId must not be null");
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(decidedAtUtc, "decidedAtUtc must not be null");

        String sql = """
                INSERT INTO asset_transfer_approval (
                    transfer_id, approval_phase, required_party, decision,
                    decided_by_user_id, decided_by_person_id, decision_notes, request_id, decided_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setLong(1, transferId);
            stmt.setString(2, approvalPhase.name());
            stmt.setString(3, requiredParty.name());
            stmt.setString(4, decision.name());
            stmt.setLong(5, decidedByUserId);
            stmt.setString(6, decidedByPersonId);
            MovementSqlSupport.setNullableString(stmt, 7, decisionNotes);
            stmt.setString(8, requestId);
            JdbcSupport.setUtcTimestamp(stmt, 9, decidedAtUtc);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DatabaseException("Failed to retrieve generated approval_id.", null);
                }
                return new AssetTransferApprovalRecord(
                        keys.getLong(1),
                        transferId,
                        approvalPhase,
                        requiredParty,
                        decision,
                        decidedByUserId,
                        decidedByPersonId,
                        decisionNotes,
                        requestId,
                        decidedAtUtc
                );
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                String msg = ex.getMessage() != null ? ex.getMessage() : "";
                if (msg.contains("uk_ata_phase_person")) {
                    throw ApiException.conflict(
                            "The same person cannot decide more than one approval party in this phase.");
                }
                throw ApiException.conflict(
                        "Approval decision already recorded for this transfer phase and party.");
            }
            throw MovementSqlSupport.translateException("Failed to insert transfer approval.", ex);
        }
    }

    public Optional<AssetTransferRecord> findById(Connection connection, long transferId) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = "SELECT " + COLUMNS + " FROM asset_transfer WHERE transfer_id = ?";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, transferId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapTransfer(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load asset transfer.", ex);
        }
    }

    public Optional<AssetTransferRecord> lockByIdForUpdate(Connection connection, long transferId) {
        Objects.requireNonNull(connection, "connection must not be null");
        String sql = "SELECT " + COLUMNS + " FROM asset_transfer WHERE transfer_id = ? FOR UPDATE";
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, transferId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapTransfer(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to lock asset transfer.", ex);
        }
    }

    public List<AssetTransferApprovalRecord> findApprovals(
            Connection connection,
            long transferId,
            M05WorkflowEnums.TransferApprovalPhase phase
    ) {
        return findApprovalsInternal(connection, transferId, phase, false);
    }

    /**
     * Current-read approval query using {@code FOR SHARE} after holding the parent {@code asset_transfer}
     * Level 14 lock. Permitted under {@code iams_runtime}'s append-only {@code SELECT, INSERT} grant
     * while bypassing stale InnoDB {@code REPEATABLE READ} snapshots.
     */
    public List<AssetTransferApprovalRecord> findApprovalsForShare(
            Connection connection,
            long transferId,
            M05WorkflowEnums.TransferApprovalPhase phase
    ) {
        return findApprovalsInternal(connection, transferId, phase, true);
    }

    private List<AssetTransferApprovalRecord> findApprovalsInternal(
            Connection connection,
            long transferId,
            M05WorkflowEnums.TransferApprovalPhase phase,
            boolean lockForShare
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(phase, "phase must not be null");
        String sql = "SELECT " + APPROVAL_COLUMNS
                + " FROM asset_transfer_approval WHERE transfer_id = ? AND approval_phase = ?"
                + " ORDER BY approval_id ASC"
                + (lockForShare ? " FOR SHARE" : "");
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, transferId);
            stmt.setString(2, phase.name());
            List<AssetTransferApprovalRecord> approvals = new ArrayList<>();
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    approvals.add(new AssetTransferApprovalRecord(
                            rs.getLong("approval_id"),
                            rs.getLong("transfer_id"),
                            M05WorkflowEnums.TransferApprovalPhase.valueOf(rs.getString("approval_phase")),
                            M05WorkflowEnums.TransferApprovalParty.valueOf(rs.getString("required_party")),
                            M05WorkflowEnums.ApprovalDecision.valueOf(rs.getString("decision")),
                            rs.getLong("decided_by_user_id"),
                            rs.getString("decided_by_person_id"),
                            rs.getString("decision_notes"),
                            rs.getString("request_id"),
                            JdbcSupport.getUtcInstant(rs, "decided_at_utc")
                    ));
                }
            }
            return Collections.unmodifiableList(approvals);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load transfer approvals.", ex);
        }
    }

    public List<AssetTransferRecord> listTransfers(
            Connection connection,
            InventoryCollectionScope scope,
            M05WorkflowEnums.TransferStatus statusFilter,
            M05WorkflowEnums.TransferMode modeFilter,
            Long sourceDepartmentId,
            Long destinationDepartmentId,
            LocalDate overdueAsOfInstitutionalDate,
            long offset,
            int limit
    ) {
        return listTransfers(
                connection, scope, null, statusFilter, modeFilter,
                sourceDepartmentId, destinationDepartmentId, overdueAsOfInstitutionalDate, offset, limit);
    }

    public List<AssetTransferRecord> listTransfers(
            Connection connection,
            InventoryCollectionScope scope,
            Long assetIdFilter,
            M05WorkflowEnums.TransferStatus statusFilter,
            M05WorkflowEnums.TransferMode modeFilter,
            Long sourceDepartmentId,
            Long destinationDepartmentId,
            LocalDate overdueAsOfInstitutionalDate,
            long offset,
            int limit
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(scope, "scope must not be null");

        StringBuilder sql = new StringBuilder("SELECT t.").append(COLUMNS.trim().replace(", ", ", t."))
                .append(" FROM asset_transfer t INNER JOIN individual_asset ia ON ia.asset_id = t.asset_id")
                .append(" INNER JOIN asset_type at ON at.asset_type_id = ia.asset_type_id WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (!scope.unrestrictedGlobal()) {
            List<String> scopeBranches = new ArrayList<>();
            if (!scope.allowedDepartmentIds().isEmpty()) {
                String placeholders = String.join(", ", Collections.nCopies(scope.allowedDepartmentIds().size(), "?"));
                scopeBranches.add("t.source_department_id IN (" + placeholders + ")");
                params.addAll(scope.allowedDepartmentIds());
                scopeBranches.add("t.destination_department_id IN (" + placeholders + ")");
                params.addAll(scope.allowedDepartmentIds());
            }
            if (!scope.allowedCategoryIds().isEmpty()) {
                String placeholders = String.join(", ", Collections.nCopies(scope.allowedCategoryIds().size(), "?"));
                scopeBranches.add("at.category_id IN (" + placeholders + ")");
                params.addAll(scope.allowedCategoryIds());
            }
            if (scope.assignedUserId() != null) {
                scopeBranches.add("(t.source_custodian_user_id = ? OR t.destination_custodian_user_id = ?)");
                params.add(scope.assignedUserId());
                params.add(scope.assignedUserId());
            }
            if (scopeBranches.isEmpty()) {
                return List.of();
            }
            sql.append(" AND (").append(String.join(" OR ", scopeBranches)).append(")");
        }
        if (assetIdFilter != null) {
            sql.append(" AND t.asset_id = ?");
            params.add(assetIdFilter);
        }
        if (statusFilter != null) {
            sql.append(" AND t.status = ?");
            params.add(statusFilter.name());
        }
        if (modeFilter != null) {
            sql.append(" AND t.transfer_mode = ?");
            params.add(modeFilter.name());
        }
        if (sourceDepartmentId != null) {
            sql.append(" AND t.source_department_id = ?");
            params.add(sourceDepartmentId);
        }
        if (destinationDepartmentId != null) {
            sql.append(" AND t.destination_department_id = ?");
            params.add(destinationDepartmentId);
        }
        if (overdueAsOfInstitutionalDate != null) {
            sql.append(" AND t.status = 'ACTIVE' AND t.transfer_mode = 'TEMPORARY'"
                    + " AND t.expected_return_date < ?");
            params.add(overdueAsOfInstitutionalDate);
        }
        sql.append(" ORDER BY t.requested_at_utc DESC, t.transfer_id DESC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            for (Object param : params) {
                stmt.setObject(idx++, param);
            }
            List<AssetTransferRecord> rows = new ArrayList<>();
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    rows.add(mapTransfer(rs));
                }
            }
            return Collections.unmodifiableList(rows);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to list asset transfers.", ex);
        }
    }

    // --- Strictly Whitelisted Workflow State Transitions (Snapshots Never Mutable) ---

    public AssetTransferRecord markApproved(
            Connection connection,
            long transferId,
            long expectedVersion,
            Instant approvedAtUtc
    ) {
        Objects.requireNonNull(approvedAtUtc, "approvedAtUtc must not be null");
        String sql = """
                UPDATE asset_transfer
                SET status = 'APPROVED',
                    approved_at_utc = ?,
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status = 'REQUESTED'
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            JdbcSupport.setUtcTimestamp(stmt, 1, approvedAtUtc);
            JdbcSupport.setUtcTimestamp(stmt, 2, approvedAtUtc);
            stmt.setLong(3, transferId);
            stmt.setLong(4, expectedVersion);
        });
    }

    public AssetTransferRecord markRejected(
            Connection connection,
            long transferId,
            long expectedVersion,
            String closedReason,
            Instant updatedAtUtc
    ) {
        Objects.requireNonNull(updatedAtUtc, "updatedAtUtc must not be null");
        String sql = """
                UPDATE asset_transfer
                SET status = 'REJECTED',
                    closed_reason = ?,
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status = 'REQUESTED'
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            MovementSqlSupport.setNullableString(stmt, 1, closedReason);
            JdbcSupport.setUtcTimestamp(stmt, 2, updatedAtUtc);
            stmt.setLong(3, transferId);
            stmt.setLong(4, expectedVersion);
        });
    }

    public AssetTransferRecord markCancelled(
            Connection connection,
            long transferId,
            long expectedVersion,
            String closedReason,
            Instant updatedAtUtc
    ) {
        Objects.requireNonNull(updatedAtUtc, "updatedAtUtc must not be null");
        String sql = """
                UPDATE asset_transfer
                SET status = 'CANCELLED',
                    closed_reason = ?,
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status IN ('REQUESTED', 'APPROVED')
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            MovementSqlSupport.setNullableString(stmt, 1, closedReason);
            JdbcSupport.setUtcTimestamp(stmt, 2, updatedAtUtc);
            stmt.setLong(3, transferId);
            stmt.setLong(4, expectedVersion);
        });
    }

    public AssetTransferRecord markDispatched(
            Connection connection,
            long transferId,
            long expectedVersion,
            long dispatchedByUserId,
            Instant dispatchedAtUtc
    ) {
        Objects.requireNonNull(dispatchedAtUtc, "dispatchedAtUtc must not be null");
        String sql = """
                UPDATE asset_transfer
                SET status = 'DISPATCHED',
                    dispatched_by_user_id = ?,
                    dispatched_at_utc = ?,
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status = 'APPROVED'
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            stmt.setLong(1, dispatchedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 2, dispatchedAtUtc);
            JdbcSupport.setUtcTimestamp(stmt, 3, dispatchedAtUtc);
            stmt.setLong(4, transferId);
            stmt.setLong(5, expectedVersion);
        });
    }

    public AssetTransferRecord markAcceptedPermanent(
            Connection connection,
            long transferId,
            long expectedVersion,
            long acceptedByUserId,
            Instant acceptedAtUtc
    ) {
        Objects.requireNonNull(acceptedAtUtc, "acceptedAtUtc must not be null");
        String sql = """
                UPDATE asset_transfer
                SET status = 'COMPLETED',
                    accepted_by_user_id = ?,
                    accepted_at_utc = ?,
                    completed_by_user_id = ?,
                    completed_at_utc = ?,
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status = 'DISPATCHED'
                  AND transfer_mode = 'PERMANENT'
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            stmt.setLong(1, acceptedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 2, acceptedAtUtc);
            stmt.setLong(3, acceptedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 4, acceptedAtUtc);
            JdbcSupport.setUtcTimestamp(stmt, 5, acceptedAtUtc);
            stmt.setLong(6, transferId);
            stmt.setLong(7, expectedVersion);
        });
    }

    public AssetTransferRecord markAcceptedTemporary(
            Connection connection,
            long transferId,
            long expectedVersion,
            long acceptedByUserId,
            Instant acceptedAtUtc
    ) {
        Objects.requireNonNull(acceptedAtUtc, "acceptedAtUtc must not be null");
        String sql = """
                UPDATE asset_transfer
                SET status = 'ACTIVE',
                    accepted_by_user_id = ?,
                    accepted_at_utc = ?,
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status = 'DISPATCHED'
                  AND transfer_mode = 'TEMPORARY'
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            stmt.setLong(1, acceptedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 2, acceptedAtUtc);
            JdbcSupport.setUtcTimestamp(stmt, 3, acceptedAtUtc);
            stmt.setLong(4, transferId);
            stmt.setLong(5, expectedVersion);
        });
    }

    public AssetTransferRecord markReturned(
            Connection connection,
            long transferId,
            long expectedVersion,
            long returnLocationId,
            AssetCondition returnCondition,
            String returnNotes,
            long returnedByUserId,
            Instant returnedAtUtc
    ) {
        Objects.requireNonNull(returnCondition, "returnCondition must not be null");
        Objects.requireNonNull(returnedAtUtc, "returnedAtUtc must not be null");
        String sql = """
                UPDATE asset_transfer
                SET status = 'RETURNED',
                    return_location_id = ?,
                    return_condition = ?,
                    return_notes = ?,
                    returned_by_user_id = ?,
                    returned_at_utc = ?,
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status = 'ACTIVE'
                  AND transfer_mode = 'TEMPORARY'
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            stmt.setLong(1, returnLocationId);
            stmt.setString(2, returnCondition.name());
            MovementSqlSupport.setNullableString(stmt, 3, returnNotes);
            stmt.setLong(4, returnedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 5, returnedAtUtc);
            JdbcSupport.setUtcTimestamp(stmt, 6, returnedAtUtc);
            stmt.setLong(7, transferId);
            stmt.setLong(8, expectedVersion);
        });
    }

    public AssetTransferRecord markCompletedReturn(
            Connection connection,
            long transferId,
            long expectedVersion,
            long completedByUserId,
            Instant completedAtUtc,
            String closedReason
    ) {
        Objects.requireNonNull(completedAtUtc, "completedAtUtc must not be null");
        String sql = """
                UPDATE asset_transfer
                SET status = 'COMPLETED',
                    completed_by_user_id = ?,
                    completed_at_utc = ?,
                    closed_reason = ?,
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status = 'RETURNED'
                  AND transfer_mode = 'TEMPORARY'
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            stmt.setLong(1, completedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 2, completedAtUtc);
            MovementSqlSupport.setNullableString(stmt, 3, closedReason);
            JdbcSupport.setUtcTimestamp(stmt, 4, completedAtUtc);
            stmt.setLong(5, transferId);
            stmt.setLong(6, expectedVersion);
        });
    }

    public AssetTransferRecord markConversionRequested(
            Connection connection,
            long transferId,
            long expectedVersion,
            long conversionRequestedByUserId,
            String conversionRequestedByPersonId,
            Instant conversionRequestedAtUtc,
            String conversionReason
    ) {
        Objects.requireNonNull(conversionRequestedByPersonId, "conversionRequestedByPersonId must not be null");
        Objects.requireNonNull(conversionRequestedAtUtc, "conversionRequestedAtUtc must not be null");
        String sql = """
                UPDATE asset_transfer
                SET conversion_status = 'PENDING',
                    conversion_requested_by_user_id = ?,
                    conversion_requested_by_person_id = ?,
                    conversion_requested_at_utc = ?,
                    conversion_reason = ?,
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status = 'ACTIVE'
                  AND transfer_mode = 'TEMPORARY'
                  AND conversion_status = 'NONE'
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            stmt.setLong(1, conversionRequestedByUserId);
            stmt.setString(2, conversionRequestedByPersonId);
            JdbcSupport.setUtcTimestamp(stmt, 3, conversionRequestedAtUtc);
            MovementSqlSupport.setNullableString(stmt, 4, conversionReason);
            JdbcSupport.setUtcTimestamp(stmt, 5, conversionRequestedAtUtc);
            stmt.setLong(6, transferId);
            stmt.setLong(7, expectedVersion);
        });
    }

    public AssetTransferRecord markConversionRejected(
            Connection connection,
            long transferId,
            long expectedVersion,
            Instant updatedAtUtc
    ) {
        Objects.requireNonNull(updatedAtUtc, "updatedAtUtc must not be null");
        String sql = """
                UPDATE asset_transfer
                SET conversion_status = 'REJECTED',
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status = 'ACTIVE'
                  AND conversion_status = 'PENDING'
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            JdbcSupport.setUtcTimestamp(stmt, 1, updatedAtUtc);
            stmt.setLong(2, transferId);
            stmt.setLong(3, expectedVersion);
        });
    }

    public AssetTransferRecord markConvertedPermanent(
            Connection connection,
            long transferId,
            long expectedVersion,
            long completedByUserId,
            Instant completedAtUtc
    ) {
        Objects.requireNonNull(completedAtUtc, "completedAtUtc must not be null");
        // Strictly preserves immutable original_transfer_mode = 'TEMPORARY' and expected_return_date
        String sql = """
                UPDATE asset_transfer
                SET transfer_mode = 'PERMANENT',
                    conversion_status = 'APPROVED',
                    status = 'COMPLETED',
                    completed_by_user_id = ?,
                    completed_at_utc = ?,
                    version = version + 1,
                    updated_at_utc = ?
                WHERE transfer_id = ?
                  AND status = 'ACTIVE'
                  AND transfer_mode = 'TEMPORARY'
                  AND conversion_status = 'PENDING'
                  AND version = ?
                """;
        return executeTransition(connection, transferId, sql, stmt -> {
            stmt.setLong(1, completedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 2, completedAtUtc);
            JdbcSupport.setUtcTimestamp(stmt, 3, completedAtUtc);
            stmt.setLong(4, transferId);
            stmt.setLong(5, expectedVersion);
        });
    }

    private AssetTransferRecord executeTransition(
            Connection connection,
            long transferId,
            String sql,
            StatementBinder binder
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            binder.bind(stmt);
            int rows = stmt.executeUpdate();
            if (rows != 1) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Asset transfer state or version changed concurrently; retry transaction.",
                        Map.of("transferId", transferId)
                );
            }
            return lockByIdForUpdate(connection, transferId)
                    .orElseThrow(() -> new DatabaseException("Updated asset transfer disappeared.", null));
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to transition asset transfer state.", ex);
        }
    }

    private static AssetTransferRecord mapTransfer(ResultSet rs) throws SQLException {
        String returnCondRaw = rs.getString("return_condition");
        java.sql.Date sqlExpectedReturnDate = rs.getDate("expected_return_date");
        return new AssetTransferRecord(
                rs.getLong("transfer_id"),
                rs.getString("transfer_code"),
                M05WorkflowEnums.TransferMode.valueOf(rs.getString("transfer_mode")),
                M05WorkflowEnums.TransferMode.valueOf(rs.getString("original_transfer_mode")),
                rs.getLong("asset_id"),
                M05WorkflowEnums.TransferStatus.valueOf(rs.getString("status")),
                rs.getLong("source_department_id"),
                rs.getLong("destination_department_id"),
                rs.getLong("source_location_id"),
                rs.getLong("destination_location_id"),
                rs.getObject("source_custodian_user_id", Long.class),
                rs.getObject("destination_custodian_user_id", Long.class),
                sqlExpectedReturnDate != null ? sqlExpectedReturnDate.toLocalDate() : null,
                rs.getObject("return_location_id", Long.class),
                returnCondRaw == null ? null : AssetCondition.valueOf(returnCondRaw),
                rs.getString("return_notes"),
                M05WorkflowEnums.ConversionStatus.valueOf(rs.getString("conversion_status")),
                rs.getObject("conversion_requested_by_user_id", Long.class),
                rs.getString("conversion_requested_by_person_id"),
                JdbcSupport.getUtcInstant(rs, "conversion_requested_at_utc"),
                rs.getString("conversion_reason"),
                rs.getLong("requested_by_user_id"),
                rs.getString("requested_by_person_id"),
                rs.getString("request_reason"),
                JdbcSupport.getUtcInstant(rs, "requested_at_utc"),
                JdbcSupport.getUtcInstant(rs, "approved_at_utc"),
                rs.getObject("dispatched_by_user_id", Long.class),
                JdbcSupport.getUtcInstant(rs, "dispatched_at_utc"),
                rs.getObject("accepted_by_user_id", Long.class),
                JdbcSupport.getUtcInstant(rs, "accepted_at_utc"),
                rs.getObject("returned_by_user_id", Long.class),
                JdbcSupport.getUtcInstant(rs, "returned_at_utc"),
                rs.getObject("completed_by_user_id", Long.class),
                JdbcSupport.getUtcInstant(rs, "completed_at_utc"),
                rs.getString("closed_reason"),
                rs.getLong("version"),
                JdbcSupport.getUtcInstant(rs, "updated_at_utc")
        );
    }

    @FunctionalInterface
    private interface StatementBinder {
        void bind(PreparedStatement stmt) throws SQLException;
    }
}
