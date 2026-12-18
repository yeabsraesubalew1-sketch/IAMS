package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.AssetTransferApprovalDto;
import et.edu.dbu.iams.contracts.AssetTransferDetailDto;
import et.edu.dbu.iams.contracts.AssetTransferDto;
import et.edu.dbu.iams.contracts.BulkAllocationBatchDetailDto;
import et.edu.dbu.iams.contracts.BulkAllocationBatchItemDto;
import et.edu.dbu.iams.contracts.BulkAllocationBatchSummaryDto;
import et.edu.dbu.iams.contracts.MovementHistoryDto;
import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.db.JdbcSupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Read-only projection hydrator translating internal Slice 2 repository records into public
 * Slice 3 API DTOs with resolved institutional labels, counts, and dynamic {@code isOverdue}
 * evaluation without mutating Slice 2 repositories or writing directly to M04 tables.
 */
final class M05ReadProjectionLoader {

    BulkAllocationBatchSummaryDto hydrateBatchSummary(Connection connection, BulkAllocationRecord record) {
        return hydrateBatchSummaries(connection, List.of(record)).get(0);
    }

    List<BulkAllocationBatchSummaryDto> hydrateBatchSummaries(
            Connection connection,
            List<BulkAllocationRecord> records
    ) {
        if (records.isEmpty()) {
            return List.of();
        }
        Set<Long> deptIds = new LinkedHashSet<>();
        Set<Long> locIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (BulkAllocationRecord r : records) {
            deptIds.add(r.targetDepartmentId());
            locIds.add(r.targetLocationId());
            if (r.targetCustodianUserId() != null) {
                userIds.add(r.targetCustodianUserId());
            }
        }
        Map<Long, String> deptNames = loadDepartmentNames(connection, deptIds);
        Map<Long, String> locNames = loadLocationNames(connection, locIds);
        Map<Long, String> userNames = loadUserDisplayNames(connection, userIds);

        List<BulkAllocationBatchSummaryDto> out = new ArrayList<>(records.size());
        for (BulkAllocationRecord r : records) {
            out.add(new BulkAllocationBatchSummaryDto(
                    r.batchId(),
                    r.batchCode(),
                    M05ServiceSupport.toContract(r.batchKind()),
                    r.targetDepartmentId(),
                    deptNames.get(r.targetDepartmentId()),
                    r.targetLocationId(),
                    locNames.get(r.targetLocationId()),
                    r.targetCustodianUserId(),
                    r.targetCustodianUserId() != null ? userNames.get(r.targetCustodianUserId()) : null,
                    r.itemCount(),
                    r.totalQuantity(),
                    r.status(),
                    r.reason(),
                    r.actedByUserId(),
                    r.actedByPersonId(),
                    r.requestId(),
                    r.createdAtUtc()
            ));
        }
        return Collections.unmodifiableList(out);
    }

    BulkAllocationBatchDetailDto hydrateBatchDetail(
            Connection connection,
            BulkAllocationRecord batch,
            List<BulkAllocationItemRecord> items,
            List<StockLedgerEntryDto> ledgerEntries
    ) {
        BulkAllocationBatchSummaryDto summary = hydrateBatchSummary(connection, batch);
        if (items.isEmpty()) {
            return new BulkAllocationBatchDetailDto(summary, List.of(), ledgerEntries);
        }
        Set<Long> assetIds = new LinkedHashSet<>();
        Set<Long> locIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (BulkAllocationItemRecord item : items) {
            assetIds.add(item.assetId());
            locIds.add(item.sourceLocationId());
            locIds.add(item.targetLocationId());
            if (item.assignedCustodianUserId() != null) {
                userIds.add(item.assignedCustodianUserId());
            }
        }
        Map<Long, AssetHeaderInfo> assetHeaders = loadAssetHeaders(connection, assetIds);
        Map<Long, String> locNames = loadLocationNames(connection, locIds);
        Map<Long, String> userNames = loadUserDisplayNames(connection, userIds);

        List<BulkAllocationBatchItemDto> itemDtos = new ArrayList<>(items.size());
        for (BulkAllocationItemRecord item : items) {
            AssetHeaderInfo assetInfo = assetHeaders.get(item.assetId());
            itemDtos.add(new BulkAllocationBatchItemDto(
                    item.batchItemId(),
                    item.batchId(),
                    item.itemOrder(),
                    item.assetId(),
                    assetInfo != null ? assetInfo.assetTag() : null,
                    item.sourceLocationId(),
                    locNames.get(item.sourceLocationId()),
                    item.targetLocationId(),
                    locNames.get(item.targetLocationId()),
                    item.assignedCustodianUserId(),
                    item.assignedCustodianUserId() != null ? userNames.get(item.assignedCustodianUserId()) : null
            ));
        }
        return new BulkAllocationBatchDetailDto(summary, itemDtos, ledgerEntries);
    }

    MovementHistoryDto hydrateMovement(Connection connection, MovementHistoryRecord record) {
        return hydrateMovements(connection, List.of(record)).get(0);
    }

    List<MovementHistoryDto> hydrateMovements(Connection connection, List<MovementHistoryRecord> records) {
        if (records.isEmpty()) {
            return List.of();
        }
        Set<Long> assetIds = new LinkedHashSet<>();
        Set<Long> deptIds = new LinkedHashSet<>();
        Set<Long> locIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (MovementHistoryRecord r : records) {
            assetIds.add(r.assetId());
            if (r.fromDepartmentId() != null) {
                deptIds.add(r.fromDepartmentId());
            }
            if (r.toDepartmentId() != null) {
                deptIds.add(r.toDepartmentId());
            }
            locIds.add(r.fromLocationId());
            locIds.add(r.toLocationId());
            if (r.fromCustodianUserId() != null) {
                userIds.add(r.fromCustodianUserId());
            }
            if (r.toCustodianUserId() != null) {
                userIds.add(r.toCustodianUserId());
            }
        }
        Map<Long, AssetHeaderInfo> assetHeaders = loadAssetHeaders(connection, assetIds);
        Map<Long, String> deptNames = loadDepartmentNames(connection, deptIds);
        Map<Long, String> locNames = loadLocationNames(connection, locIds);
        Map<Long, String> userNames = loadUserDisplayNames(connection, userIds);

        List<MovementHistoryDto> out = new ArrayList<>(records.size());
        for (MovementHistoryRecord r : records) {
            AssetHeaderInfo assetInfo = assetHeaders.get(r.assetId());
            out.add(new MovementHistoryDto(
                    r.historyId(),
                    M05ServiceSupport.toContract(r.eventType()),
                    r.assetId(),
                    assetInfo != null ? assetInfo.assetTag() : null,
                    r.bulkAllocationBatchId(),
                    r.transferId(),
                    r.fromDepartmentId(),
                    r.fromDepartmentId() != null ? deptNames.get(r.fromDepartmentId()) : null,
                    r.toDepartmentId(),
                    r.toDepartmentId() != null ? deptNames.get(r.toDepartmentId()) : null,
                    r.fromLocationId(),
                    locNames.get(r.fromLocationId()),
                    r.toLocationId(),
                    locNames.get(r.toLocationId()),
                    r.fromCustodianUserId(),
                    r.fromCustodianUserId() != null ? userNames.get(r.fromCustodianUserId()) : null,
                    r.toCustodianUserId(),
                    r.toCustodianUserId() != null ? userNames.get(r.toCustodianUserId()) : null,
                    r.fromAllocationState(),
                    r.toAllocationState(),
                    r.assetConditionAtEvent(),
                    r.reason(),
                    r.actedByUserId(),
                    r.actedByPersonId(),
                    r.requestId(),
                    r.occurredAtUtc()
            ));
        }
        return Collections.unmodifiableList(out);
    }

    AssetTransferDto hydrateTransferSummary(
            Connection connection,
            AssetTransferRecord record,
            LocalDate institutionalToday
    ) {
        return hydrateTransferSummaries(connection, List.of(record), institutionalToday).get(0);
    }

    List<AssetTransferDto> hydrateTransferSummaries(
            Connection connection,
            List<AssetTransferRecord> records,
            LocalDate institutionalToday
    ) {
        if (records.isEmpty()) {
            return List.of();
        }
        Set<Long> assetIds = new LinkedHashSet<>();
        Set<Long> deptIds = new LinkedHashSet<>();
        Set<Long> locIds = new LinkedHashSet<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (AssetTransferRecord r : records) {
            assetIds.add(r.assetId());
            deptIds.add(r.sourceDepartmentId());
            deptIds.add(r.destinationDepartmentId());
            locIds.add(r.sourceLocationId());
            locIds.add(r.destinationLocationId());
            if (r.sourceCustodianUserId() != null) {
                userIds.add(r.sourceCustodianUserId());
            }
            if (r.destinationCustodianUserId() != null) {
                userIds.add(r.destinationCustodianUserId());
            }
        }
        Map<Long, AssetHeaderInfo> assetHeaders = loadAssetHeaders(connection, assetIds);
        Map<Long, String> deptNames = loadDepartmentNames(connection, deptIds);
        Map<Long, String> locNames = loadLocationNames(connection, locIds);
        Map<Long, String> userNames = loadUserDisplayNames(connection, userIds);

        List<AssetTransferDto> out = new ArrayList<>(records.size());
        for (AssetTransferRecord r : records) {
            AssetHeaderInfo assetInfo = assetHeaders.get(r.assetId());
            out.add(new AssetTransferDto(
                    r.transferId(),
                    r.transferCode(),
                    M05ServiceSupport.toContract(r.transferMode()),
                    M05ServiceSupport.toContract(r.originalTransferMode()),
                    r.assetId(),
                    assetInfo != null ? assetInfo.assetTag() : null,
                    M05ServiceSupport.toContract(r.status()),
                    r.sourceDepartmentId(),
                    deptNames.get(r.sourceDepartmentId()),
                    r.destinationDepartmentId(),
                    deptNames.get(r.destinationDepartmentId()),
                    r.sourceLocationId(),
                    locNames.get(r.sourceLocationId()),
                    r.destinationLocationId(),
                    locNames.get(r.destinationLocationId()),
                    r.sourceCustodianUserId(),
                    r.sourceCustodianUserId() != null ? userNames.get(r.sourceCustodianUserId()) : null,
                    r.destinationCustodianUserId(),
                    r.destinationCustodianUserId() != null ? userNames.get(r.destinationCustodianUserId()) : null,
                    r.expectedReturnDate(),
                    M05ServiceSupport.isOverdue(r, institutionalToday),
                    M05ServiceSupport.toContract(r.conversionStatus()),
                    r.requestedByUserId(),
                    r.requestedByPersonId(),
                    r.requestReason(),
                    r.requestedAtUtc(),
                    r.approvedAtUtc(),
                    r.dispatchedAtUtc(),
                    r.acceptedAtUtc(),
                    r.returnedAtUtc(),
                    r.completedAtUtc(),
                    r.version(),
                    r.updatedAtUtc()
            ));
        }
        return Collections.unmodifiableList(out);
    }

    AssetTransferDetailDto hydrateTransferDetail(
            Connection connection,
            AssetTransferRecord record,
            List<AssetTransferApprovalRecord> initialApprovals,
            List<AssetTransferApprovalRecord> conversionApprovals,
            List<MovementHistoryRecord> movements,
            LocalDate institutionalToday
    ) {
        AssetTransferDto summary = hydrateTransferSummary(connection, record, institutionalToday);
        String returnLocName = record.returnLocationId() != null
                ? loadLocationNames(connection, Set.of(record.returnLocationId())).get(record.returnLocationId())
                : null;
        return new AssetTransferDetailDto(
                summary,
                record.returnLocationId(),
                returnLocName,
                record.returnCondition(),
                record.returnNotes(),
                record.conversionRequestedByUserId(),
                record.conversionRequestedByPersonId(),
                record.conversionRequestedAtUtc(),
                record.conversionReason(),
                record.dispatchedByUserId(),
                record.acceptedByUserId(),
                record.returnedByUserId(),
                record.completedByUserId(),
                record.closedReason(),
                mapApprovalDtos(initialApprovals),
                mapApprovalDtos(conversionApprovals),
                hydrateMovements(connection, movements)
        );
    }

    List<StockLedgerEntryDto> findLedgerEntriesForBatch(Connection connection, long batchId) {
        String sql = """
                SELECT ledger_entry_id, bucket_id, movement_type, quantity_delta, reserved_delta,
                       acquisition_line_id, reason_code, reason_text, discrepancy_reference_id,
                       bulk_allocation_batch_id, reference_entity_type, reference_entity_id,
                       acted_by_user_id, acted_by_person_id, request_id, occurred_at_utc
                FROM quantity_stock_ledger
                WHERE bulk_allocation_batch_id = ?
                ORDER BY ledger_entry_id ASC
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, batchId);
            List<StockLedgerEntryDto> entries = new ArrayList<>();
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    entries.add(new StockLedgerEntryDto(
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
                    ));
                }
            }
            return Collections.unmodifiableList(entries);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load batch stock ledger entries.", ex);
        }
    }

    List<MovementHistoryRecord> findMovementsByTransferId(Connection connection, long transferId) {
        String sql = """
                SELECT history_id, event_type, asset_id, bulk_allocation_batch_id, transfer_id,
                       from_department_id, to_department_id, from_location_id, to_location_id,
                       from_custodian_user_id, to_custodian_user_id, from_allocation_state,
                       to_allocation_state, asset_condition_at_event, reason, acted_by_user_id,
                       acted_by_person_id, request_id, occurred_at_utc
                FROM movement_and_custody_history
                WHERE transfer_id = ?
                ORDER BY occurred_at_utc ASC, history_id ASC
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, transferId);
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
                            et.edu.dbu.iams.contracts.AllocationState.valueOf(rs.getString("from_allocation_state")),
                            et.edu.dbu.iams.contracts.AllocationState.valueOf(rs.getString("to_allocation_state")),
                            et.edu.dbu.iams.contracts.AssetCondition.valueOf(rs.getString("asset_condition_at_event")),
                            rs.getString("reason"),
                            rs.getLong("acted_by_user_id"),
                            rs.getString("acted_by_person_id"),
                            rs.getString("request_id"),
                            JdbcSupport.getUtcInstant(rs, "occurred_at_utc")
                    ));
                }
            }
            return Collections.unmodifiableList(rows);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load transfer movements.", ex);
        }
    }

    Set<Long> loadBatchAssetCategoryIds(Connection connection, long batchId, BulkAllocationRecord batch) {
        String sql = batch.batchKind() == M05WorkflowEnums.BulkBatchKind.QUANTITY_STOCK
                ? """
                SELECT DISTINCT at.category_id
                FROM quantity_stock_ledger qsl
                INNER JOIN quantity_stock_bucket qsb ON qsb.bucket_id = qsl.bucket_id
                INNER JOIN asset_type at ON at.asset_type_id = qsb.asset_type_id
                WHERE qsl.bulk_allocation_batch_id = ?
                """
                : """
                SELECT DISTINCT at.category_id
                FROM bulk_allocation_batch_item bi
                INNER JOIN individual_asset ia ON ia.asset_id = bi.asset_id
                INNER JOIN asset_type at ON at.asset_type_id = ia.asset_type_id
                WHERE bi.batch_id = ?
                """;
        Set<Long> categories = new LinkedHashSet<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, batchId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    categories.add(rs.getLong("category_id"));
                }
            }
            return Collections.unmodifiableSet(categories);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load batch category scope metadata.", ex);
        }
    }

    Long loadAssetCategoryId(Connection connection, long assetId) {
        String sql = """
                SELECT at.category_id
                FROM individual_asset ia
                INNER JOIN asset_type at ON at.asset_type_id = ia.asset_type_id
                WHERE ia.asset_id = ?
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, assetId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getLong("category_id") : null;
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load individual asset category.", ex);
        }
    }

    long countBatches(
            Connection connection,
            InventoryCollectionScope scope,
            Long targetDepartmentId,
            M05WorkflowEnums.BulkBatchKind batchKind
    ) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM bulk_allocation_batch b WHERE 1=1");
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
                return 0L;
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
        return executeCount(connection, sql.toString(), params);
    }

    long countMovementsByAssetId(Connection connection, long assetId) {
        return executeCount(
                connection,
                "SELECT COUNT(*) FROM movement_and_custody_history WHERE asset_id = ?",
                List.of(assetId)
        );
    }

    long countMovements(
            Connection connection,
            InventoryCollectionScope scope,
            Long assetId,
            M05WorkflowEnums.InventoryMovementEventType eventType,
            Long custodianUserId
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*)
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
        return executeCount(connection, sql.toString(), params);
    }

    long countTransfers(
            Connection connection,
            InventoryCollectionScope scope,
            M05WorkflowEnums.TransferStatus statusFilter,
            M05WorkflowEnums.TransferMode modeFilter,
            Long sourceDepartmentId,
            Long destinationDepartmentId,
            LocalDate overdueAsOfInstitutionalDate
    ) {
        return countTransfers(
                connection, scope, null, statusFilter, modeFilter,
                sourceDepartmentId, destinationDepartmentId, overdueAsOfInstitutionalDate);
    }

    long countTransfers(
            Connection connection,
            InventoryCollectionScope scope,
            Long assetIdFilter,
            M05WorkflowEnums.TransferStatus statusFilter,
            M05WorkflowEnums.TransferMode modeFilter,
            Long sourceDepartmentId,
            Long destinationDepartmentId,
            LocalDate overdueAsOfInstitutionalDate
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*)
                FROM asset_transfer t
                INNER JOIN individual_asset ia ON ia.asset_id = t.asset_id
                INNER JOIN asset_type at ON at.asset_type_id = ia.asset_type_id
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        if (!scope.unrestrictedGlobal()) {
            List<String> branches = new ArrayList<>();
            if (!scope.allowedDepartmentIds().isEmpty()) {
                String placeholders = String.join(", ", Collections.nCopies(scope.allowedDepartmentIds().size(), "?"));
                branches.add("t.source_department_id IN (" + placeholders + ")");
                params.addAll(scope.allowedDepartmentIds());
                branches.add("t.destination_department_id IN (" + placeholders + ")");
                params.addAll(scope.allowedDepartmentIds());
            }
            if (!scope.allowedCategoryIds().isEmpty()) {
                String placeholders = String.join(", ", Collections.nCopies(scope.allowedCategoryIds().size(), "?"));
                branches.add("at.category_id IN (" + placeholders + ")");
                params.addAll(scope.allowedCategoryIds());
            }
            if (scope.assignedUserId() != null) {
                branches.add("(t.source_custodian_user_id = ? OR t.destination_custodian_user_id = ?)");
                params.add(scope.assignedUserId());
                params.add(scope.assignedUserId());
            }
            if (branches.isEmpty()) {
                return 0L;
            }
            sql.append(" AND (").append(String.join(" OR ", branches)).append(")");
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
            sql.append(" AND t.status = 'ACTIVE' AND t.transfer_mode = 'TEMPORARY' AND t.expected_return_date < ?");
            params.add(overdueAsOfInstitutionalDate);
        }
        return executeCount(connection, sql.toString(), params);
    }

    private static List<AssetTransferApprovalDto> mapApprovalDtos(List<AssetTransferApprovalRecord> records) {
        if (records.isEmpty()) {
            return List.of();
        }
        List<AssetTransferApprovalDto> out = new ArrayList<>(records.size());
        for (AssetTransferApprovalRecord r : records) {
            out.add(new AssetTransferApprovalDto(
                    r.approvalId(),
                    r.transferId(),
                    M05ServiceSupport.toContract(r.approvalPhase()),
                    M05ServiceSupport.toContract(r.requiredParty()),
                    M05ServiceSupport.toContract(r.decision()),
                    r.decidedByUserId(),
                    r.decidedByPersonId(),
                    r.decisionNotes(),
                    r.requestId(),
                    r.decidedAtUtc()
            ));
        }
        return Collections.unmodifiableList(out);
    }

    private static long executeCount(Connection connection, String sql, List<Object> params) {
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Object param : params) {
                stmt.setObject(idx++, param);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to execute count query.", ex);
        }
    }

    private static Map<Long, String> loadDepartmentNames(Connection connection, Collection<Long> ids) {
        return loadNames(connection, ids, "SELECT department_id, department_name FROM department WHERE department_id IN (%s)");
    }

    private static Map<Long, String> loadLocationNames(Connection connection, Collection<Long> ids) {
        return loadNames(connection, ids, "SELECT location_id, location_name FROM location WHERE location_id IN (%s)");
    }

    private static Map<Long, String> loadUserDisplayNames(Connection connection, Collection<Long> ids) {
        return loadNames(connection, ids, "SELECT user_id, display_name FROM user_account WHERE user_id IN (%s)");
    }

    private static Map<Long, String> loadNames(Connection connection, Collection<Long> ids, String sqlTemplate) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        String placeholders = ids.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = sqlTemplate.formatted(placeholders);
        Map<Long, String> map = new LinkedHashMap<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : ids) {
                stmt.setLong(idx++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    map.put(rs.getLong(1), rs.getString(2));
                }
            }
            return map;
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load display names.", ex);
        }
    }

    private static Map<Long, AssetHeaderInfo> loadAssetHeaders(Connection connection, Collection<Long> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = assetIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = """
                SELECT ia.asset_id, ia.asset_tag, at.category_id
                FROM individual_asset ia
                INNER JOIN asset_type at ON at.asset_type_id = ia.asset_type_id
                WHERE ia.asset_id IN (%s)
                """.formatted(placeholders);
        Map<Long, AssetHeaderInfo> map = new LinkedHashMap<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : assetIds) {
                stmt.setLong(idx++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    map.put(rs.getLong("asset_id"), new AssetHeaderInfo(
                            rs.getLong("asset_id"),
                            rs.getString("asset_tag"),
                            rs.getLong("category_id")
                    ));
                }
            }
            return map;
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to load individual asset headers.", ex);
        }
    }

    record AssetHeaderInfo(long assetId, String assetTag, long categoryId) {
    }
}
