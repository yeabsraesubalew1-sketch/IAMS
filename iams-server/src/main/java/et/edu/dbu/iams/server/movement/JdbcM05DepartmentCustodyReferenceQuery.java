package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.server.integration.DepartmentCustodyReferenceQuery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Concrete M05 implementation of {@link DepartmentCustodyReferenceQuery} executing strictly in
 * {@code individual_asset ASC (Level 13 FOR UPDATE) -> asset_transfer ASC (Level 14 FOR UPDATE)}
 * order under caller-held {@code governance_lock (1)} and {@code user_account (2)}.
 *
 * <p>Distinguishes ordinary current individual custody, temporary-return restored custody,
 * {@code DISPATCHED} destination-custodian responsibility, and {@code ACTIVE} temporary
 * destination-custodian responsibility while never blocking solely due to an immutable
 * {@code source_custodian_user_id} snapshot.
 */
public final class JdbcM05DepartmentCustodyReferenceQuery implements DepartmentCustodyReferenceQuery {

    @Override
    public DepartmentCustodyReferences findAndLockBlockingReferences(
            Connection connection,
            long userId,
            Set<Long> removedDepartmentIds
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        if (removedDepartmentIds == null || removedDepartmentIds.isEmpty()) {
            return DepartmentCustodyReferences.empty();
        }
        TreeSet<Long> sortedDeptIds = new TreeSet<>(removedDepartmentIds);
        String deptPlaceholders = sortedDeptIds.stream().map(id -> "?").collect(Collectors.joining(", "));

        // 1. Level 13: Lock active current individual_asset rows dependent on removed departments
        Map<Long, String> lockedAssetTags = new LinkedHashMap<>();
        String assetSql = """
                SELECT asset_id, asset_tag
                FROM individual_asset
                WHERE individual_custodian_user_id = ?
                  AND operational_state <> 'RETIRED'
                  AND responsible_department_id IN (%s)
                ORDER BY asset_id ASC
                FOR UPDATE
                """.formatted(deptPlaceholders);
        try (PreparedStatement stmt = connection.prepareStatement(assetSql)) {
            stmt.setLong(1, userId);
            int idx = 2;
            for (Long deptId : sortedDeptIds) {
                stmt.setLong(idx++, deptId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    lockedAssetTags.put(rs.getLong("asset_id"), rs.getString("asset_tag"));
                }
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException(
                    "Failed to lock department-dependent individual asset custody.", ex);
        }

        // 2. Level 14: Lock relevant asset_transfer rows in one ascending transfer_id ASC pass
        List<String> dispatchedCodes = new ArrayList<>();
        List<String> activeTemporaryCodes = new ArrayList<>();
        Set<Long> restoredAssetIds = new LinkedHashSet<>();

        StringBuilder transferSql = new StringBuilder("""
                SELECT transfer_id, transfer_code, status, transfer_mode, asset_id,
                       source_custodian_user_id, destination_custodian_user_id, destination_department_id
                FROM asset_transfer
                WHERE (
                    destination_custodian_user_id = ?
                    AND destination_department_id IN (%s)
                    AND status IN ('DISPATCHED', 'ACTIVE')
                )
                """.formatted(deptPlaceholders));
        if (!lockedAssetTags.isEmpty()) {
            String assetPlaceholders = lockedAssetTags.keySet().stream()
                    .map(id -> "?").collect(Collectors.joining(", "));
            transferSql.append("""
                    OR (
                        asset_id IN (%s)
                        AND status = 'RETURNED'
                        AND transfer_mode = 'TEMPORARY'
                        AND source_custodian_user_id = ?
                    )
                    """.formatted(assetPlaceholders));
        }
        transferSql.append(" ORDER BY transfer_id ASC FOR UPDATE");

        try (PreparedStatement stmt = connection.prepareStatement(transferSql.toString())) {
            int idx = 1;
            stmt.setLong(idx++, userId);
            for (Long deptId : sortedDeptIds) {
                stmt.setLong(idx++, deptId);
            }
            if (!lockedAssetTags.isEmpty()) {
                for (Long assetId : lockedAssetTags.keySet()) {
                    stmt.setLong(idx++, assetId);
                }
                stmt.setLong(idx, userId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String status = rs.getString("status");
                    String mode = rs.getString("transfer_mode");
                    long assetId = rs.getLong("asset_id");
                    String code = rs.getString("transfer_code");
                    Long dstCust = rs.getObject("destination_custodian_user_id", Long.class);
                    long dstDept = rs.getLong("destination_department_id");
                    Long srcCust = rs.getObject("source_custodian_user_id", Long.class);

                    if ("DISPATCHED".equals(status) && dstCust != null && dstCust == userId
                            && sortedDeptIds.contains(dstDept)) {
                        dispatchedCodes.add(code);
                    } else if ("ACTIVE".equals(status) && "TEMPORARY".equals(mode)
                            && dstCust != null && dstCust == userId && sortedDeptIds.contains(dstDept)) {
                        activeTemporaryCodes.add(code);
                    } else if ("RETURNED".equals(status) && "TEMPORARY".equals(mode)
                            && srcCust != null && srcCust == userId && lockedAssetTags.containsKey(assetId)) {
                        restoredAssetIds.add(assetId);
                    }
                }
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException(
                    "Failed to lock department-dependent asset transfer custody.", ex);
        }

        List<String> currentCustodyTags = new ArrayList<>();
        List<String> restoredCustodyTags = new ArrayList<>();
        for (Map.Entry<Long, String> entry : lockedAssetTags.entrySet()) {
            if (restoredAssetIds.contains(entry.getKey())) {
                restoredCustodyTags.add(entry.getValue());
            } else {
                currentCustodyTags.add(entry.getValue());
            }
        }

        return new DepartmentCustodyReferences(
                Collections.unmodifiableList(currentCustodyTags),
                Collections.unmodifiableList(restoredCustodyTags),
                Collections.unmodifiableList(dispatchedCodes),
                Collections.unmodifiableList(activeTemporaryCodes)
        );
    }
}
