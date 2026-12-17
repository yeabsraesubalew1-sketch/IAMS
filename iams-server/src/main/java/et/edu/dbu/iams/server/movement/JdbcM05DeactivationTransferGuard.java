package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.server.integration.DeactivationTransferGuard;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Concrete M05 implementation of {@link DeactivationTransferGuard}.
 *
 * <p>Executes a single globally ascending {@code SELECT ... FROM asset_transfer ... ORDER BY transfer_id ASC FOR UPDATE}
 * locking pass at Level 14 covering both dispatched destination-custodian assignments and pending
 * supervisor department-party approval slots before evaluating either check. Evaluates target
 * eligibility first (requester SoD &amp; {@code uk_ata_phase_person}) per pending slot, then
 * checks alternative active eligible {@code DEPARTMENT_SUPERVISOR} coverage (Category B vs C).
 */
public final class JdbcM05DeactivationTransferGuard implements DeactivationTransferGuard {

    @Override
    public DeactivationTransferBlocks lockAndEvaluateTransferBlocks(
            Connection connection,
            DeactivationTransferCheck check
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(check, "check must not be null");

        boolean checkDispatched = check.checkDispatchedDestinationCustody();
        TreeSet<Long> targetDeptIds = check.checkSupervisorResponsibilities()
                ? new TreeSet<>(check.targetUserDepartmentIds())
                : new TreeSet<>();
        boolean checkSupervisor = check.checkSupervisorResponsibilities() && !targetDeptIds.isEmpty();

        if (!checkDispatched && !checkSupervisor) {
            return DeactivationTransferBlocks.none();
        }

        // 1. Lock ALL Level 14 candidate asset_transfer rows in one globally ascending query
        List<LockedCandidate> lockedCandidates = lockCombinedCandidatesAscending(
                connection, check.targetUserId(), checkDispatched, checkSupervisor, targetDeptIds);
        if (lockedCandidates.isEmpty()) {
            return DeactivationTransferBlocks.none();
        }

        // 2. Evaluate both checks independently strictly AFTER all Level 14 locks are acquired
        Set<String> dispatchedCodes = new LinkedHashSet<>();
        Set<String> supervisorBlockingCodes = new LinkedHashSet<>();
        String targetPersonCanonical = check.targetPersonIdCanonical().trim().toUpperCase(Locale.ROOT);

        for (LockedCandidate candidate : lockedCandidates) {
            if (checkDispatched
                    && "DISPATCHED".equals(candidate.status())
                    && candidate.destinationCustodianUserId() != null
                    && candidate.destinationCustodianUserId() == check.targetUserId()) {
                dispatchedCodes.add(candidate.transferCode());
            }

            if (!checkSupervisor || candidate.approvalPhase() == null) {
                continue;
            }
            Set<String> phaseDeciders = loadCanonicalPhaseDeciders(
                    connection, candidate.transferId(), candidate.approvalPhase());
            List<Long> pendingTargetDepts = new ArrayList<>(2);
            if (!candidate.sendingDecided() && targetDeptIds.contains(candidate.sourceDepartmentId())) {
                pendingTargetDepts.add(candidate.sourceDepartmentId());
            }
            if (!candidate.receivingDecided() && targetDeptIds.contains(candidate.destinationDepartmentId())) {
                pendingTargetDepts.add(candidate.destinationDepartmentId());
            }

            for (Long pendingDeptId : pendingTargetDepts) {
                boolean targetEligible = !targetPersonCanonical.equals(candidate.requesterPersonCanonical())
                        && !phaseDeciders.contains(targetPersonCanonical);
                if (!targetEligible) {
                    continue;
                }
                boolean alternativeExists = existsAlternativeEligibleSupervisor(
                        connection,
                        pendingDeptId,
                        check.targetUserId(),
                        candidate.requesterPersonCanonical(),
                        candidate.transferId(),
                        candidate.approvalPhase()
                );
                if (!alternativeExists) {
                    supervisorBlockingCodes.add(candidate.transferCode());
                }
            }
        }

        return new DeactivationTransferBlocks(
                Collections.unmodifiableList(new ArrayList<>(dispatchedCodes)),
                Collections.unmodifiableList(new ArrayList<>(supervisorBlockingCodes))
        );
    }

    private static List<LockedCandidate> lockCombinedCandidatesAscending(
            Connection connection,
            long targetUserId,
            boolean checkDispatched,
            boolean checkSupervisor,
            TreeSet<Long> targetDeptIds
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT t.transfer_id,
                       t.transfer_code,
                       t.status,
                       t.source_department_id,
                       t.destination_department_id,
                       t.destination_custodian_user_id,
                       CASE
                           WHEN t.status = 'REQUESTED' THEN 'INITIAL_TRANSFER'
                           WHEN t.status = 'ACTIVE' AND t.transfer_mode = 'TEMPORARY' AND t.conversion_status = 'PENDING'
                               THEN 'PERMANENT_CONVERSION'
                           ELSE NULL
                       END AS approval_phase,
                       UPPER(TRIM(CASE
                           WHEN t.status = 'REQUESTED' THEN t.requested_by_person_id
                           ELSE t.conversion_requested_by_person_id
                       END)) AS requester_person_canonical,
                       EXISTS (
                           SELECT 1 FROM asset_transfer_approval a
                           WHERE a.transfer_id = t.transfer_id
                             AND a.approval_phase = (CASE WHEN t.status = 'REQUESTED' THEN 'INITIAL_TRANSFER' ELSE 'PERMANENT_CONVERSION' END)
                             AND a.required_party = 'SENDING_DEPARTMENT'
                       ) AS sending_decided,
                       EXISTS (
                           SELECT 1 FROM asset_transfer_approval a
                           WHERE a.transfer_id = t.transfer_id
                             AND a.approval_phase = (CASE WHEN t.status = 'REQUESTED' THEN 'INITIAL_TRANSFER' ELSE 'PERMANENT_CONVERSION' END)
                             AND a.required_party = 'RECEIVING_DEPARTMENT'
                       ) AS receiving_decided
                FROM asset_transfer t
                WHERE (
                """);

        List<String> branches = new ArrayList<>(2);
        if (checkDispatched) {
            branches.add("(t.status = 'DISPATCHED' AND t.destination_custodian_user_id = ?)");
        }
        if (checkSupervisor) {
            String placeholders = targetDeptIds.stream().map(id -> "?").collect(Collectors.joining(", "));
            branches.add("""
                    (
                        (
                            t.status = 'REQUESTED'
                            AND (
                                (t.source_department_id IN (%1$s) AND NOT EXISTS (
                                    SELECT 1 FROM asset_transfer_approval a
                                    WHERE a.transfer_id = t.transfer_id
                                      AND a.approval_phase = 'INITIAL_TRANSFER'
                                      AND a.required_party = 'SENDING_DEPARTMENT'
                                ))
                                OR
                                (t.destination_department_id IN (%1$s) AND NOT EXISTS (
                                    SELECT 1 FROM asset_transfer_approval a
                                    WHERE a.transfer_id = t.transfer_id
                                      AND a.approval_phase = 'INITIAL_TRANSFER'
                                      AND a.required_party = 'RECEIVING_DEPARTMENT'
                                ))
                            )
                        ) OR (
                            t.status = 'ACTIVE' AND t.transfer_mode = 'TEMPORARY' AND t.conversion_status = 'PENDING'
                            AND (
                                (t.source_department_id IN (%1$s) AND NOT EXISTS (
                                    SELECT 1 FROM asset_transfer_approval a
                                    WHERE a.transfer_id = t.transfer_id
                                      AND a.approval_phase = 'PERMANENT_CONVERSION'
                                      AND a.required_party = 'SENDING_DEPARTMENT'
                                ))
                                OR
                                (t.destination_department_id IN (%1$s) AND NOT EXISTS (
                                    SELECT 1 FROM asset_transfer_approval a
                                    WHERE a.transfer_id = t.transfer_id
                                      AND a.approval_phase = 'PERMANENT_CONVERSION'
                                      AND a.required_party = 'RECEIVING_DEPARTMENT'
                                ))
                            )
                        )
                    )
                    """.formatted(placeholders));
        }

        sql.append(String.join(" OR ", branches)).append(") ORDER BY t.transfer_id ASC FOR UPDATE");

        List<LockedCandidate> rows = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            if (checkDispatched) {
                stmt.setLong(idx++, targetUserId);
            }
            if (checkSupervisor) {
                for (int repeat = 0; repeat < 4; repeat++) {
                    for (Long deptId : targetDeptIds) {
                        stmt.setLong(idx++, deptId);
                    }
                }
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    rows.add(new LockedCandidate(
                            rs.getLong("transfer_id"),
                            rs.getString("transfer_code"),
                            rs.getString("status"),
                            rs.getLong("source_department_id"),
                            rs.getLong("destination_department_id"),
                            rs.getObject("destination_custodian_user_id", Long.class),
                            rs.getString("approval_phase"),
                            rs.getString("requester_person_canonical"),
                            rs.getInt("sending_decided") == 1,
                            rs.getInt("receiving_decided") == 1
                    ));
                }
            }
            return rows;
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException(
                    "Failed to lock open transfers for user deactivation.", ex);
        }
    }

    private static Set<String> loadCanonicalPhaseDeciders(
            Connection connection,
            long transferId,
            String approvalPhase
    ) {
        String sql = """
                SELECT UPPER(TRIM(decided_by_person_id)) AS person_canonical
                FROM asset_transfer_approval
                WHERE transfer_id = ? AND approval_phase = ?
                """;
        Set<String> deciders = new LinkedHashSet<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, transferId);
            stmt.setString(2, approvalPhase);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    deciders.add(rs.getString("person_canonical"));
                }
            }
            return deciders;
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to inspect transfer phase approvers.", ex);
        }
    }

    private static boolean existsAlternativeEligibleSupervisor(
            Connection connection,
            long pendingDepartmentId,
            long targetUserId,
            String requesterPersonCanonical,
            long transferId,
            String approvalPhase
    ) {
        String sql = """
                SELECT 1
                FROM user_account u
                INNER JOIN user_role_assignment ura
                        ON ura.user_id = u.user_id AND ura.revoked_at_utc IS NULL
                INNER JOIN operational_role r
                        ON r.role_id = ura.role_id AND r.role_code = 'DEPARTMENT_SUPERVISOR'
                INNER JOIN user_department_membership m
                        ON m.user_id = u.user_id AND m.department_id = ? AND m.revoked_at_utc IS NULL
                WHERE u.user_id <> ?
                  AND u.account_status = 'ACTIVE'
                  AND u.institutional_person_id_canonical <> ?
                  AND NOT EXISTS (
                      SELECT 1
                      FROM asset_transfer_approval a2
                      WHERE a2.transfer_id = ?
                        AND a2.approval_phase = ?
                        AND UPPER(TRIM(a2.decided_by_person_id)) = u.institutional_person_id_canonical
                  )
                LIMIT 1
                """;
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, pendingDepartmentId);
            stmt.setLong(2, targetUserId);
            stmt.setString(3, requesterPersonCanonical);
            stmt.setLong(4, transferId);
            stmt.setString(5, approvalPhase);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException(
                    "Failed to evaluate alternative active department supervisors.", ex);
        }
    }

    private record LockedCandidate(
            long transferId,
            String transferCode,
            String status,
            long sourceDepartmentId,
            long destinationDepartmentId,
            Long destinationCustodianUserId,
            String approvalPhase,
            String requesterPersonCanonical,
            boolean sendingDecided,
            boolean receivingDecided
    ) {
    }
}
