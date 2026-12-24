package et.edu.dbu.iams.server.reporting;

import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationsContracts;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Role-scoped aggregate dashboard and RFC 4180 CSV report exporter (FR-RPT-01..03, SRS Table 6.1).
 */
public class ReportingService {

    private final TransactionManager txManager;

    public ReportingService(TransactionManager txManager) {
        this.txManager = Objects.requireNonNull(txManager);
    }

    public OperationsContracts.DashboardSummaryResponse dashboardSummary(AuthenticatedPrincipal principal) {
        boolean global = principal.roles().contains(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR)
                || principal.roles().contains(OperationalRoleCode.ASSET_MANAGER);
        boolean deptScoped = !global && !principal.departmentIds().isEmpty();

        return txManager.executeInTransaction(conn -> {
            String assetWhere = global ? "1=1"
                    : (deptScoped ? "responsible_department_id IN (" + ph(principal.departmentIds().size()) + ")"
                    : "individual_custodian_user_id = ?");
            List<Object> assetParams = global ? List.of()
                    : (deptScoped ? new ArrayList<>(principal.departmentIds()) : List.of(principal.userId()));

            long total = countWhere(conn, "individual_asset", assetWhere, assetParams);
            long inService = countWhere(conn, "individual_asset", assetWhere + " AND operational_state='IN_SERVICE'", assetParams);
            long underMnt = countWhere(conn, "individual_asset", assetWhere + " AND operational_state='UNDER_MAINTENANCE'", assetParams);
            long retired = countWhere(conn, "individual_asset", assetWhere + " AND operational_state='RETIRED'", assetParams);
            long held = countWhere(conn, "individual_asset", assetWhere + " AND reviewer_hold_active=1", assetParams);
            long allocated = countWhere(conn, "individual_asset", assetWhere + " AND allocation_state='ALLOCATED'", assetParams);
            long poolAvail = global ? countWhere(conn, "individual_asset",
                    "operational_state='IN_SERVICE' AND allocation_state='UNALLOCATED' AND reviewer_hold_active=0 AND asset_condition IN ('NEW','GOOD','FAIR')", List.of()) : 0L;

            long stockOnHand = (global || deptScoped)
                    ? sumCol(conn, "SELECT COALESCE(SUM(on_hand_quantity),0) FROM quantity_stock_bucket WHERE " + assetWhere, assetParams)
                    : 0L;
            long stockReserved = (global || deptScoped)
                    ? sumCol(conn, "SELECT COALESCE(SUM(reserved_quantity),0) FROM quantity_stock_bucket WHERE " + assetWhere, assetParams)
                    : 0L;

            long openPrv = global ? countWhere(conn, "provision_request", "approval_state IN ('DRAFT','DEPARTMENT_REVIEW','ASSET_REVIEW','NEEDS_CLARIFICATION')", List.of())
                    : (deptScoped ? countWhere(conn, "provision_request", "primary_department_id IN (" + ph(principal.departmentIds().size()) + ") AND approval_state IN ('DRAFT','DEPARTMENT_REVIEW','ASSET_REVIEW','NEEDS_CLARIFICATION')", assetParams)
                    : countWhere(conn, "provision_request", "requester_user_id = ? AND approval_state IN ('DRAFT','DEPARTMENT_REVIEW','ASSET_REVIEW','NEEDS_CLARIFICATION')", List.of(principal.userId())));
            long activeRes = global ? countWhere(conn, "provision_reservation", "state IN ('ACTIVE','EXTENDED','PARTIALLY_FULFILLED')", List.of()) : 0L;
            long openInc = global ? countWhere(conn, "incident_report", "status IN ('OPEN','UNDER_REVIEW','MAINTENANCE_LINKED')", List.of())
                    : (deptScoped ? sumCol(conn, "SELECT COUNT(*) FROM incident_report i JOIN individual_asset ia ON ia.asset_id=i.asset_id WHERE i.status IN ('OPEN','UNDER_REVIEW','MAINTENANCE_LINKED') AND (ia.responsible_department_id IN (" + ph(principal.departmentIds().size()) + ") OR i.reported_by_user_id=?)",
                            concat(assetParams, principal.userId()))
                    : countWhere(conn, "incident_report", "status IN ('OPEN','UNDER_REVIEW','MAINTENANCE_LINKED') AND reported_by_user_id = ?", List.of(principal.userId())));
            long openMnt = global ? countWhere(conn, "maintenance_task", "status IN ('AWAITING_ASSIGNMENT','SCHEDULED','IN_PROGRESS')", List.of())
                    : (deptScoped ? sumCol(conn, "SELECT COUNT(*) FROM maintenance_task m JOIN individual_asset ia ON ia.asset_id=m.asset_id WHERE m.status IN ('AWAITING_ASSIGNMENT','SCHEDULED','IN_PROGRESS') AND ia.responsible_department_id IN (" + ph(principal.departmentIds().size()) + ")", assetParams)
                    : countWhere(conn, "maintenance_task", "status IN ('AWAITING_ASSIGNMENT','SCHEDULED','IN_PROGRESS') AND assigned_tech_user_id = ?", List.of(principal.userId())));
            long pendingDsp = global ? countWhere(conn, "disposal_record", "status IN ('PROPOSED','APPROVED')", List.of()) : 0L;
            long unreadNotif = countWhere(conn, "notification", "recipient_user_id = ? AND acknowledged_at_utc IS NULL", List.of(principal.userId()));

            List<OperationsContracts.DashboardSummaryResponse.CategoryCountItem> byCat = new ArrayList<>();
            String catSql = """
                    SELECT ac.category_name, COUNT(*) AS cnt
                    FROM individual_asset ia
                    JOIN asset_type at ON at.asset_type_id = ia.asset_type_id
                    JOIN asset_category ac ON ac.category_id = at.category_id
                    WHERE """ + " " + qualifyAssetWhere(assetWhere) + " GROUP BY ac.category_name ORDER BY cnt DESC";
            try (PreparedStatement ps = conn.prepareStatement(catSql)) {
                bind(ps, assetParams);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) byCat.add(new OperationsContracts.DashboardSummaryResponse.CategoryCountItem(rs.getString(1), rs.getLong(2)));
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to load category breakdown.", ex);
            }

            List<OperationsContracts.DashboardSummaryResponse.DepartmentCountItem> byDept = new ArrayList<>();
            String deptSql = """
                    SELECT COALESCE(d.department_name, 'Central Institutional Pool') AS dname, COUNT(*) AS cnt
                    FROM individual_asset ia
                    LEFT JOIN department d ON d.department_id = ia.responsible_department_id
                    WHERE """ + " " + qualifyAssetWhere(assetWhere) + " GROUP BY dname ORDER BY cnt DESC";
            try (PreparedStatement ps = conn.prepareStatement(deptSql)) {
                bind(ps, assetParams);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) byDept.add(new OperationsContracts.DashboardSummaryResponse.DepartmentCountItem(rs.getString(1), rs.getLong(2)));
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to load department breakdown.", ex);
            }

            return new OperationsContracts.DashboardSummaryResponse(
                    total, inService, underMnt, retired, held, allocated, poolAvail,
                    stockOnHand, stockReserved, openPrv, activeRes, openInc, openMnt, pendingDsp,
                    unreadNotif, byCat, byDept);
        });
    }

    public String exportCsvReport(AuthenticatedPrincipal principal, String family, Long departmentIdFilter) {
        String key = family == null ? "" : family.trim().toLowerCase();
        boolean isAdmin = principal.roles().contains(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR);
        boolean isMgr = principal.roles().contains(OperationalRoleCode.ASSET_MANAGER);
        boolean isDeptSup = principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR);
        if (!et.edu.dbu.iams.server.authorization.RolePermissionCatalog.permissionsForRoles(principal.roles()).contains(Permission.REPORT_VIEW)) {
            throw ApiException.forbidden("Insufficient permissions to export reports.");
        }
        if (departmentIdFilter != null && !isAdmin && !isMgr && !principal.departmentIds().contains(departmentIdFilter)) {
            throw ApiException.forbidden("Cannot export reports for a department outside your assignment.");
        }
        if ("acquisitions".equals(key) && !isAdmin && !isMgr) {
            throw ApiException.forbidden("Acquisition & Cost reports are restricted to Administrators and Asset Managers.");
        }

        return txManager.executeInTransaction(conn -> switch (key) {
            case "inventory" -> buildInventoryCsv(conn, isAdmin || isMgr, principal, departmentIdFilter);
            case "accountability" -> buildAccountabilityCsv(conn, isAdmin || isMgr, principal, departmentIdFilter);
            case "operational" -> buildOperationalCsv(conn, isAdmin || isMgr, principal, departmentIdFilter);
            case "acquisitions" -> buildAcquisitionsCsv(conn);
            default -> throw ApiException.notFound("Unknown report family: " + family);
        });
    }

    private String buildInventoryCsv(Connection conn, boolean global, AuthenticatedPrincipal p, Long deptFilter) {
        StringBuilder sb = new StringBuilder("asset_tag,serial_number,category,type,department,location,operational_state,condition,allocation_state,reviewer_hold\r\n");
        StringBuilder sql = new StringBuilder("""
                SELECT ia.asset_tag, ia.serial_number, ac.category_name, at.type_name,
                       COALESCE(d.department_name,'Central Pool') AS dept, l.location_name,
                       ia.operational_state, ia.asset_condition, ia.allocation_state, ia.reviewer_hold_active
                FROM individual_asset ia
                JOIN asset_type at ON at.asset_type_id=ia.asset_type_id
                JOIN asset_category ac ON ac.category_id=at.category_id
                LEFT JOIN department d ON d.department_id=ia.responsible_department_id
                JOIN location l ON l.location_id=ia.location_id
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        if (deptFilter != null) { sql.append(" AND ia.responsible_department_id=? "); params.add(deptFilter); }
        else if (!global) {
            if (!p.departmentIds().isEmpty()) { sql.append(" AND ia.responsible_department_id IN (" + ph(p.departmentIds().size()) + ") "); params.addAll(p.departmentIds()); }
            else { sql.append(" AND ia.individual_custodian_user_id=? "); params.add(p.userId()); }
        }
        sql.append(" ORDER BY ia.asset_tag ASC LIMIT 5000");
        return appendRows(conn, sql.toString(), params, sb, 10);
    }

    private String buildAccountabilityCsv(Connection conn, boolean global, AuthenticatedPrincipal p, Long deptFilter) {
        StringBuilder sb = new StringBuilder("event_type,asset_tag,from_dept,to_dept,to_location,to_state,condition,occurred_at_utc,reason\r\n");
        StringBuilder sql = new StringBuilder("""
                SELECT h.event_type, ia.asset_tag, COALESCE(d1.department_name,'Central Pool'), COALESCE(d2.department_name,'Central Pool'),
                       l.location_name, h.to_allocation_state, h.asset_condition_at_event, h.occurred_at_utc, h.reason
                FROM movement_and_custody_history h
                JOIN individual_asset ia ON ia.asset_id=h.asset_id
                LEFT JOIN department d1 ON d1.department_id=h.from_department_id
                LEFT JOIN department d2 ON d2.department_id=h.to_department_id
                JOIN location l ON l.location_id=h.to_location_id
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        if (deptFilter != null) { sql.append(" AND (h.from_department_id=? OR h.to_department_id=?) "); params.add(deptFilter); params.add(deptFilter); }
        else if (!global) {
            if (!p.departmentIds().isEmpty()) {
                sql.append(" AND (h.from_department_id IN (" + ph(p.departmentIds().size()) + ") OR h.to_department_id IN (" + ph(p.departmentIds().size()) + ")) ");
                params.addAll(p.departmentIds());
                params.addAll(p.departmentIds());
            } else {
                sql.append(" AND (h.from_custodian_user_id=? OR h.to_custodian_user_id=?) ");
                params.add(p.userId());
                params.add(p.userId());
            }
        }
        sql.append(" ORDER BY h.occurred_at_utc DESC LIMIT 5000");
        return appendRows(conn, sql.toString(), params, sb, 9);
    }

    private String buildOperationalCsv(Connection conn, boolean global, AuthenticatedPrincipal p, Long deptFilter) {
        StringBuilder sb = new StringBuilder("request_code,department,title,approval_state,fulfillment_state,priority_rank,requester,updated_at_utc\r\n");
        StringBuilder sql = new StringBuilder("""
                SELECT pr.request_code, d.department_name, pr.title, pr.approval_state, pr.fulfillment_state,
                       pr.priority_rank, u.display_name, pr.updated_at_utc
                FROM provision_request pr
                JOIN department d ON d.department_id=pr.primary_department_id
                JOIN user_account u ON u.user_id=pr.requester_user_id
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        if (deptFilter != null) { sql.append(" AND pr.primary_department_id=? "); params.add(deptFilter); }
        else if (!global) {
            if (!p.departmentIds().isEmpty()) { sql.append(" AND pr.primary_department_id IN (" + ph(p.departmentIds().size()) + ") "); params.addAll(p.departmentIds()); }
            else { sql.append(" AND pr.requester_user_id=? "); params.add(p.userId()); }
        }
        sql.append(" ORDER BY pr.updated_at_utc DESC LIMIT 5000");
        return appendRows(conn, sql.toString(), params, sb, 8);
    }

    private String buildAcquisitionsCsv(Connection conn) {
        StringBuilder sb = new StringBuilder("acquisition_code,type,date,source,asset_type,effective_unit_cost,currency,expected_qty,received_qty,registered_qty\r\n");
        String sql = """
                SELECT a.acquisition_code, a.acquisition_type, a.effective_acquisition_date, a.source_details,
                       at.type_name, al.effective_unit_cost, al.effective_currency,
                       al.expected_quantity, al.cumulative_received_quantity, al.cumulative_registered_quantity
                FROM acquisition a
                JOIN acquisition_line al ON al.acquisition_id=a.acquisition_id
                JOIN asset_type at ON at.asset_type_id=al.asset_type_id
                ORDER BY a.effective_acquisition_date DESC, a.acquisition_id DESC LIMIT 5000
                """;
        return appendRows(conn, sql, List.of(), sb, 10);
    }

    private static String appendRows(Connection conn, String sql, List<Object> params, StringBuilder sb, int cols) {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    for (int c = 1; c <= cols; c++) {
                        if (c > 1) sb.append(',');
                        sb.append(csv(rs.getObject(c)));
                    }
                    sb.append("\r\n");
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to export CSV report.", ex);
        }
        return sb.toString();
    }

    private static long countWhere(Connection conn, String table, String where, List<Object> params) {
        return sumCol(conn, "SELECT COUNT(*) FROM " + table + " WHERE " + where, params);
    }

    private static long sumCol(Connection conn, String sql, List<Object> params) {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getLong(1) : 0L; }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to compute dashboard aggregate.", ex);
        }
    }

    private static void bind(PreparedStatement ps, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            Object p = params.get(i);
            if (p instanceof Long l) ps.setLong(i + 1, l);
            else ps.setString(i + 1, String.valueOf(p));
        }
    }

    private static String ph(int n) {
        return Collections.nCopies(n, "?").stream().collect(Collectors.joining(", "));
    }

    private static String qualifyAssetWhere(String assetWhere) {
        return assetWhere
                .replace("responsible_department_id", "ia.responsible_department_id")
                .replace("individual_custodian_user_id", "ia.individual_custodian_user_id");
    }

    private static List<Object> concat(List<Object> base, Object extra) {
        List<Object> out = new ArrayList<>(base);
        out.add(extra);
        return out;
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
        return (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r"))
                ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
