package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.BulkBatchKind;
import et.edu.dbu.iams.contracts.CancelReservationRequest;
import et.edu.dbu.iams.contracts.CreateProvisionFulfillmentRequest;
import et.edu.dbu.iams.contracts.CreateProvisionReservationRequest;
import et.edu.dbu.iams.contracts.ExpireDueReservationsResponse;
import et.edu.dbu.iams.contracts.ExtendReservationRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.ProposedTypeStatus;
import et.edu.dbu.iams.contracts.ProvisionApprovalState;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentChannel;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentDto;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentResultDto;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentState;
import et.edu.dbu.iams.contracts.ProvisionRequestLineDto;
import et.edu.dbu.iams.contracts.ProvisionRequestSummaryDto;
import et.edu.dbu.iams.contracts.ProvisionReservationDetailDto;
import et.edu.dbu.iams.contracts.ProvisionReservationItemState;
import et.edu.dbu.iams.contracts.ProvisionReservationKind;
import et.edu.dbu.iams.contracts.ProvisionReservationListResponse;
import et.edu.dbu.iams.contracts.ProvisionReservationState;
import et.edu.dbu.iams.contracts.ProvisionReservationSummaryDto;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.InventoryCollectionScope;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.catalogue.AssetTypeRecord;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.NotificationPublisher;
import et.edu.dbu.iams.server.integration.ProvisionFulfillmentGateway;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
import et.edu.dbu.iams.server.organization.DepartmentRepository;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Coordinates M06 time-bounded Central Pool reservations, capped extensions, idempotent
 * system-actor expiry release ({@code FR-PRV-06/07}), and staged fulfillment via M04/M05
 * split-phase gateways ({@code FR-PRV-08}).
 */
public class ProvisionReservationAndFulfillmentService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ProvisionReservationAndFulfillmentService.class);

    private final TransactionManager transactionManager;
    private final M06CodeSequenceRepository codeSeqRepo;
    private final ProvisionPolicyRepository policyRepo;
    private final ProvisionRepository repo;
    private final InventoryAssetLifecycleGateway assetGateway;
    private final StockLedgerGateway stockGateway;
    private final ProvisionFulfillmentGateway fulfillmentGateway;
    private final UserAccountRepository userRepo;
    private final UserRoleRepository roleRepo;
    private final UserMembershipRepository membershipRepo;
    private final DepartmentRepository deptRepo;
    private final AuthorizationService authService;
    private final AuditWriter auditWriter;
    private final Clock clock;
    private final ZoneId timezone;
    private volatile NotificationPublisher notificationPublisher = NotificationPublisher.NO_OP;

    public ProvisionReservationAndFulfillmentService(
            TransactionManager transactionManager,
            M06CodeSequenceRepository codeSeqRepo,
            ProvisionPolicyRepository policyRepo,
            ProvisionRepository repo,
            InventoryAssetLifecycleGateway assetGateway,
            StockLedgerGateway stockGateway,
            ProvisionFulfillmentGateway fulfillmentGateway,
            UserAccountRepository userRepo,
            UserRoleRepository roleRepo,
            UserMembershipRepository membershipRepo,
            DepartmentRepository deptRepo,
            AuthorizationService authService,
            AuditWriter auditWriter,
            Clock clock,
            ZoneId timezone
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager);
        this.codeSeqRepo = Objects.requireNonNull(codeSeqRepo);
        this.policyRepo = Objects.requireNonNull(policyRepo);
        this.repo = Objects.requireNonNull(repo);
        this.assetGateway = Objects.requireNonNull(assetGateway);
        this.stockGateway = Objects.requireNonNull(stockGateway);
        this.fulfillmentGateway = Objects.requireNonNull(fulfillmentGateway);
        this.userRepo = Objects.requireNonNull(userRepo);
        this.roleRepo = Objects.requireNonNull(roleRepo);
        this.membershipRepo = Objects.requireNonNull(membershipRepo);
        this.deptRepo = Objects.requireNonNull(deptRepo);
        this.authService = Objects.requireNonNull(authService);
        this.auditWriter = Objects.requireNonNull(auditWriter);
        this.clock = Objects.requireNonNull(clock);
        this.timezone = Objects.requireNonNull(timezone);
    }

    public void setNotificationPublisher(NotificationPublisher notificationPublisher) {
        this.notificationPublisher = notificationPublisher != null ? notificationPublisher : NotificationPublisher.NO_OP;
    }

    public ProvisionReservationListResponse listReservations(
            AuthenticatedPrincipal principal,
            Long requestIdFilter,
            Long lineId,
            Long departmentId,
            ProvisionReservationState state,
            Instant expiringBefore,
            int page,
            int size,
            String correlationId
    ) {
        int safePage = ProvisionAccounting.normalizePage(page);
        int safeSize = ProvisionAccounting.normalizeSize(size);
        if (departmentId != null) {
            authService.requireAuthorized(principal, Permission.PROVISION_READ,
                    ResourceScope.forDepartment(departmentId), SeparationOfDutiesContext.none(),
                    "PROVISION_RESERVATION", "DEPT:" + departmentId, correlationId);
        } else {
            authService.requireAuthorized(principal, Permission.PROVISION_READ,
                    ResourceScope.forCollectionQuery(), SeparationOfDutiesContext.none(),
                    "PROVISION_RESERVATION", "LIST", correlationId);
        }
        InventoryCollectionScope scope = authService.resolveCollectionScope(principal, Permission.PROVISION_READ);
        Instant now = clock.instant();
        return transactionManager.executeInTransaction(conn -> {
            List<ProvisionReservationSummaryDto> items = repo.listReservations(
                    conn, scope, requestIdFilter, lineId, departmentId, state, expiringBefore, now, safePage, safeSize);
            long total = repo.countReservations(
                    conn, scope, requestIdFilter, lineId, departmentId, state, expiringBefore);
            return new ProvisionReservationListResponse(items, safePage, safeSize, total,
                    ProvisionAccounting.totalPages(total, safeSize));
        });
    }

    public ProvisionReservationDetailDto getReservationDetail(
            AuthenticatedPrincipal principal,
            long reservationId,
            String correlationId
    ) {
        Instant now = clock.instant();
        return transactionManager.executeInTransaction(conn -> {
            ProvisionReservationDetailDto detail = repo.loadReservationDetail(conn, reservationId, now);
            authService.requireAuthorized(principal, Permission.PROVISION_READ,
                    ResourceScope.forDepartment(detail.summary().primaryDepartmentId()),
                    SeparationOfDutiesContext.none(),
                    "PROVISION_RESERVATION", String.valueOf(reservationId), correlationId);
            return detail;
        });
    }

    public ProvisionReservationDetailDto createReservation(
            AuthenticatedPrincipal principal,
            long reqId,
            long lineId,
            CreateProvisionReservationRequest input,
            String correlationId
    ) {
        if (input == null || input.reservationKind() == null) {
            throw ApiException.validation("reservationKind is required.");
        }
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow preReq = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            ProvisionRepository.LineRow preLine = repo.findLineById(conn, lineId)
                    .orElseThrow(() -> ApiException.notFound("Provision request line not found."));
            if (preLine.removed() || preLine.requestId() != reqId) {
                throw ApiException.notFound("Provision request line not found on this request.");
            }

            if (input.reservationKind() == ProvisionReservationKind.INDIVIDUAL_ASSETS) {
                if (input.assetIds().isEmpty() || input.assetIds().size() > ProvisionAccounting.MAX_INDIVIDUAL_ASSETS_BATCH) {
                    throw ApiException.validation("assetIds must contain 1 to 100 asset IDs.");
                }
                List<Long> sortedIds = new ArrayList<>(new TreeSet<>(input.assetIds()));
                if (sortedIds.size() != input.assetIds().size()) {
                    throw ApiException.validation("assetIds must not contain duplicates.");
                }

                // Phase 1: Levels 2..13 locks
                InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                        assetGateway.lockDependenciesAndTypesForUpdate(conn,
                                new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                        List.of(principal.userId()), List.of(), List.of(),
                                        List.of(), List.of(), List.of(), List.of(preReq.primaryDepartmentId()), sortedIds));
                Set<Long> openTransfers = repo.findActiveAssetTransferOpenIds(conn, sortedIds);

                for (IndividualAssetRecord asset : locked.assets()) {
                    AssetTypeRecord type = locked.assetTypes().get(asset.assetTypeId());
                    authService.authorizeDualBoundaryMutation(principal, Permission.ALLOCATION_MANAGE,
                            null, type.categoryId(), preReq.primaryDepartmentId(),
                            SeparationOfDutiesContext.none(),
                            "PROVISION_RESERVATION", "NEW", correlationId);
                    authService.requireAuthorized(principal, Permission.PROVISION_STAGE2_APPROVE,
                            ResourceScope.forInventory(preReq.primaryDepartmentId(), type.categoryId()),
                            SeparationOfDutiesContext.none(), "PROVISION_RESERVATION", "NEW", correlationId);
                    if (type.inventoryMode() != InventoryMode.INDIVIDUALLY_TRACKED) {
                        throw ApiException.conflict("Line requires individually tracked assets.");
                    }
                    if (!Objects.equals(preLine.assetTypeId(), asset.assetTypeId())) {
                        throw ApiException.validation("Selected asset " + asset.assetTag() + " does not match line asset type.");
                    }
                    if (openTransfers.contains(asset.assetId())) {
                        throw ApiException.conflict("Asset " + asset.assetTag() + " has an open transfer workflow.");
                    }
                    validateCentralPoolReservable(asset);
                }

                // Phase 2: Level 15a..f locks
                ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
                verifyRequestVersion(row, input.requestExpectedVersion());
                validateApprovedAndNoPendingProposals(conn, row);
                ProvisionRepository.LineRow line = repo.lockLinesAscending(conn, List.of(lineId), false).get(lineId);
                int qty = sortedIds.size();
                if (line.remainingQuantity() - line.reservedQuantity() < qty) {
                    throw ApiException.conflict("Reservation quantity exceeds remaining unreserved line quantity.");
                }
                long categoryId = locked.assetTypes().get(line.assetTypeId()).categoryId();
                ProvisionPolicyRepository.EffectivePolicy policy = policyRepo.resolveEffectivePolicy(conn, categoryId);
                int durationDays = resolveDurationDays(input.durationDays(), policy.defaultReservationDays());
                Instant expiresAt = ZonedDateTime.ofInstant(now, timezone).plusDays(durationDays).toInstant();
                String resCode = codeSeqRepo.nextReservationCode(conn, now.atZone(timezone).getYear());
                long resId = repo.insertReservation(conn, resCode, reqId, lineId,
                        ProvisionReservationKind.INDIVIDUAL_ASSETS, null, qty,
                        policy.defaultReservationDays(), policy.maxReservationExtensions(),
                        policy.maxExtensionDays(), expiresAt, principal.userId(), now);
                repo.insertReservationItems(conn, resId, sortedIds, now);
                repo.updateLineAccounting(conn, lineId, line.reservedQuantity() + qty,
                        line.fulfilledQuantity(), line.cancelledQuantity(), line.lineFulfillmentState(), now);

                // Phase 3: Update pre-locked individual assets to RESERVED (zero new locks!)
                for (IndividualAssetRecord asset : locked.assets()) {
                    assetGateway.updatePreLockedAssetState(conn, locked,
                            new InventoryAssetLifecycleGateway.AssetStateMutation(
                                    asset.assetId(), asset.operationalState(), asset.condition(),
                                    AllocationState.RESERVED, asset.reviewerHoldActive(), asset.reviewerHoldReason(),
                                    null, asset.individualCustodianUserId(), asset.locationId(),
                                    asset.verificationState(), asset.lastVerifiedAtUtc(), null, principal.userId(), now));
                }
                auditWriter.append(conn, AuditEvent.builder()
                        .occurredAt(now).actorType("USER").actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS).actionType("PROVISION_RESERVATION_CREATED")
                        .targetEntityType("PROVISION_RESERVATION").targetEntityId(String.valueOf(resId))
                        .afterSummary(Map.of("reservationCode", resCode, "requestCode", row.requestCode(),
                                "kind", "INDIVIDUAL_ASSETS", "quantity", qty, "expiresAtUtc", expiresAt.toString()))
                        .reason("Reserved Central Pool individual assets").requestId(correlationId).build());
                return repo.loadReservationDetail(conn, resId, now);
            } else {
                if (input.sourceBucketId() == null || input.sourceBucketId() <= 0 || input.quantity() == null || input.quantity() < 1) {
                    throw ApiException.validation("sourceBucketId and positive quantity are required for QUANTITY_STOCK.");
                }
                int qty = input.quantity();
                // Phase 1: Levels 2..12 locks (department included at Level 11 -> zero L12->L11 inversion!)
                StockLedgerGateway.PreparedReservationChange prep = stockGateway.prepareReservationChange(
                        conn, new StockLedgerGateway.PrepareReservationCommand(
                                input.sourceBucketId(), qty, principal.userId(),
                                principal.institutionalPersonId(), false, now,
                                List.of(), List.of(preReq.primaryDepartmentId())));
                authService.authorizeDualBoundaryMutation(principal, Permission.ALLOCATION_MANAGE,
                        null, prep.categoryId(), preReq.primaryDepartmentId(),
                        SeparationOfDutiesContext.none(),
                        "PROVISION_RESERVATION", "NEW", correlationId);
                authService.requireAuthorized(principal, Permission.PROVISION_STAGE2_APPROVE,
                        ResourceScope.forInventory(preReq.primaryDepartmentId(), prep.categoryId()),
                        SeparationOfDutiesContext.none(), "PROVISION_RESERVATION", "NEW", correlationId);
                if (!Objects.equals(preLine.assetTypeId(), prep.assetTypeId())) {
                    throw ApiException.validation("Source stock bucket does not match line asset type.");
                }

                // Phase 2: Level 15a..e
                ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
                verifyRequestVersion(row, input.requestExpectedVersion());
                validateApprovedAndNoPendingProposals(conn, row);
                ProvisionRepository.LineRow line = repo.lockLinesAscending(conn, List.of(lineId), false).get(lineId);
                if (line.remainingQuantity() - line.reservedQuantity() < qty) {
                    throw ApiException.conflict("Reservation quantity exceeds remaining unreserved line quantity.");
                }
                ProvisionPolicyRepository.EffectivePolicy policy = policyRepo.resolveEffectivePolicy(conn, prep.categoryId());
                int durationDays = resolveDurationDays(input.durationDays(), policy.defaultReservationDays());
                Instant expiresAt = ZonedDateTime.ofInstant(now, timezone).plusDays(durationDays).toInstant();
                String resCode = codeSeqRepo.nextReservationCode(conn, now.atZone(timezone).getYear());
                long resId = repo.insertReservation(conn, resCode, reqId, lineId,
                        ProvisionReservationKind.QUANTITY_STOCK, input.sourceBucketId(), qty,
                        policy.defaultReservationDays(), policy.maxReservationExtensions(),
                        policy.maxExtensionDays(), expiresAt, principal.userId(), now);
                repo.updateLineAccounting(conn, lineId, line.reservedQuantity() + qty,
                        line.fulfilledQuantity(), line.cancelledQuantity(), line.lineFulfillmentState(), now);

                // Phase 3: Level 18 ledger insert
                stockGateway.recordPreparedReservationChange(conn, prep, "PROVISION_RESERVATION", resCode,
                        "Reserved for " + row.requestCode(), correlationId);
                auditWriter.append(conn, AuditEvent.builder()
                        .occurredAt(now).actorType("USER").actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS).actionType("PROVISION_RESERVATION_CREATED")
                        .targetEntityType("PROVISION_RESERVATION").targetEntityId(String.valueOf(resId))
                        .afterSummary(Map.of("reservationCode", resCode, "requestCode", row.requestCode(),
                                "kind", "QUANTITY_STOCK", "quantity", qty, "expiresAtUtc", expiresAt.toString()))
                        .reason("Reserved Central Pool quantity stock").requestId(correlationId).build());
                return repo.loadReservationDetail(conn, resId, now);
            }
        });
    }

    public ProvisionReservationDetailDto extendReservation(
            AuthenticatedPrincipal principal,
            long reservationId,
            ExtendReservationRequest input,
            String correlationId
    ) {
        if (input == null) {
            throw ApiException.malformedJson("Extend payload is required.");
        }
        String reason = ProvisionAccounting.requireText(input.reason(), "reason", 500);
        if (input.additionalDays() < 1) {
            throw ApiException.validation("additionalDays must be >= 1.");
        }
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.ReservationRow preRes = repo.findReservationById(conn, reservationId)
                    .orElseThrow(() -> ApiException.notFound("Provision reservation not found."));
            ProvisionRepository.RequestRow preReq = repo.findRequestById(conn, preRes.requestId()).orElseThrow();
            authService.requireAuthorized(principal, Permission.PROVISION_STAGE2_APPROVE,
                    ResourceScope.forInventory(preReq.primaryDepartmentId(), null),
                    SeparationOfDutiesContext.none(), "PROVISION_RESERVATION", String.valueOf(reservationId), correlationId);

            // Extension never locks Levels 12/13 -> zero deadlock cycle with expiry!
            UserAccountRecord actor = userRepo.lockByIdForUpdate(conn, principal.userId()).orElseThrow();
            if (actor.accountStatus() != AccountStatus.ACTIVE) {
                throw ApiException.forbidden("Acting user account is deactivated.");
            }
            deptRepo.lockByIdForUpdate(conn, preReq.primaryDepartmentId());
            repo.lockRequestById(conn, preReq.requestId(), true);
            ProvisionRepository.ReservationRow res = repo.lockReservationById(conn, reservationId).orElseThrow();
            if (res.version() != input.expectedVersion()) {
                throw new ApiException(409, ApiErrorCodes.CONFLICT,
                        "Reservation was modified concurrently. Please refresh and retry.",
                        Map.of("expectedVersion", input.expectedVersion(), "currentVersion", res.version()));
            }
            if (res.state() != ProvisionReservationState.ACTIVE
                    && res.state() != ProvisionReservationState.EXTENDED
                    && res.state() != ProvisionReservationState.PARTIALLY_FULFILLED) {
                throw ApiException.conflict("Reservation in state " + res.state() + " cannot be extended.");
            }
            if (res.extensionCount() >= res.maxExtensionsSnapshot()) {
                throw ApiException.conflict(
                        "Maximum reservation extensions (" + res.maxExtensionsSnapshot() + ") reached.");
            }
            if (input.additionalDays() > res.maxExtensionDaysSnapshot()) {
                throw ApiException.validation(
                        "additionalDays cannot exceed policy cap of " + res.maxExtensionDaysSnapshot() + " days.");
            }

            Instant base = res.expiresAtUtc().isAfter(now) ? res.expiresAtUtc() : now;
            Instant newExpires = ZonedDateTime.ofInstant(base, timezone).plusDays(input.additionalDays()).toInstant();
            int nextSeq = res.extensionCount() + 1;
            ProvisionReservationState nextState = res.state() == ProvisionReservationState.PARTIALLY_FULFILLED
                    ? ProvisionReservationState.PARTIALLY_FULFILLED : ProvisionReservationState.EXTENDED;
            repo.updateReservationExtension(conn, reservationId, input.expectedVersion(), nextState, nextSeq, newExpires, now);
            repo.insertReservationExtension(conn, reservationId, nextSeq, res.expiresAtUtc(), newExpires,
                    input.additionalDays(), reason, principal.userId(), now);
            auditWriter.append(conn, AuditEvent.builder()
                    .occurredAt(now).actorType("USER").actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS).actionType("PROVISION_RESERVATION_EXTENDED")
                    .targetEntityType("PROVISION_RESERVATION").targetEntityId(String.valueOf(reservationId))
                    .afterSummary(Map.of("reservationCode", res.reservationCode(), "extensionSequence", nextSeq,
                            "newExpiresAtUtc", newExpires.toString(), "daysAdded", input.additionalDays()))
                    .reason(reason).requestId(correlationId).build());
            return repo.loadReservationDetail(conn, reservationId, now);
        });
    }

    public ProvisionReservationDetailDto cancelReservation(
            AuthenticatedPrincipal principal,
            long reservationId,
            CancelReservationRequest input,
            String correlationId
    ) {
        if (input == null) {
            throw ApiException.malformedJson("Cancel payload is required.");
        }
        String reason = ProvisionAccounting.requireText(input.reason(), "reason", 500);
        Instant now = clock.instant();
        return releaseReservation(principal, reservationId, input.expectedVersion(), reason, false, now, correlationId);
    }

    /**
     * Retry-safe, idempotent partial-release expiry sweep ({@code FR-PRV-07}).
     * Processes each due reservation in its own atomic transaction using the dedicated
     * non-login {@code __iams_system_scheduler__} account (zero fake human attribution).
     */
    public ExpireDueReservationsResponse expireDueReservations(int batchSize, String correlationId) {
        int safeBatch = Math.max(1, Math.min(batchSize, 500));
        Instant now = clock.instant();
        List<Long> dueIds = transactionManager.executeInTransaction(conn ->
                repo.findDueReservationIds(conn, now, safeBatch));

        int expired = 0;
        int skipped = 0;
        int failed = 0;
        int releasedUnits = 0;
        for (Long resId : dueIds) {
            try {
                int rel = expireSingleReservation(resId, now, correlationId);
                if (rel > 0) {
                    expired++;
                    releasedUnits += rel;
                } else {
                    skipped++;
                }
            } catch (RuntimeException ex) {
                log.warn("Reservation expiry failed for reservationId={} [{}]: {}",
                        resId, correlationId, ex.getMessage());
                failed++;
            }
        }
        return new ExpireDueReservationsResponse(dueIds.size(), expired, skipped, failed, releasedUnits);
    }

    private int expireSingleReservation(long reservationId, Instant now, String correlationId) {
        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.ReservationRow preRes = repo.findReservationById(conn, reservationId).orElse(null);
            if (preRes == null) return 0;
            if (!isActiveHoldState(preRes.state()) || preRes.expiresAtUtc().isAfter(now)) {
                return 0;
            }
            Long sysUserId = repo.findSystemSchedulerUserId(conn)
                    .orElseThrow(() -> new IllegalStateException("System scheduler account missing from user_account."));
            ProvisionRepository.RequestRow preReq = repo.findRequestById(conn, preRes.requestId()).orElseThrow();
            List<Long> notifyRecipients = List.of(preReq.requesterUserId());

            if (preRes.reservationKind() == ProvisionReservationKind.INDIVIDUAL_ASSETS) {
                List<Long> preAssets = repo.findReservationItems(conn, reservationId, false).stream()
                        .filter(i -> i.itemState() == ProvisionReservationItemState.ACTIVE)
                        .map(ProvisionRepository.ReservationItemRow::assetId).toList();
                InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                        assetGateway.lockDependenciesAndTypesForUpdate(conn,
                                new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                        List.of(), notifyRecipients, List.of(),
                                        List.of(), List.of(), List.of(), List.of(preReq.primaryDepartmentId()),
                                        preAssets));
                // Lock system actor separately (note: do not include in actingUserIds because it is DEACTIVATED by design)
                UserAccountRecord sysUser = userRepo.lockByIdForUpdate(conn, sysUserId).orElseThrow();
                Map<Long, UserAccountRecord> mergedUsers = new java.util.HashMap<>(locked.users());
                mergedUsers.put(sysUserId, sysUser);
                InventoryAssetLifecycleGateway.TypedAssetLockResult lockedWithSys =
                        new InventoryAssetLifecycleGateway.TypedAssetLockResult(
                                locked.assets(), locked.categories(), locked.assetTypes(),
                                mergedUsers, locked.locations(), locked.departments());

                ProvisionRepository.LineRow line = repo.lockLinesAscending(
                        conn, List.of(preRes.provisionRequestLineId()), false).get(preRes.provisionRequestLineId());
                ProvisionRepository.ReservationRow res = repo.lockReservationById(conn, reservationId).orElseThrow();
                if (!isActiveHoldState(res.state()) || res.expiresAtUtc().isAfter(now)) {
                    return 0; // Idempotent no-op if extended/expired concurrently
                }
                List<ProvisionRepository.ReservationItemRow> items = repo.findReservationItems(conn, reservationId, true);
                int released = 0;
                for (ProvisionRepository.ReservationItemRow item : items) {
                    if (item.itemState() != ProvisionReservationItemState.ACTIVE) continue;
                    repo.updateReservationItemState(conn, item.reservationItemId(),
                            ProvisionReservationItemState.RELEASED_EXPIRED, now);
                    assetGateway.releaseReservedAssetBySystem(conn, lockedWithSys, item.assetId(), sysUserId, now);
                    released++;
                }
                if (released == 0) return 0;
                repo.updateReservationCountersAndState(conn, res.reservationId(), res.version(),
                        res.fulfilledQuantity(), res.releasedQuantity() + released,
                        ProvisionReservationState.EXPIRED, now, "Expired by scheduled job", now);
                repo.updateLineAccounting(conn, line.provisionRequestLineId(),
                        Math.max(0, line.reservedQuantity() - released),
                        line.fulfilledQuantity(), line.cancelledQuantity(), line.lineFulfillmentState(), now);

                publishExpiryNotification(conn, preReq, res, released, notifyRecipients, now);
                auditWriter.append(conn, AuditEvent.builder()
                        .occurredAt(now).actorType("SYSTEM").actingUserId(sysUserId)
                        .institutionalPersonId("SYSTEM-SCHEDULER")
                        .category(AuditCategory.BUSINESS).actionType("PROVISION_RESERVATION_EXPIRED")
                        .targetEntityType("PROVISION_RESERVATION").targetEntityId(String.valueOf(res.reservationId()))
                        .afterSummary(Map.of("reservationCode", res.reservationCode(),
                                "releasedUnits", released, "preservedFulfilled", res.fulfilledQuantity()))
                        .reason("Automated reservation expiry released unfulfilled units")
                        .requestId(correlationId).build());
                return released;
            } else {
                // Phase 1: Single top-down Levels 2..12 pass (system actor + recipients sorted ASC at L2!)
                int unfulfilled = preRes.unfulfilledReservedQuantity();
                if (unfulfilled <= 0) return 0;
                StockLedgerGateway.PreparedReservationChange preCheck = stockGateway.prepareReservationChange(conn,
                        new StockLedgerGateway.PrepareReservationCommand(
                                preRes.sourceBucketId(), -unfulfilled, sysUserId, "SYSTEM-SCHEDULER", true, now,
                                notifyRecipients, List.of(preReq.primaryDepartmentId())));
                // Phase 2: Levels 15d -> 15e
                ProvisionRepository.LineRow line = repo.lockLinesAscending(
                        conn, List.of(preRes.provisionRequestLineId()), false).get(preRes.provisionRequestLineId());
                ProvisionRepository.ReservationRow res = repo.lockReservationById(conn, reservationId).orElseThrow();
                if (!isActiveHoldState(res.state()) || res.expiresAtUtc().isAfter(now)) {
                    return 0;
                }
                int currentUnfulfilled = res.unfulfilledReservedQuantity();
                if (currentUnfulfilled != unfulfilled) {
                    throw ApiException.conflict("Reservation quantity changed concurrently; retrying on next tick.");
                }
                repo.updateReservationCountersAndState(conn, res.reservationId(), res.version(),
                        res.fulfilledQuantity(), res.releasedQuantity() + unfulfilled,
                        ProvisionReservationState.EXPIRED, now, "Expired by scheduled job", now);
                repo.updateLineAccounting(conn, line.provisionRequestLineId(),
                        Math.max(0, line.reservedQuantity() - unfulfilled),
                        line.fulfilledQuantity(), line.cancelledQuantity(), line.lineFulfillmentState(), now);

                // Phase 3: Level 17 notification -> Level 18 ledger -> Level 20 audit
                publishExpiryNotification(conn, preReq, res, unfulfilled, notifyRecipients, now);
                stockGateway.recordPreparedReservationChange(conn, preCheck, "PROVISION_RESERVATION",
                        res.reservationCode(), "Expired unfulfilled reservation release", correlationId);
                auditWriter.append(conn, AuditEvent.builder()
                        .occurredAt(now).actorType("SYSTEM").actingUserId(sysUserId)
                        .institutionalPersonId("SYSTEM-SCHEDULER")
                        .category(AuditCategory.BUSINESS).actionType("PROVISION_RESERVATION_EXPIRED")
                        .targetEntityType("PROVISION_RESERVATION").targetEntityId(String.valueOf(res.reservationId()))
                        .afterSummary(Map.of("reservationCode", res.reservationCode(),
                                "releasedUnits", unfulfilled, "preservedFulfilled", res.fulfilledQuantity()))
                        .reason("Automated reservation expiry released unfulfilled stock")
                        .requestId(correlationId).build());
                return unfulfilled;
            }
        });
    }

    private ProvisionReservationDetailDto releaseReservation(
            AuthenticatedPrincipal principal,
            long reservationId,
            long expectedVersion,
            String reason,
            boolean expired,
            Instant now,
            String correlationId
    ) {
        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.ReservationRow preRes = repo.findReservationById(conn, reservationId)
                    .orElseThrow(() -> ApiException.notFound("Provision reservation not found."));
            ProvisionRepository.RequestRow preReq = repo.findRequestById(conn, preRes.requestId()).orElseThrow();
            authService.requireAuthorized(principal, Permission.PROVISION_STAGE2_APPROVE,
                    ResourceScope.forInventory(preReq.primaryDepartmentId(), null),
                    SeparationOfDutiesContext.none(), "PROVISION_RESERVATION", String.valueOf(reservationId), correlationId);

            if (preRes.reservationKind() == ProvisionReservationKind.INDIVIDUAL_ASSETS) {
                List<Long> preAssets = repo.findReservationItems(conn, reservationId, false).stream()
                        .filter(i -> i.itemState() == ProvisionReservationItemState.ACTIVE)
                        .map(ProvisionRepository.ReservationItemRow::assetId).toList();
                InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                        assetGateway.lockDependenciesAndTypesForUpdate(conn,
                                new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                        List.of(principal.userId()), List.of(), List.of(),
                                        List.of(), List.of(), List.of(), List.of(preReq.primaryDepartmentId()), preAssets));
                ProvisionRepository.LineRow line = repo.lockLinesAscending(
                        conn, List.of(preRes.provisionRequestLineId()), false).get(preRes.provisionRequestLineId());
                ProvisionRepository.ReservationRow res = repo.lockReservationById(conn, reservationId).orElseThrow();
                if (res.version() != expectedVersion) {
                    throw ApiException.conflict("Reservation version is stale; please refresh.");
                }
                if (!isActiveHoldState(res.state())) {
                    throw ApiException.conflict("Reservation is already closed (" + res.state() + ").");
                }
                int released = 0;
                for (ProvisionRepository.ReservationItemRow item : repo.findReservationItems(conn, reservationId, true)) {
                    if (item.itemState() != ProvisionReservationItemState.ACTIVE) continue;
                    repo.updateReservationItemState(conn, item.reservationItemId(),
                            expired ? ProvisionReservationItemState.RELEASED_EXPIRED
                                    : ProvisionReservationItemState.RELEASED_CANCELLED, now);
                    IndividualAssetRecord a = locked.assets().stream().filter(x -> x.assetId() == item.assetId()).findFirst().orElseThrow();
                    assetGateway.updatePreLockedAssetState(conn, locked,
                            new InventoryAssetLifecycleGateway.AssetStateMutation(
                                    a.assetId(), a.operationalState(), a.condition(), AllocationState.UNALLOCATED,
                                    a.reviewerHoldActive(), a.reviewerHoldReason(), null, a.individualCustodianUserId(),
                                    a.locationId(), a.verificationState(), a.lastVerifiedAtUtc(), null, principal.userId(), now));
                    released++;
                }
                repo.updateReservationCountersAndState(conn, res.reservationId(), res.version(),
                        res.fulfilledQuantity(), res.releasedQuantity() + released,
                        expired ? ProvisionReservationState.EXPIRED : ProvisionReservationState.CANCELLED,
                        now, reason, now);
                repo.updateLineAccounting(conn, line.provisionRequestLineId(),
                        Math.max(0, line.reservedQuantity() - released),
                        line.fulfilledQuantity(), line.cancelledQuantity(), line.lineFulfillmentState(), now);
                auditWriter.append(conn, AuditEvent.builder()
                        .occurredAt(now).actorType("USER").actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS).actionType("PROVISION_RESERVATION_CANCELLED")
                        .targetEntityType("PROVISION_RESERVATION").targetEntityId(String.valueOf(reservationId))
                        .afterSummary(Map.of("reservationCode", res.reservationCode(), "releasedUnits", released))
                        .reason(reason).requestId(correlationId).build());
                return repo.loadReservationDetail(conn, reservationId, now);
            } else {
                int unfulfilled = preRes.unfulfilledReservedQuantity();
                if (!isActiveHoldState(preRes.state()) || unfulfilled <= 0) {
                    throw ApiException.conflict("Reservation has no active unfulfilled quantity to release.");
                }
                StockLedgerGateway.PreparedReservationChange prep = stockGateway.prepareReservationChange(conn,
                        new StockLedgerGateway.PrepareReservationCommand(
                                preRes.sourceBucketId(), -unfulfilled, principal.userId(),
                                principal.institutionalPersonId(), false, now,
                                List.of(), List.of(preReq.primaryDepartmentId())));
                ProvisionRepository.LineRow line = repo.lockLinesAscending(
                        conn, List.of(preRes.provisionRequestLineId()), false).get(preRes.provisionRequestLineId());
                ProvisionRepository.ReservationRow res = repo.lockReservationById(conn, reservationId).orElseThrow();
                if (res.version() != expectedVersion) {
                    throw ApiException.conflict("Reservation version is stale; please refresh.");
                }
                if (!isActiveHoldState(res.state()) || res.unfulfilledReservedQuantity() != unfulfilled) {
                    throw ApiException.conflict("Reservation state or balance changed concurrently; please refresh.");
                }
                repo.updateReservationCountersAndState(conn, res.reservationId(), res.version(),
                        res.fulfilledQuantity(), res.releasedQuantity() + unfulfilled,
                        ProvisionReservationState.CANCELLED, now, reason, now);
                repo.updateLineAccounting(conn, line.provisionRequestLineId(),
                        Math.max(0, line.reservedQuantity() - unfulfilled),
                        line.fulfilledQuantity(), line.cancelledQuantity(), line.lineFulfillmentState(), now);
                stockGateway.recordPreparedReservationChange(conn, prep, "PROVISION_RESERVATION",
                        res.reservationCode(), reason, correlationId);
                auditWriter.append(conn, AuditEvent.builder()
                        .occurredAt(now).actorType("USER").actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS).actionType("PROVISION_RESERVATION_CANCELLED")
                        .targetEntityType("PROVISION_RESERVATION").targetEntityId(String.valueOf(reservationId))
                        .afterSummary(Map.of("reservationCode", res.reservationCode(), "releasedUnits", unfulfilled))
                        .reason(reason).requestId(correlationId).build());
                return repo.loadReservationDetail(conn, reservationId, now);
            }
        });
    }

    public ProvisionFulfillmentResultDto fulfillLine(
            AuthenticatedPrincipal principal,
            long reqId,
            long lineId,
            CreateProvisionFulfillmentRequest input,
            String correlationId
    ) {
        if (input == null || input.fulfillmentKind() == null) {
            throw ApiException.validation("fulfillmentKind is required.");
        }
        if (input.targetLocationId() <= 0) {
            throw ApiException.validation("targetLocationId must be positive.");
        }
        if (input.reservationId() != null && input.reservationExpectedVersion() == null) {
            throw ApiException.validation("reservationExpectedVersion is required when fulfilling from a reservation.");
        }
        String notes = ProvisionAccounting.optionalText(input.notes(), "notes", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow preReq = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            ProvisionRepository.LineRow preLine = repo.findLineById(conn, lineId)
                    .orElseThrow(() -> ApiException.notFound("Provision request line not found."));
            if (preLine.removed() || preLine.requestId() != reqId) {
                throw ApiException.notFound("Provision request line not found on this request.");
            }
            List<Long> notifyRecipients = List.of(preReq.requesterUserId());

            if (input.fulfillmentKind() == ProvisionReservationKind.INDIVIDUAL_ASSETS) {
                if (input.assetIds().isEmpty() || input.assetIds().size() > ProvisionAccounting.MAX_INDIVIDUAL_ASSETS_BATCH) {
                    throw ApiException.validation("assetIds must contain 1 to 100 asset IDs.");
                }
                List<Long> sortedIds = new ArrayList<>(new TreeSet<>(input.assetIds()));
                if (sortedIds.size() != input.assetIds().size()) {
                    throw ApiException.validation("assetIds must not contain duplicates.");
                }
                List<Long> targetCusts = input.targetCustodianUserId() != null
                        ? List.of(input.targetCustodianUserId()) : List.of();

                // Phase 1: Levels 2..13
                InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                        assetGateway.lockDependenciesAndTypesForUpdate(conn,
                                new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                        List.of(principal.userId()), notifyRecipients, targetCusts,
                                        List.of(), List.of(), List.of(input.targetLocationId()),
                                        List.of(preReq.primaryDepartmentId()), sortedIds));
                if (input.targetCustodianUserId() != null) {
                    Set<OperationalRoleCode> custRoles = roleRepo.findActiveRolesForShare(conn, input.targetCustodianUserId());
                    Set<Long> custDepts = membershipRepo.findActiveDepartmentIdsForShare(conn, input.targetCustodianUserId());
                    if (!custRoles.contains(OperationalRoleCode.ASSET_CUSTODIAN)
                            || !custDepts.contains(preReq.primaryDepartmentId())) {
                        throw ApiException.validation("targetCustodianUserId must be an active ASSET_CUSTODIAN in the target department.");
                    }
                }
                Set<Long> openTransfers = repo.findActiveAssetTransferOpenIds(conn, sortedIds);
                for (IndividualAssetRecord asset : locked.assets()) {
                    AssetTypeRecord type = locked.assetTypes().get(asset.assetTypeId());
                    authService.authorizeDualBoundaryMutation(principal, Permission.ALLOCATION_MANAGE,
                            null, type.categoryId(), preReq.primaryDepartmentId(),
                            SeparationOfDutiesContext.none(),
                            "PROVISION_FULFILLMENT", "NEW", correlationId);
                    if (type.inventoryMode() != InventoryMode.INDIVIDUALLY_TRACKED
                            || !Objects.equals(preLine.assetTypeId(), asset.assetTypeId())) {
                        throw ApiException.validation("Asset " + asset.assetTag() + " does not match line asset type.");
                    }
                    if (type.mandatoryCustodian() && input.targetCustodianUserId() == null) {
                        throw ApiException.validation(
                                "Asset type '" + type.name() + "' requires an active individual custodian.");
                    }
                    if (openTransfers.contains(asset.assetId())) {
                        throw ApiException.conflict("Asset " + asset.assetTag() + " has an open transfer.");
                    }
                    if (asset.operationalState() != OperationalState.IN_SERVICE || asset.reviewerHoldActive()
                            || (asset.condition() != AssetCondition.NEW && asset.condition() != AssetCondition.GOOD
                            && asset.condition() != AssetCondition.FAIR)) {
                        throw ApiException.conflict("Asset " + asset.assetTag() + " is not eligible for fulfillment.");
                    }
                    if (input.reservationId() != null) {
                        if (asset.allocationState() != AllocationState.RESERVED || asset.responsibleDepartmentId() != null) {
                            throw ApiException.conflict("Asset " + asset.assetTag() + " is not reserved in Central Pool.");
                        }
                    } else if (asset.allocationState() != AllocationState.UNALLOCATED || asset.responsibleDepartmentId() != null) {
                        throw ApiException.conflict("Asset " + asset.assetTag() + " is not available unallocated in Central Pool.");
                    }
                }

                int qty = sortedIds.size();
                // Phase 2: Level 14 M05 batch header
                String batchReason = notes != null ? notes : ("Provision fulfillment for " + preReq.requestCode());
                ProvisionFulfillmentGateway.PreparedFulfillmentBatch preparedBatch =
                        fulfillmentGateway.createFulfillmentBatchHeader(conn,
                                new ProvisionFulfillmentGateway.FulfillmentBatchHeaderCommand(
                                        BulkBatchKind.INDIVIDUAL_ASSETS, input.batchCode(),
                                        preReq.primaryDepartmentId(), input.targetLocationId(),
                                        input.targetCustodianUserId(), qty, batchReason,
                                        principal, correlationId, now, locked.assets()));

                // Phase 3: Level 15 M06 accounting
                ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
                verifyRequestVersion(row, input.requestExpectedVersion());
                validateApprovedAndNoPendingProposals(conn, row);
                List<ProvisionRepository.LineRow> allLines = repo.findActiveLinesByRequest(conn, reqId, true);
                ProvisionRepository.LineRow line = allLines.stream()
                        .filter(l -> l.provisionRequestLineId() == lineId).findFirst().orElseThrow();
                if (qty > line.remainingQuantity()) {
                    throw ApiException.conflict("Fulfillment quantity exceeds remaining line quantity.");
                }
                int newReserved = line.reservedQuantity();
                if (input.reservationId() != null) {
                    ProvisionRepository.ReservationRow res = repo.lockReservationById(conn, input.reservationId())
                            .orElseThrow(() -> ApiException.notFound("Reservation not found."));
                    if (res.version() != input.reservationExpectedVersion()) {
                        throw ApiException.conflict("Reservation version is stale; please refresh.");
                    }
                    if (res.requestId() != reqId || res.provisionRequestLineId() != lineId || !isActiveHoldState(res.state())) {
                        throw ApiException.conflict("Reservation is not active for this request line.");
                    }
                    List<ProvisionRepository.ReservationItemRow> resItems = repo.findReservationItems(conn, res.reservationId(), true);
                    Set<Long> idSet = Set.copyOf(sortedIds);
                    int matched = 0;
                    for (ProvisionRepository.ReservationItemRow item : resItems) {
                        if (idSet.contains(item.assetId()) && item.itemState() == ProvisionReservationItemState.ACTIVE) {
                            repo.updateReservationItemState(conn, item.reservationItemId(), ProvisionReservationItemState.FULFILLED, now);
                            matched++;
                        }
                    }
                    if (matched != qty) {
                        throw ApiException.conflict("Selected assets do not match active items in reservation " + res.reservationCode() + ".");
                    }
                    int newResFulfilled = res.fulfilledQuantity() + qty;
                    ProvisionReservationState nextResState = (newResFulfilled + res.releasedQuantity() == res.reservedQuantity())
                            ? ProvisionReservationState.FULFILLED : ProvisionReservationState.PARTIALLY_FULFILLED;
                    repo.updateReservationCountersAndState(conn, res.reservationId(), res.version(),
                            newResFulfilled, res.releasedQuantity(), nextResState,
                            nextResState == ProvisionReservationState.FULFILLED ? now : null,
                            nextResState == ProvisionReservationState.FULFILLED ? "Fulfilled" : null, now);
                    newReserved -= qty;
                } else if (qty > line.remainingQuantity() - line.reservedQuantity()) {
                    throw ApiException.conflict("Direct fulfillment cannot consume units already held by active reservations.");
                }

                int newFulfilled = line.fulfilledQuantity() + qty;
                ProvisionFulfillmentState lineState = ProvisionAccounting.computeLineState(
                        line.approvedQuantity(), newFulfilled, line.cancelledQuantity());
                repo.updateLineAccounting(conn, lineId, newReserved, newFulfilled, line.cancelledQuantity(), lineState, now);
                List<ProvisionRepository.LineRow> rollupLines = replaceLine(allLines, line, newReserved, newFulfilled, lineState);
                ProvisionFulfillmentState reqState = ProvisionAccounting.computeRequestRollup(rollupLines);
                repo.updateRequestFulfillmentState(conn, reqId, reqState, now);
                repo.bumpRequestVersion(conn, reqId, input.requestExpectedVersion(), now);

                String fulCode = codeSeqRepo.nextFulfillmentCode(conn, now.atZone(timezone).getYear());
                long fulId = repo.insertFulfillment(conn, fulCode, reqId, lineId, input.reservationId(),
                        ProvisionFulfillmentChannel.CENTRAL_POOL_ALLOCATION,
                        preparedBatch.batchSummary().batchId(), qty, notes,
                        principal.userId(), principal.institutionalPersonId(), correlationId, now);

                // Phase 4: Pre-locked asset writes (zero new locks)
                for (IndividualAssetRecord asset : locked.assets()) {
                    assetGateway.updatePreLockedAssetState(conn, locked,
                            new InventoryAssetLifecycleGateway.AssetStateMutation(
                                    asset.assetId(), asset.operationalState(), asset.condition(),
                                    AllocationState.ALLOCATED, asset.reviewerHoldActive(), asset.reviewerHoldReason(),
                                    row.primaryDepartmentId(), input.targetCustodianUserId(),
                                    input.targetLocationId(), asset.verificationState(), asset.lastVerifiedAtUtc(),
                                    null, principal.userId(), now));
                }

                // Phase 5 (Level 17): Notification
                publishFulfillmentNotification(conn, row, fulCode, qty, notifyRecipients, principal.userId(), now);
                // Phase 6 (Level 19): M05 movement history
                fulfillmentGateway.appendFulfillmentHistory(conn, preparedBatch,
                        "Provision " + row.requestCode() + " / " + fulCode + (notes != null ? ": " + notes : ""),
                        correlationId);
                // Phase 7 (Level 20): Audit strictly last
                auditWriter.append(conn, AuditEvent.builder()
                        .occurredAt(now).actorType("USER").actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS).actionType("PROVISION_FULFILLMENT_RECORDED")
                        .targetEntityType("PROVISION_FULFILLMENT").targetEntityId(String.valueOf(fulId))
                        .afterSummary(Map.of("fulfillmentCode", fulCode, "requestCode", row.requestCode(),
                                "batchCode", preparedBatch.batchSummary().batchCode(), "quantity", qty))
                        .reason(batchReason).requestId(correlationId).build());

                return buildFulfillmentResult(conn, fulId, fulCode, reqId, lineId, input.reservationId(),
                        preparedBatch, qty, notes, principal, now);
            } else {
                if (input.sourceBucketId() == null || input.sourceBucketId() <= 0
                        || input.quantity() == null || input.quantity() < 1) {
                    throw ApiException.validation("sourceBucketId and positive quantity are required for QUANTITY_STOCK.");
                }
                int qty = input.quantity();
                String batchReason = notes != null ? notes : ("Provision stock fulfillment for " + preReq.requestCode());
                StockLedgerGateway.PreparePairedMovementCommand cmd = new StockLedgerGateway.PreparePairedMovementCommand(
                        input.sourceBucketId(), input.targetLocationId(), preReq.primaryDepartmentId(),
                        StockMovementType.ALLOCATION, qty, null, batchReason, principal, now, notifyRecipients);
                // Phase 1: Levels 2..12 locks
                StockLedgerGateway.PreparedPairedMovement preparedStock = input.reservationId() != null
                        ? stockGateway.prepareReservedFulfillmentPairedMovement(conn, cmd)
                        : stockGateway.preparePairedMovement(conn, cmd);
                authService.authorizeDualBoundaryMutation(principal, Permission.ALLOCATION_MANAGE,
                        null, preparedStock.categoryId(), preReq.primaryDepartmentId(),
                        SeparationOfDutiesContext.none(),
                        "PROVISION_FULFILLMENT", "NEW", correlationId);
                if (!Objects.equals(preLine.assetTypeId(), preparedStock.assetTypeId())) {
                    throw ApiException.validation("Source stock bucket does not match line asset type.");
                }
                if (preparedStock.sourceBucket().responsibleDepartmentId() != null) {
                    throw ApiException.conflict("Fulfillment source stock bucket must belong to Central Institutional Pool.");
                }

                // Phase 2: Level 14 M05 batch header
                ProvisionFulfillmentGateway.PreparedFulfillmentBatch preparedBatch =
                        fulfillmentGateway.createFulfillmentBatchHeader(conn,
                                new ProvisionFulfillmentGateway.FulfillmentBatchHeaderCommand(
                                        BulkBatchKind.QUANTITY_STOCK, input.batchCode(),
                                        preReq.primaryDepartmentId(), input.targetLocationId(),
                                        null, qty, batchReason, principal, correlationId, now, List.of()));

                // Phase 3: Level 15 M06 accounting
                ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
                verifyRequestVersion(row, input.requestExpectedVersion());
                validateApprovedAndNoPendingProposals(conn, row);
                List<ProvisionRepository.LineRow> allLines = repo.findActiveLinesByRequest(conn, reqId, true);
                ProvisionRepository.LineRow line = allLines.stream()
                        .filter(l -> l.provisionRequestLineId() == lineId).findFirst().orElseThrow();
                if (qty > line.remainingQuantity()) {
                    throw ApiException.conflict("Fulfillment quantity exceeds remaining line quantity.");
                }
                int newReserved = line.reservedQuantity();
                String resCode = null;
                if (input.reservationId() != null) {
                    ProvisionRepository.ReservationRow res = repo.lockReservationById(conn, input.reservationId())
                            .orElseThrow(() -> ApiException.notFound("Reservation not found."));
                    if (res.version() != input.reservationExpectedVersion()) {
                        throw ApiException.conflict("Reservation version is stale; please refresh.");
                    }
                    if (res.requestId() != reqId || res.provisionRequestLineId() != lineId
                            || !isActiveHoldState(res.state()) || !Objects.equals(res.sourceBucketId(), input.sourceBucketId())) {
                        throw ApiException.conflict("Reservation does not match active stock bucket for this line.");
                    }
                    if (qty > res.unfulfilledReservedQuantity()) {
                        throw ApiException.conflict("Fulfillment quantity exceeds unfulfilled reserved balance.");
                    }
                    resCode = res.reservationCode();
                    int newResFulfilled = res.fulfilledQuantity() + qty;
                    ProvisionReservationState nextResState = (newResFulfilled + res.releasedQuantity() == res.reservedQuantity())
                            ? ProvisionReservationState.FULFILLED : ProvisionReservationState.PARTIALLY_FULFILLED;
                    repo.updateReservationCountersAndState(conn, res.reservationId(), res.version(),
                            newResFulfilled, res.releasedQuantity(), nextResState,
                            nextResState == ProvisionReservationState.FULFILLED ? now : null,
                            nextResState == ProvisionReservationState.FULFILLED ? "Fulfilled" : null, now);
                    newReserved -= qty;
                } else if (qty > line.remainingQuantity() - line.reservedQuantity()) {
                    throw ApiException.conflict("Direct fulfillment cannot consume units already held by active reservations.");
                }

                int newFulfilled = line.fulfilledQuantity() + qty;
                ProvisionFulfillmentState lineState = ProvisionAccounting.computeLineState(
                        line.approvedQuantity(), newFulfilled, line.cancelledQuantity());
                repo.updateLineAccounting(conn, lineId, newReserved, newFulfilled, line.cancelledQuantity(), lineState, now);
                List<ProvisionRepository.LineRow> rollupLines = replaceLine(allLines, line, newReserved, newFulfilled, lineState);
                ProvisionFulfillmentState reqState = ProvisionAccounting.computeRequestRollup(rollupLines);
                repo.updateRequestFulfillmentState(conn, reqId, reqState, now);
                repo.bumpRequestVersion(conn, reqId, input.requestExpectedVersion(), now);

                String fulCode = codeSeqRepo.nextFulfillmentCode(conn, now.atZone(timezone).getYear());
                long fulId = repo.insertFulfillment(conn, fulCode, reqId, lineId, input.reservationId(),
                        ProvisionFulfillmentChannel.CENTRAL_POOL_ALLOCATION,
                        preparedBatch.batchSummary().batchId(), qty, notes,
                        principal.userId(), principal.institutionalPersonId(), correlationId, now);

                // Phase 4 (Level 17): Notification
                publishFulfillmentNotification(conn, row, fulCode, qty, notifyRecipients, principal.userId(), now);
                // Phase 5 (Level 18): Stock ledger
                if (input.reservationId() != null) {
                    stockGateway.recordPreparedReservedFulfillment(conn, preparedStock,
                            preparedBatch.batchSummary().batchId(), resCode,
                            preparedBatch.batchSummary().batchCode(), correlationId);
                } else {
                    stockGateway.recordPreparedPairedMovement(conn, preparedStock,
                            preparedBatch.batchSummary().batchId(), "BULK_ALLOCATION_BATCH",
                            preparedBatch.batchSummary().batchCode(), correlationId);
                }
                // Phase 6 (Level 20): Audit strictly last
                auditWriter.append(conn, AuditEvent.builder()
                        .occurredAt(now).actorType("USER").actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS).actionType("PROVISION_FULFILLMENT_RECORDED")
                        .targetEntityType("PROVISION_FULFILLMENT").targetEntityId(String.valueOf(fulId))
                        .afterSummary(Map.of("fulfillmentCode", fulCode, "requestCode", row.requestCode(),
                                "batchCode", preparedBatch.batchSummary().batchCode(), "quantity", qty))
                        .reason(batchReason).requestId(correlationId).build());

                return buildFulfillmentResult(conn, fulId, fulCode, reqId, lineId, input.reservationId(),
                        preparedBatch, qty, notes, principal, now);
            }
        });
    }

    private ProvisionFulfillmentResultDto buildFulfillmentResult(
            Connection conn,
            long fulId,
            String fulCode,
            long reqId,
            long lineId,
            Long reservationId,
            ProvisionFulfillmentGateway.PreparedFulfillmentBatch preparedBatch,
            int qty,
            String notes,
            AuthenticatedPrincipal principal,
            Instant now
    ) {
        ProvisionFulfillmentDto dto = new ProvisionFulfillmentDto(
                fulId, fulCode, reqId, lineId, reservationId,
                ProvisionFulfillmentChannel.CENTRAL_POOL_ALLOCATION,
                preparedBatch.batchSummary().batchId(),
                preparedBatch.batchSummary().batchCode(),
                qty, notes, principal.userId(), principal.displayName(), now);
        ProvisionRequestLineDto updatedLine = repo.loadLineDtos(conn, reqId).stream()
                .filter(l -> l.provisionRequestLineId() == lineId).findFirst().orElseThrow();
        ProvisionRequestSummaryDto updatedSummary = repo.loadRequestSummary(conn, reqId);
        return new ProvisionFulfillmentResultDto(dto, preparedBatch.batchSummary(), updatedLine, updatedSummary);
    }

    private void publishExpiryNotification(
            Connection conn,
            ProvisionRepository.RequestRow req,
            ProvisionRepository.ReservationRow res,
            int released,
            List<Long> recipients,
            Instant now
    ) {
        List<Long> active = recipients.stream()
                .filter(uid -> userRepo.findById(conn, uid).map(u -> u.accountStatus() == AccountStatus.ACTIVE).orElse(false))
                .toList();
        notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                "RSV_EXPIRED:" + res.reservationId(),
                active,
                "RESERVATION_EXPIRED",
                "PROVISION_RESERVATION",
                res.reservationId(),
                "Reservation Expired: " + res.reservationCode(),
                "Reservation " + res.reservationCode() + " for " + req.requestCode()
                        + " expired. " + released + " unfulfilled unit(s) were released back to Central Pool.",
                now
        ));
    }

    private void publishFulfillmentNotification(
            Connection conn,
            ProvisionRepository.RequestRow req,
            String fulCode,
            int qty,
            List<Long> recipients,
            long excludeActorId,
            Instant now
    ) {
        List<Long> active = recipients.stream()
                .filter(uid -> uid != excludeActorId)
                .filter(uid -> userRepo.findById(conn, uid).map(u -> u.accountStatus() == AccountStatus.ACTIVE).orElse(false))
                .toList();
        notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                "FUL_RECORDED:" + fulCode,
                active,
                "PROVISION_FULFILLED",
                "PROVISION_REQUEST",
                req.requestId(),
                "Provision Fulfilled: " + req.requestCode(),
                qty + " unit(s) were fulfilled for " + req.requestCode() + " (" + fulCode + ").",
                now
        ));
    }

    private static List<ProvisionRepository.LineRow> replaceLine(
            List<ProvisionRepository.LineRow> allLines,
            ProvisionRepository.LineRow oldLine,
            int newReserved,
            int newFulfilled,
            ProvisionFulfillmentState newState
    ) {
        List<ProvisionRepository.LineRow> out = new ArrayList<>(allLines.size());
        for (ProvisionRepository.LineRow l : allLines) {
            if (l.provisionRequestLineId() == oldLine.provisionRequestLineId()) {
                out.add(new ProvisionRepository.LineRow(
                        l.provisionRequestLineId(), l.requestId(), l.lineNumber(), l.removed(),
                        l.lineKind(), l.assetTypeId(), l.proposedCategoryId(), l.proposedTypeName(),
                        l.proposedManufacturer(), l.proposedModel(), l.proposedInventoryMode(),
                        l.proposedSpecifications(), l.proposedTypeStatus(), l.proposalResolvedByUserId(),
                        l.proposalResolvedAtUtc(), l.proposalResolutionNotes(), l.requestedQuantity(),
                        l.approvedQuantity(), newReserved, newFulfilled, l.cancelledQuantity(),
                        l.approvedQuantity() - newFulfilled - l.cancelledQuantity(),
                        newState, l.lineNotes(), l.createdAtUtc(), l.updatedAtUtc()));
            } else {
                out.add(l);
            }
        }
        return out;
    }

    private static void validateApprovedAndNoPendingProposals(Connection conn, ProvisionRepository.RequestRow row) {
        if (row.approvalState() != ProvisionApprovalState.APPROVED
                && row.approvalState() != ProvisionApprovalState.PARTIALLY_APPROVED) {
            throw ApiException.conflict("Operation requires an APPROVED or PARTIALLY_APPROVED provision request.");
        }
    }

    private static void validateCentralPoolReservable(IndividualAssetRecord asset) {
        if (asset.operationalState() != OperationalState.IN_SERVICE
                || asset.allocationState() != AllocationState.UNALLOCATED
                || asset.responsibleDepartmentId() != null
                || asset.reviewerHoldActive()
                || (asset.condition() != AssetCondition.NEW
                && asset.condition() != AssetCondition.GOOD
                && asset.condition() != AssetCondition.FAIR)) {
            throw ApiException.conflict("Asset " + asset.assetTag() + " is not eligible for Central Pool reservation.");
        }
    }

    private static int resolveDurationDays(Integer requested, int policyDefault) {
        if (requested == null) {
            return policyDefault;
        }
        if (requested < 1 || requested > 30) {
            throw ApiException.validation("durationDays must be between 1 and 30.");
        }
        if (requested > policyDefault) {
            throw ApiException.validation("Requested durationDays exceeds configured policy default of " + policyDefault + " days.");
        }
        return requested;
    }

    private static boolean isActiveHoldState(ProvisionReservationState state) {
        return state == ProvisionReservationState.ACTIVE
                || state == ProvisionReservationState.EXTENDED
                || state == ProvisionReservationState.PARTIALLY_FULFILLED;
    }

    private static void verifyRequestVersion(ProvisionRepository.RequestRow row, long expectedVersion) {
        if (row.version() != expectedVersion) {
            throw new ApiException(409, ApiErrorCodes.CONFLICT,
                    "Provision request was modified concurrently. Please refresh and retry.",
                    Map.of("expectedVersion", expectedVersion, "currentVersion", row.version()));
        }
    }
}
