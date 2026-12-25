package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.CancelProvisionRequest;
import et.edu.dbu.iams.contracts.CancelUnfulfilledRequest;
import et.edu.dbu.iams.contracts.CreateProvisionRequest;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.ProposedTypeResolutionAction;
import et.edu.dbu.iams.contracts.ProposedTypeStatus;
import et.edu.dbu.iams.contracts.ProvisionApprovalState;
import et.edu.dbu.iams.contracts.ProvisionDecision;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentState;
import et.edu.dbu.iams.contracts.ProvisionLineKind;
import et.edu.dbu.iams.contracts.ProvisionRequestDetailDto;
import et.edu.dbu.iams.contracts.ProvisionRequestLineInput;
import et.edu.dbu.iams.contracts.ProvisionRequestListResponse;
import et.edu.dbu.iams.contracts.ProvisionRequestSummaryDto;
import et.edu.dbu.iams.contracts.ResolveProposedTypeRequest;
import et.edu.dbu.iams.contracts.SetProvisionPriorityRequest;
import et.edu.dbu.iams.contracts.Stage1DecisionRequest;
import et.edu.dbu.iams.contracts.Stage2DecisionRequest;
import et.edu.dbu.iams.contracts.UpdateProvisionRequest;
import et.edu.dbu.iams.contracts.VersionOnlyActionRequest;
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
import et.edu.dbu.iams.server.catalogue.AssetTypeRepository;
import et.edu.dbu.iams.server.catalogue.AssetTypeService;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.NotificationPublisher;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
import et.edu.dbu.iams.server.organization.DepartmentRecord;
import et.edu.dbu.iams.server.organization.DepartmentRepository;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserAccountRepository;
import et.edu.dbu.iams.server.user.UserInventoryScopeRepository;
import et.edu.dbu.iams.server.user.UserMembershipRepository;
import et.edu.dbu.iams.server.user.UserRoleRepository;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Core M06 lifecycle service for single-department multi-line Provision Requests
 * ({@code FR-PRV-01..05, FR-PRV-08, FR-PRV-09}).
 */
public class ProvisionRequestService {

    private final TransactionManager transactionManager;
    private final M06CodeSequenceRepository codeSeqRepo;
    private final ProvisionRepository repo;
    private final UserAccountRepository userRepo;
    private final UserRoleRepository roleRepo;
    private final UserMembershipRepository membershipRepo;
    private final UserInventoryScopeRepository scopeRepo;
    private final DepartmentRepository deptRepo;
    private final AssetTypeRepository assetTypeRepo;
    private final AssetTypeService assetTypeService;
    private final InventoryAssetLifecycleGateway assetGateway;
    private final StockLedgerGateway stockGateway;
    private final AuthorizationService authService;
    private final AuditWriter auditWriter;
    private final Clock clock;
    private final ZoneId timezone;
    private volatile NotificationPublisher notificationPublisher = NotificationPublisher.NO_OP;

    public ProvisionRequestService(
            TransactionManager transactionManager,
            M06CodeSequenceRepository codeSeqRepo,
            ProvisionRepository repo,
            UserAccountRepository userRepo,
            UserRoleRepository roleRepo,
            UserMembershipRepository membershipRepo,
            UserInventoryScopeRepository scopeRepo,
            DepartmentRepository deptRepo,
            AssetTypeRepository assetTypeRepo,
            AssetTypeService assetTypeService,
            InventoryAssetLifecycleGateway assetGateway,
            StockLedgerGateway stockGateway,
            AuthorizationService authService,
            AuditWriter auditWriter,
            Clock clock,
            ZoneId timezone
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager);
        this.codeSeqRepo = Objects.requireNonNull(codeSeqRepo);
        this.repo = Objects.requireNonNull(repo);
        this.userRepo = Objects.requireNonNull(userRepo);
        this.roleRepo = Objects.requireNonNull(roleRepo);
        this.membershipRepo = Objects.requireNonNull(membershipRepo);
        this.scopeRepo = Objects.requireNonNull(scopeRepo);
        this.deptRepo = Objects.requireNonNull(deptRepo);
        this.assetTypeRepo = Objects.requireNonNull(assetTypeRepo);
        this.assetTypeService = Objects.requireNonNull(assetTypeService);
        this.assetGateway = Objects.requireNonNull(assetGateway);
        this.stockGateway = Objects.requireNonNull(stockGateway);
        this.authService = Objects.requireNonNull(authService);
        this.auditWriter = Objects.requireNonNull(auditWriter);
        this.clock = Objects.requireNonNull(clock);
        this.timezone = Objects.requireNonNull(timezone);
    }

    public void setNotificationPublisher(NotificationPublisher notificationPublisher) {
        this.notificationPublisher = notificationPublisher != null ? notificationPublisher : NotificationPublisher.NO_OP;
    }

    public ProvisionRequestListResponse listRequests(
            AuthenticatedPrincipal principal,
            Long departmentId,
            ProvisionApprovalState approvalState,
            ProvisionFulfillmentState fulfillmentState,
            boolean pendingProposalOnly,
            boolean mineOnly,
            String search,
            int page,
            int size,
            String requestId
    ) {
        int safePage = ProvisionAccounting.normalizePage(page);
        int safeSize = ProvisionAccounting.normalizeSize(size);
        if (departmentId != null) {
            authService.requireAuthorized(principal, Permission.PROVISION_READ,
                    ResourceScope.forDepartment(departmentId), SeparationOfDutiesContext.none(),
                    "PROVISION_REQUEST", "DEPT:" + departmentId, requestId);
        } else {
            authService.requireAuthorized(principal, Permission.PROVISION_READ,
                    ResourceScope.forCollectionQuery(), SeparationOfDutiesContext.none(),
                    "PROVISION_REQUEST", "LIST", requestId);
        }
        InventoryCollectionScope scope = authService.resolveCollectionScope(principal, Permission.PROVISION_READ);
        Long requesterFilter = mineOnly ? principal.userId() : null;
        return transactionManager.executeInTransaction(conn -> {
            List<ProvisionRequestSummaryDto> items = repo.listRequests(
                    conn, scope, requesterFilter, departmentId, approvalState, fulfillmentState,
                    pendingProposalOnly, search, safePage, safeSize);
            long total = repo.countRequests(
                    conn, scope, requesterFilter, departmentId, approvalState, fulfillmentState,
                    pendingProposalOnly, search);
            return new ProvisionRequestListResponse(items, safePage, safeSize, total,
                    ProvisionAccounting.totalPages(total, safeSize));
        });
    }

    public ProvisionRequestDetailDto getRequestDetail(AuthenticatedPrincipal principal, long reqId, String requestId) {
        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow row = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            authService.requireAuthorized(principal, Permission.PROVISION_READ,
                    ResourceScope.forDepartment(row.primaryDepartmentId()), SeparationOfDutiesContext.none(),
                    "PROVISION_REQUEST", String.valueOf(reqId), requestId);
            return loadDetail(conn, row, clock.instant());
        });
    }

    public ProvisionRequestDetailDto createDraft(
            AuthenticatedPrincipal principal,
            CreateProvisionRequest input,
            String requestId
    ) {
        if (input == null) {
            throw ApiException.malformedJson("Provision request payload is required.");
        }
        if (input.primaryDepartmentId() <= 0) {
            throw ApiException.validation("primaryDepartmentId must be positive.", Map.of("field", "primaryDepartmentId"));
        }
        authService.requireAuthorized(principal, Permission.PROVISION_CREATE,
                ResourceScope.forDepartment(input.primaryDepartmentId()), SeparationOfDutiesContext.none(),
                "PROVISION_REQUEST", "NEW", requestId);
        String title = ProvisionAccounting.requireText(input.title(), "title", 200);
        String justification = ProvisionAccounting.requireText(input.justification(), "justification", 1000);
        validateLineInputs(input.lines());
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            lockAndVerifyActiveActor(conn, principal.userId(), Set.of());
            Set<Long> typeIds = collectAssetTypeIds(input.lines());
            Map<Long, AssetTypeRecord> lockedTypes = lockActiveAssetTypes(conn, typeIds);
            DepartmentRecord dept = deptRepo.lockByIdForUpdate(conn, input.primaryDepartmentId())
                    .orElseThrow(() -> ApiException.notFound("Department not found."));
            if (dept.status() != OrganizationStatus.ACTIVE) {
                throw ApiException.conflict("Archived department cannot submit new provision requests.");
            }
            if (input.linkedParentRequestId() != null) {
                repo.lockRequestById(conn, input.linkedParentRequestId(), true)
                        .orElseThrow(() -> ApiException.notFound("Linked parent provision request not found."));
            }

            int year = now.atZone(timezone).getYear();
            String code = codeSeqRepo.nextRequestCode(conn, year);
            long newReqId = repo.insertRequest(
                    conn, code, input.primaryDepartmentId(), input.linkedParentRequestId(), null,
                    title, justification, principal.userId(), principal.institutionalPersonId(), now);

            int lineNum = 1;
            for (ProvisionRequestLineInput line : input.lines()) {
                insertValidatedLine(conn, newReqId, lineNum++, line, lockedTypes, now);
            }
            audit(conn, principal, "PROVISION_REQUEST_DRAFT_CREATED", newReqId,
                    Map.of("requestCode", code, "departmentId", dept.departmentId(), "lineCount", input.lines().size()),
                    "Created provision request draft", requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, newReqId).orElseThrow(), now);
        });
    }

    public ProvisionRequestDetailDto updateDraft(
            AuthenticatedPrincipal principal,
            long reqId,
            UpdateProvisionRequest input,
            String requestId
    ) {
        if (input == null) {
            throw ApiException.malformedJson("Update payload is required.");
        }
        Instant now = clock.instant();
        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow pre = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            requireOwningRequester(principal, pre, requestId);
            lockAndVerifyActiveActor(conn, principal.userId(), Set.of());
            if (input.lines() != null) {
                validateLineInputs(input.lines());
            }
            Map<Long, AssetTypeRecord> lockedTypes = input.lines() != null
                    ? lockActiveAssetTypes(conn, collectAssetTypeIds(input.lines())) : Map.of();
            if (input.linkedParentRequestId() != null) {
                if (input.linkedParentRequestId() == reqId) {
                    throw ApiException.validation("A provision request cannot link to itself.");
                }
                repo.findRequestById(conn, input.linkedParentRequestId())
                        .orElseThrow(() -> ApiException.notFound("Linked parent provision request not found."));
            }
            ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
            verifyVersion(row, input.expectedVersion());
            if (row.approvalState() != ProvisionApprovalState.DRAFT
                    && row.approvalState() != ProvisionApprovalState.NEEDS_CLARIFICATION) {
                throw ApiException.conflict("Only DRAFT or NEEDS_CLARIFICATION requests can be edited.");
            }
            String title = input.title() != null ? ProvisionAccounting.requireText(input.title(), "title", 200) : row.title();
            String justification = input.justification() != null
                    ? ProvisionAccounting.requireText(input.justification(), "justification", 1000) : row.justification();
            Long linkedParent = input.clearLinkedParentRequest() ? null
                    : (input.linkedParentRequestId() != null ? input.linkedParentRequestId() : row.linkedParentRequestId());

            repo.updateDraftHeader(conn, reqId, input.expectedVersion(), title, justification, linkedParent, now);
            if (input.lines() != null) {
                List<ProvisionRepository.LineRow> existing = repo.findActiveLinesByRequest(conn, reqId, true);
                Map<Long, ProvisionRepository.LineRow> byId = new HashMap<>();
                int maxLineNum = 0;
                for (ProvisionRepository.LineRow l : existing) {
                    byId.put(l.provisionRequestLineId(), l);
                    maxLineNum = Math.max(maxLineNum, l.lineNumber());
                }
                Set<Long> kept = new LinkedHashSet<>();
                for (ProvisionRequestLineInput lineIn : input.lines()) {
                    if (lineIn.lineId() != null && byId.containsKey(lineIn.lineId())) {
                        kept.add(lineIn.lineId());
                        updateValidatedLine(conn, lineIn, lockedTypes, now);
                    } else {
                        insertValidatedLine(conn, reqId, ++maxLineNum, lineIn, lockedTypes, now);
                    }
                }
                for (ProvisionRepository.LineRow l : existing) {
                    if (!kept.contains(l.provisionRequestLineId())) {
                        repo.softRemoveLine(conn, l.provisionRequestLineId(), now);
                    }
                }
            }
            audit(conn, principal, "PROVISION_REQUEST_UPDATED", reqId,
                    Map.of("requestCode", row.requestCode()), "Updated draft provision request", requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, reqId).orElseThrow(), now);
        });
    }

    public ProvisionRequestDetailDto submit(
            AuthenticatedPrincipal principal,
            long reqId,
            VersionOnlyActionRequest input,
            String requestId
    ) {
        if (input == null) {
            throw ApiException.malformedJson("Version payload is required.");
        }
        Instant now = clock.instant();
        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow pre = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            requireOwningRequester(principal, pre, requestId);
            List<Long> supervisors = repo.findCandidateSupervisorUserIds(conn, pre.primaryDepartmentId());
            lockUsersAscendingForActorAndRecipients(conn, principal.userId(), supervisors);
            deptRepo.lockByIdForUpdate(conn, pre.primaryDepartmentId());

            ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
            verifyVersion(row, input.expectedVersion());
            List<ProvisionRepository.LineRow> lines = repo.findActiveLinesByRequest(conn, reqId, true);
            if (lines.isEmpty()) {
                throw ApiException.validation("At least one active line is required before submission.");
            }
            repo.transitionSubmit(conn, reqId, input.expectedVersion(), now);
            repo.insertApprovalHistory(conn, reqId, row.approvalCycle(), "SUBMIT", null,
                    "SUBMITTED", principal.userId(), principal.institutionalPersonId(),
                    row.approvalState().name(), ProvisionApprovalState.DEPARTMENT_REVIEW.name(),
                    ProvisionAccounting.optionalText(input.note(), "note", 500), requestId, now);

            List<Long> eligibleRecipients = filterEligibleSupervisors(conn, supervisors, row.primaryDepartmentId(),
                    row.requesterPersonId());
            notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                    "PRV_SUBMIT:" + reqId + ":" + row.approvalCycle(),
                    eligibleRecipients,
                    "PROVISION_SUBMITTED",
                    "PROVISION_REQUEST",
                    reqId,
                    "Provision Request Ready for Supervisor Review",
                    "Request " + row.requestCode() + " (" + row.title() + ") awaits Supervisor review.",
                    now
            ));
            audit(conn, principal, "PROVISION_REQUEST_SUBMITTED", reqId,
                    Map.of("requestCode", row.requestCode(), "toState", "DEPARTMENT_REVIEW"),
                    "Submitted provision request", requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, reqId).orElseThrow(), now);
        });
    }

    public ProvisionRequestDetailDto resubmit(
            AuthenticatedPrincipal principal,
            long reqId,
            VersionOnlyActionRequest input,
            String requestId
    ) {
        if (input == null) {
            throw ApiException.malformedJson("Version payload is required.");
        }
        Instant now = clock.instant();
        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow pre = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            requireOwningRequester(principal, pre, requestId);
            List<Long> supervisors = repo.findCandidateSupervisorUserIds(conn, pre.primaryDepartmentId());
            lockUsersAscendingForActorAndRecipients(conn, principal.userId(), supervisors);
            deptRepo.lockByIdForUpdate(conn, pre.primaryDepartmentId());

            ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
            verifyVersion(row, input.expectedVersion());
            List<ProvisionRepository.LineRow> lines = repo.findActiveLinesByRequest(conn, reqId, true);
            if (lines.isEmpty()) {
                throw ApiException.validation("At least one active line is required before resubmission.");
            }
            repo.transitionResubmit(conn, reqId, input.expectedVersion(), now);
            repo.resetClarifiedProposalLines(conn, reqId, now);
            int newCycle = row.approvalCycle() + 1;
            repo.insertApprovalHistory(conn, reqId, newCycle, "RESUBMIT", null,
                    "RESUBMITTED", principal.userId(), principal.institutionalPersonId(),
                    row.approvalState().name(), ProvisionApprovalState.DEPARTMENT_REVIEW.name(),
                    ProvisionAccounting.optionalText(input.note(), "note", 500), requestId, now);

            List<Long> eligibleRecipients = filterEligibleSupervisors(conn, supervisors, row.primaryDepartmentId(),
                    row.requesterPersonId());
            notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                    "PRV_RESUBMIT:" + reqId + ":" + newCycle,
                    eligibleRecipients,
                    "PROVISION_RESUBMITTED",
                    "PROVISION_REQUEST",
                    reqId,
                    "Provision Request Resubmitted",
                    "Request " + row.requestCode() + " was resubmitted (cycle " + newCycle + ") for Stage 1 review.",
                    now
            ));
            audit(conn, principal, "PROVISION_REQUEST_RESUBMITTED", reqId,
                    Map.of("requestCode", row.requestCode(), "approvalCycle", newCycle),
                    "Resubmitted provision request after clarification", requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, reqId).orElseThrow(), now);
        });
    }

    public ProvisionRequestDetailDto decideStage1(
            AuthenticatedPrincipal principal,
            long reqId,
            Stage1DecisionRequest input,
            String requestId
    ) {
        if (input == null || input.decision() == null) {
            throw ApiException.validation("decision is required.", Map.of("field", "decision"));
        }
        if (input.decision() == ProvisionDecision.PARTIAL_APPROVE) {
            throw ApiException.validation("PARTIAL_APPROVE is only allowed in Stage 2 review.");
        }
        String reason = (input.decision() == ProvisionDecision.NEEDS_CLARIFICATION
                || input.decision() == ProvisionDecision.REJECT)
                ? ProvisionAccounting.requireText(input.reason(), "reason", 500)
                : ProvisionAccounting.optionalText(input.reason(), "reason", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow pre = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            authService.requireAuthorized(principal, Permission.PROVISION_STAGE1_APPROVE,
                    ResourceScope.forDepartment(pre.primaryDepartmentId()),
                    SeparationOfDutiesContext.distinctFromActors(
                            Set.of(pre.requesterUserId()), Set.of(pre.requesterPersonId())),
                    "PROVISION_REQUEST", String.valueOf(reqId), requestId);

            List<Long> candidates = new ArrayList<>();
            candidates.add(pre.requesterUserId());
            if (input.decision() == ProvisionDecision.APPROVE) {
                candidates.addAll(repo.findCandidateAssetManagerUserIds(conn, pre.primaryDepartmentId()));
            }
            lockUsersAscendingForActorAndRecipients(conn, principal.userId(), candidates);
            deptRepo.lockByIdForUpdate(conn, pre.primaryDepartmentId());

            ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
            verifyVersion(row, input.expectedVersion());
            if (row.approvalState() != ProvisionApprovalState.DEPARTMENT_REVIEW) {
                throw ApiException.conflict("Request is not awaiting Stage 1 departmental review.");
            }
            if (principal.userId() == row.requesterUserId()
                    || principal.institutionalPersonId().equals(row.requesterPersonId())) {
                throw ApiException.forbidden(
                        "Separation of Duties violation: Requester cannot perform Stage 1 approval.");
            }

            ProvisionApprovalState toState = switch (input.decision()) {
                case APPROVE -> ProvisionApprovalState.ASSET_REVIEW;
                case NEEDS_CLARIFICATION -> ProvisionApprovalState.NEEDS_CLARIFICATION;
                case REJECT -> ProvisionApprovalState.REJECTED;
                case PARTIAL_APPROVE -> throw new IllegalStateException();
            };

            repo.applyStage1Decision(conn, reqId, input.expectedVersion(), toState,
                    principal.userId(), principal.institutionalPersonId(), reason, now);
            repo.insertApprovalHistory(conn, reqId, row.approvalCycle(), "STAGE1_DECISION", null,
                    input.decision().name(), principal.userId(), principal.institutionalPersonId(),
                    row.approvalState().name(), toState.name(), reason, requestId, now);

            List<Long> recipients = filterActiveHumanUsers(conn, candidates, principal.userId());
            notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                    "PRV_S1:" + reqId + ":" + row.approvalCycle(),
                    recipients,
                    "PROVISION_STAGE1_" + input.decision().name(),
                    "PROVISION_REQUEST",
                    reqId,
                    "Supervisor Decision: " + row.requestCode(),
                    "Supervisor review outcome on " + row.requestCode() + ": " + toState.name()
                            + (reason != null ? " - " + reason : ""),
                    now
            ));
            audit(conn, principal, "PROVISION_STAGE1_" + input.decision().name(), reqId,
                    Map.of("requestCode", row.requestCode(), "toState", toState.name(), "cycle", row.approvalCycle()),
                    reason != null ? reason : "Stage 1 decision recorded", requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, reqId).orElseThrow(), now);
        });
    }

    public ProvisionRequestDetailDto resolveProposal(
            AuthenticatedPrincipal principal,
            long reqId,
            long lineId,
            ResolveProposedTypeRequest input,
            String requestId
    ) {
        if (input == null || input.action() == null) {
            throw ApiException.validation("action is required.", Map.of("field", "action"));
        }
        String reason = (input.action() == ProposedTypeResolutionAction.RETURN_FOR_CLARIFICATION
                || input.action() == ProposedTypeResolutionAction.REJECT)
                ? ProvisionAccounting.requireText(input.reason(), "reason", 500)
                : ProvisionAccounting.optionalText(input.reason(), "reason", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow pre = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            authService.requireAuthorized(principal, Permission.PROVISION_STAGE2_APPROVE,
                    ResourceScope.forInventory(pre.primaryDepartmentId(), null),
                    SeparationOfDutiesContext.distinctFromActors(
                            pre.stage1ApproverUserId() != null
                                    ? Set.of(pre.requesterUserId(), pre.stage1ApproverUserId())
                                    : Set.of(pre.requesterUserId()),
                            pre.stage1ApproverPersonId() != null
                                    ? Set.of(pre.requesterPersonId(), pre.stage1ApproverPersonId())
                                    : Set.of(pre.requesterPersonId())),
                    "PROVISION_REQUEST_LINE", String.valueOf(lineId), requestId);

            lockUsersAscendingForActorAndRecipients(conn, principal.userId(), List.of(pre.requesterUserId()));

            Long resolvedAssetTypeId = null;
            ProposedTypeStatus nextStatus;
            if (input.action() == ProposedTypeResolutionAction.CREATE_NEW_TYPE) {
                if (input.newAssetType() == null) {
                    throw ApiException.validation("newAssetType payload is required for CREATE_NEW_TYPE.");
                }
                AssetTypeRecord createdType;
                try {
                    createdType = assetTypeService.createAssetTypeOnConnection(
                            conn, principal, input.newAssetType(), now, requestId);
                } catch (et.edu.dbu.iams.server.audit.AuditWriteException ex) {
                    throw new IllegalStateException("Failed to record asset type audit entry.", ex);
                }
                resolvedAssetTypeId = createdType.assetTypeId();
                nextStatus = ProposedTypeStatus.CREATED_NEW_TYPE;
            } else if (input.action() == ProposedTypeResolutionAction.MAP_TO_EXISTING_TYPE) {
                if (input.existingAssetTypeId() == null || input.existingAssetTypeId() <= 0) {
                    throw ApiException.validation("existingAssetTypeId is required for MAP_TO_EXISTING_TYPE.");
                }
                AssetTypeRecord existing = assetTypeRepo.lockByIdForUpdate(conn, input.existingAssetTypeId())
                        .orElseThrow(() -> ApiException.notFound("Existing asset type not found."));
                if (existing.status() != OrganizationStatus.ACTIVE) {
                    throw ApiException.conflict("Cannot map proposed line to an archived asset type.");
                }
                authService.requireAuthorized(principal, Permission.ASSET_CATALOGUE_MANAGE,
                        ResourceScope.forInventory(null, existing.categoryId()),
                        SeparationOfDutiesContext.none(),
                        "ASSET_TYPE", String.valueOf(existing.assetTypeId()), requestId);
                resolvedAssetTypeId = existing.assetTypeId();
                nextStatus = ProposedTypeStatus.MAPPED_EXISTING_TYPE;
            } else if (input.action() == ProposedTypeResolutionAction.RETURN_FOR_CLARIFICATION) {
                nextStatus = ProposedTypeStatus.RETURNED_FOR_CLARIFICATION;
            } else {
                nextStatus = ProposedTypeStatus.REJECTED;
            }

            deptRepo.lockByIdForUpdate(conn, pre.primaryDepartmentId());
            ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
            verifyVersion(row, input.expectedVersion());
            if (row.approvalState() != ProvisionApprovalState.ASSET_REVIEW) {
                throw ApiException.conflict("Proposed Asset Types can only be resolved during ASSET_REVIEW.");
            }
            ProvisionRepository.LineRow line = repo.lockLinesAscending(conn, List.of(lineId), false).get(lineId);
            if (line == null || line.removed() || line.requestId() != reqId) {
                throw ApiException.notFound("Provision request line not found on this request.");
            }
            if (line.lineKind() != ProvisionLineKind.PROPOSED_TYPE
                    || line.proposedTypeStatus() != ProposedTypeStatus.PENDING_REVIEW) {
                throw ApiException.conflict("Selected line is not awaiting proposed Asset Type resolution.");
            }

            repo.updateLineProposalResolution(conn, lineId, nextStatus, resolvedAssetTypeId,
                    principal.userId(), reason, now);
            String toState = row.approvalState().name();
            if (input.action() == ProposedTypeResolutionAction.RETURN_FOR_CLARIFICATION) {
                repo.returnRequestForClarificationFromProposal(conn, reqId, input.expectedVersion(), reason, now);
                toState = ProvisionApprovalState.NEEDS_CLARIFICATION.name();
            } else {
                repo.bumpRequestVersion(conn, reqId, input.expectedVersion(), now);
            }
            repo.insertApprovalHistory(conn, reqId, row.approvalCycle(), "PROPOSAL_RESOLUTION", lineId,
                    input.action().name(), principal.userId(), principal.institutionalPersonId(),
                    row.approvalState().name(), toState, reason, requestId, now);
            audit(conn, principal, "PROVISION_PROPOSAL_RESOLVED", reqId,
                    Map.of("lineId", lineId, "action", input.action().name(),
                            "resolvedAssetTypeId", resolvedAssetTypeId != null ? resolvedAssetTypeId : "NONE"),
                    reason != null ? reason : "Proposed asset type resolved", requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, reqId).orElseThrow(), now);
        });
    }

    public ProvisionRequestDetailDto decideStage2(
            AuthenticatedPrincipal principal,
            long reqId,
            Stage2DecisionRequest input,
            String requestId
    ) {
        if (input == null || input.decision() == null) {
            throw ApiException.validation("decision is required.", Map.of("field", "decision"));
        }
        String reason = (input.decision() == ProvisionDecision.NEEDS_CLARIFICATION
                || input.decision() == ProvisionDecision.REJECT)
                ? ProvisionAccounting.requireText(input.reason(), "reason", 500)
                : ProvisionAccounting.optionalText(input.reason(), "reason", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow pre = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            authService.requireAuthorized(principal, Permission.PROVISION_STAGE2_APPROVE,
                    ResourceScope.forInventory(pre.primaryDepartmentId(), null),
                    SeparationOfDutiesContext.distinctFromActors(
                            pre.stage1ApproverUserId() != null
                                    ? Set.of(pre.requesterUserId(), pre.stage1ApproverUserId())
                                    : Set.of(pre.requesterUserId()),
                            pre.stage1ApproverPersonId() != null
                                    ? Set.of(pre.requesterPersonId(), pre.stage1ApproverPersonId())
                                    : Set.of(pre.requesterPersonId())),
                    "PROVISION_REQUEST", String.valueOf(reqId), requestId);

            lockUsersAscendingForActorAndRecipients(conn, principal.userId(), List.of(pre.requesterUserId()));
            deptRepo.lockByIdForUpdate(conn, pre.primaryDepartmentId());

            ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
            verifyVersion(row, input.expectedVersion());
            if (row.approvalState() != ProvisionApprovalState.ASSET_REVIEW) {
                throw ApiException.conflict("Request is not awaiting Stage 2 Asset Manager review.");
            }
            if (principal.userId() == row.requesterUserId()
                    || principal.institutionalPersonId().equals(row.requesterPersonId())
                    || Objects.equals(principal.userId(), row.stage1ApproverUserId())
                    || principal.institutionalPersonId().equals(row.stage1ApproverPersonId())) {
                throw ApiException.forbidden(
                        "Separation of Duties violation: Stage 2 approver must differ in user account and Person ID from Requester and Stage 1 approver.");
            }

            List<ProvisionRepository.LineRow> lines = repo.findActiveLinesByRequest(conn, reqId, true);
            ProvisionApprovalState toState;
            if (input.decision() == ProvisionDecision.NEEDS_CLARIFICATION) {
                toState = ProvisionApprovalState.NEEDS_CLARIFICATION;
            } else if (input.decision() == ProvisionDecision.REJECT) {
                toState = ProvisionApprovalState.REJECTED;
            } else {
                // FR-PRV-03: Block Stage 2 approval if ANY active line still awaits proposed-type review
                boolean hasPendingProposal = lines.stream()
                        .anyMatch(l -> l.proposedTypeStatus() == ProposedTypeStatus.PENDING_REVIEW);
                if (hasPendingProposal) {
                    throw ApiException.conflict(
                            "Stage 2 approval is blocked while one or more proposed Asset Types remain PENDING_REVIEW.");
                }
                Map<Long, Integer> requestedMap = new HashMap<>();
                for (Stage2DecisionRequest.Stage2LineDecision d : input.lineDecisions()) {
                    requestedMap.put(d.lineId(), d.approvedQuantity());
                }
                boolean allFull = true;
                int totalApproved = 0;
                for (ProvisionRepository.LineRow line : lines) {
                    if (line.proposedTypeStatus() == ProposedTypeStatus.REJECTED) {
                        allFull = false;
                        repo.updateLineApprovedQuantity(conn, line.provisionRequestLineId(), 0, now);
                        continue;
                    }
                    int appQty = requestedMap.containsKey(line.provisionRequestLineId())
                            ? requestedMap.get(line.provisionRequestLineId())
                            : (input.decision() == ProvisionDecision.APPROVE ? line.requestedQuantity() : 0);
                    if (appQty < 0 || appQty > line.requestedQuantity()) {
                        throw ApiException.validation(
                                "approvedQuantity must be between 0 and requestedQuantity (" + line.requestedQuantity() + ").",
                                Map.of("lineId", line.provisionRequestLineId()));
                    }
                    if (appQty < line.requestedQuantity()) {
                        allFull = false;
                    }
                    totalApproved += appQty;
                    repo.updateLineApprovedQuantity(conn, line.provisionRequestLineId(), appQty, now);
                }
                if (totalApproved == 0) {
                    throw ApiException.validation(
                            "Total approved quantity is 0; use decision=REJECT instead.");
                }
                toState = allFull ? ProvisionApprovalState.APPROVED : ProvisionApprovalState.PARTIALLY_APPROVED;
            }

            repo.applyStage2Decision(conn, reqId, input.expectedVersion(), toState,
                    principal.userId(), principal.institutionalPersonId(), reason, now);
            repo.insertApprovalHistory(conn, reqId, row.approvalCycle(), "STAGE2_DECISION", null,
                    input.decision().name(), principal.userId(), principal.institutionalPersonId(),
                    row.approvalState().name(), toState.name(), reason, requestId, now);

            List<Long> recipients = filterActiveHumanUsers(conn, List.of(row.requesterUserId()), principal.userId());
            notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                    "PRV_S2:" + reqId + ":" + row.approvalCycle(),
                    recipients,
                    "PROVISION_STAGE2_" + toState.name(),
                    "PROVISION_REQUEST",
                    reqId,
                    "Asset Manager Decision: " + row.requestCode(),
                    "Asset Manager review outcome on " + row.requestCode() + ": " + toState.name()
                            + (reason != null ? " - " + reason : ""),
                    now
            ));
            audit(conn, principal, "PROVISION_STAGE2_" + toState.name(), reqId,
                    Map.of("requestCode", row.requestCode(), "toState", toState.name(), "cycle", row.approvalCycle()),
                    reason != null ? reason : "Stage 2 decision recorded", requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, reqId).orElseThrow(), now);
        });
    }

    public ProvisionRequestDetailDto setPriority(
            AuthenticatedPrincipal principal,
            long reqId,
            SetProvisionPriorityRequest input,
            String requestId
    ) {
        if (input == null) {
            throw ApiException.malformedJson("Priority payload is required.");
        }
        if (input.priorityRank() < 1) {
            throw ApiException.validation("priorityRank must be >= 1.", Map.of("field", "priorityRank"));
        }
        String justification = ProvisionAccounting.requireText(input.justification(), "justification", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow pre = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            authService.requireAuthorized(principal, Permission.PROVISION_STAGE2_APPROVE,
                    ResourceScope.forInventory(pre.primaryDepartmentId(), null),
                    SeparationOfDutiesContext.none(), "PROVISION_REQUEST", String.valueOf(reqId), requestId);
            lockAndVerifyActiveActor(conn, principal.userId(), Set.of());
            deptRepo.lockByIdForUpdate(conn, pre.primaryDepartmentId());
            ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
            verifyVersion(row, input.expectedVersion());
            repo.setPriority(conn, reqId, input.expectedVersion(), input.priorityRank(),
                    justification, principal.userId(), now);
            repo.insertApprovalHistory(conn, reqId, row.approvalCycle(), "PRIORITY_SET", null,
                    "RANK_" + input.priorityRank(), principal.userId(), principal.institutionalPersonId(),
                    row.approvalState().name(), row.approvalState().name(), justification, requestId, now);
            audit(conn, principal, "PROVISION_PRIORITY_UPDATED", reqId,
                    Map.of("requestCode", row.requestCode(), "priorityRank", input.priorityRank()),
                    justification, requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, reqId).orElseThrow(), now);
        });
    }

    public ProvisionRequestDetailDto copyFromRejected(
            AuthenticatedPrincipal principal,
            long rejectedReqId,
            String requestId
    ) {
        Instant now = clock.instant();
        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow orig = repo.findRequestById(conn, rejectedReqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            authService.requireAuthorized(principal, Permission.PROVISION_CREATE,
                    ResourceScope.forDepartment(orig.primaryDepartmentId()), SeparationOfDutiesContext.none(),
                    "PROVISION_REQUEST", String.valueOf(rejectedReqId), requestId);
            if (orig.approvalState() != ProvisionApprovalState.REJECTED) {
                throw ApiException.conflict("Only REJECTED provision requests can be copied into a new DRAFT.");
            }
            lockAndVerifyActiveActor(conn, principal.userId(), Set.of());
            DepartmentRecord dept = deptRepo.lockByIdForUpdate(conn, orig.primaryDepartmentId()).orElseThrow();
            if (dept.status() != OrganizationStatus.ACTIVE) {
                throw ApiException.conflict("Cannot copy request for an archived department.");
            }
            List<ProvisionRepository.LineRow> origLines = repo.findActiveLinesByRequest(conn, rejectedReqId, false);
            int year = now.atZone(timezone).getYear();
            String code = codeSeqRepo.nextRequestCode(conn, year);
            long newReqId = repo.insertRequest(
                    conn, code, orig.primaryDepartmentId(), orig.linkedParentRequestId(), rejectedReqId,
                    orig.title(), orig.justification(), principal.userId(), principal.institutionalPersonId(), now);
            int num = 1;
            for (ProvisionRepository.LineRow l : origLines) {
                ProposedTypeStatus status = l.lineKind() == ProvisionLineKind.PROPOSED_TYPE
                        ? ProposedTypeStatus.PENDING_REVIEW : ProposedTypeStatus.NOT_APPLICABLE;
                Long assetTypeId = l.lineKind() == ProvisionLineKind.CATALOGUE_TYPE ? l.assetTypeId() : null;
                repo.insertLine(conn, newReqId, num++, l.lineKind(), assetTypeId, l.proposedCategoryId(),
                        l.proposedTypeName(), l.proposedManufacturer(), l.proposedModel(),
                        l.proposedInventoryMode(), l.proposedSpecifications(), status,
                        l.requestedQuantity(), l.lineNotes(), now);
            }
            audit(conn, principal, "PROVISION_REQUEST_COPIED_FROM_REJECTED", newReqId,
                    Map.of("newRequestCode", code, "copiedFromRequestId", rejectedReqId),
                    "Copied rejected request into new draft", requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, newReqId).orElseThrow(), now);
        });
    }

    public ProvisionRequestDetailDto cancelPreApproval(
            AuthenticatedPrincipal principal,
            long reqId,
            CancelProvisionRequest input,
            String requestId
    ) {
        if (input == null) {
            throw ApiException.malformedJson("Cancel payload is required.");
        }
        Instant now = clock.instant();
        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow pre = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            authorizePreApprovalCancel(principal, pre, requestId);
            String reason = pre.approvalState() == ProvisionApprovalState.DRAFT
                    ? ProvisionAccounting.optionalText(input.reason(), "reason", 500)
                    : ProvisionAccounting.requireText(input.reason(), "reason", 500);
            lockAndVerifyActiveActor(conn, principal.userId(), Set.of());
            deptRepo.lockByIdForUpdate(conn, pre.primaryDepartmentId());
            ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
            verifyVersion(row, input.expectedVersion());
            repo.cancelPreApproval(conn, reqId, input.expectedVersion(), reason, principal.userId(), now);
            repo.insertApprovalHistory(conn, reqId, row.approvalCycle(), "PRE_APPROVAL_CANCEL", null,
                    "CANCELLED", principal.userId(), principal.institutionalPersonId(),
                    row.approvalState().name(), ProvisionApprovalState.CANCELLED.name(), reason, requestId, now);
            audit(conn, principal, "PROVISION_REQUEST_CANCELLED", reqId,
                    Map.of("requestCode", row.requestCode(), "fromState", row.approvalState().name()),
                    reason != null ? reason : "Draft cancelled", requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, reqId).orElseThrow(), now);
        });
    }

    public ProvisionRequestDetailDto cancelUnfulfilledQuantities(
            AuthenticatedPrincipal principal,
            long reqId,
            CancelUnfulfilledRequest input,
            String requestId
    ) {
        if (input == null || input.lineCancellations().isEmpty()) {
            throw ApiException.validation("lineCancellations is required.");
        }
        String reason = ProvisionAccounting.requireText(input.reason(), "reason", 500);
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(conn -> {
            ProvisionRepository.RequestRow pre = repo.findRequestById(conn, reqId)
                    .orElseThrow(() -> ApiException.notFound("Provision request not found."));
            boolean isOwnerRequester = principal.userId() == pre.requesterUserId();
            if (!isOwnerRequester) {
                authService.requireAuthorized(principal, Permission.PROVISION_STAGE2_APPROVE,
                        ResourceScope.forInventory(pre.primaryDepartmentId(), null),
                        SeparationOfDutiesContext.none(), "PROVISION_REQUEST", String.valueOf(reqId), requestId);
            } else {
                authService.requireAuthorized(principal, Permission.PROVISION_CREATE,
                        ResourceScope.forDepartment(pre.primaryDepartmentId()),
                        SeparationOfDutiesContext.none(), "PROVISION_REQUEST", String.valueOf(reqId), requestId);
            }

            // Pre-read active reservations & compute planned stock releases BEFORE Phase 2 locks (zero L15->L12 inversion!)
            Set<Long> targetLineIds = new TreeSet<>();
            Map<Long, Integer> cancelMap = new HashMap<>();
            for (CancelUnfulfilledRequest.LineCancellationInput c : input.lineCancellations()) {
                if (c.cancelQuantity() < 1) {
                    throw ApiException.validation("cancelQuantity must be >= 1.");
                }
                targetLineIds.add(c.lineId());
                cancelMap.merge(c.lineId(), c.cancelQuantity(), Integer::sum);
            }

            List<Long> preAssetIds = new ArrayList<>();
            Map<Long, List<ProvisionRepository.ReservationRow>> preResByLine = new HashMap<>();
            List<Long> resIdsToLock = new ArrayList<>();
            List<StockLedgerGateway.PrepareReservationCommand> plannedStockCmds = new ArrayList<>();
            Map<Long, Integer> plannedStockQtyByResId = new HashMap<>();
            boolean hasIndividualRelease = false;
            boolean hasStockRelease = false;

            for (Long lineId : targetLineIds) {
                ProvisionRepository.LineRow preLine = repo.findLineById(conn, lineId)
                        .orElseThrow(() -> ApiException.notFound("Provision request line not found: " + lineId));
                if (preLine.removed() || preLine.requestId() != reqId) {
                    throw ApiException.notFound("Provision request line not found on this request.");
                }
                int preCancelQty = cancelMap.getOrDefault(lineId, 0);
                int preNewRemaining = preLine.approvedQuantity() - preLine.fulfilledQuantity()
                        - (preLine.cancelledQuantity() + preCancelQty);
                int preExcess = Math.max(0, preLine.reservedQuantity() - preNewRemaining);

                List<ProvisionRepository.ReservationRow> activeRes = repo.findActiveReservationsByLine(conn, lineId, false);
                preResByLine.put(lineId, activeRes);
                for (ProvisionRepository.ReservationRow r : activeRes) {
                    if (preExcess <= 0) break;
                    resIdsToLock.add(r.reservationId());
                    int unfulf = r.unfulfilledReservedQuantity();
                    if (unfulf <= 0) continue;
                    if (r.reservationKind() == et.edu.dbu.iams.contracts.ProvisionReservationKind.INDIVIDUAL_ASSETS) {
                        List<Long> aIds = repo.findReservationItems(conn, r.reservationId(), false).stream()
                                .filter(i -> i.itemState() == et.edu.dbu.iams.contracts.ProvisionReservationItemState.ACTIVE)
                                .map(ProvisionRepository.ReservationItemRow::assetId)
                                .toList();
                        preAssetIds.addAll(aIds);
                        hasIndividualRelease = true;
                        preExcess -= Math.min(aIds.size(), preExcess);
                    } else {
                        int relQty = Math.min(unfulf, preExcess);
                        plannedStockCmds.add(new StockLedgerGateway.PrepareReservationCommand(
                                r.sourceBucketId(), -relQty, principal.userId(),
                                principal.institutionalPersonId(), false, now,
                                List.of(), List.of(pre.primaryDepartmentId())));
                        plannedStockQtyByResId.put(r.reservationId(), relQty);
                        hasStockRelease = true;
                        preExcess -= relQty;
                    }
                }
            }

            if (hasIndividualRelease && hasStockRelease) {
                throw ApiException.validation(
                        "Cannot simultaneously release reserved stock and individual asset reservations in one request; "
                                + "submit separate cancellations by tracking mode.");
            }

            // Phase 1: ONE strictly top-down lock pass (L2..L12 for stock OR L2..L13 for individual assets)
            InventoryAssetLifecycleGateway.TypedAssetLockResult preLockedAssets = null;
            Map<Long, StockLedgerGateway.PreparedReservationChange> preparedStockByResId = new HashMap<>();
            List<StockLedgerGateway.PreparedReservationChange> preparedStockReleases = new ArrayList<>();
            if (hasStockRelease) {
                List<StockLedgerGateway.PreparedReservationChange> batchPreps =
                        stockGateway.prepareReservationChanges(conn, plannedStockCmds);
                List<Long> stockResOrder = new ArrayList<>();
                for (Long lineId : targetLineIds) {
                    for (ProvisionRepository.ReservationRow r : preResByLine.getOrDefault(lineId, List.of())) {
                        if (plannedStockQtyByResId.containsKey(r.reservationId())) {
                            stockResOrder.add(r.reservationId());
                        }
                    }
                }
                for (int i = 0; i < stockResOrder.size(); i++) {
                    StockLedgerGateway.PreparedReservationChange p = batchPreps.get(i);
                    preparedStockByResId.put(stockResOrder.get(i), p);
                    preparedStockReleases.add(p);
                }
            } else if (hasIndividualRelease) {
                preLockedAssets = assetGateway.lockDependenciesAndTypesForUpdate(conn,
                        new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                List.of(principal.userId()), List.of(), List.of(),
                                List.of(), List.of(), List.of(), List.of(pre.primaryDepartmentId()), preAssetIds));
            } else {
                lockAndVerifyActiveActor(conn, principal.userId(), Set.of());
                deptRepo.lockByIdForUpdate(conn, pre.primaryDepartmentId());
            }

            // Phase 2: Level 15c -> 15d -> 15e -> 15f
            ProvisionRepository.RequestRow row = repo.lockRequestById(conn, reqId, false).orElseThrow();
            verifyVersion(row, input.expectedVersion());
            if (row.approvalState() != ProvisionApprovalState.APPROVED
                    && row.approvalState() != ProvisionApprovalState.PARTIALLY_APPROVED) {
                throw ApiException.conflict("Post-approval cancellation applies only to APPROVED or PARTIALLY_APPROVED requests.");
            }
            List<ProvisionRepository.LineRow> allLines = repo.findActiveLinesByRequest(conn, reqId, true);
            Map<Long, ProvisionRepository.ReservationRow> lockedResMap = new HashMap<>();
            for (ProvisionRepository.ReservationRow r : repo.lockReservationsAscending(conn, resIdsToLock)) {
                lockedResMap.put(r.reservationId(), r);
            }

            List<ProvisionRepository.LineRow> updatedLines = new ArrayList<>();
            for (ProvisionRepository.LineRow line : allLines) {
                Integer cancelQty = cancelMap.get(line.provisionRequestLineId());
                if (cancelQty == null) {
                    updatedLines.add(line);
                    continue;
                }
                if (cancelQty > line.remainingQuantity()) {
                    throw ApiException.conflict(
                            "Cannot cancel " + cancelQty + " units; only " + line.remainingQuantity()
                                    + " unfulfilled units remain on line " + line.lineNumber() + ".");
                }
                int newCancelled = line.cancelledQuantity() + cancelQty;
                int newRemaining = line.approvedQuantity() - line.fulfilledQuantity() - newCancelled;
                int newReserved = line.reservedQuantity();

                // Atomically release excess active reservation quantities if newReserved > newRemaining
                int excessToRelease = Math.max(0, newReserved - newRemaining);
                if (excessToRelease > 0) {
                    List<ProvisionRepository.ReservationRow> activeForLine =
                            preResByLine.getOrDefault(line.provisionRequestLineId(), List.of());
                    for (ProvisionRepository.ReservationRow preRes : activeForLine) {
                        if (excessToRelease <= 0) break;
                        ProvisionRepository.ReservationRow res = lockedResMap.get(preRes.reservationId());
                        if (res == null || res.unfulfilledReservedQuantity() <= 0) continue;
                        int unfulf = res.unfulfilledReservedQuantity();
                        if (res.reservationKind() == et.edu.dbu.iams.contracts.ProvisionReservationKind.INDIVIDUAL_ASSETS) {
                            List<ProvisionRepository.ReservationItemRow> items =
                                    repo.findReservationItems(conn, res.reservationId(), true);
                            int releasedThis = 0;
                            for (ProvisionRepository.ReservationItemRow item : items) {
                                if (excessToRelease <= 0) break;
                                if (item.itemState() != et.edu.dbu.iams.contracts.ProvisionReservationItemState.ACTIVE) continue;
                                repo.updateReservationItemState(conn, item.reservationItemId(),
                                        et.edu.dbu.iams.contracts.ProvisionReservationItemState.RELEASED_CANCELLED, now);
                                IndividualAssetRecord asset = preLockedAssets.assets().stream()
                                        .filter(a -> a.assetId() == item.assetId()).findFirst().orElseThrow();
                                assetGateway.updatePreLockedAssetState(conn, preLockedAssets,
                                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                                asset.assetId(), asset.operationalState(), asset.condition(),
                                                AllocationState.UNALLOCATED, asset.reviewerHoldActive(),
                                                asset.reviewerHoldReason(), null, asset.individualCustodianUserId(),
                                                asset.locationId(), asset.verificationState(),
                                                asset.lastVerifiedAtUtc(), null, principal.userId(), now));
                                releasedThis++;
                                excessToRelease--;
                                newReserved--;
                            }
                            if (releasedThis > 0) {
                                int newResReleased = res.releasedQuantity() + releasedThis;
                                et.edu.dbu.iams.contracts.ProvisionReservationState nextSt =
                                        (res.fulfilledQuantity() + newResReleased == res.reservedQuantity())
                                                ? et.edu.dbu.iams.contracts.ProvisionReservationState.CANCELLED
                                                : res.state();
                                repo.updateReservationCountersAndState(conn, res.reservationId(), res.version(),
                                        res.fulfilledQuantity(), newResReleased, nextSt,
                                        nextSt == et.edu.dbu.iams.contracts.ProvisionReservationState.CANCELLED ? now : null,
                                        reason, now);
                            }
                        } else {
                            Integer plannedQty = plannedStockQtyByResId.get(res.reservationId());
                            if (plannedQty == null || plannedQty > unfulf || plannedQty != Math.min(unfulf, excessToRelease)) {
                                throw ApiException.conflict("Concurrent reservation change detected; please refresh and retry.");
                            }
                            int releaseQty = plannedQty;
                            int newResReleased = res.releasedQuantity() + releaseQty;
                            et.edu.dbu.iams.contracts.ProvisionReservationState nextSt =
                                    (res.fulfilledQuantity() + newResReleased == res.reservedQuantity())
                                            ? et.edu.dbu.iams.contracts.ProvisionReservationState.CANCELLED
                                            : res.state();
                            repo.updateReservationCountersAndState(conn, res.reservationId(), res.version(),
                                    res.fulfilledQuantity(), newResReleased, nextSt,
                                    nextSt == et.edu.dbu.iams.contracts.ProvisionReservationState.CANCELLED ? now : null,
                                    reason, now);
                            excessToRelease -= releaseQty;
                            newReserved -= releaseQty;
                        }
                    }
                    if (excessToRelease > 0) {
                        throw ApiException.conflict("Concurrent reservation change detected; please retry.");
                    }
                }

                ProvisionFulfillmentState lineState = ProvisionAccounting.computeLineState(
                        line.approvedQuantity(), line.fulfilledQuantity(), newCancelled);
                repo.updateLineAccounting(conn, line.provisionRequestLineId(), newReserved,
                        line.fulfilledQuantity(), newCancelled, lineState, now);
                updatedLines.add(new ProvisionRepository.LineRow(
                        line.provisionRequestLineId(), line.requestId(), line.lineNumber(), line.removed(),
                        line.lineKind(), line.assetTypeId(), line.proposedCategoryId(), line.proposedTypeName(),
                        line.proposedManufacturer(), line.proposedModel(), line.proposedInventoryMode(),
                        line.proposedSpecifications(), line.proposedTypeStatus(), line.proposalResolvedByUserId(),
                        line.proposalResolvedAtUtc(), line.proposalResolutionNotes(), line.requestedQuantity(),
                        line.approvedQuantity(), newReserved, line.fulfilledQuantity(), newCancelled, newRemaining,
                        lineState, line.lineNotes(), line.createdAtUtc(), now));
            }

            ProvisionFulfillmentState reqFulfState = ProvisionAccounting.computeRequestRollup(updatedLines);
            repo.updateRequestFulfillmentState(conn, reqId, reqFulfState, now);
            repo.bumpRequestVersion(conn, reqId, input.expectedVersion(), now);
            repo.insertApprovalHistory(conn, reqId, row.approvalCycle(), "POST_APPROVAL_CANCEL", null,
                    reqFulfState.name(), principal.userId(), principal.institutionalPersonId(),
                    row.fulfillmentState().name(), reqFulfState.name(), reason, requestId, now);

            // Level 18: record any stock reservation releases strictly AFTER Level 15 writes
            for (StockLedgerGateway.PreparedReservationChange prep : preparedStockReleases) {
                stockGateway.recordPreparedReservationChange(
                        conn, prep, "PROVISION_REQUEST", row.requestCode(),
                        "Released on post-approval cancel: " + reason, requestId);
            }
            // Level 20: audit strictly last
            audit(conn, principal, "PROVISION_UNFULFILLED_CANCELLED", reqId,
                    Map.of("requestCode", row.requestCode(), "fulfillmentState", reqFulfState.name()),
                    reason, requestId, now);
            return loadDetail(conn, repo.findRequestById(conn, reqId).orElseThrow(), now);
        });
    }

    private void authorizePreApprovalCancel(
            AuthenticatedPrincipal principal,
            ProvisionRepository.RequestRow row,
            String requestId
    ) {
        if (principal.userId() == row.requesterUserId()) {
            authService.requireAuthorized(principal, Permission.PROVISION_CREATE,
                    ResourceScope.forDepartment(row.primaryDepartmentId()),
                    SeparationOfDutiesContext.none(), "PROVISION_REQUEST", String.valueOf(row.requestId()), requestId);
            return;
        }
        if (row.approvalState() == ProvisionApprovalState.DRAFT) {
            throw ApiException.forbidden("Only the owning Requester can cancel a DRAFT request.");
        }
        if (row.approvalState() == ProvisionApprovalState.DEPARTMENT_REVIEW
                || row.approvalState() == ProvisionApprovalState.SUBMITTED
                || row.approvalState() == ProvisionApprovalState.NEEDS_CLARIFICATION) {
            if (principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR)
                    && principal.departmentIds().contains(row.primaryDepartmentId())) {
                return;
            }
        }
        authService.requireAuthorized(principal, Permission.PROVISION_STAGE2_APPROVE,
                ResourceScope.forInventory(row.primaryDepartmentId(), null),
                SeparationOfDutiesContext.none(), "PROVISION_REQUEST", String.valueOf(row.requestId()), requestId);
    }

    private void requireOwningRequester(
            AuthenticatedPrincipal principal,
            ProvisionRepository.RequestRow row,
            String requestId
    ) {
        authService.requireAuthorized(principal, Permission.PROVISION_CREATE,
                ResourceScope.forDepartment(row.primaryDepartmentId()),
                SeparationOfDutiesContext.none(), "PROVISION_REQUEST", String.valueOf(row.requestId()), requestId);
        if (principal.userId() != row.requesterUserId()) {
            throw ApiException.forbidden("Only the owning Requester may modify or submit this provision request.");
        }
    }

    private void lockAndVerifyActiveActor(Connection conn, long actorUserId, Collection<Long> extraRecipients) {
        Set<Long> all = new TreeSet<>(extraRecipients);
        all.add(actorUserId);
        for (Long uid : all) {
            UserAccountRecord u = userRepo.lockByIdForUpdate(conn, uid)
                    .orElseThrow(() -> ApiException.notFound("User account not found: " + uid));
            if (uid == actorUserId && u.accountStatus() != AccountStatus.ACTIVE) {
                throw ApiException.forbidden("Acting user account is deactivated.");
            }
        }
        roleRepo.findActiveRolesForShare(conn, actorUserId);
        membershipRepo.findActiveDepartmentIdsForShare(conn, actorUserId);
        scopeRepo.findScopeForShare(conn, actorUserId);
    }

    private void lockUsersAscendingForActorAndRecipients(
            Connection conn,
            long actorUserId,
            Collection<Long> candidates
    ) {
        lockAndVerifyActiveActor(conn, actorUserId, candidates);
    }

    private List<Long> filterEligibleSupervisors(
            Connection conn,
            List<Long> candidateIds,
            long departmentId,
            String requesterPersonId
    ) {
        List<Long> eligible = new ArrayList<>();
        for (Long uid : candidateIds) {
            UserAccountRecord u = userRepo.findById(conn, uid).orElse(null);
            if (u == null || u.accountStatus() != AccountStatus.ACTIVE) continue;
            if (u.institutionalPersonIdCanonical().equals(requesterPersonId)) continue;
            Set<OperationalRoleCode> roles = roleRepo.findActiveRolesForShare(conn, uid);
            Set<Long> depts = membershipRepo.findActiveDepartmentIdsForShare(conn, uid);
            if (roles.contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR) && depts.contains(departmentId)) {
                eligible.add(uid);
            }
        }
        return eligible;
    }

    private List<Long> filterActiveHumanUsers(Connection conn, Collection<Long> candidates, long excludeActorId) {
        List<Long> out = new ArrayList<>();
        for (Long uid : new TreeSet<>(candidates)) {
            if (uid == excludeActorId) continue;
            UserAccountRecord u = userRepo.findById(conn, uid).orElse(null);
            if (u != null && u.accountStatus() == AccountStatus.ACTIVE
                    && !InventoryAssetLifecycleGateway.SYSTEM_SCHEDULER_USERNAME.equals(u.usernameCanonical())) {
                out.add(uid);
            }
        }
        return out;
    }

    private Map<Long, AssetTypeRecord> lockActiveAssetTypes(Connection conn, Set<Long> typeIds) {
        if (typeIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, AssetTypeRecord> locked = assetTypeRepo.lockByIdsAscendingForUpdate(conn, typeIds);
        if (locked.size() < typeIds.size()) {
            throw ApiException.notFound("Referenced asset type not found.");
        }
        for (AssetTypeRecord t : locked.values()) {
            if (t.status() != OrganizationStatus.ACTIVE) {
                throw ApiException.conflict("Archived asset type '" + t.name() + "' cannot be requested.");
            }
        }
        return locked;
    }

    private static Set<Long> collectAssetTypeIds(List<ProvisionRequestLineInput> lines) {
        Set<Long> ids = new TreeSet<>();
        for (ProvisionRequestLineInput l : lines) {
            if (l.lineKind() == ProvisionLineKind.CATALOGUE_TYPE && l.assetTypeId() != null) {
                ids.add(l.assetTypeId());
            }
        }
        return ids;
    }

    private static void validateLineInputs(List<ProvisionRequestLineInput> lines) {
        if (lines == null || lines.isEmpty()) {
            throw ApiException.validation("At least one provision request line is required.");
        }
        if (lines.size() > ProvisionAccounting.MAX_LINES_PER_REQUEST) {
            throw ApiException.validation("Maximum " + ProvisionAccounting.MAX_LINES_PER_REQUEST + " lines per request.");
        }
        for (ProvisionRequestLineInput l : lines) {
            if (l.lineKind() == null) {
                throw ApiException.validation("lineKind is required for every line.");
            }
            if (l.requestedQuantity() < 1) {
                throw ApiException.validation("requestedQuantity must be >= 1.");
            }
            if (l.lineKind() == ProvisionLineKind.CATALOGUE_TYPE) {
                if (l.assetTypeId() == null || l.assetTypeId() <= 0) {
                    throw ApiException.validation("assetTypeId is required for CATALOGUE_TYPE lines.");
                }
            } else {
                ProvisionAccounting.requireText(l.proposedTypeName(), "proposedTypeName", 150);
            }
        }
    }

    private void insertValidatedLine(
            Connection conn,
            long reqId,
            int lineNum,
            ProvisionRequestLineInput l,
            Map<Long, AssetTypeRecord> lockedTypes,
            Instant now
    ) {
        if (l.lineKind() == ProvisionLineKind.CATALOGUE_TYPE) {
            if (!lockedTypes.containsKey(l.assetTypeId())) {
                throw ApiException.notFound("Asset type not found: " + l.assetTypeId());
            }
            repo.insertLine(conn, reqId, lineNum, ProvisionLineKind.CATALOGUE_TYPE, l.assetTypeId(),
                    null, null, null, null, null, null, ProposedTypeStatus.NOT_APPLICABLE,
                    l.requestedQuantity(), ProvisionAccounting.optionalText(l.lineNotes(), "lineNotes", 500), now);
        } else {
            repo.insertLine(conn, reqId, lineNum, ProvisionLineKind.PROPOSED_TYPE, null,
                    l.proposedCategoryId(),
                    ProvisionAccounting.requireText(l.proposedTypeName(), "proposedTypeName", 150),
                    ProvisionAccounting.optionalText(l.proposedManufacturer(), "proposedManufacturer", 120),
                    ProvisionAccounting.optionalText(l.proposedModel(), "proposedModel", 120),
                    l.proposedInventoryMode(),
                    ProvisionAccounting.optionalText(l.proposedSpecifications(), "proposedSpecifications", 500),
                    ProposedTypeStatus.PENDING_REVIEW,
                    l.requestedQuantity(),
                    ProvisionAccounting.optionalText(l.lineNotes(), "lineNotes", 500),
                    now);
        }
    }

    private void updateValidatedLine(
            Connection conn,
            ProvisionRequestLineInput l,
            Map<Long, AssetTypeRecord> lockedTypes,
            Instant now
    ) {
        if (l.lineKind() == ProvisionLineKind.CATALOGUE_TYPE) {
            if (!lockedTypes.containsKey(l.assetTypeId())) {
                throw ApiException.notFound("Asset type not found: " + l.assetTypeId());
            }
            repo.updateDraftLine(conn, l.lineId(), ProvisionLineKind.CATALOGUE_TYPE, l.assetTypeId(),
                    null, null, null, null, null, null, ProposedTypeStatus.NOT_APPLICABLE,
                    l.requestedQuantity(), ProvisionAccounting.optionalText(l.lineNotes(), "lineNotes", 500), now);
        } else {
            repo.updateDraftLine(conn, l.lineId(), ProvisionLineKind.PROPOSED_TYPE, null,
                    l.proposedCategoryId(),
                    ProvisionAccounting.requireText(l.proposedTypeName(), "proposedTypeName", 150),
                    ProvisionAccounting.optionalText(l.proposedManufacturer(), "proposedManufacturer", 120),
                    ProvisionAccounting.optionalText(l.proposedModel(), "proposedModel", 120),
                    l.proposedInventoryMode(),
                    ProvisionAccounting.optionalText(l.proposedSpecifications(), "proposedSpecifications", 500),
                    ProposedTypeStatus.PENDING_REVIEW,
                    l.requestedQuantity(),
                    ProvisionAccounting.optionalText(l.lineNotes(), "lineNotes", 500),
                    now);
        }
    }

    private ProvisionRequestDetailDto loadDetail(Connection conn, ProvisionRepository.RequestRow row, Instant now) {
        ProvisionRequestSummaryDto summary = repo.loadRequestSummary(conn, row.requestId());
        Map<Long, String> names = repo.findUserDisplayNames(conn, List.of(
                row.stage1ApproverUserId() != null ? row.stage1ApproverUserId() : 0L,
                row.stage2ApproverUserId() != null ? row.stage2ApproverUserId() : 0L
        ));
        return new ProvisionRequestDetailDto(
                summary,
                row.justification(),
                row.linkedParentRequestId(),
                row.copiedFromRequestId(),
                row.stage1ApproverUserId(),
                row.stage1ApproverUserId() != null ? names.get(row.stage1ApproverUserId()) : null,
                row.stage1DecidedAtUtc(),
                row.stage2ApproverUserId(),
                row.stage2ApproverUserId() != null ? names.get(row.stage2ApproverUserId()) : null,
                row.stage2DecidedAtUtc(),
                row.clarificationReason(),
                row.rejectionReason(),
                row.cancellationReason(),
                row.prioritizedByUserId(),
                row.prioritizedAtUtc(),
                repo.loadLineDtos(conn, row.requestId()),
                repo.loadApprovalHistory(conn, row.requestId()),
                repo.listReservations(conn, InventoryCollectionScope.global(), row.requestId(),
                        null, null, null, null, now, 0, 100),
                repo.loadFulfillmentsByRequest(conn, row.requestId())
        );
    }

    private static void verifyVersion(ProvisionRepository.RequestRow row, long expectedVersion) {
        if (row.version() != expectedVersion) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Provision request was modified concurrently. Please refresh and retry.",
                    Map.of("expectedVersion", expectedVersion, "currentVersion", row.version())
            );
        }
    }

    private void audit(
            Connection conn,
            AuthenticatedPrincipal principal,
            String action,
            long reqId,
            Map<String, Object> after,
            String reason,
            String correlationId,
            Instant now
    ) {
        try {
            auditWriter.append(conn, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType(action)
                    .targetEntityType("PROVISION_REQUEST")
                    .targetEntityId(String.valueOf(reqId))
                    .afterSummary(after)
                    .reason(reason)
                    .requestId(correlationId)
                    .build());
        } catch (et.edu.dbu.iams.server.audit.AuditWriteException ex) {
            throw new IllegalStateException("Audit write failed for " + action, ex);
        }
    }
}
