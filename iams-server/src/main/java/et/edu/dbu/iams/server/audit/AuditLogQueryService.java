package et.edu.dbu.iams.server.audit;

import et.edu.dbu.iams.contracts.AuditLogListResponse;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Role-scoped read-only audit log query service (FR-AUD-03, SRS Table 3.2).
 * Admin: all logs. Asset Manager: inventory & workflow categories. Dept Supervisor: own departments'
 * actors & business rows only. All other roles: HTTP 403.
 */
public class AuditLogQueryService {

    private static final Set<String> INVENTORY_WORKFLOW_ENTITY_TYPES = Set.of(
            "ASSET_CATEGORY", "ASSET_TYPE", "ACQUISITION", "ACQUISITION_LINE", "ACQUISITION_CORRECTION_NOTE",
            "INDIVIDUAL_ASSET", "QUANTITY_STOCK_BUCKET", "BULK_ALLOCATION_BATCH", "ASSET_TRANSFER",
            "PROVISION_REQUEST", "PROVISION_REQUEST_LINE", "PROVISION_RESERVATION", "PROVISION_FULFILLMENT",
            "INCIDENT_REPORT", "MAINTENANCE_TASK", "DISPOSAL_RECORD"
    );

    private final TransactionManager txManager;
    private final AuthorizationService authService;

    public AuditLogQueryService(TransactionManager txManager, AuthorizationService authService) {
        this.txManager = Objects.requireNonNull(txManager);
        this.authService = Objects.requireNonNull(authService);
    }

    public AuditLogListResponse search(
            AuthenticatedPrincipal principal,
            String eventCategory,
            String actionType,
            String targetEntityType,
            Long actingUserId,
            Long departmentIdFilter,
            Instant fromUtc,
            Instant toUtc,
            int page,
            int size,
            String requestId
    ) {
        Set<Permission> perms = et.edu.dbu.iams.server.authorization.RolePermissionCatalog.permissionsForRoles(principal.roles());
        boolean isAdmin = perms.contains(Permission.AUDIT_READ_ALL);
        boolean isAssetMgr = perms.contains(Permission.AUDIT_READ_INVENTORY_WORKFLOW);
        boolean isDeptSup = perms.contains(Permission.AUDIT_READ_DEPARTMENT);
        if (!isAdmin && !isAssetMgr && !isDeptSup) {
            throw ApiException.forbidden("Insufficient permissions to inspect audit logs.");
        }
        if (departmentIdFilter != null && !isAdmin && !isAssetMgr && !principal.departmentIds().contains(departmentIdFilter)) {
            throw ApiException.forbidden("Cannot filter audit logs for a department outside your assignment.");
        }

        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 200));

        return txManager.executeInTransaction(conn -> {
            StringBuilder where = new StringBuilder(" WHERE 1=1 ");
            List<Object> params = new ArrayList<>();

            if (!isAdmin) {
                if (isAssetMgr) {
                    String ph = Collections.nCopies(INVENTORY_WORKFLOW_ENTITY_TYPES.size(), "?")
                            .stream().collect(Collectors.joining(", "));
                    where.append(" AND a.event_category = 'BUSINESS' AND a.target_entity_type IN (").append(ph).append(") ");
                    params.addAll(INVENTORY_WORKFLOW_ENTITY_TYPES);
                } else {
                    // Dept Supervisor: only rows acted by users belonging to their permanent department(s)
                    if (principal.departmentIds().isEmpty()) {
                        return new AuditLogListResponse(List.of(), safePage, safeSize, 0, 0);
                    }
                    String ph = Collections.nCopies(principal.departmentIds().size(), "?")
                            .stream().collect(Collectors.joining(", "));
                    where.append(" AND a.acting_user_id IN (SELECT udm.user_id FROM user_department_membership udm "
                            + "WHERE udm.revoked_at_utc IS NULL AND udm.department_id IN (").append(ph).append(")) ");
                    params.addAll(principal.departmentIds());
                }
            }
            if (departmentIdFilter != null) {
                where.append(" AND a.acting_user_id IN (SELECT udm.user_id FROM user_department_membership udm "
                        + "WHERE udm.revoked_at_utc IS NULL AND udm.department_id = ?) ");
                params.add(departmentIdFilter);
            }
            if (eventCategory != null && !eventCategory.isBlank()) {
                where.append(" AND a.event_category = ? ");
                params.add(eventCategory.trim().toUpperCase());
            }
            if (actionType != null && !actionType.isBlank()) {
                where.append(" AND a.action_type LIKE ? ");
                params.add("%" + actionType.trim().toUpperCase() + "%");
            }
            if (targetEntityType != null && !targetEntityType.isBlank()) {
                where.append(" AND a.target_entity_type = ? ");
                params.add(targetEntityType.trim().toUpperCase());
            }
            if (actingUserId != null) {
                where.append(" AND a.acting_user_id = ? ");
                params.add(actingUserId);
            }
            if (fromUtc != null) {
                where.append(" AND a.occurred_at_utc >= ? ");
                params.add(fromUtc);
            }
            if (toUtc != null) {
                where.append(" AND a.occurred_at_utc <= ? ");
                params.add(toUtc);
            }

            List<AuditLogListResponse.AuditLogEntryDto> items = new ArrayList<>();
            String sql = "SELECT a.* FROM audit_log a " + where
                    + " ORDER BY a.occurred_at_utc DESC, a.event_id DESC LIMIT ? OFFSET ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                int i = bind(ps, params);
                ps.setInt(i++, safeSize);
                ps.setInt(i, safePage * safeSize);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long uid = rs.getLong("acting_user_id");
                        Long nullableUid = rs.wasNull() ? null : uid;
                        items.add(new AuditLogListResponse.AuditLogEntryDto(
                                rs.getLong("event_id"),
                                JdbcSupport.getUtcInstant(rs, "occurred_at_utc"),
                                rs.getString("actor_type"),
                                nullableUid,
                                rs.getString("institutional_person_id"),
                                rs.getString("event_category"),
                                rs.getString("action_type"),
                                rs.getString("target_entity_type"),
                                rs.getString("target_entity_id"),
                                rs.getString("before_summary"),
                                rs.getString("after_summary"),
                                rs.getString("reason"),
                                rs.getString("request_id")
                        ));
                    }
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to query audit log.", ex);
            }

            long total = 0L;
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM audit_log a " + where)) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) total = rs.getLong(1);
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to count audit log rows.", ex);
            }
            int pages = total == 0 ? 0 : (int) ((total + safeSize - 1) / safeSize);
            return new AuditLogListResponse(items, safePage, safeSize, total, pages);
        });
    }

    private static int bind(PreparedStatement ps, List<Object> params) throws SQLException {
        int i = 1;
        for (Object p : params) {
            if (p instanceof Long l) ps.setLong(i++, l);
            else if (p instanceof Instant ins) JdbcSupport.setUtcTimestamp(ps, i++, ins);
            else ps.setString(i++, String.valueOf(p));
        }
        return i;
    }

    public static String toCsv(List<AuditLogListResponse.AuditLogEntryDto> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("event_id,occurred_at_utc,actor_type,acting_user_id,person_id,category,action,entity_type,entity_id,reason,request_id\r\n");
        for (AuditLogListResponse.AuditLogEntryDto r : rows) {
            sb.append(r.eventId()).append(',')
                    .append(csv(r.occurredAtUtc())).append(',')
                    .append(csv(r.actorType())).append(',')
                    .append(csv(r.actingUserId())).append(',')
                    .append(csv(r.institutionalPersonId())).append(',')
                    .append(csv(r.eventCategory())).append(',')
                    .append(csv(r.actionType())).append(',')
                    .append(csv(r.targetEntityType())).append(',')
                    .append(csv(r.targetEntityId())).append(',')
                    .append(csv(r.reason())).append(',')
                    .append(csv(r.requestId())).append("\r\n");
        }
        return sb.toString();
    }

    private static String csv(Object v) {
        if (v == null) return "";
        String s = String.valueOf(v);
        if (v instanceof String && !s.isEmpty()) {
            char first = s.charAt(0);
            if (first == '=' || first == '+' || first == '@' || first == '\t' || first == '\r') {
                s = "'" + s;
            }
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
