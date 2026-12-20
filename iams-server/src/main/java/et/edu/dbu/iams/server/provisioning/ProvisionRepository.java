package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.HistoricalCostEstimateDto;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.ProposedTypeStatus;
import et.edu.dbu.iams.contracts.ProvisionApprovalHistoryDto;
import et.edu.dbu.iams.contracts.ProvisionApprovalState;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentChannel;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentDto;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentState;
import et.edu.dbu.iams.contracts.ProvisionLineKind;
import et.edu.dbu.iams.contracts.ProvisionRequestLineDto;
import et.edu.dbu.iams.contracts.ProvisionRequestSummaryDto;
import et.edu.dbu.iams.contracts.ProvisionReservationDetailDto;
import et.edu.dbu.iams.contracts.ProvisionReservationItemState;
import et.edu.dbu.iams.contracts.ProvisionReservationKind;
import et.edu.dbu.iams.contracts.ProvisionReservationState;
import et.edu.dbu.iams.contracts.ProvisionReservationSummaryDto;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Parameterized JDBC repository for all M06-owned tables ({@code provision_request},
 * {@code provision_request_line}, {@code provision_approval_history}, {@code provision_reservation},
 * {@code provision_reservation_item}, {@code provision_reservation_extension}, {@code provision_fulfillment}).
 * Zero {@code DELETE} statements.
 */
public class ProvisionRepository {

    public record RequestRow(
            long requestId,
            String requestCode,
            long primaryDepartmentId,
            Long linkedParentRequestId,
            Long copiedFromRequestId,
            String title,
            String justification,
            ProvisionApprovalState approvalState,
            ProvisionFulfillmentState fulfillmentState,
            int approvalCycle,
            long requesterUserId,
            String requesterPersonId,
            Long stage1ApproverUserId,
            String stage1ApproverPersonId,
            Instant stage1DecidedAtUtc,
            Long stage2ApproverUserId,
            String stage2ApproverPersonId,
            Instant stage2DecidedAtUtc,
            String clarificationReason,
            String rejectionReason,
            String cancellationReason,
            Integer priorityRank,
            String priorityJustification,
            Long prioritizedByUserId,
            Instant prioritizedAtUtc,
            Instant submittedAtUtc,
            Long cancelledByUserId,
            Instant cancelledAtUtc,
            long version,
            Instant createdAtUtc,
            Instant updatedAtUtc
    ) {
    }

    public record LineRow(
            long provisionRequestLineId,
            long requestId,
            int lineNumber,
            boolean removed,
            ProvisionLineKind lineKind,
            Long assetTypeId,
            Long proposedCategoryId,
            String proposedTypeName,
            String proposedManufacturer,
            String proposedModel,
            InventoryMode proposedInventoryMode,
            String proposedSpecifications,
            ProposedTypeStatus proposedTypeStatus,
            Long proposalResolvedByUserId,
            Instant proposalResolvedAtUtc,
            String proposalResolutionNotes,
            int requestedQuantity,
            int approvedQuantity,
            int reservedQuantity,
            int fulfilledQuantity,
            int cancelledQuantity,
            int remainingQuantity,
            ProvisionFulfillmentState lineFulfillmentState,
            String lineNotes,
            Instant createdAtUtc,
            Instant updatedAtUtc
    ) {
    }

    public record ReservationRow(
            long reservationId,
            String reservationCode,
            long requestId,
            long provisionRequestLineId,
            ProvisionReservationKind reservationKind,
            Long sourceBucketId,
            int reservedQuantity,
            int fulfilledQuantity,
            int releasedQuantity,
            ProvisionReservationState state,
            int policyDurationDays,
            int maxExtensionsSnapshot,
            int maxExtensionDaysSnapshot,
            int extensionCount,
            Instant expiresAtUtc,
            long reservedByUserId,
            Instant reservedAtUtc,
            Instant closedAtUtc,
            String closeReason,
            long version,
            Instant updatedAtUtc
    ) {
        public int unfulfilledReservedQuantity() {
            return reservedQuantity - fulfilledQuantity - releasedQuantity;
        }
    }

    public record ReservationItemRow(
            long reservationItemId,
            long reservationId,
            long assetId,
            ProvisionReservationItemState itemState,
            Instant updatedAtUtc
    ) {
    }

    public Optional<RequestRow> findRequestById(Connection conn, long requestId) {
        return queryRequest(conn, "SELECT * FROM provision_request WHERE request_id = ?", requestId);
    }

    public Optional<RequestRow> lockRequestById(Connection conn, long requestId, boolean forShare) {
        String sql = "SELECT * FROM provision_request WHERE request_id = ?" + (forShare ? " FOR SHARE" : " FOR UPDATE");
        return queryRequest(conn, sql, requestId);
    }

    public Map<Long, RequestRow> lockRequestsAscending(Connection conn, Collection<Long> requestIds, boolean forShare) {
        if (requestIds == null || requestIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> sorted = new TreeSet<>(requestIds);
        String ph = placeholders(sorted.size());
        String sql = "SELECT * FROM provision_request WHERE request_id IN (" + ph + ") ORDER BY request_id ASC"
                + (forShare ? " FOR SHARE" : " FOR UPDATE");
        Map<Long, RequestRow> map = new LinkedHashMap<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            int i = 1;
            for (Long id : sorted) {
                stmt.setLong(i++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    RequestRow r = mapRequest(rs);
                    map.put(r.requestId(), r);
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock provision requests.", ex);
        }
        return map;
    }

    public Optional<LineRow> findLineById(Connection conn, long lineId) {
        return queryLine(conn, "SELECT * FROM provision_request_line WHERE provision_request_line_id = ?", lineId);
    }

    public List<LineRow> findActiveLinesByRequest(Connection conn, long requestId, boolean forUpdate) {
        String sql = "SELECT * FROM provision_request_line WHERE request_id = ? AND is_removed = 0 "
                + "ORDER BY provision_request_line_id ASC" + (forUpdate ? " FOR UPDATE" : "");
        List<LineRow> list = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, requestId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    list.add(mapLine(rs));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load provision request lines.", ex);
        }
        return list;
    }

    public Map<Long, LineRow> lockLinesAscending(Connection conn, Collection<Long> lineIds, boolean forShare) {
        if (lineIds == null || lineIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> sorted = new TreeSet<>(lineIds);
        String ph = placeholders(sorted.size());
        String sql = "SELECT * FROM provision_request_line WHERE provision_request_line_id IN (" + ph + ") "
                + "ORDER BY provision_request_line_id ASC" + (forShare ? " FOR SHARE" : " FOR UPDATE");
        Map<Long, LineRow> map = new LinkedHashMap<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            int i = 1;
            for (Long id : sorted) {
                stmt.setLong(i++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    LineRow r = mapLine(rs);
                    map.put(r.provisionRequestLineId(), r);
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock provision request lines.", ex);
        }
        return map;
    }

    public long insertRequest(
            Connection conn,
            String requestCode,
            long primaryDepartmentId,
            Long linkedParentRequestId,
            Long copiedFromRequestId,
            String title,
            String justification,
            long requesterUserId,
            String requesterPersonId,
            Instant now
    ) {
        String sql = """
                INSERT INTO provision_request (
                    request_code, primary_department_id, linked_parent_request_id, copied_from_request_id,
                    title, justification, approval_state, fulfillment_state, approval_cycle,
                    requester_user_id, requester_person_id, version, created_at_utc, updated_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, 'DRAFT', 'NOT_STARTED', 1, ?, ?, 0, ?, ?)
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, requestCode);
            stmt.setLong(2, primaryDepartmentId);
            setNullableLong(stmt, 3, linkedParentRequestId);
            setNullableLong(stmt, 4, copiedFromRequestId);
            stmt.setString(5, title);
            stmt.setString(6, justification);
            stmt.setLong(7, requesterUserId);
            stmt.setString(8, requesterPersonId);
            JdbcSupport.setUtcTimestamp(stmt, 9, now);
            JdbcSupport.setUtcTimestamp(stmt, 10, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException ex) {
            throw translateSql("Failed to create provision request.", ex);
        }
    }

    public long insertLine(
            Connection conn,
            long requestId,
            int lineNumber,
            ProvisionLineKind lineKind,
            Long assetTypeId,
            Long proposedCategoryId,
            String proposedTypeName,
            String proposedManufacturer,
            String proposedModel,
            InventoryMode proposedInventoryMode,
            String proposedSpecifications,
            ProposedTypeStatus proposedTypeStatus,
            int requestedQuantity,
            String lineNotes,
            Instant now
    ) {
        String sql = """
                INSERT INTO provision_request_line (
                    request_id, line_number, is_removed, line_kind, asset_type_id,
                    proposed_category_id, proposed_type_name, proposed_manufacturer, proposed_model,
                    proposed_inventory_mode, proposed_specifications, proposed_type_status,
                    requested_quantity, approved_quantity, reserved_quantity, fulfilled_quantity,
                    cancelled_quantity, line_fulfillment_state, line_notes, created_at_utc, updated_at_utc
                ) VALUES (?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 0, 0, 'NOT_STARTED', ?, ?, ?)
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setLong(1, requestId);
            stmt.setInt(2, lineNumber);
            stmt.setString(3, lineKind.name());
            setNullableLong(stmt, 4, assetTypeId);
            setNullableLong(stmt, 5, proposedCategoryId);
            setNullableString(stmt, 6, proposedTypeName);
            setNullableString(stmt, 7, proposedManufacturer);
            setNullableString(stmt, 8, proposedModel);
            setNullableString(stmt, 9, proposedInventoryMode != null ? proposedInventoryMode.name() : null);
            setNullableString(stmt, 10, proposedSpecifications);
            stmt.setString(11, proposedTypeStatus.name());
            stmt.setInt(12, requestedQuantity);
            setNullableString(stmt, 13, lineNotes);
            JdbcSupport.setUtcTimestamp(stmt, 14, now);
            JdbcSupport.setUtcTimestamp(stmt, 15, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException ex) {
            throw translateSql("Failed to create provision request line.", ex);
        }
    }

    public void updateDraftHeader(
            Connection conn,
            long requestId,
            long expectedVersion,
            String title,
            String justification,
            Long linkedParentRequestId,
            Instant now
    ) {
        String sql = """
                UPDATE provision_request
                SET title = ?, justification = ?, linked_parent_request_id = ?,
                    version = version + 1, updated_at_utc = ?
                WHERE request_id = ? AND version = ?
                  AND approval_state IN ('DRAFT', 'NEEDS_CLARIFICATION')
                """;
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            stmt.setString(1, title);
            stmt.setString(2, justification);
            setNullableLong(stmt, 3, linkedParentRequestId);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            stmt.setLong(5, requestId);
            stmt.setLong(6, expectedVersion);
        }, "Provision request is no longer editable or version is stale.");
    }

    public void softRemoveLine(Connection conn, long lineId, Instant now) {
        try (PreparedStatement stmt = conn.prepareStatement(
                "UPDATE provision_request_line SET is_removed = 1, updated_at_utc = ? WHERE provision_request_line_id = ?")) {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            stmt.setLong(2, lineId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw translateSql("Failed to remove draft line.", ex);
        }
    }

    public void updateDraftLine(
            Connection conn,
            long lineId,
            ProvisionLineKind lineKind,
            Long assetTypeId,
            Long proposedCategoryId,
            String proposedTypeName,
            String proposedManufacturer,
            String proposedModel,
            InventoryMode proposedInventoryMode,
            String proposedSpecifications,
            ProposedTypeStatus proposedTypeStatus,
            int requestedQuantity,
            String lineNotes,
            Instant now
    ) {
        String sql = """
                UPDATE provision_request_line
                SET line_kind = ?, asset_type_id = ?, proposed_category_id = ?,
                    proposed_type_name = ?, proposed_manufacturer = ?, proposed_model = ?,
                    proposed_inventory_mode = ?, proposed_specifications = ?, proposed_type_status = ?,
                    proposal_resolved_by_user_id = NULL, proposal_resolved_at_utc = NULL,
                    proposal_resolution_notes = NULL, requested_quantity = ?, line_notes = ?,
                    updated_at_utc = ?
                WHERE provision_request_line_id = ?
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, lineKind.name());
            setNullableLong(stmt, 2, assetTypeId);
            setNullableLong(stmt, 3, proposedCategoryId);
            setNullableString(stmt, 4, proposedTypeName);
            setNullableString(stmt, 5, proposedManufacturer);
            setNullableString(stmt, 6, proposedModel);
            setNullableString(stmt, 7, proposedInventoryMode != null ? proposedInventoryMode.name() : null);
            setNullableString(stmt, 8, proposedSpecifications);
            stmt.setString(9, proposedTypeStatus.name());
            stmt.setInt(10, requestedQuantity);
            setNullableString(stmt, 11, lineNotes);
            JdbcSupport.setUtcTimestamp(stmt, 12, now);
            stmt.setLong(13, lineId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw translateSql("Failed to update draft line.", ex);
        }
    }

    public void transitionSubmit(Connection conn, long requestId, long expectedVersion, Instant now) {
        String sql = """
                UPDATE provision_request
                SET approval_state = 'DEPARTMENT_REVIEW', submitted_at_utc = ?,
                    clarification_reason = NULL, version = version + 1, updated_at_utc = ?
                WHERE request_id = ? AND version = ? AND approval_state = 'DRAFT'
                """;
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, requestId);
            stmt.setLong(4, expectedVersion);
        }, "Provision request cannot be submitted in its current state or version.");
    }

    public void transitionResubmit(Connection conn, long requestId, long expectedVersion, Instant now) {
        String sql = """
                UPDATE provision_request
                SET approval_state = 'DEPARTMENT_REVIEW', approval_cycle = approval_cycle + 1,
                    stage1_approver_user_id = NULL, stage1_approver_person_id = NULL, stage1_decided_at_utc = NULL,
                    stage2_approver_user_id = NULL, stage2_approver_person_id = NULL, stage2_decided_at_utc = NULL,
                    clarification_reason = NULL, submitted_at_utc = ?, version = version + 1, updated_at_utc = ?
                WHERE request_id = ? AND version = ? AND approval_state = 'NEEDS_CLARIFICATION'
                """;
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, requestId);
            stmt.setLong(4, expectedVersion);
        }, "Provision request cannot be resubmitted in its current state or version.");
    }

    public void resetClarifiedProposalLines(Connection conn, long requestId, Instant now) {
        String sql = """
                UPDATE provision_request_line
                SET proposed_type_status = 'PENDING_REVIEW', proposal_resolved_by_user_id = NULL,
                    proposal_resolved_at_utc = NULL, proposal_resolution_notes = NULL, updated_at_utc = ?
                WHERE request_id = ? AND is_removed = 0 AND line_kind = 'PROPOSED_TYPE'
                  AND proposed_type_status = 'RETURNED_FOR_CLARIFICATION'
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            stmt.setLong(2, requestId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw translateSql("Failed to reset proposed type lines on resubmit.", ex);
        }
    }

    public void applyStage1Decision(
            Connection conn,
            long requestId,
            long expectedVersion,
            ProvisionApprovalState toState,
            long actorUserId,
            String actorPersonId,
            String reason,
            Instant now
    ) {
        String sql = """
                UPDATE provision_request
                SET approval_state = ?,
                    stage1_approver_user_id = ?, stage1_approver_person_id = ?, stage1_decided_at_utc = ?,
                    clarification_reason = ?, rejection_reason = ?,
                    version = version + 1, updated_at_utc = ?
                WHERE request_id = ? AND version = ? AND approval_state = 'DEPARTMENT_REVIEW'
                """;
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            stmt.setString(1, toState.name());
            stmt.setLong(2, actorUserId);
            stmt.setString(3, actorPersonId);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            setNullableString(stmt, 5, toState == ProvisionApprovalState.NEEDS_CLARIFICATION ? reason : null);
            setNullableString(stmt, 6, toState == ProvisionApprovalState.REJECTED ? reason : null);
            JdbcSupport.setUtcTimestamp(stmt, 7, now);
            stmt.setLong(8, requestId);
            stmt.setLong(9, expectedVersion);
        }, "Stage 1 decision rejected due to state change or stale version.");
    }

    public void applyStage2Decision(
            Connection conn,
            long requestId,
            long expectedVersion,
            ProvisionApprovalState toState,
            long actorUserId,
            String actorPersonId,
            String reason,
            Instant now
    ) {
        String sql = """
                UPDATE provision_request
                SET approval_state = ?,
                    stage2_approver_user_id = ?, stage2_approver_person_id = ?, stage2_decided_at_utc = ?,
                    clarification_reason = ?, rejection_reason = ?,
                    version = version + 1, updated_at_utc = ?
                WHERE request_id = ? AND version = ? AND approval_state = 'ASSET_REVIEW'
                """;
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            stmt.setString(1, toState.name());
            stmt.setLong(2, actorUserId);
            stmt.setString(3, actorPersonId);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            setNullableString(stmt, 5, toState == ProvisionApprovalState.NEEDS_CLARIFICATION ? reason : null);
            setNullableString(stmt, 6, toState == ProvisionApprovalState.REJECTED ? reason : null);
            JdbcSupport.setUtcTimestamp(stmt, 7, now);
            stmt.setLong(8, requestId);
            stmt.setLong(9, expectedVersion);
        }, "Stage 2 decision rejected due to state change or stale version.");
    }

    public void returnRequestForClarificationFromProposal(
            Connection conn,
            long requestId,
            long expectedVersion,
            String reason,
            Instant now
    ) {
        String sql = """
                UPDATE provision_request
                SET approval_state = 'NEEDS_CLARIFICATION', clarification_reason = ?,
                    version = version + 1, updated_at_utc = ?
                WHERE request_id = ? AND version = ? AND approval_state = 'ASSET_REVIEW'
                """;
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            stmt.setString(1, reason);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, requestId);
            stmt.setLong(4, expectedVersion);
        }, "Request state changed concurrently during proposal resolution.");
    }

    public void bumpRequestVersion(Connection conn, long requestId, long expectedVersion, Instant now) {
        String sql = "UPDATE provision_request SET version = version + 1, updated_at_utc = ? "
                + "WHERE request_id = ? AND version = ?";
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            stmt.setLong(2, requestId);
            stmt.setLong(3, expectedVersion);
        }, "Provision request was modified concurrently.");
    }

    public void setPriority(
            Connection conn,
            long requestId,
            long expectedVersion,
            int priorityRank,
            String justification,
            long actorUserId,
            Instant now
    ) {
        String sql = """
                UPDATE provision_request
                SET priority_rank = ?, priority_justification = ?, prioritized_by_user_id = ?,
                    prioritized_at_utc = ?, version = version + 1, updated_at_utc = ?
                WHERE request_id = ? AND version = ?
                  AND approval_state IN ('ASSET_REVIEW', 'APPROVED', 'PARTIALLY_APPROVED')
                """;
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            stmt.setInt(1, priorityRank);
            stmt.setString(2, justification);
            stmt.setLong(3, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            JdbcSupport.setUtcTimestamp(stmt, 5, now);
            stmt.setLong(6, requestId);
            stmt.setLong(7, expectedVersion);
        }, "Priority can only be set on Stage-1-approved or approved requests with current version.");
    }

    public void cancelPreApproval(
            Connection conn,
            long requestId,
            long expectedVersion,
            String reason,
            long actorUserId,
            Instant now
    ) {
        String sql = """
                UPDATE provision_request
                SET approval_state = 'CANCELLED', cancellation_reason = ?,
                    cancelled_by_user_id = ?, cancelled_at_utc = ?,
                    version = version + 1, updated_at_utc = ?
                WHERE request_id = ? AND version = ?
                  AND approval_state IN ('DRAFT', 'SUBMITTED', 'DEPARTMENT_REVIEW', 'ASSET_REVIEW', 'NEEDS_CLARIFICATION')
                """;
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            setNullableString(stmt, 1, reason);
            stmt.setLong(2, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 3, now);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            stmt.setLong(5, requestId);
            stmt.setLong(6, expectedVersion);
        }, "Pre-approval cancel rejected due to state change or stale version.");
    }

    public void updateLineProposalResolution(
            Connection conn,
            long lineId,
            ProposedTypeStatus status,
            Long resolvedAssetTypeId,
            long actorUserId,
            String notes,
            Instant now
    ) {
        String sql = """
                UPDATE provision_request_line
                SET proposed_type_status = ?, asset_type_id = ?,
                    proposal_resolved_by_user_id = ?, proposal_resolved_at_utc = ?,
                    proposal_resolution_notes = ?, updated_at_utc = ?
                WHERE provision_request_line_id = ?
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, status.name());
            setNullableLong(stmt, 2, resolvedAssetTypeId);
            stmt.setLong(3, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            setNullableString(stmt, 5, notes);
            JdbcSupport.setUtcTimestamp(stmt, 6, now);
            stmt.setLong(7, lineId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw translateSql("Failed to update proposal resolution.", ex);
        }
    }

    public void updateLineApprovedQuantity(Connection conn, long lineId, int approvedQty, Instant now) {
        try (PreparedStatement stmt = conn.prepareStatement(
                "UPDATE provision_request_line SET approved_quantity = ?, updated_at_utc = ? WHERE provision_request_line_id = ?")) {
            stmt.setInt(1, approvedQty);
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, lineId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw translateSql("Failed to update line approved quantity.", ex);
        }
    }

    public void updateLineAccounting(
            Connection conn,
            long lineId,
            int reservedQty,
            int fulfilledQty,
            int cancelledQty,
            ProvisionFulfillmentState lineState,
            Instant now
    ) {
        String sql = """
                UPDATE provision_request_line
                SET reserved_quantity = ?, fulfilled_quantity = ?, cancelled_quantity = ?,
                    line_fulfillment_state = ?, updated_at_utc = ?
                WHERE provision_request_line_id = ?
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, reservedQty);
            stmt.setInt(2, fulfilledQty);
            stmt.setInt(3, cancelledQty);
            stmt.setString(4, lineState.name());
            JdbcSupport.setUtcTimestamp(stmt, 5, now);
            stmt.setLong(6, lineId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw translateSql("Failed to update line fulfillment accounting.", ex);
        }
    }

    public void updateRequestFulfillmentState(
            Connection conn,
            long requestId,
            ProvisionFulfillmentState fulfillmentState,
            Instant now
    ) {
        String sql = "UPDATE provision_request SET fulfillment_state = ?, updated_at_utc = ? WHERE request_id = ?";
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, fulfillmentState.name());
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, requestId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw translateSql("Failed to update request fulfillment state.", ex);
        }
    }

    public void insertApprovalHistory(
            Connection conn,
            long requestId,
            int approvalCycle,
            String actionSlot,
            Long lineId,
            String decision,
            long actorUserId,
            String actorPersonId,
            String fromState,
            String toState,
            String reason,
            String correlationId,
            Instant occurredAtUtc
    ) {
        String sql = """
                INSERT INTO provision_approval_history (
                    request_id, approval_cycle, action_slot, line_id, decision,
                    actor_user_id, actor_person_id, from_state, to_state, reason,
                    request_id_corr, occurred_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, requestId);
            stmt.setInt(2, approvalCycle);
            stmt.setString(3, actionSlot);
            setNullableLong(stmt, 4, lineId);
            stmt.setString(5, decision);
            stmt.setLong(6, actorUserId);
            stmt.setString(7, actorPersonId);
            setNullableString(stmt, 8, fromState);
            stmt.setString(9, toState);
            setNullableString(stmt, 10, reason);
            stmt.setString(11, correlationId);
            JdbcSupport.setUtcTimestamp(stmt, 12, occurredAtUtc);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw translateSql("Failed to append provision approval history.", ex);
        }
    }

    public long insertReservation(
            Connection conn,
            String reservationCode,
            long requestId,
            long lineId,
            ProvisionReservationKind kind,
            Long sourceBucketId,
            int reservedQuantity,
            int policyDurationDays,
            int maxExtensions,
            int maxExtensionDays,
            Instant expiresAtUtc,
            long reservedByUserId,
            Instant now
    ) {
        String sql = """
                INSERT INTO provision_reservation (
                    reservation_code, request_id, provision_request_line_id, reservation_kind,
                    source_bucket_id, reserved_quantity, fulfilled_quantity, released_quantity,
                    state, policy_duration_days, max_extensions_snapshot, max_extension_days_snapshot,
                    extension_count, expires_at_utc, reserved_by_user_id, reserved_at_utc,
                    version, updated_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, 0, 0, 'ACTIVE', ?, ?, ?, 0, ?, ?, ?, 0, ?)
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, reservationCode);
            stmt.setLong(2, requestId);
            stmt.setLong(3, lineId);
            stmt.setString(4, kind.name());
            setNullableLong(stmt, 5, sourceBucketId);
            stmt.setInt(6, reservedQuantity);
            stmt.setInt(7, policyDurationDays);
            stmt.setInt(8, maxExtensions);
            stmt.setInt(9, maxExtensionDays);
            JdbcSupport.setUtcTimestamp(stmt, 10, expiresAtUtc);
            stmt.setLong(11, reservedByUserId);
            JdbcSupport.setUtcTimestamp(stmt, 12, now);
            JdbcSupport.setUtcTimestamp(stmt, 13, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException ex) {
            throw translateSql("Failed to create provision reservation.", ex);
        }
    }

    public void insertReservationItems(Connection conn, long reservationId, Collection<Long> assetIds, Instant now) {
        String sql = "INSERT INTO provision_reservation_item (reservation_id, asset_id, item_state, updated_at_utc) VALUES (?, ?, 'ACTIVE', ?)";
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            for (Long assetId : new TreeSet<>(assetIds)) {
                stmt.setLong(1, reservationId);
                stmt.setLong(2, assetId);
                JdbcSupport.setUtcTimestamp(stmt, 3, now);
                stmt.executeUpdate();
            }
        } catch (SQLException ex) {
            if (JdbcSupport.isDuplicateKey(ex)) {
                throw ApiException.conflict("One or more individual assets already have an active reservation.");
            }
            throw translateSql("Failed to create provision reservation items.", ex);
        }
    }

    public Optional<ReservationRow> findReservationById(Connection conn, long reservationId) {
        return queryReservation(conn, "SELECT * FROM provision_reservation WHERE reservation_id = ?", reservationId);
    }

    public Optional<ReservationRow> lockReservationById(Connection conn, long reservationId) {
        return queryReservation(conn, "SELECT * FROM provision_reservation WHERE reservation_id = ? FOR UPDATE", reservationId);
    }

    public List<ReservationRow> findActiveReservationsByLine(Connection conn, long lineId, boolean forUpdate) {
        String sql = "SELECT * FROM provision_reservation WHERE provision_request_line_id = ? "
                + "AND state IN ('ACTIVE', 'EXTENDED', 'PARTIALLY_FULFILLED') "
                + "ORDER BY expires_at_utc ASC, reservation_id ASC" + (forUpdate ? " FOR UPDATE" : "");
        return queryReservationList(conn, sql, lineId);
    }

    public List<ReservationRow> lockReservationsAscending(Connection conn, Collection<Long> reservationIds) {
        if (reservationIds == null || reservationIds.isEmpty()) {
            return List.of();
        }
        Set<Long> sorted = new TreeSet<>(reservationIds);
        String sql = "SELECT * FROM provision_reservation WHERE reservation_id IN (" + placeholders(sorted.size())
                + ") ORDER BY reservation_id ASC FOR UPDATE";
        List<ReservationRow> list = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            int i = 1;
            for (Long id : sorted) {
                stmt.setLong(i++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    list.add(mapReservation(rs));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock reservations.", ex);
        }
        return list;
    }

    public List<ReservationItemRow> findReservationItems(Connection conn, long reservationId, boolean forUpdate) {
        String sql = "SELECT reservation_item_id, reservation_id, asset_id, item_state, updated_at_utc "
                + "FROM provision_reservation_item WHERE reservation_id = ? ORDER BY reservation_item_id ASC"
                + (forUpdate ? " FOR UPDATE" : "");
        List<ReservationItemRow> list = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, reservationId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    list.add(new ReservationItemRow(
                            rs.getLong("reservation_item_id"),
                            rs.getLong("reservation_id"),
                            rs.getLong("asset_id"),
                            ProvisionReservationItemState.valueOf(rs.getString("item_state")),
                            JdbcSupport.getUtcTimestamp(rs, "updated_at_utc")
                    ));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load reservation items.", ex);
        }
        return list;
    }

    public void updateReservationItemState(
            Connection conn,
            long reservationItemId,
            ProvisionReservationItemState itemState,
            Instant now
    ) {
        try (PreparedStatement stmt = conn.prepareStatement(
                "UPDATE provision_reservation_item SET item_state = ?, updated_at_utc = ? WHERE reservation_item_id = ?")) {
            stmt.setString(1, itemState.name());
            JdbcSupport.setUtcTimestamp(stmt, 2, now);
            stmt.setLong(3, reservationItemId);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw translateSql("Failed to update reservation item state.", ex);
        }
    }

    public void updateReservationExtension(
            Connection conn,
            long reservationId,
            long expectedVersion,
            ProvisionReservationState nextState,
            int nextExtensionCount,
            Instant newExpiresAtUtc,
            Instant now
    ) {
        String sql = """
                UPDATE provision_reservation
                SET state = ?, extension_count = ?, expires_at_utc = ?,
                    version = version + 1, updated_at_utc = ?
                WHERE reservation_id = ? AND version = ?
                  AND state IN ('ACTIVE', 'EXTENDED', 'PARTIALLY_FULFILLED')
                """;
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            stmt.setString(1, nextState.name());
            stmt.setInt(2, nextExtensionCount);
            JdbcSupport.setUtcTimestamp(stmt, 3, newExpiresAtUtc);
            JdbcSupport.setUtcTimestamp(stmt, 4, now);
            stmt.setLong(5, reservationId);
            stmt.setLong(6, expectedVersion);
        }, "Reservation cannot be extended in its current state or version.");
    }

    public void insertReservationExtension(
            Connection conn,
            long reservationId,
            int sequence,
            Instant prevExpiresAt,
            Instant newExpiresAt,
            int daysAdded,
            String reason,
            long actorUserId,
            Instant now
    ) {
        String sql = """
                INSERT INTO provision_reservation_extension (
                    reservation_id, extension_sequence, previous_expires_at_utc,
                    new_expires_at_utc, days_added, reason, extended_by_user_id, extended_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, reservationId);
            stmt.setInt(2, sequence);
            JdbcSupport.setUtcTimestamp(stmt, 3, prevExpiresAt);
            JdbcSupport.setUtcTimestamp(stmt, 4, newExpiresAt);
            stmt.setInt(5, daysAdded);
            stmt.setString(6, reason);
            stmt.setLong(7, actorUserId);
            JdbcSupport.setUtcTimestamp(stmt, 8, now);
            stmt.executeUpdate();
        } catch (SQLException ex) {
            throw translateSql("Failed to record reservation extension.", ex);
        }
    }

    public void updateReservationCountersAndState(
            Connection conn,
            long reservationId,
            long expectedVersion,
            int fulfilledQty,
            int releasedQty,
            ProvisionReservationState nextState,
            Instant closedAtUtc,
            String closeReason,
            Instant now
    ) {
        String sql = """
                UPDATE provision_reservation
                SET fulfilled_quantity = ?, released_quantity = ?, state = ?,
                    closed_at_utc = ?, close_reason = ?, version = version + 1, updated_at_utc = ?
                WHERE reservation_id = ? AND version = ?
                """;
        execVersionedUpdate(conn, sql, expectedVersion, stmt -> {
            stmt.setInt(1, fulfilledQty);
            stmt.setInt(2, releasedQty);
            stmt.setString(3, nextState.name());
            if (closedAtUtc == null) {
                stmt.setNull(4, Types.TIMESTAMP);
            } else {
                JdbcSupport.setUtcTimestamp(stmt, 4, closedAtUtc);
            }
            setNullableString(stmt, 5, closeReason);
            JdbcSupport.setUtcTimestamp(stmt, 6, now);
            stmt.setLong(7, reservationId);
            stmt.setLong(8, expectedVersion);
        }, "Reservation was modified concurrently.");
    }

    public List<Long> findDueReservationIds(Connection conn, Instant now, int limit) {
        String sql = """
                SELECT reservation_id
                FROM provision_reservation
                WHERE state IN ('ACTIVE', 'EXTENDED', 'PARTIALLY_FULFILLED')
                  AND expires_at_utc <= ?
                ORDER BY expires_at_utc ASC, reservation_id ASC
                LIMIT ?
                """;
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            JdbcSupport.setUtcTimestamp(stmt, 1, now);
            stmt.setInt(2, limit);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to scan due provision reservations.", ex);
        }
        return ids;
    }

    public long insertFulfillment(
            Connection conn,
            String fulfillmentCode,
            long requestId,
            long lineId,
            Long reservationId,
            ProvisionFulfillmentChannel channel,
            Long batchId,
            int quantity,
            String notes,
            long actorUserId,
            String actorPersonId,
            String correlationId,
            Instant now
    ) {
        String sql = """
                INSERT INTO provision_fulfillment (
                    fulfillment_code, request_id, provision_request_line_id, reservation_id,
                    fulfillment_channel, bulk_allocation_batch_id, transfer_id,
                    quantity_fulfilled, notes, fulfilled_by_user_id, fulfilled_by_person_id,
                    request_id_corr, fulfilled_at_utc
                ) VALUES (?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setString(1, fulfillmentCode);
            stmt.setLong(2, requestId);
            stmt.setLong(3, lineId);
            setNullableLong(stmt, 4, reservationId);
            stmt.setString(5, channel.name());
            setNullableLong(stmt, 6, batchId);
            stmt.setInt(7, quantity);
            setNullableString(stmt, 8, notes);
            stmt.setLong(9, actorUserId);
            stmt.setString(10, actorPersonId);
            stmt.setString(11, correlationId);
            JdbcSupport.setUtcTimestamp(stmt, 12, now);
            stmt.executeUpdate();
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException ex) {
            throw translateSql("Failed to record provision fulfillment.", ex);
        }
    }

    public Optional<Long> findSystemSchedulerUserId(Connection conn) {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT user_id FROM user_account WHERE username_canonical = ?")) {
            stmt.setString(1, et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway.SYSTEM_SCHEDULER_USERNAME);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(rs.getLong(1)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to locate system scheduler account.", ex);
        }
    }

    public Set<Long> findActiveAssetTransferOpenIds(Connection conn, Collection<Long> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) {
            return Set.of();
        }
        String sql = "SELECT asset_id FROM asset_transfer WHERE open_asset_lock_key IN ("
                + placeholders(assetIds.size()) + ")";
        Set<Long> out = new TreeSet<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            int i = 1;
            for (Long id : assetIds) {
                stmt.setLong(i++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getLong(1));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to check open asset transfers.", ex);
        }
        return out;
    }

    public List<Long> findCandidateSupervisorUserIds(Connection conn, long departmentId) {
        String sql = """
                SELECT DISTINCT u.user_id
                FROM user_account u
                JOIN user_role_assignment ura ON ura.user_id = u.user_id AND ura.revoked_at_utc IS NULL
                JOIN operational_role r ON r.role_id = ura.role_id AND r.role_code = 'DEPARTMENT_SUPERVISOR'
                JOIN user_department_membership udm ON udm.user_id = u.user_id AND udm.revoked_at_utc IS NULL
                WHERE u.account_status = 'ACTIVE' AND udm.department_id = ?
                ORDER BY u.user_id ASC
                """;
        return queryLongList(conn, sql, departmentId);
    }

    public List<Long> findCandidateAssetManagerUserIds(Connection conn, long departmentId) {
        String sql = """
                SELECT DISTINCT u.user_id
                FROM user_account u
                JOIN user_role_assignment ura ON ura.user_id = u.user_id AND ura.revoked_at_utc IS NULL
                JOIN operational_role r ON r.role_id = ura.role_id AND r.role_code = 'ASSET_MANAGER'
                LEFT JOIN asset_manager_scope ams ON ams.user_id = u.user_id
                LEFT JOIN asset_manager_scope_department amsd ON amsd.scope_id = ams.scope_id
                WHERE u.account_status = 'ACTIVE'
                  AND (ams.scope_mode IS NULL OR ams.scope_mode = 'INSTITUTION_WIDE' OR amsd.department_id = ?)
                ORDER BY u.user_id ASC
                """;
        return queryLongList(conn, sql, departmentId);
    }

    public HistoricalCostEstimateDto findLatestHistoricalCostEstimate(Connection conn, long assetTypeId) {
        String sql = """
                SELECT al.effective_unit_cost, al.effective_currency, a.effective_acquisition_date, a.acquisition_code
                FROM acquisition_line al
                JOIN acquisition a ON a.acquisition_id = al.acquisition_id
                WHERE al.asset_type_id = ?
                ORDER BY a.effective_acquisition_date DESC, al.acquisition_line_id DESC
                LIMIT 1
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, assetTypeId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                Date d = rs.getDate("effective_acquisition_date");
                return new HistoricalCostEstimateDto(
                        HistoricalCostEstimateDto.NON_ACCOUNTING_LABEL,
                        rs.getBigDecimal("effective_unit_cost"),
                        rs.getString("effective_currency"),
                        d != null ? d.toLocalDate() : null,
                        rs.getString("acquisition_code")
                );
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to read historical cost estimate.", ex);
        }
    }

    public List<ProvisionRequestSummaryDto> listRequests(
            Connection conn,
            InventoryCollectionScope scope,
            Long requesterOnlyUserId,
            Long departmentId,
            ProvisionApprovalState approvalState,
            ProvisionFulfillmentState fulfillmentState,
            boolean pendingProposalOnly,
            String search,
            int page,
            int size
    ) {
        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();
        appendRequestFilters(where, params, scope, requesterOnlyUserId, departmentId, approvalState,
                fulfillmentState, pendingProposalOnly, search);
        String sql = """
                SELECT pr.request_id, pr.request_code, pr.primary_department_id, d.department_name,
                       pr.title, pr.approval_state, pr.fulfillment_state, pr.approval_cycle,
                       pr.requester_user_id, u.display_name AS requester_name,
                       pr.priority_rank, pr.priority_justification,
                       pr.version, pr.submitted_at_utc, pr.updated_at_utc,
                       EXISTS (
                           SELECT 1 FROM provision_request_line pl
                           WHERE pl.request_id = pr.request_id AND pl.is_removed = 0
                             AND pl.proposed_type_status = 'PENDING_REVIEW'
                       ) AS has_pending_prop,
                       COALESCE((SELECT SUM(requested_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_req,
                       COALESCE((SELECT SUM(approved_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_app,
                       COALESCE((SELECT SUM(reserved_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_res,
                       COALESCE((SELECT SUM(fulfilled_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_ful,
                       COALESCE((SELECT SUM(cancelled_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_can,
                       COALESCE((SELECT SUM(remaining_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_rem
                FROM provision_request pr
                JOIN department d ON d.department_id = pr.primary_department_id
                JOIN user_account u ON u.user_id = pr.requester_user_id
                """ + where + """
                ORDER BY CASE WHEN pr.priority_rank IS NULL THEN 1 ELSE 0 END ASC,
                         pr.priority_rank ASC,
                         pr.updated_at_utc DESC,
                         pr.request_id DESC
                LIMIT ? OFFSET ?
                """;
        List<ProvisionRequestSummaryDto> items = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            int i = bindParams(stmt, params);
            stmt.setInt(i++, size);
            stmt.setInt(i, page * size);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    items.add(new ProvisionRequestSummaryDto(
                            rs.getLong("request_id"),
                            rs.getString("request_code"),
                            rs.getLong("primary_department_id"),
                            rs.getString("department_name"),
                            rs.getString("title"),
                            ProvisionApprovalState.valueOf(rs.getString("approval_state")),
                            ProvisionFulfillmentState.valueOf(rs.getString("fulfillment_state")),
                            rs.getInt("approval_cycle"),
                            rs.getLong("requester_user_id"),
                            rs.getString("requester_name"),
                            rs.getBoolean("has_pending_prop"),
                            getNullableInt(rs, "priority_rank"),
                            rs.getString("priority_justification"),
                            rs.getInt("sum_req"),
                            rs.getInt("sum_app"),
                            rs.getInt("sum_res"),
                            rs.getInt("sum_ful"),
                            rs.getInt("sum_can"),
                            rs.getInt("sum_rem"),
                            rs.getLong("version"),
                            JdbcSupport.getUtcTimestamp(rs, "submitted_at_utc"),
                            JdbcSupport.getUtcTimestamp(rs, "updated_at_utc")
                    ));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to list provision requests.", ex);
        }
        return items;
    }

    public long countRequests(
            Connection conn,
            InventoryCollectionScope scope,
            Long requesterOnlyUserId,
            Long departmentId,
            ProvisionApprovalState approvalState,
            ProvisionFulfillmentState fulfillmentState,
            boolean pendingProposalOnly,
            String search
    ) {
        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();
        appendRequestFilters(where, params, scope, requesterOnlyUserId, departmentId, approvalState,
                fulfillmentState, pendingProposalOnly, search);
        String sql = "SELECT COUNT(*) FROM provision_request pr " + where;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            bindParams(stmt, params);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to count provision requests.", ex);
        }
    }

    public ProvisionRequestSummaryDto loadRequestSummary(Connection conn, long requestId) {
        String sql = """
                SELECT pr.request_id, pr.request_code, pr.primary_department_id, d.department_name,
                       pr.title, pr.approval_state, pr.fulfillment_state, pr.approval_cycle,
                       pr.requester_user_id, u.display_name AS requester_name,
                       pr.priority_rank, pr.priority_justification,
                       pr.version, pr.submitted_at_utc, pr.updated_at_utc,
                       EXISTS (
                           SELECT 1 FROM provision_request_line pl
                           WHERE pl.request_id = pr.request_id AND pl.is_removed = 0
                             AND pl.proposed_type_status = 'PENDING_REVIEW'
                       ) AS has_pending_prop,
                       COALESCE((SELECT SUM(requested_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_req,
                       COALESCE((SELECT SUM(approved_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_app,
                       COALESCE((SELECT SUM(reserved_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_res,
                       COALESCE((SELECT SUM(fulfilled_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_ful,
                       COALESCE((SELECT SUM(cancelled_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_can,
                       COALESCE((SELECT SUM(remaining_quantity) FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0), 0) AS sum_rem
                FROM provision_request pr
                JOIN department d ON d.department_id = pr.primary_department_id
                JOIN user_account u ON u.user_id = pr.requester_user_id
                WHERE pr.request_id = ?
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, requestId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    throw ApiException.notFound("Provision request not found.");
                }
                return new ProvisionRequestSummaryDto(
                        rs.getLong("request_id"),
                        rs.getString("request_code"),
                        rs.getLong("primary_department_id"),
                        rs.getString("department_name"),
                        rs.getString("title"),
                        ProvisionApprovalState.valueOf(rs.getString("approval_state")),
                        ProvisionFulfillmentState.valueOf(rs.getString("fulfillment_state")),
                        rs.getInt("approval_cycle"),
                        rs.getLong("requester_user_id"),
                        rs.getString("requester_name"),
                        rs.getBoolean("has_pending_prop"),
                        getNullableInt(rs, "priority_rank"),
                        rs.getString("priority_justification"),
                        rs.getInt("sum_req"),
                        rs.getInt("sum_app"),
                        rs.getInt("sum_res"),
                        rs.getInt("sum_ful"),
                        rs.getInt("sum_can"),
                        rs.getInt("sum_rem"),
                        rs.getLong("version"),
                        JdbcSupport.getUtcTimestamp(rs, "submitted_at_utc"),
                        JdbcSupport.getUtcTimestamp(rs, "updated_at_utc")
                );
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load provision request summary.", ex);
        }
    }

    public List<ProvisionRequestLineDto> loadLineDtos(Connection conn, long requestId) {
        String sql = """
                SELECT pl.*, at.type_name, at.inventory_mode, at.mandatory_custodian,
                       at.category_id, ac.category_name
                FROM provision_request_line pl
                LEFT JOIN asset_type at ON at.asset_type_id = pl.asset_type_id
                LEFT JOIN asset_category ac ON ac.category_id = at.category_id
                WHERE pl.request_id = ? AND pl.is_removed = 0
                ORDER BY pl.line_number ASC
                """;
        List<ProvisionRequestLineDto> lines = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, requestId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Long assetTypeId = getNullableLong(rs, "asset_type_id");
                    String modeStr = rs.getString("inventory_mode");
                    String propModeStr = rs.getString("proposed_inventory_mode");
                    HistoricalCostEstimateDto estimate = assetTypeId != null
                            ? findLatestHistoricalCostEstimate(conn, assetTypeId)
                            : null;
                    lines.add(new ProvisionRequestLineDto(
                            rs.getLong("provision_request_line_id"),
                            rs.getInt("line_number"),
                            ProvisionLineKind.valueOf(rs.getString("line_kind")),
                            assetTypeId,
                            rs.getString("type_name"),
                            modeStr != null ? InventoryMode.valueOf(modeStr) : null,
                            rs.getBoolean("mandatory_custodian"),
                            getNullableLong(rs, "category_id"),
                            rs.getString("category_name"),
                            getNullableLong(rs, "proposed_category_id"),
                            rs.getString("proposed_type_name"),
                            rs.getString("proposed_manufacturer"),
                            rs.getString("proposed_model"),
                            propModeStr != null ? InventoryMode.valueOf(propModeStr) : null,
                            rs.getString("proposed_specifications"),
                            ProposedTypeStatus.valueOf(rs.getString("proposed_type_status")),
                            getNullableLong(rs, "proposal_resolved_by_user_id"),
                            JdbcSupport.getUtcTimestamp(rs, "proposal_resolved_at_utc"),
                            rs.getString("proposal_resolution_notes"),
                            rs.getInt("requested_quantity"),
                            rs.getInt("approved_quantity"),
                            rs.getInt("reserved_quantity"),
                            rs.getInt("fulfilled_quantity"),
                            rs.getInt("cancelled_quantity"),
                            rs.getInt("remaining_quantity"),
                            ProvisionFulfillmentState.valueOf(rs.getString("line_fulfillment_state")),
                            rs.getString("line_notes"),
                            estimate
                    ));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load provision request line DTOs.", ex);
        }
        return lines;
    }

    public List<ProvisionApprovalHistoryDto> loadApprovalHistory(Connection conn, long requestId) {
        String sql = """
                SELECT h.*, u.display_name AS actor_name
                FROM provision_approval_history h
                JOIN user_account u ON u.user_id = h.actor_user_id
                WHERE h.request_id = ?
                ORDER BY h.occurred_at_utc ASC, h.approval_history_id ASC
                """;
        List<ProvisionApprovalHistoryDto> list = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, requestId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    list.add(new ProvisionApprovalHistoryDto(
                            rs.getLong("approval_history_id"),
                            rs.getInt("approval_cycle"),
                            rs.getString("action_slot"),
                            getNullableLong(rs, "line_id"),
                            rs.getString("decision"),
                            rs.getLong("actor_user_id"),
                            rs.getString("actor_name"),
                            rs.getString("from_state"),
                            rs.getString("to_state"),
                            rs.getString("reason"),
                            JdbcSupport.getUtcTimestamp(rs, "occurred_at_utc")
                    ));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load provision approval history.", ex);
        }
        return list;
    }

    public List<ProvisionFulfillmentDto> loadFulfillmentsByRequest(Connection conn, long requestId) {
        String sql = """
                SELECT pf.*, b.batch_code, u.display_name AS actor_name
                FROM provision_fulfillment pf
                LEFT JOIN bulk_allocation_batch b ON b.batch_id = pf.bulk_allocation_batch_id
                JOIN user_account u ON u.user_id = pf.fulfilled_by_user_id
                WHERE pf.request_id = ?
                ORDER BY pf.fulfilled_at_utc DESC, pf.fulfillment_id DESC
                """;
        List<ProvisionFulfillmentDto> list = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, requestId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    list.add(new ProvisionFulfillmentDto(
                            rs.getLong("fulfillment_id"),
                            rs.getString("fulfillment_code"),
                            rs.getLong("request_id"),
                            rs.getLong("provision_request_line_id"),
                            getNullableLong(rs, "reservation_id"),
                            ProvisionFulfillmentChannel.valueOf(rs.getString("fulfillment_channel")),
                            getNullableLong(rs, "bulk_allocation_batch_id"),
                            rs.getString("batch_code"),
                            rs.getInt("quantity_fulfilled"),
                            rs.getString("notes"),
                            rs.getLong("fulfilled_by_user_id"),
                            rs.getString("actor_name"),
                            JdbcSupport.getUtcTimestamp(rs, "fulfilled_at_utc")
                    ));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load provision fulfillments.", ex);
        }
        return list;
    }

    public List<ProvisionReservationSummaryDto> listReservations(
            Connection conn,
            InventoryCollectionScope scope,
            Long requestId,
            Long lineId,
            Long departmentId,
            ProvisionReservationState state,
            Instant expiringBefore,
            Instant now,
            int page,
            int size
    ) {
        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();
        appendReservationFilters(where, params, scope, requestId, lineId, departmentId, state, expiringBefore);
        String sql = """
                SELECT r.*, pr.request_code, pr.primary_department_id, d.department_name
                FROM provision_reservation r
                JOIN provision_request pr ON pr.request_id = r.request_id
                JOIN department d ON d.department_id = pr.primary_department_id
                """ + where + " ORDER BY r.expires_at_utc ASC, r.reservation_id DESC LIMIT ? OFFSET ?";
        List<ProvisionReservationSummaryDto> list = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            int i = bindParams(stmt, params);
            stmt.setInt(i++, size);
            stmt.setInt(i, page * size);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    list.add(mapReservationSummary(rs, now));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to list provision reservations.", ex);
        }
        return list;
    }

    public long countReservations(
            Connection conn,
            InventoryCollectionScope scope,
            Long requestId,
            Long lineId,
            Long departmentId,
            ProvisionReservationState state,
            Instant expiringBefore
    ) {
        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();
        appendReservationFilters(where, params, scope, requestId, lineId, departmentId, state, expiringBefore);
        String sql = "SELECT COUNT(*) FROM provision_reservation r JOIN provision_request pr ON pr.request_id = r.request_id " + where;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            bindParams(stmt, params);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to count provision reservations.", ex);
        }
    }

    public ProvisionReservationDetailDto loadReservationDetail(Connection conn, long reservationId, Instant now) {
        String sql = """
                SELECT r.*, pr.request_code, pr.primary_department_id, d.department_name
                FROM provision_reservation r
                JOIN provision_request pr ON pr.request_id = r.request_id
                JOIN department d ON d.department_id = pr.primary_department_id
                WHERE r.reservation_id = ?
                """;
        ProvisionReservationSummaryDto summary;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, reservationId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    throw ApiException.notFound("Provision reservation not found.");
                }
                summary = mapReservationSummary(rs, now);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load reservation detail.", ex);
        }

        List<ProvisionReservationDetailDto.ProvisionReservationItemDto> items = new ArrayList<>();
        String itemSql = """
                SELECT i.reservation_item_id, i.asset_id, a.asset_tag, at.type_name, i.item_state, i.updated_at_utc
                FROM provision_reservation_item i
                JOIN individual_asset a ON a.asset_id = i.asset_id
                JOIN asset_type at ON at.asset_type_id = a.asset_type_id
                WHERE i.reservation_id = ?
                ORDER BY i.reservation_item_id ASC
                """;
        try (PreparedStatement stmt = conn.prepareStatement(itemSql)) {
            stmt.setLong(1, reservationId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    items.add(new ProvisionReservationDetailDto.ProvisionReservationItemDto(
                            rs.getLong("reservation_item_id"),
                            rs.getLong("asset_id"),
                            rs.getString("asset_tag"),
                            rs.getString("type_name"),
                            ProvisionReservationItemState.valueOf(rs.getString("item_state")),
                            JdbcSupport.getUtcTimestamp(rs, "updated_at_utc")
                    ));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load reservation items.", ex);
        }

        List<ProvisionReservationDetailDto.ProvisionReservationExtensionDto> exts = new ArrayList<>();
        String extSql = """
                SELECT e.*, u.display_name AS actor_name
                FROM provision_reservation_extension e
                JOIN user_account u ON u.user_id = e.extended_by_user_id
                WHERE e.reservation_id = ?
                ORDER BY e.extension_sequence ASC
                """;
        try (PreparedStatement stmt = conn.prepareStatement(extSql)) {
            stmt.setLong(1, reservationId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    exts.add(new ProvisionReservationDetailDto.ProvisionReservationExtensionDto(
                            rs.getLong("extension_id"),
                            rs.getInt("extension_sequence"),
                            JdbcSupport.getUtcTimestamp(rs, "previous_expires_at_utc"),
                            JdbcSupport.getUtcTimestamp(rs, "new_expires_at_utc"),
                            rs.getInt("days_added"),
                            rs.getString("reason"),
                            rs.getLong("extended_by_user_id"),
                            rs.getString("actor_name"),
                            JdbcSupport.getUtcTimestamp(rs, "extended_at_utc")
                    ));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load reservation extensions.", ex);
        }

        return new ProvisionReservationDetailDto(summary, items, exts);
    }

    public String findUserDisplayName(Connection conn, long userId) {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT display_name FROM user_account WHERE user_id = ?")) {
            stmt.setLong(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getString(1) : ("User #" + userId);
            }
        } catch (SQLException ex) {
            return "User #" + userId;
        }
    }

    public Map<Long, String> findUserDisplayNames(Connection conn, Collection<Long> userIds) {
        Set<Long> ids = userIds.stream().filter(id -> id != null && id > 0).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        String sql = "SELECT user_id, display_name FROM user_account WHERE user_id IN (" + placeholders(ids.size()) + ")";
        Map<Long, String> map = new HashMap<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            int i = 1;
            for (Long id : ids) {
                stmt.setLong(i++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    map.put(rs.getLong(1), rs.getString(2));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load display names.", ex);
        }
        return map;
    }

    private void appendRequestFilters(
            StringBuilder where,
            List<Object> params,
            InventoryCollectionScope scope,
            Long requesterOnlyUserId,
            Long departmentId,
            ProvisionApprovalState approvalState,
            ProvisionFulfillmentState fulfillmentState,
            boolean pendingProposalOnly,
            String search
    ) {
        if (!scope.unrestrictedGlobal()) {
            if (scope.allowedDepartmentIds().isEmpty()) {
                where.append(" AND 1=0 ");
                return;
            }
            where.append(" AND pr.primary_department_id IN (").append(placeholders(scope.allowedDepartmentIds().size())).append(") ");
            params.addAll(scope.allowedDepartmentIds());
        }
        if (requesterOnlyUserId != null) {
            where.append(" AND pr.requester_user_id = ? ");
            params.add(requesterOnlyUserId);
        }
        if (departmentId != null) {
            where.append(" AND pr.primary_department_id = ? ");
            params.add(departmentId);
        }
        if (approvalState != null) {
            where.append(" AND pr.approval_state = ? ");
            params.add(approvalState.name());
        }
        if (fulfillmentState != null) {
            where.append(" AND pr.fulfillment_state = ? ");
            params.add(fulfillmentState.name());
        }
        if (pendingProposalOnly) {
            where.append(" AND EXISTS (SELECT 1 FROM provision_request_line pl WHERE pl.request_id = pr.request_id AND pl.is_removed = 0 AND pl.proposed_type_status = 'PENDING_REVIEW') ");
        }
        if (search != null && !search.isBlank()) {
            where.append(" AND (pr.request_code LIKE ? OR pr.title LIKE ?) ");
            String pattern = "%" + search.trim() + "%";
            params.add(pattern);
            params.add(pattern);
        }
    }

    private void appendReservationFilters(
            StringBuilder where,
            List<Object> params,
            InventoryCollectionScope scope,
            Long requestId,
            Long lineId,
            Long departmentId,
            ProvisionReservationState state,
            Instant expiringBefore
    ) {
        if (!scope.unrestrictedGlobal()) {
            if (scope.allowedDepartmentIds().isEmpty()) {
                where.append(" AND 1=0 ");
                return;
            }
            where.append(" AND pr.primary_department_id IN (").append(placeholders(scope.allowedDepartmentIds().size())).append(") ");
            params.addAll(scope.allowedDepartmentIds());
        }
        if (requestId != null) {
            where.append(" AND r.request_id = ? ");
            params.add(requestId);
        }
        if (lineId != null) {
            where.append(" AND r.provision_request_line_id = ? ");
            params.add(lineId);
        }
        if (departmentId != null) {
            where.append(" AND pr.primary_department_id = ? ");
            params.add(departmentId);
        }
        if (state != null) {
            where.append(" AND r.state = ? ");
            params.add(state.name());
        }
        if (expiringBefore != null) {
            where.append(" AND r.expires_at_utc <= ? ");
            params.add(expiringBefore);
        }
    }

    private Optional<RequestRow> queryRequest(Connection conn, String sql, long id) {
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRequest(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load provision request.", ex);
        }
    }

    private Optional<LineRow> queryLine(Connection conn, String sql, long id) {
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapLine(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load provision request line.", ex);
        }
    }

    private Optional<ReservationRow> queryReservation(Connection conn, String sql, long id) {
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapReservation(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load provision reservation.", ex);
        }
    }

    private List<ReservationRow> queryReservationList(Connection conn, String sql, long id) {
        List<ReservationRow> list = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    list.add(mapReservation(rs));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load provision reservations.", ex);
        }
        return list;
    }

    private List<Long> queryLongList(Connection conn, String sql, long param) {
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, param);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to query candidate recipient user IDs.", ex);
        }
        return ids;
    }

    private static RequestRow mapRequest(ResultSet rs) throws SQLException {
        return new RequestRow(
                rs.getLong("request_id"),
                rs.getString("request_code"),
                rs.getLong("primary_department_id"),
                getNullableLong(rs, "linked_parent_request_id"),
                getNullableLong(rs, "copied_from_request_id"),
                rs.getString("title"),
                rs.getString("justification"),
                ProvisionApprovalState.valueOf(rs.getString("approval_state")),
                ProvisionFulfillmentState.valueOf(rs.getString("fulfillment_state")),
                rs.getInt("approval_cycle"),
                rs.getLong("requester_user_id"),
                rs.getString("requester_person_id"),
                getNullableLong(rs, "stage1_approver_user_id"),
                rs.getString("stage1_approver_person_id"),
                JdbcSupport.getUtcTimestamp(rs, "stage1_decided_at_utc"),
                getNullableLong(rs, "stage2_approver_user_id"),
                rs.getString("stage2_approver_person_id"),
                JdbcSupport.getUtcTimestamp(rs, "stage2_decided_at_utc"),
                rs.getString("clarification_reason"),
                rs.getString("rejection_reason"),
                rs.getString("cancellation_reason"),
                getNullableInt(rs, "priority_rank"),
                rs.getString("priority_justification"),
                getNullableLong(rs, "prioritized_by_user_id"),
                JdbcSupport.getUtcTimestamp(rs, "prioritized_at_utc"),
                JdbcSupport.getUtcTimestamp(rs, "submitted_at_utc"),
                getNullableLong(rs, "cancelled_by_user_id"),
                JdbcSupport.getUtcTimestamp(rs, "cancelled_at_utc"),
                rs.getLong("version"),
                JdbcSupport.getUtcTimestamp(rs, "created_at_utc"),
                JdbcSupport.getUtcTimestamp(rs, "updated_at_utc")
        );
    }

    private static LineRow mapLine(ResultSet rs) throws SQLException {
        String propMode = rs.getString("proposed_inventory_mode");
        return new LineRow(
                rs.getLong("provision_request_line_id"),
                rs.getLong("request_id"),
                rs.getInt("line_number"),
                rs.getBoolean("is_removed"),
                ProvisionLineKind.valueOf(rs.getString("line_kind")),
                getNullableLong(rs, "asset_type_id"),
                getNullableLong(rs, "proposed_category_id"),
                rs.getString("proposed_type_name"),
                rs.getString("proposed_manufacturer"),
                rs.getString("proposed_model"),
                propMode != null ? InventoryMode.valueOf(propMode) : null,
                rs.getString("proposed_specifications"),
                ProposedTypeStatus.valueOf(rs.getString("proposed_type_status")),
                getNullableLong(rs, "proposal_resolved_by_user_id"),
                JdbcSupport.getUtcTimestamp(rs, "proposal_resolved_at_utc"),
                rs.getString("proposal_resolution_notes"),
                rs.getInt("requested_quantity"),
                rs.getInt("approved_quantity"),
                rs.getInt("reserved_quantity"),
                rs.getInt("fulfilled_quantity"),
                rs.getInt("cancelled_quantity"),
                rs.getInt("remaining_quantity"),
                ProvisionFulfillmentState.valueOf(rs.getString("line_fulfillment_state")),
                rs.getString("line_notes"),
                JdbcSupport.getUtcTimestamp(rs, "created_at_utc"),
                JdbcSupport.getUtcTimestamp(rs, "updated_at_utc")
        );
    }

    private static ReservationRow mapReservation(ResultSet rs) throws SQLException {
        return new ReservationRow(
                rs.getLong("reservation_id"),
                rs.getString("reservation_code"),
                rs.getLong("request_id"),
                rs.getLong("provision_request_line_id"),
                ProvisionReservationKind.valueOf(rs.getString("reservation_kind")),
                getNullableLong(rs, "source_bucket_id"),
                rs.getInt("reserved_quantity"),
                rs.getInt("fulfilled_quantity"),
                rs.getInt("released_quantity"),
                ProvisionReservationState.valueOf(rs.getString("state")),
                rs.getInt("policy_duration_days"),
                rs.getInt("max_extensions_snapshot"),
                rs.getInt("max_extension_days_snapshot"),
                rs.getInt("extension_count"),
                JdbcSupport.getUtcTimestamp(rs, "expires_at_utc"),
                rs.getLong("reserved_by_user_id"),
                JdbcSupport.getUtcTimestamp(rs, "reserved_at_utc"),
                JdbcSupport.getUtcTimestamp(rs, "closed_at_utc"),
                rs.getString("close_reason"),
                rs.getLong("version"),
                JdbcSupport.getUtcTimestamp(rs, "updated_at_utc")
        );
    }

    private static ProvisionReservationSummaryDto mapReservationSummary(ResultSet rs, Instant now) throws SQLException {
        int reserved = rs.getInt("reserved_quantity");
        int fulfilled = rs.getInt("fulfilled_quantity");
        int released = rs.getInt("released_quantity");
        ProvisionReservationState st = ProvisionReservationState.valueOf(rs.getString("state"));
        Instant expires = JdbcSupport.getUtcTimestamp(rs, "expires_at_utc");
        boolean activeHold = st == ProvisionReservationState.ACTIVE
                || st == ProvisionReservationState.EXTENDED
                || st == ProvisionReservationState.PARTIALLY_FULFILLED;
        boolean expired = st == ProvisionReservationState.EXPIRED
                || (activeHold && expires != null && !expires.isAfter(now));
        return new ProvisionReservationSummaryDto(
                rs.getLong("reservation_id"),
                rs.getString("reservation_code"),
                rs.getLong("request_id"),
                rs.getString("request_code"),
                rs.getLong("provision_request_line_id"),
                rs.getLong("primary_department_id"),
                rs.getString("department_name"),
                ProvisionReservationKind.valueOf(rs.getString("reservation_kind")),
                getNullableLong(rs, "source_bucket_id"),
                reserved,
                fulfilled,
                released,
                reserved - fulfilled - released,
                st,
                rs.getInt("policy_duration_days"),
                rs.getInt("max_extensions_snapshot"),
                rs.getInt("max_extension_days_snapshot"),
                rs.getInt("extension_count"),
                expires,
                expired,
                rs.getLong("reserved_by_user_id"),
                JdbcSupport.getUtcTimestamp(rs, "reserved_at_utc"),
                JdbcSupport.getUtcTimestamp(rs, "closed_at_utc"),
                rs.getString("close_reason"),
                rs.getLong("version")
        );
    }

    @FunctionalInterface
    private interface StatementBinder {
        void bind(PreparedStatement stmt) throws SQLException;
    }

    private static void execVersionedUpdate(
            Connection conn,
            String sql,
            long expectedVersion,
            StatementBinder binder,
            String conflictMessage
    ) {
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            binder.bind(stmt);
            int updated = stmt.executeUpdate();
            if (updated == 0) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        conflictMessage,
                        Map.of("expectedVersion", expectedVersion)
                );
            }
        } catch (SQLException ex) {
            throw translateSql(conflictMessage, ex);
        }
    }

    private static RuntimeException translateSql(String message, SQLException ex) {
        if (JdbcSupport.isDuplicateKey(ex)) {
            return ApiException.conflict(message + " (duplicate constraint)");
        }
        return new DatabaseException(message, ex);
    }

    private static int bindParams(PreparedStatement stmt, List<Object> params) throws SQLException {
        int i = 1;
        for (Object p : params) {
            if (p instanceof Long l) stmt.setLong(i++, l);
            else if (p instanceof Integer n) stmt.setInt(i++, n);
            else if (p instanceof Instant ins) JdbcSupport.setUtcTimestamp(stmt, i++, ins);
            else stmt.setString(i++, String.valueOf(p));
        }
        return i;
    }

    private static String placeholders(int count) {
        return Collections.nCopies(count, "?").stream().collect(Collectors.joining(", "));
    }

    private static Long getNullableLong(ResultSet rs, String col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }

    private static Integer getNullableInt(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static void setNullableLong(PreparedStatement stmt, int idx, Long v) throws SQLException {
        if (v == null) stmt.setNull(idx, Types.BIGINT);
        else stmt.setLong(idx, v);
    }

    private static void setNullableString(PreparedStatement stmt, int idx, String v) throws SQLException {
        if (v == null || v.isBlank()) stmt.setNull(idx, Types.VARCHAR);
        else stmt.setString(idx, v.trim());
    }
}
