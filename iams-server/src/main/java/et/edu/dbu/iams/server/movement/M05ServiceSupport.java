package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApprovalDecision;
import et.edu.dbu.iams.contracts.BulkBatchKind;
import et.edu.dbu.iams.contracts.ConversionStatus;
import et.edu.dbu.iams.contracts.InventoryMovementEventType;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.TransferApprovalParty;
import et.edu.dbu.iams.contracts.TransferApprovalPhase;
import et.edu.dbu.iams.contracts.TransferMode;
import et.edu.dbu.iams.contracts.TransferStatus;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriteException;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Shared validation, normalization, eligibility, clock/overdue, enum mapping, and
 * same-transaction audit helpers for M05 business services.
 */
final class M05ServiceSupport {

    static final int DEFAULT_PAGE_SIZE = 25;
    static final int MAX_PAGE_SIZE = 100;

    private M05ServiceSupport() {
    }

    static long requirePositiveId(Long value, String field) {
        if (value == null || value <= 0) {
            throw ApiException.validation(field + " must be a positive integer.", Map.of("field", field));
        }
        return value;
    }

    static Long validateOptionalPositiveId(Long value, String field) {
        if (value == null) {
            return null;
        }
        if (value <= 0) {
            throw ApiException.validation(field + " must be a positive integer.", Map.of("field", field));
        }
        return value;
    }

    static int requirePositiveInt(Integer value, String field) {
        if (value == null || value <= 0) {
            throw ApiException.validation(field + " must be >= 1.", Map.of("field", field));
        }
        return value;
    }

    static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static String requireNonBlank(String raw, String field, int maxLength) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            throw ApiException.validation(field + " is required.", Map.of("field", field));
        }
        if (trimmed.length() > maxLength) {
            throw ApiException.validation(
                    field + " exceeds maximum length of " + maxLength + " characters.",
                    Map.of("field", field, "maxLength", maxLength)
            );
        }
        return trimmed;
    }

    static String normalizeOptionalReason(String raw, String field, int maxLength) {
        String trimmed = trimToNull(raw);
        if (trimmed != null && trimmed.length() > maxLength) {
            throw ApiException.validation(
                    field + " exceeds maximum length of " + maxLength + " characters.",
                    Map.of("field", field, "maxLength", maxLength)
            );
        }
        return trimmed;
    }

    static String normalizeOptionalBatchCode(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (upper.length() > 64) {
            throw ApiException.validation(
                    "batchCode exceeds maximum length of 64 characters.",
                    Map.of("field", "batchCode", "maxLength", 64)
            );
        }
        return upper;
    }

    static int normalizePage(Integer page) {
        if (page == null) {
            return 0;
        }
        if (page < 0) {
            throw ApiException.validation("page must be >= 0.", Map.of("field", "page"));
        }
        return page;
    }

    static int normalizeSize(Integer size) {
        if (size == null) {
            return DEFAULT_PAGE_SIZE;
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.validation(
                    "size must be between 1 and " + MAX_PAGE_SIZE + ".",
                    Map.of("field", "size")
            );
        }
        return size;
    }

    static int computeTotalPages(long totalElements, int size) {
        return totalElements <= 0 ? 0 : (int) ((totalElements + size - 1) / size);
    }

    static int currentInstitutionalYear(Clock clock, ZoneId zoneId) {
        return LocalDate.ofInstant(clock.instant(), zoneId).getYear();
    }

    static LocalDate currentInstitutionalDate(Clock clock, ZoneId zoneId) {
        return LocalDate.ofInstant(clock.instant(), zoneId);
    }

    static boolean isOverdue(AssetTransferRecord transfer, LocalDate institutionalToday) {
        return transfer.transferMode() == M05WorkflowEnums.TransferMode.TEMPORARY
                && transfer.status() == M05WorkflowEnums.TransferStatus.ACTIVE
                && transfer.expectedReturnDate() != null
                && transfer.expectedReturnDate().isBefore(institutionalToday);
    }

    static List<String> evaluateCustodianEligibility(
            Connection connection,
            UserAccountRecord lockedUser,
            long requiredDepartmentId,
            UserRoleRepository roleRepository,
            UserMembershipRepository membershipRepository
    ) {
        List<String> failures = new ArrayList<>();
        if (lockedUser == null || lockedUser.accountStatus() != AccountStatus.ACTIVE) {
            failures.add("ACCOUNT_NOT_ACTIVE");
        }
        if (lockedUser != null) {
            Set<OperationalRoleCode> roles = roleRepository.findActiveRoles(connection, lockedUser.userId());
            if (!roles.contains(OperationalRoleCode.ASSET_CUSTODIAN)) {
                failures.add("ASSET_CUSTODIAN_ROLE_MISSING");
            }
            Set<Long> depts = membershipRepository.findActiveDepartmentIds(connection, lockedUser.userId());
            if (!depts.contains(requiredDepartmentId)) {
                failures.add("DEPARTMENT_MEMBERSHIP_MISSING");
            }
        }
        return Collections.unmodifiableList(failures);
    }

    static void requireEligibleCustodian(
            Connection connection,
            UserAccountRecord lockedUser,
            long requiredDepartmentId,
            UserRoleRepository roleRepository,
            UserMembershipRepository membershipRepository,
            String contextLabel
    ) {
        List<String> failures = evaluateCustodianEligibility(
                connection, lockedUser, requiredDepartmentId, roleRepository, membershipRepository);
        if (!failures.isEmpty()) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    contextLabel + " must be an ACTIVE user with ASSET_CUSTODIAN role and active membership in the required department.",
                    Map.of(
                            "custodianUserId", lockedUser != null ? lockedUser.userId() : 0L,
                            "requiredDepartmentId", requiredDepartmentId,
                            "eligibilityFailures", failures
                    )
            );
        }
    }

    static Set<Long> findOpenTransferAssetIdsForUpdate(Connection connection, List<Long> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) {
            return Set.of();
        }
        List<Long> sorted = assetIds.stream().distinct().sorted().toList();
        String placeholders = sorted.stream().map(id -> "?").collect(Collectors.joining(", "));
        String sql = """
                SELECT transfer_id, asset_id
                FROM asset_transfer
                WHERE open_asset_lock_key IN (%s)
                ORDER BY transfer_id ASC
                FOR UPDATE
                """.formatted(placeholders);
        Set<Long> result = new LinkedHashSet<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long assetId : sorted) {
                stmt.setLong(idx++, assetId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    result.add(rs.getLong("asset_id"));
                }
            }
            return Collections.unmodifiableSet(result);
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException("Failed to verify open transfer lock status.", ex);
        }
    }

    static void auditBusiness(
            AuditWriter auditWriter,
            Connection connection,
            AuthenticatedPrincipal principal,
            Instant occurredAt,
            String actionType,
            String targetEntityType,
            String targetEntityId,
            Map<String, Object> beforeSummary,
            Map<String, Object> afterSummary,
            String reason,
            String requestId
    ) throws AuditWriteException {
        auditWriter.append(
                connection,
                AuditEvent.builder()
                        .occurredAt(occurredAt)
                        .actorType("USER")
                        .actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS)
                        .actionType(actionType)
                        .targetEntityType(targetEntityType)
                        .targetEntityId(targetEntityId)
                        .beforeSummary(beforeSummary)
                        .afterSummary(afterSummary)
                        .reason(reason)
                        .requestId(requestId)
                        .build()
        );
    }

    static BulkBatchKind toContract(M05WorkflowEnums.BulkBatchKind value) {
        return value == null ? null : BulkBatchKind.valueOf(value.name());
    }

    static M05WorkflowEnums.BulkBatchKind toInternal(BulkBatchKind value) {
        return value == null ? null : M05WorkflowEnums.BulkBatchKind.valueOf(value.name());
    }

    static TransferMode toContract(M05WorkflowEnums.TransferMode value) {
        return value == null ? null : TransferMode.valueOf(value.name());
    }

    static M05WorkflowEnums.TransferMode toInternal(TransferMode value) {
        return value == null ? null : M05WorkflowEnums.TransferMode.valueOf(value.name());
    }

    static TransferStatus toContract(M05WorkflowEnums.TransferStatus value) {
        return value == null ? null : TransferStatus.valueOf(value.name());
    }

    static M05WorkflowEnums.TransferStatus toInternal(TransferStatus value) {
        return value == null ? null : M05WorkflowEnums.TransferStatus.valueOf(value.name());
    }

    static TransferApprovalPhase toContract(M05WorkflowEnums.TransferApprovalPhase value) {
        return value == null ? null : TransferApprovalPhase.valueOf(value.name());
    }

    static TransferApprovalParty toContract(M05WorkflowEnums.TransferApprovalParty value) {
        return value == null ? null : TransferApprovalParty.valueOf(value.name());
    }

    static M05WorkflowEnums.TransferApprovalParty toInternal(TransferApprovalParty value) {
        return value == null ? null : M05WorkflowEnums.TransferApprovalParty.valueOf(value.name());
    }

    static ApprovalDecision toContract(M05WorkflowEnums.ApprovalDecision value) {
        return value == null ? null : ApprovalDecision.valueOf(value.name());
    }

    static M05WorkflowEnums.ApprovalDecision toInternal(ApprovalDecision value) {
        return value == null ? null : M05WorkflowEnums.ApprovalDecision.valueOf(value.name());
    }

    static ConversionStatus toContract(M05WorkflowEnums.ConversionStatus value) {
        return value == null ? null : ConversionStatus.valueOf(value.name());
    }

    static InventoryMovementEventType toContract(M05WorkflowEnums.InventoryMovementEventType value) {
        return value == null ? null : InventoryMovementEventType.valueOf(value.name());
    }

    static M05WorkflowEnums.InventoryMovementEventType toInternal(InventoryMovementEventType value) {
        return value == null ? null : M05WorkflowEnums.InventoryMovementEventType.valueOf(value.name());
    }
}
