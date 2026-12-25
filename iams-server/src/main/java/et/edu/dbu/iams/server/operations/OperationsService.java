package et.edu.dbu.iams.server.operations;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.OperationsContracts;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriteException;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.JdbcSupport;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.NotificationPublisher;
import et.edu.dbu.iams.server.integration.NotificationRecipientSupport;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
import et.edu.dbu.iams.server.inventory.IndividualAssetRepository;
import et.edu.dbu.iams.server.inventory.QuantityStockBucketRecord;
import et.edu.dbu.iams.server.inventory.QuantityStockRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Cohesive M09/M10 operational service for Incidents, Reviewer Holds ({@code FR-INC-01..02}),
 * 5-state Maintenance Tasks ({@code FR-MNT-01..03}), and Controlled Asset Disposal ({@code FR-DSP-01..04}).
 * All inventory mutations execute exclusively through M04 gateways in strict lock order.
 */
public class OperationsService {

    private final TransactionManager txManager;
    private final IndividualAssetRepository assetRepo;
    private final QuantityStockRepository stockRepo;
    private final InventoryAssetLifecycleGateway assetGateway;
    private final StockLedgerGateway stockGateway;
    private final UserRoleRepository roleRepo;
    private final AuthorizationService authService;
    private final AuditWriter auditWriter;
    private final Clock clock;
    private final ZoneId timezone;
    private volatile NotificationPublisher notificationPublisher = NotificationPublisher.NO_OP;

    public void setNotificationPublisher(NotificationPublisher notificationPublisher) {
        this.notificationPublisher = notificationPublisher != null
                ? notificationPublisher
                : NotificationPublisher.NO_OP;
    }

    public OperationsService(
            TransactionManager txManager,
            IndividualAssetRepository assetRepo,
            QuantityStockRepository stockRepo,
            InventoryAssetLifecycleGateway assetGateway,
            StockLedgerGateway stockGateway,
            UserRoleRepository roleRepo,
            AuthorizationService authService,
            AuditWriter auditWriter,
            Clock clock,
            ZoneId timezone
    ) {
        this.txManager = Objects.requireNonNull(txManager);
        this.assetRepo = Objects.requireNonNull(assetRepo);
        this.stockRepo = Objects.requireNonNull(stockRepo);
        this.assetGateway = Objects.requireNonNull(assetGateway);
        this.stockGateway = Objects.requireNonNull(stockGateway);
        this.roleRepo = Objects.requireNonNull(roleRepo);
        this.authService = Objects.requireNonNull(authService);
        this.auditWriter = Objects.requireNonNull(auditWriter);
        this.clock = Objects.requireNonNull(clock);
        this.timezone = Objects.requireNonNull(timezone);
    }

    // ==================== INCIDENTS (FR-INC-01, FR-INC-02) ====================

    public OperationsContracts.IncidentListResponse listIncidents(AuthenticatedPrincipal principal, String statusFilter) {
        boolean global = principal.roles().contains(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR)
                || principal.roles().contains(OperationalRoleCode.ASSET_MANAGER);
        return txManager.executeInTransaction(conn -> {
            StringBuilder sql = new StringBuilder("""
                    SELECT i.*, a.asset_tag, u.display_name AS reporter_name
                    FROM incident_report i
                    JOIN individual_asset a ON a.asset_id = i.asset_id
                    JOIN user_account u ON u.user_id = i.reported_by_user_id
                    WHERE 1=1
                    """);
            List<Object> params = new ArrayList<>();
            if (!global) {
                if (principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR) && !principal.departmentIds().isEmpty()) {
                    sql.append(" AND (a.responsible_department_id IN (")
                            .append(ph(principal.departmentIds().size())).append(") OR i.reported_by_user_id = ?) ");
                    params.addAll(principal.departmentIds());
                    params.add(principal.userId());
                } else {
                    sql.append(" AND i.reported_by_user_id = ? ");
                    params.add(principal.userId());
                }
            }
            if (statusFilter != null && !statusFilter.isBlank()) {
                sql.append(" AND i.status = ? ");
                params.add(statusFilter.trim().toUpperCase());
            }
            sql.append(" ORDER BY i.created_at_utc DESC, i.incident_id DESC LIMIT 200 ");
            List<OperationsContracts.IncidentDto> items = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) items.add(mapIncident(rs));
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to list incidents.", ex);
            }
            return new OperationsContracts.IncidentListResponse(items);
        });
    }

    public OperationsContracts.IncidentDto createIncident(
            AuthenticatedPrincipal principal,
            OperationsContracts.CreateIncidentRequest req,
            String corrId
    ) {
        authService.requireAuthorized(principal, Permission.INCIDENT_REPORT, ResourceScope.global(),
                SeparationOfDutiesContext.none(), "INCIDENT_REPORT", "NEW", corrId);
        if (req == null || req.assetId() <= 0 || isBlank(req.incidentType()) || isBlank(req.description())) {
            throw ApiException.validation("assetId, incidentType, and description are required.");
        }
        Instant now = clock.instant();
        LocalDate incDate = req.incidentDate() != null ? req.incidentDate() : now.atZone(timezone).toLocalDate();

        return txManager.executeInTransaction(conn -> {
            IndividualAssetRecord asset = assetRepo.findById(conn, req.assetId())
                    .orElseThrow(() -> ApiException.notFound("Asset not found."));
            List<Long> candidateRecipients = new ArrayList<>();
            candidateRecipients.addAll(NotificationRecipientSupport.findActiveUsersWithRole(
                    conn, "ASSET_MANAGER", principal.userId(), null));
            if (asset.responsibleDepartmentId() != null) {
                candidateRecipients.addAll(NotificationRecipientSupport.findActiveSupervisorsForDepartment(
                        conn, asset.responsibleDepartmentId(), principal.userId()));
            }
            List<Long> lockedRecipients = NotificationRecipientSupport.lockActiveUsersAscending(conn, candidateRecipients);
            String code = nextCode(conn, "INCIDENT", "INC", incDate.getYear());
            long id;
            String sql = """
                    INSERT INTO incident_report (
                        incident_code, asset_id, incident_type, incident_date, location_id,
                        description, external_ref, status, reviewer_hold_placed,
                        reported_by_user_id, version, created_at_utc, updated_at_utc
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, 'OPEN', 0, ?, 0, ?, ?)
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, code);
                ps.setLong(2, asset.assetId());
                ps.setString(3, req.incidentType().trim().toUpperCase());
                ps.setDate(4, Date.valueOf(incDate));
                setNullableLong(ps, 5, req.locationId() != null ? req.locationId() : asset.locationId());
                ps.setString(6, req.description().trim());
                setNullableString(ps, 7, req.externalRef());
                ps.setLong(8, principal.userId());
                JdbcSupport.setUtcTimestamp(ps, 9, now);
                JdbcSupport.setUtcTimestamp(ps, 10, now);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) { keys.next(); id = keys.getLong(1); }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to create incident report.", ex);
            }
            // Level 17: notify Asset Managers & owning department Supervisors strictly before Level 20 audit.
            if (!lockedRecipients.isEmpty()) {
                notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                        "INC_REPORT:" + id,
                        lockedRecipients,
                        "INCIDENT_REPORTED",
                        "INCIDENT_REPORT",
                        id,
                        "New Incident Reported: " + asset.assetTag(),
                        code + " (" + req.incidentType().trim().toUpperCase() + ") reported by "
                                + principal.displayName() + ": " + req.description().trim(),
                        now
                ));
            }
            // FR-INC-01: Operational State stays unchanged on submit
            audit(conn, principal, "INCIDENT_REPORTED", "INCIDENT_REPORT", id,
                    Map.of("incidentCode", code, "assetTag", asset.assetTag(), "type", req.incidentType()),
                    req.description().trim(), corrId, now);
            return loadIncident(conn, id);
        });
    }

    public OperationsContracts.IncidentDto actOnIncident(
            AuthenticatedPrincipal principal,
            long incidentId,
            OperationsContracts.IncidentActionRequest req,
            String corrId
    ) {
        if (req == null || isBlank(req.action())) {
            throw ApiException.validation("action is required.");
        }
        String action = req.action().trim().toUpperCase();
        Instant now = clock.instant();

        return txManager.executeInTransaction(conn -> {
            OperationsContracts.IncidentDto pre = loadIncident(conn, incidentId);
            IndividualAssetRecord asset = assetRepo.findById(conn, pre.assetId()).orElseThrow();
            boolean isReleaseHold = "RELEASE_HOLD".equals(action);
            if (isReleaseHold) {
                authService.requireAuthorized(principal, Permission.INCIDENT_HOLD_RELEASE,
                        asset.responsibleDepartmentId() != null ? ResourceScope.forDepartment(asset.responsibleDepartmentId()) : ResourceScope.global(),
                        SeparationOfDutiesContext.none(), "INCIDENT_REPORT", String.valueOf(incidentId), corrId);
            } else {
                authService.requireAuthorized(principal, Permission.INCIDENT_REVIEW_HOLD,
                        asset.responsibleDepartmentId() != null ? ResourceScope.forDepartment(asset.responsibleDepartmentId()) : ResourceScope.global(),
                        SeparationOfDutiesContext.none(), "INCIDENT_REPORT", String.valueOf(incidentId), corrId);
            }

            if ("PLACE_HOLD".equals(action) || "RELEASE_HOLD".equals(action)) {
                String reason = requireReason(req.reason());
                boolean place = "PLACE_HOLD".equals(action);
                // Pre-lock Levels 2..13 (including reporter for M07 alert) BEFORE Level 16 update.
                List<Long> reporterLock = pre.reportedByUserId() != principal.userId()
                        ? List.of(pre.reportedByUserId()) : List.of();
                InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                        assetGateway.lockDependenciesAndTypesForUpdate(conn,
                                new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                        List.of(principal.userId()), reporterLock, List.of(),
                                        List.of(), List.of(), List.of(), List.of(), List.of(pre.assetId())));
                IndividualAssetRecord lockedAsset = locked.assets().get(0);
                String nextStatus = place ? "UNDER_REVIEW" : pre.status();
                updateIncident(conn, incidentId, req.expectedVersion(), nextStatus, place,
                        place ? pre.resolutionNotes() : reason, principal.userId(), now, false);
                assetGateway.updatePreLockedAssetState(conn, locked, new InventoryAssetLifecycleGateway.AssetStateMutation(
                        lockedAsset.assetId(), lockedAsset.operationalState(), lockedAsset.condition(),
                        lockedAsset.allocationState(), place, place ? reason : null,
                        lockedAsset.responsibleDepartmentId(), lockedAsset.individualCustodianUserId(),
                        lockedAsset.locationId(), lockedAsset.verificationState(),
                        lockedAsset.lastVerifiedAtUtc(), lockedAsset.retiredAtUtc(), principal.userId(), now));
                if (!reporterLock.isEmpty()) {
                    notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                            (place ? "INC_HOLD:" : "INC_RELEASE:") + incidentId + ":" + req.expectedVersion(),
                            reporterLock,
                            place ? "REVIEWER_HOLD_PLACED" : "REVIEWER_HOLD_RELEASED",
                            "INCIDENT_REPORT",
                            incidentId,
                            (place ? "Reviewer Hold Placed: " : "Reviewer Hold Released: ") + pre.assetTag(),
                            pre.incidentCode() + " updated by " + principal.displayName() + ". Reason: " + reason,
                            now
                    ));
                }
                audit(conn, principal, place ? "REVIEWER_HOLD_PLACED" : "REVIEWER_HOLD_RELEASED",
                        "INCIDENT_REPORT", incidentId,
                        Map.of("incidentCode", pre.incidentCode(), "assetTag", pre.assetTag(), "holdActive", place),
                        reason, corrId, now);
                return loadIncident(conn, incidentId);
            }

            String nextStatus = switch (action) {
                case "START_REVIEW" -> "UNDER_REVIEW";
                case "RESOLVE" -> "RESOLVED";
                case "DISMISS" -> "DISMISSED";
                case "CLOSE" -> "CLOSED";
                default -> throw ApiException.validation("Unknown incident action: " + action);
            };
            String reason = ("RESOLVE".equals(action) || "DISMISS".equals(action) || "CLOSE".equals(action))
                    ? requireReason(req.reason()) : optional(req.reason());
            boolean closing = "RESOLVED".equals(nextStatus) || "DISMISSED".equals(nextStatus) || "CLOSED".equals(nextStatus);
            updateIncident(conn, incidentId, req.expectedVersion(), nextStatus, pre.reviewerHoldPlaced(),
                    reason, principal.userId(), now, closing);
            audit(conn, principal, "INCIDENT_" + action, "INCIDENT_REPORT", incidentId,
                    Map.of("incidentCode", pre.incidentCode(), "toStatus", nextStatus),
                    reason != null ? reason : action, corrId, now);
            return loadIncident(conn, incidentId);
        });
    }

    // ==================== 5-STATE MAINTENANCE TASKS (FR-MNT-01..03) ====================

    public OperationsContracts.MaintenanceListResponse listMaintenanceTasks(AuthenticatedPrincipal principal, String statusFilter) {
        Set<Permission> perms = et.edu.dbu.iams.server.authorization.RolePermissionCatalog.permissionsForRoles(principal.roles());
        boolean canViewAll = perms.contains(Permission.MAINTENANCE_MANAGE)
                || principal.roles().contains(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR);
        boolean canViewOwn = perms.contains(Permission.MAINTENANCE_EXECUTE);
        if (!canViewAll && !canViewOwn && !perms.contains(Permission.MAINTENANCE_READ)) {
            throw ApiException.forbidden("Insufficient permissions to view maintenance tasks.");
        }
        return txManager.executeInTransaction(conn -> {
            StringBuilder sql = new StringBuilder("""
                    SELECT m.*, a.asset_tag, u.display_name AS tech_name
                    FROM maintenance_task m
                    JOIN individual_asset a ON a.asset_id = m.asset_id
                    LEFT JOIN user_account u ON u.user_id = m.assigned_tech_user_id
                    WHERE 1=1
                    """);
            List<Object> params = new ArrayList<>();
            if (!canViewAll) {
                if (principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR) && !principal.departmentIds().isEmpty()) {
                    sql.append(" AND a.responsible_department_id IN (").append(ph(principal.departmentIds().size())).append(") ");
                    params.addAll(principal.departmentIds());
                } else {
                    sql.append(" AND m.assigned_tech_user_id = ? ");
                    params.add(principal.userId());
                }
            }
            if (statusFilter != null && !statusFilter.isBlank()) {
                sql.append(" AND m.status = ? ");
                params.add(statusFilter.trim().toUpperCase());
            }
            sql.append(" ORDER BY m.created_at_utc DESC, m.task_id DESC LIMIT 200 ");
            List<OperationsContracts.MaintenanceTaskDto> items = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) items.add(mapMaintenance(rs));
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to list maintenance tasks.", ex);
            }
            return new OperationsContracts.MaintenanceListResponse(items);
        });
    }

    public OperationsContracts.MaintenanceTaskDto createMaintenanceTask(
            AuthenticatedPrincipal principal,
            OperationsContracts.CreateMaintenanceTaskRequest req,
            String corrId
    ) {
        authService.requireAuthorized(principal, Permission.MAINTENANCE_MANAGE, ResourceScope.global(),
                SeparationOfDutiesContext.none(), "MAINTENANCE_TASK", "NEW", corrId);
        if (req == null || req.assetId() <= 0 || isBlank(req.title()) || isBlank(req.problemDescription())) {
            throw ApiException.validation("assetId, title, and problemDescription are required.");
        }
        Instant now = clock.instant();
        return txManager.executeInTransaction(conn -> {
            // Pre-lock Levels 2..13 before Level 16 insert + pre-locked asset state update
            List<Long> extraUsers = req.assignedTechUserId() != null ? List.of(req.assignedTechUserId()) : List.of();
            InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                    assetGateway.lockDependenciesAndTypesForUpdate(conn,
                            new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                    List.of(principal.userId()), extraUsers, List.of(),
                                    List.of(), List.of(), List.of(), List.of(), List.of(req.assetId())));
            IndividualAssetRecord asset = locked.assets().get(0);
            if (asset.operationalState() == OperationalState.RETIRED) {
                throw ApiException.conflict("Retired assets cannot receive maintenance tasks.");
            }
            String initialStatus = req.assignedTechUserId() != null ? "SCHEDULED" : "AWAITING_ASSIGNMENT";
            if (req.assignedTechUserId() != null) {
                validateTechnician(conn, req.assignedTechUserId());
            }
            String code = nextCode(conn, "MAINTENANCE", "MNT", now.atZone(timezone).getYear());
            long id;
            String sql = """
                    INSERT INTO maintenance_task (
                        task_code, asset_id, incident_id, status, title, problem_description,
                        assigned_tech_user_id, scheduled_date, created_by_user_id,
                        version, created_at_utc, updated_at_utc
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, code);
                ps.setLong(2, asset.assetId());
                setNullableLong(ps, 3, req.incidentId());
                ps.setString(4, initialStatus);
                ps.setString(5, req.title().trim());
                ps.setString(6, req.problemDescription().trim());
                setNullableLong(ps, 7, req.assignedTechUserId());
                if (req.scheduledDate() != null) ps.setDate(8, Date.valueOf(req.scheduledDate()));
                else ps.setNull(8, Types.DATE);
                ps.setLong(9, principal.userId());
                JdbcSupport.setUtcTimestamp(ps, 10, now);
                JdbcSupport.setUtcTimestamp(ps, 11, now);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) { keys.next(); id = keys.getLong(1); }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to create maintenance task.", ex);
            }
            if (req.incidentId() != null) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE incident_report SET status = 'MAINTENANCE_LINKED', updated_at_utc = ? WHERE incident_id = ?")) {
                    JdbcSupport.setUtcTimestamp(ps, 1, now);
                    ps.setLong(2, req.incidentId());
                    ps.executeUpdate();
                } catch (SQLException ex) {
                    throw new DatabaseException("Failed to link incident to maintenance task.", ex);
                }
            }
            if ("SCHEDULED".equals(initialStatus)) {
                assetGateway.updatePreLockedAssetState(conn, locked, new InventoryAssetLifecycleGateway.AssetStateMutation(
                        asset.assetId(), OperationalState.UNDER_MAINTENANCE, asset.condition(),
                        asset.allocationState(), asset.reviewerHoldActive(), asset.reviewerHoldReason(),
                        asset.responsibleDepartmentId(), asset.individualCustodianUserId(),
                        asset.locationId(), asset.verificationState(), asset.lastVerifiedAtUtc(),
                        null, principal.userId(), now));
            }
            if (req.assignedTechUserId() != null && req.assignedTechUserId() != principal.userId()) {
                notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                        "MNT_ASSIGN:" + id,
                        List.of(req.assignedTechUserId()),
                        "MAINTENANCE_TASK_ASSIGNED",
                        "MAINTENANCE_TASK",
                        id,
                        "Maintenance Assigned: " + asset.assetTag(),
                        code + " (" + req.title().trim() + ") assigned by " + principal.displayName() + ".",
                        now
                ));
            }
            audit(conn, principal, "MAINTENANCE_TASK_CREATED", "MAINTENANCE_TASK", id,
                    Map.of("taskCode", code, "assetTag", asset.assetTag(), "status", initialStatus),
                    req.title().trim(), corrId, now);
            return loadMaintenance(conn, id);
        });
    }

    public OperationsContracts.MaintenanceTaskDto actOnMaintenanceTask(
            AuthenticatedPrincipal principal,
            long taskId,
            OperationsContracts.MaintenanceActionRequest req,
            String corrId
    ) {
        if (req == null || isBlank(req.action())) {
            throw ApiException.validation("action is required.");
        }
        String action = req.action().trim().toUpperCase();
        Instant now = clock.instant();

        return txManager.executeInTransaction(conn -> {
            OperationsContracts.MaintenanceTaskDto task = loadMaintenance(conn, taskId);
            List<Long> extraUsers = (req.assignedTechUserId() != null && "ASSIGN".equals(action))
                    ? List.of(req.assignedTechUserId()) : List.of();
            InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                    assetGateway.lockDependenciesAndTypesForUpdate(conn,
                            new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                    List.of(principal.userId()), extraUsers, List.of(),
                                    List.of(), List.of(), List.of(), List.of(), List.of(task.assetId())));
            IndividualAssetRecord asset = locked.assets().get(0);
            switch (action) {
                case "ASSIGN" -> {
                    authService.requireAuthorized(principal, Permission.MAINTENANCE_MANAGE, ResourceScope.global(),
                            SeparationOfDutiesContext.none(), "MAINTENANCE_TASK", String.valueOf(taskId), corrId);
                    if (!"AWAITING_ASSIGNMENT".equals(task.status()) && !"SCHEDULED".equals(task.status())) {
                        throw ApiException.conflict("Cannot assign technician in state " + task.status());
                    }
                    if (req.assignedTechUserId() == null) throw ApiException.validation("assignedTechUserId is required.");
                    validateTechnician(conn, req.assignedTechUserId());
                    execTaskUpdate(conn,
                            "UPDATE maintenance_task SET status='SCHEDULED', assigned_tech_user_id=?, scheduled_date=?, version=version+1, updated_at_utc=? WHERE task_id=? AND version=?",
                            ps -> {
                                ps.setLong(1, req.assignedTechUserId());
                                if (req.scheduledDate() != null) ps.setDate(2, Date.valueOf(req.scheduledDate()));
                                else ps.setNull(2, Types.DATE);
                                JdbcSupport.setUtcTimestamp(ps, 3, now);
                                ps.setLong(4, taskId);
                                ps.setLong(5, req.expectedVersion());
                            });
                    assetGateway.updatePreLockedAssetState(conn, locked, new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset.assetId(), OperationalState.UNDER_MAINTENANCE, asset.condition(),
                            asset.allocationState(), asset.reviewerHoldActive(), asset.reviewerHoldReason(),
                            asset.responsibleDepartmentId(), asset.individualCustodianUserId(),
                            asset.locationId(), asset.verificationState(), asset.lastVerifiedAtUtc(),
                            null, principal.userId(), now));
                }
                case "START" -> {
                    if (task.assignedTechUserId() == null || task.assignedTechUserId() != principal.userId()) {
                        throw ApiException.forbidden("Only the assigned Technician can start this maintenance task.");
                    }
                    if (!"SCHEDULED".equals(task.status())) {
                        throw ApiException.conflict("Only SCHEDULED maintenance tasks can move to IN_PROGRESS.");
                    }
                    execTaskUpdate(conn,
                            "UPDATE maintenance_task SET status='IN_PROGRESS', started_at_utc=?, version=version+1, updated_at_utc=? WHERE task_id=? AND version=?",
                            ps -> {
                                JdbcSupport.setUtcTimestamp(ps, 1, now);
                                JdbcSupport.setUtcTimestamp(ps, 2, now);
                                ps.setLong(3, taskId);
                                ps.setLong(4, req.expectedVersion());
                            });
                }
                case "COMPLETE" -> {
                    authService.requireAuthorized(principal, Permission.MAINTENANCE_MANAGE, ResourceScope.global(),
                            SeparationOfDutiesContext.none(), "MAINTENANCE_TASK", String.valueOf(taskId), corrId);
                    if (!"IN_PROGRESS".equals(task.status())) {
                        throw ApiException.conflict("Only IN_PROGRESS tasks can be completed and verified.");
                    }
                    String outcome = isBlank(req.outcome()) ? "REPAIRED" : req.outcome().trim().toUpperCase();
                    AssetCondition newCond = req.updatedCondition() != null
                            ? req.updatedCondition()
                            : ("BEYOND_REPAIR".equals(outcome) ? AssetCondition.UNUSABLE : AssetCondition.GOOD);
                    execTaskUpdate(conn,
                            "UPDATE maintenance_task SET status='COMPLETED', work_notes=?, parts_cost=?, outcome=?, updated_condition=?, verified_by_user_id=?, completed_at_utc=?, version=version+1, updated_at_utc=? WHERE task_id=? AND version=?",
                            ps -> {
                                setNullableString(ps, 1, req.workNotes());
                                if (req.partsCost() != null) ps.setBigDecimal(2, req.partsCost()); else ps.setNull(2, Types.DECIMAL);
                                ps.setString(3, outcome);
                                ps.setString(4, newCond.name());
                                ps.setLong(5, principal.userId());
                                JdbcSupport.setUtcTimestamp(ps, 6, now);
                                JdbcSupport.setUtcTimestamp(ps, 7, now);
                                ps.setLong(8, taskId);
                                ps.setLong(9, req.expectedVersion());
                            });
                    if (task.incidentId() != null) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "UPDATE incident_report SET status='CLOSED', closed_at_utc=?, reviewer_hold_placed=0, updated_at_utc=? WHERE incident_id=?")) {
                            JdbcSupport.setUtcTimestamp(ps, 1, now);
                            JdbcSupport.setUtcTimestamp(ps, 2, now);
                            ps.setLong(3, task.incidentId());
                            ps.executeUpdate();
                        } catch (SQLException ex) {
                            throw new DatabaseException("Failed to close linked incident.", ex);
                        }
                    }
                    boolean otherActiveHold = hasOtherActiveReviewerHold(conn, asset.assetId(), task.incidentId());
                    assetGateway.updatePreLockedAssetState(conn, locked, new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset.assetId(), OperationalState.IN_SERVICE, newCond,
                            asset.allocationState(), otherActiveHold, otherActiveHold ? asset.reviewerHoldReason() : null,
                            asset.responsibleDepartmentId(), asset.individualCustodianUserId(),
                            asset.locationId(), asset.verificationState(), asset.lastVerifiedAtUtc(),
                            null, principal.userId(), now));
                }
                case "CANCEL" -> {
                    authService.requireAuthorized(principal, Permission.MAINTENANCE_MANAGE, ResourceScope.global(),
                            SeparationOfDutiesContext.none(), "MAINTENANCE_TASK", String.valueOf(taskId), corrId);
                    if (!"AWAITING_ASSIGNMENT".equals(task.status()) && !"SCHEDULED".equals(task.status())) {
                        throw ApiException.conflict("Only AWAITING_ASSIGNMENT or SCHEDULED tasks can be cancelled.");
                    }
                    String reason = requireReason(req.reason());
                    execTaskUpdate(conn,
                            "UPDATE maintenance_task SET status='CANCELLED', cancel_reason=?, version=version+1, updated_at_utc=? WHERE task_id=? AND version=?",
                            ps -> {
                                ps.setString(1, reason);
                                JdbcSupport.setUtcTimestamp(ps, 2, now);
                                ps.setLong(3, taskId);
                                ps.setLong(4, req.expectedVersion());
                            });
                    assetGateway.updatePreLockedAssetState(conn, locked, new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset.assetId(), OperationalState.IN_SERVICE, asset.condition(),
                            asset.allocationState(), asset.reviewerHoldActive(), asset.reviewerHoldReason(),
                            asset.responsibleDepartmentId(), asset.individualCustodianUserId(),
                            asset.locationId(), asset.verificationState(), asset.lastVerifiedAtUtc(),
                            null, principal.userId(), now));
                }
                default -> throw ApiException.validation("Unknown maintenance action: " + action);
            }
            audit(conn, principal, "MAINTENANCE_" + action, "MAINTENANCE_TASK", taskId,
                    Map.of("taskCode", task.taskCode(), "assetTag", task.assetTag(), "action", action),
                    optional(req.reason() != null ? req.reason() : req.workNotes()), corrId, now);
            return loadMaintenance(conn, taskId);
        });
    }

    // ==================== CONTROLLED DISPOSAL (FR-DSP-01..04) ====================

    public OperationsContracts.DisposalListResponse listDisposals(AuthenticatedPrincipal principal, String statusFilter) {
        if (!et.edu.dbu.iams.server.authorization.RolePermissionCatalog.permissionsForRoles(principal.roles()).contains(Permission.DISPOSAL_READ)) {
            throw ApiException.forbidden("Insufficient permissions to view disposal records.");
        }
        return txManager.executeInTransaction(conn -> {
            StringBuilder sql = new StringBuilder("""
                    SELECT d.*, a.asset_tag, u1.display_name AS proposer_name, u2.display_name AS approver_name
                    FROM disposal_record d
                    LEFT JOIN individual_asset a ON a.asset_id = d.asset_id
                    JOIN user_account u1 ON u1.user_id = d.proposed_by_user_id
                    LEFT JOIN user_account u2 ON u2.user_id = d.approved_by_user_id
                    WHERE 1=1
                    """);
            List<Object> params = new ArrayList<>();
            if (statusFilter != null && !statusFilter.isBlank()) {
                sql.append(" AND d.status = ? ");
                params.add(statusFilter.trim().toUpperCase());
            }
            sql.append(" ORDER BY d.created_at_utc DESC, d.disposal_id DESC LIMIT 200 ");
            List<OperationsContracts.DisposalRecordDto> items = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) items.add(mapDisposal(rs));
                }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to list disposal records.", ex);
            }
            return new OperationsContracts.DisposalListResponse(items);
        });
    }

    public OperationsContracts.DisposalRecordDto proposeDisposal(
            AuthenticatedPrincipal principal,
            OperationsContracts.CreateDisposalRequest req,
            String corrId
    ) {
        authService.requireAuthorized(principal, Permission.DISPOSAL_PROPOSE_COMPLETE, ResourceScope.global(),
                SeparationOfDutiesContext.none(), "DISPOSAL_RECORD", "NEW", corrId);
        if (req == null || isBlank(req.targetKind()) || isBlank(req.disposalReason()) || isBlank(req.disposalMethod())) {
            throw ApiException.validation("targetKind, disposalReason, and disposalMethod are required.");
        }
        String kind = req.targetKind().trim().toUpperCase();
        Instant now = clock.instant();
        return txManager.executeInTransaction(conn -> {
            List<Long> adminRecipients = NotificationRecipientSupport.lockActiveUsersAscending(
                    conn,
                    NotificationRecipientSupport.findActiveUsersWithRole(
                            conn, "INSTITUTIONAL_ADMINISTRATOR",
                            principal.userId(), principal.institutionalPersonIdCanonical()));
            if ("INDIVIDUAL_ASSET".equals(kind)) {
                if (req.assetId() == null) throw ApiException.validation("assetId is required.");
                IndividualAssetRecord asset = assetRepo.findById(conn, req.assetId())
                        .orElseThrow(() -> ApiException.notFound("Asset not found."));
                verifyZeroActiveCommitmentsForDisposal(conn, asset);
            } else if ("QUANTITY_STOCK".equals(kind)) {
                if (req.stockBucketId() == null || req.disposalQuantity() < 1) {
                    throw ApiException.validation("stockBucketId and positive disposalQuantity are required.");
                }
                QuantityStockBucketRecord bucket = stockRepo.findBucketRecordById(conn, req.stockBucketId())
                        .orElseThrow(() -> ApiException.notFound("Stock bucket not found."));
                if (req.disposalQuantity() > bucket.availableQuantity()) {
                    throw ApiException.conflict("Disposal quantity exceeds unreserved stock balance.");
                }
            } else {
                throw ApiException.validation("targetKind must be INDIVIDUAL_ASSET or QUANTITY_STOCK.");
            }
            String code = nextCode(conn, "DISPOSAL", "DSP", now.atZone(timezone).getYear());
            long id;
            String sql = """
                    INSERT INTO disposal_record (
                        disposal_code, target_kind, asset_id, stock_bucket_id, disposal_quantity,
                        disposal_reason, disposal_method, recovery_value, currency, notes, status,
                        proposed_by_user_id, proposed_by_person_id, version, created_at_utc, updated_at_utc
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PROPOSED', ?, ?, 0, ?, ?)
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, code);
                ps.setString(2, kind);
                setNullableLong(ps, 3, "INDIVIDUAL_ASSET".equals(kind) ? req.assetId() : null);
                setNullableLong(ps, 4, "QUANTITY_STOCK".equals(kind) ? req.stockBucketId() : null);
                ps.setInt(5, "INDIVIDUAL_ASSET".equals(kind) ? 1 : req.disposalQuantity());
                ps.setString(6, req.disposalReason().trim().toUpperCase());
                ps.setString(7, req.disposalMethod().trim());
                if (req.recoveryValue() != null) ps.setBigDecimal(8, req.recoveryValue()); else ps.setNull(8, Types.DECIMAL);
                setNullableString(ps, 9, req.currency());
                setNullableString(ps, 10, req.notes());
                ps.setLong(11, principal.userId());
                ps.setString(12, principal.institutionalPersonId());
                JdbcSupport.setUtcTimestamp(ps, 13, now);
                JdbcSupport.setUtcTimestamp(ps, 14, now);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) { keys.next(); id = keys.getLong(1); }
            } catch (SQLException ex) {
                throw new DatabaseException("Failed to propose disposal.", ex);
            }
            if (!adminRecipients.isEmpty()) {
                notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                        "DSP_PROPOSE:" + id,
                        adminRecipients,
                        "DISPOSAL_PROPOSED",
                        "DISPOSAL_RECORD",
                        id,
                        "Disposal Pending Approval",
                        code + " (" + req.disposalReason().trim().toUpperCase() + ") proposed by "
                                + principal.displayName() + " awaits administrator review.",
                        now
                ));
            }
            audit(conn, principal, "DISPOSAL_PROPOSED", "DISPOSAL_RECORD", id,
                    Map.of("disposalCode", code, "targetKind", kind, "reason", req.disposalReason()),
                    optional(req.notes()), corrId, now);
            return loadDisposal(conn, id);
        });
    }

    public OperationsContracts.DisposalRecordDto actOnDisposal(
            AuthenticatedPrincipal principal,
            long disposalId,
            OperationsContracts.DisposalActionRequest req,
            String corrId
    ) {
        if (req == null || isBlank(req.action())) {
            throw ApiException.validation("action is required.");
        }
        String action = req.action().trim().toUpperCase();
        Instant now = clock.instant();

        return txManager.executeInTransaction(conn -> {
            OperationsContracts.DisposalRecordDto d = loadDisposal(conn, disposalId);
            List<Long> proposerNotify = d.proposedByUserId() != principal.userId()
                    ? List.of(d.proposedByUserId()) : List.of();
            if ("APPROVE".equals(action) || "REJECT".equals(action) || ("COMPLETE".equals(action) && !"INDIVIDUAL_ASSET".equals(d.targetKind()))) {
                proposerNotify = NotificationRecipientSupport.lockActiveUsersAscending(conn, proposerNotify);
            }
            switch (action) {
                case "APPROVE", "REJECT" -> {
                    String proposerPerson = loadDisposalProposerPersonId(conn, disposalId);
                    authService.requireAuthorized(principal, Permission.DISPOSAL_APPROVE, ResourceScope.global(),
                            SeparationOfDutiesContext.distinctFromActors(Set.of(d.proposedByUserId()), Set.of(proposerPerson)),
                            "DISPOSAL_RECORD", String.valueOf(disposalId), corrId);
                    if (!"PROPOSED".equals(d.status())) {
                        throw ApiException.conflict("Only PROPOSED disposals can be approved or rejected.");
                    }
                    if ("APPROVE".equals(action) && "INDIVIDUAL_ASSET".equals(d.targetKind())) {
                        verifyZeroActiveCommitmentsForDisposal(conn, assetRepo.findById(conn, d.assetId()).orElseThrow());
                    }
                    String next = "APPROVE".equals(action) ? "APPROVED" : "REJECTED";
                    execTaskUpdate(conn,
                            "UPDATE disposal_record SET status=?, approved_by_user_id=?, approved_by_person_id=?, approved_at_utc=?, decision_notes=?, version=version+1, updated_at_utc=? WHERE disposal_id=? AND version=?",
                            ps -> {
                                ps.setString(1, next);
                                ps.setLong(2, principal.userId());
                                ps.setString(3, principal.institutionalPersonId());
                                JdbcSupport.setUtcTimestamp(ps, 4, now);
                                setNullableString(ps, 5, req.notes());
                                JdbcSupport.setUtcTimestamp(ps, 6, now);
                                ps.setLong(7, disposalId);
                                ps.setLong(8, req.expectedVersion());
                            });
                }
                case "COMPLETE" -> {
                    authService.requireAuthorized(principal, Permission.DISPOSAL_PROPOSE_COMPLETE, ResourceScope.global(),
                            SeparationOfDutiesContext.none(), "DISPOSAL_RECORD", String.valueOf(disposalId), corrId);
                    if (!"APPROVED".equals(d.status())) {
                        throw ApiException.conflict("Disposal must be APPROVED before physical completion.");
                    }
                    if ("INDIVIDUAL_ASSET".equals(d.targetKind())) {
                        InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                                assetGateway.lockDependenciesAndTypesForUpdate(conn,
                                        new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                                List.of(principal.userId()), proposerNotify, List.of(),
                                                List.of(), List.of(), List.of(), List.of(), List.of(d.assetId())));
                        IndividualAssetRecord asset = locked.assets().get(0);
                        verifyZeroActiveCommitmentsForDisposal(conn, asset);
                        execTaskUpdate(conn,
                                "UPDATE disposal_record SET status='COMPLETED', completed_by_user_id=?, completed_at_utc=?, completion_notes=?, version=version+1, updated_at_utc=? WHERE disposal_id=? AND version=?",
                                ps -> {
                                    ps.setLong(1, principal.userId());
                                    JdbcSupport.setUtcTimestamp(ps, 2, now);
                                    setNullableString(ps, 3, req.notes());
                                    JdbcSupport.setUtcTimestamp(ps, 4, now);
                                    ps.setLong(5, disposalId);
                                    ps.setLong(6, req.expectedVersion());
                                });
                        assetGateway.updatePreLockedAssetState(conn, locked, new InventoryAssetLifecycleGateway.AssetStateMutation(
                                asset.assetId(), OperationalState.RETIRED, asset.condition(),
                                AllocationState.UNALLOCATED, false, null, null, null,
                                asset.locationId(), asset.verificationState(), asset.lastVerifiedAtUtc(),
                                now, principal.userId(), now));
                    } else {
                        execTaskUpdate(conn,
                                "UPDATE disposal_record SET status='COMPLETED', completed_by_user_id=?, completed_at_utc=?, completion_notes=?, version=version+1, updated_at_utc=? WHERE disposal_id=? AND version=?",
                                ps -> {
                                    ps.setLong(1, principal.userId());
                                    JdbcSupport.setUtcTimestamp(ps, 2, now);
                                    setNullableString(ps, 3, req.notes());
                                    JdbcSupport.setUtcTimestamp(ps, 4, now);
                                    ps.setLong(5, disposalId);
                                    ps.setLong(6, req.expectedVersion());
                                });
                        stockGateway.recordSingleBucketMovement(conn, new StockLedgerGateway.SingleBucketMovementCommand(
                                d.stockBucketId(), StockMovementType.DISPOSAL, -d.disposalQuantity(), 0,
                                null, d.disposalReason(),
                                optional(req.notes()) != null ? req.notes().trim() : ("Disposal " + d.disposalCode()),
                                null, null, "DISPOSAL_RECORD", d.disposalCode(), principal, corrId, now));
                    }
                }
                case "CANCEL" -> {
                    if ("APPROVED".equals(d.status())) {
                        authService.requireAuthorized(principal, Permission.DISPOSAL_APPROVE, ResourceScope.global(),
                                SeparationOfDutiesContext.none(), "DISPOSAL_RECORD", String.valueOf(disposalId), corrId);
                    } else if ("PROPOSED".equals(d.status())) {
                        authService.requireAuthorized(principal, Permission.DISPOSAL_PROPOSE_COMPLETE, ResourceScope.global(),
                                SeparationOfDutiesContext.none(), "DISPOSAL_RECORD", String.valueOf(disposalId), corrId);
                    } else {
                        throw ApiException.conflict("Disposal in state " + d.status() + " cannot be cancelled.");
                    }
                    execTaskUpdate(conn,
                            "UPDATE disposal_record SET status='CANCELLED', completion_notes=?, version=version+1, updated_at_utc=? WHERE disposal_id=? AND version=?",
                            ps -> {
                                setNullableString(ps, 1, req.notes());
                                JdbcSupport.setUtcTimestamp(ps, 2, now);
                                ps.setLong(3, disposalId);
                                ps.setLong(4, req.expectedVersion());
                            });
                }
                default -> throw ApiException.validation("Unknown disposal action: " + action);
            }
            if (!proposerNotify.isEmpty() && ("APPROVE".equals(action) || "REJECT".equals(action) || "COMPLETE".equals(action))) {
                String label = switch (action) {
                    case "APPROVE" -> "Approved";
                    case "REJECT" -> "Rejected";
                    default -> "Completed";
                };
                notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                        "DSP_" + action + ":" + disposalId + ":" + req.expectedVersion(),
                        proposerNotify,
                        "DISPOSAL_" + action,
                        "DISPOSAL_RECORD",
                        disposalId,
                        "Disposal " + label + ": " + d.disposalCode(),
                        d.disposalCode() + " was " + label.toLowerCase() + " by " + principal.displayName()
                                + (optional(req.notes()) != null ? ". Note: " + req.notes().trim() : "."),
                        now
                ));
            }
            audit(conn, principal, "DISPOSAL_" + action, "DISPOSAL_RECORD", disposalId,
                    Map.of("disposalCode", d.disposalCode(), "action", action),
                    optional(req.notes()), corrId, now);
            return loadDisposal(conn, disposalId);
        });
    }

    private void verifyZeroActiveCommitmentsForDisposal(Connection conn, IndividualAssetRecord asset) {
        if (asset.operationalState() == OperationalState.RETIRED) {
            throw ApiException.conflict("Asset " + asset.assetTag() + " is already retired.");
        }
        if (asset.operationalState() == OperationalState.UNDER_MAINTENANCE) {
            throw ApiException.conflict("Asset " + asset.assetTag() + " is currently Under Maintenance.");
        }
        if (asset.allocationState() != AllocationState.UNALLOCATED || asset.responsibleDepartmentId() != null) {
            throw ApiException.conflict("Asset " + asset.assetTag() + " still has an active allocation or reservation.");
        }
        if (asset.individualCustodianUserId() != null) {
            throw ApiException.conflict("Asset " + asset.assetTag() + " still has an assigned individual custodian.");
        }
        if (asset.reviewerHoldActive()) {
            throw ApiException.conflict("Asset " + asset.assetTag() + " has an active Reviewer Hold.");
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM asset_transfer WHERE open_asset_lock_key = ? LIMIT 1")) {
            ps.setLong(1, asset.assetId());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) throw ApiException.conflict("Asset " + asset.assetTag() + " has an open transfer.");
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to verify transfer commitments.", ex);
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM provision_reservation_item WHERE active_asset_lock_key = ? LIMIT 1")) {
            ps.setLong(1, asset.assetId());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) throw ApiException.conflict("Asset " + asset.assetTag() + " has an active provisioning reservation.");
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to verify reservation commitments.", ex);
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM maintenance_task WHERE asset_id = ? AND status IN ('AWAITING_ASSIGNMENT','SCHEDULED','IN_PROGRESS') LIMIT 1")) {
            ps.setLong(1, asset.assetId());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) throw ApiException.conflict("Asset " + asset.assetTag() + " has an open maintenance task.");
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to verify maintenance commitments.", ex);
        }
    }

    private boolean hasOtherActiveReviewerHold(Connection conn, long assetId, Long closingIncidentId) {
        String sql = closingIncidentId != null
                ? "SELECT 1 FROM incident_report WHERE asset_id=? AND reviewer_hold_placed=1 AND status NOT IN ('RESOLVED','DISMISSED','CLOSED') AND incident_id<>? LIMIT 1"
                : "SELECT 1 FROM incident_report WHERE asset_id=? AND reviewer_hold_placed=1 AND status NOT IN ('RESOLVED','DISMISSED','CLOSED') LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, assetId);
            if (closingIncidentId != null) ps.setLong(2, closingIncidentId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to check remaining reviewer holds.", ex);
        }
    }

    private void validateTechnician(Connection conn, long userId) {
        Set<OperationalRoleCode> roles = roleRepo.findActiveRoles(conn, userId);
        if (!roles.contains(OperationalRoleCode.TECHNICIAN)) {
            throw ApiException.validation("Assigned user must hold the TECHNICIAN role.");
        }
    }

    private String nextCode(Connection conn, String kind, String prefix, int year) {
        try (PreparedStatement ensure = conn.prepareStatement(
                "INSERT INTO m09_code_sequence (sequence_kind, sequence_year, next_number) VALUES (?, ?, 1) "
                        + "ON DUPLICATE KEY UPDATE sequence_kind = sequence_kind")) {
            ensure.setString(1, kind);
            ensure.setInt(2, year);
            ensure.executeUpdate();
            long seq;
            try (PreparedStatement lock = conn.prepareStatement(
                    "SELECT next_number FROM m09_code_sequence WHERE sequence_kind=? AND sequence_year=? FOR UPDATE")) {
                lock.setString(1, kind);
                lock.setInt(2, year);
                try (ResultSet rs = lock.executeQuery()) { rs.next(); seq = rs.getLong(1); }
            }
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE m09_code_sequence SET next_number=? WHERE sequence_kind=? AND sequence_year=?")) {
                upd.setLong(1, seq + 1);
                upd.setString(2, kind);
                upd.setInt(3, year);
                upd.executeUpdate();
            }
            return "%s-%04d-%04d".formatted(prefix, year, seq);
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to generate " + kind + " code.", ex);
        }
    }

    private void updateIncident(
            Connection conn, long id, long expectedVersion, String status, boolean holdPlaced,
            String notes, long reviewerId, Instant now, boolean closing
    ) {
        String sql = "UPDATE incident_report SET status=?, reviewer_hold_placed=?, resolution_notes=?, "
                + "reviewed_by_user_id=?, reviewed_at_utc=?, closed_at_utc=?, version=version+1, updated_at_utc=? "
                + "WHERE incident_id=? AND version=?";
        execTaskUpdate(conn, sql, ps -> {
            ps.setString(1, status);
            ps.setBoolean(2, holdPlaced);
            setNullableString(ps, 3, notes);
            ps.setLong(4, reviewerId);
            JdbcSupport.setUtcTimestamp(ps, 5, now);
            if (closing) JdbcSupport.setUtcTimestamp(ps, 6, now); else ps.setNull(6, Types.TIMESTAMP);
            JdbcSupport.setUtcTimestamp(ps, 7, now);
            ps.setLong(8, id);
            ps.setLong(9, expectedVersion);
        });
    }

    private OperationsContracts.IncidentDto loadIncident(Connection conn, long id) {
        String sql = """
                SELECT i.*, a.asset_tag, u.display_name AS reporter_name
                FROM incident_report i
                JOIN individual_asset a ON a.asset_id = i.asset_id
                JOIN user_account u ON u.user_id = i.reported_by_user_id
                WHERE i.incident_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw ApiException.notFound("Incident report not found.");
                return mapIncident(rs);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load incident.", ex);
        }
    }

    private OperationsContracts.MaintenanceTaskDto loadMaintenance(Connection conn, long id) {
        String sql = """
                SELECT m.*, a.asset_tag, u.display_name AS tech_name
                FROM maintenance_task m
                JOIN individual_asset a ON a.asset_id = m.asset_id
                LEFT JOIN user_account u ON u.user_id = m.assigned_tech_user_id
                WHERE m.task_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw ApiException.notFound("Maintenance task not found.");
                return mapMaintenance(rs);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load maintenance task.", ex);
        }
    }

    private OperationsContracts.DisposalRecordDto loadDisposal(Connection conn, long id) {
        String sql = """
                SELECT d.*, a.asset_tag, u1.display_name AS proposer_name, u2.display_name AS approver_name
                FROM disposal_record d
                LEFT JOIN individual_asset a ON a.asset_id = d.asset_id
                JOIN user_account u1 ON u1.user_id = d.proposed_by_user_id
                LEFT JOIN user_account u2 ON u2.user_id = d.approved_by_user_id
                WHERE d.disposal_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw ApiException.notFound("Disposal record not found.");
                return mapDisposal(rs);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load disposal record.", ex);
        }
    }

    private String loadDisposalProposerPersonId(Connection conn, long id) {
        try (PreparedStatement ps = conn.prepareStatement("SELECT proposed_by_person_id FROM disposal_record WHERE disposal_id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw ApiException.notFound("Disposal record not found.");
                return rs.getString(1);
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to load proposer Person ID.", ex);
        }
    }

    private static OperationsContracts.IncidentDto mapIncident(ResultSet rs) throws SQLException {
        Date d = rs.getDate("incident_date");
        return new OperationsContracts.IncidentDto(
                rs.getLong("incident_id"), rs.getString("incident_code"), rs.getLong("asset_id"),
                rs.getString("asset_tag"), rs.getString("incident_type"), d != null ? d.toLocalDate() : null,
                getNullableLong(rs, "location_id"), rs.getString("description"), rs.getString("external_ref"),
                rs.getString("status"), rs.getBoolean("reviewer_hold_placed"), rs.getString("resolution_notes"),
                rs.getLong("reported_by_user_id"), rs.getString("reporter_name"),
                getNullableLong(rs, "reviewed_by_user_id"), JdbcSupport.getUtcInstant(rs, "reviewed_at_utc"),
                JdbcSupport.getUtcInstant(rs, "closed_at_utc"), rs.getLong("version"),
                JdbcSupport.getUtcInstant(rs, "created_at_utc"));
    }

    private static OperationsContracts.MaintenanceTaskDto mapMaintenance(ResultSet rs) throws SQLException {
        Date sd = rs.getDate("scheduled_date");
        String cond = rs.getString("updated_condition");
        return new OperationsContracts.MaintenanceTaskDto(
                rs.getLong("task_id"), rs.getString("task_code"), rs.getLong("asset_id"),
                rs.getString("asset_tag"), getNullableLong(rs, "incident_id"), rs.getString("status"),
                rs.getString("title"), rs.getString("problem_description"),
                getNullableLong(rs, "assigned_tech_user_id"), rs.getString("tech_name"),
                sd != null ? sd.toLocalDate() : null, rs.getString("work_notes"),
                rs.getBigDecimal("parts_cost"), rs.getString("outcome"),
                cond != null ? AssetCondition.valueOf(cond) : null,
                rs.getLong("created_by_user_id"), getNullableLong(rs, "verified_by_user_id"),
                JdbcSupport.getUtcInstant(rs, "started_at_utc"), JdbcSupport.getUtcInstant(rs, "completed_at_utc"),
                rs.getString("cancel_reason"), rs.getLong("version"), JdbcSupport.getUtcInstant(rs, "created_at_utc"));
    }

    private static OperationsContracts.DisposalRecordDto mapDisposal(ResultSet rs) throws SQLException {
        return new OperationsContracts.DisposalRecordDto(
                rs.getLong("disposal_id"), rs.getString("disposal_code"), rs.getString("target_kind"),
                getNullableLong(rs, "asset_id"), rs.getString("asset_tag"), getNullableLong(rs, "stock_bucket_id"),
                rs.getInt("disposal_quantity"), rs.getString("disposal_reason"), rs.getString("disposal_method"),
                rs.getBigDecimal("recovery_value"), rs.getString("currency"), rs.getString("notes"),
                rs.getString("status"), rs.getLong("proposed_by_user_id"), rs.getString("proposer_name"),
                getNullableLong(rs, "approved_by_user_id"), rs.getString("approver_name"),
                JdbcSupport.getUtcInstant(rs, "approved_at_utc"), rs.getString("decision_notes"),
                getNullableLong(rs, "completed_by_user_id"), JdbcSupport.getUtcInstant(rs, "completed_at_utc"),
                rs.getString("completion_notes"), rs.getLong("version"), JdbcSupport.getUtcInstant(rs, "created_at_utc"));
    }

    @FunctionalInterface
    private interface Binder { void bind(PreparedStatement ps) throws SQLException; }

    private static void execTaskUpdate(Connection conn, String sql, Binder binder) {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            binder.bind(ps);
            if (ps.executeUpdate() == 0) {
                throw ApiException.conflict("Record was modified concurrently or is in an invalid state. Please refresh.");
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Operation failed.", ex);
        }
    }

    private void audit(
            Connection conn, AuthenticatedPrincipal principal, String action, String entityType,
            long entityId, Map<String, Object> after, String reason, String corrId, Instant now
    ) {
        try {
            auditWriter.append(conn, AuditEvent.builder()
                    .occurredAt(now).actorType("USER").actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS).actionType(action)
                    .targetEntityType(entityType).targetEntityId(String.valueOf(entityId))
                    .afterSummary(after).reason(reason).requestId(corrId).build());
        } catch (AuditWriteException ex) {
            throw new IllegalStateException("Audit write failed for " + action, ex);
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
        return java.util.Collections.nCopies(n, "?").stream().collect(java.util.stream.Collectors.joining(", "));
    }

    private static Long getNullableLong(ResultSet rs, String col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }

    private static void setNullableLong(PreparedStatement ps, int i, Long v) throws SQLException {
        if (v == null) ps.setNull(i, Types.BIGINT); else ps.setLong(i, v);
    }

    private static void setNullableString(PreparedStatement ps, int i, String v) throws SQLException {
        if (v == null || v.isBlank()) ps.setNull(i, Types.VARCHAR); else ps.setString(i, v.trim());
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
    private static String optional(String s) { return isBlank(s) ? null : s.trim(); }
    private static String requireReason(String s) {
        if (isBlank(s)) throw ApiException.validation("A non-empty reason is required.");
        return s.trim();
    }
}
