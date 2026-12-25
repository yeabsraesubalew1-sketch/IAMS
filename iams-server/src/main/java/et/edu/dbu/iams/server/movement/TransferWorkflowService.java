package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.AcceptTransferRequest;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApprovalDecision;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.AssetTransferDetailDto;
import et.edu.dbu.iams.contracts.AssetTransferDto;
import et.edu.dbu.iams.contracts.AssetTransferListResponse;
import et.edu.dbu.iams.contracts.CancelTransferRequest;
import et.edu.dbu.iams.contracts.CloseTransferReturnRequest;
import et.edu.dbu.iams.contracts.ConvertTransferRequest;
import et.edu.dbu.iams.contracts.CreateAssetTransferRequest;
import et.edu.dbu.iams.contracts.DispatchTransferRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.ReturnTransferRequest;
import et.edu.dbu.iams.contracts.TransferApprovalParty;
import et.edu.dbu.iams.contracts.TransferDecisionRequest;
import et.edu.dbu.iams.contracts.TransferMode;
import et.edu.dbu.iams.contracts.TransferStatus;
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
import et.edu.dbu.iams.server.integration.NotificationRecipientSupport;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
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
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Transactional M05 workflow orchestrator for Permanent and Temporary interdepartmental
 * transfers of individually tracked assets ({@code /api/v1/inventory/transfers*}).
 *
 * <p>Preserves strict canonical lock ordering ({@code user_account [2] -> asset_category [3] ->
 * asset_type [4] -> location [10] -> department [11] -> individual_asset [13] -> asset_transfer [14] ->
 * movement_and_custody_history [16] -> audit_log [17]}), 3-party SoD, no post-dispatch cancellation,
 * two-step temporary return with Level-2 custody restoration, and fresh 3-party conversion.
 */
public class TransferWorkflowService {

    private final TransactionManager transactionManager;
    private final M05CodeSequenceRepository codeSequenceRepository;
    private final AssetTransferRepository assetTransferRepository;
    private final MovementHistoryRepository movementHistoryRepository;
    private final InventoryAssetLifecycleGateway inventoryAssetLifecycleGateway;
    private final UserRoleRepository userRoleRepository;
    private final UserMembershipRepository userMembershipRepository;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;
    private final ZoneId institutionalTimezone;
    private final M05ReadProjectionLoader projectionLoader;
    private volatile NotificationPublisher notificationPublisher = NotificationPublisher.NO_OP;

    public void setNotificationPublisher(NotificationPublisher notificationPublisher) {
        this.notificationPublisher = notificationPublisher != null
                ? notificationPublisher
                : NotificationPublisher.NO_OP;
    }

    public TransferWorkflowService(
            TransactionManager transactionManager,
            M05CodeSequenceRepository codeSequenceRepository,
            AssetTransferRepository assetTransferRepository,
            MovementHistoryRepository movementHistoryRepository,
            InventoryAssetLifecycleGateway inventoryAssetLifecycleGateway,
            UserRoleRepository userRoleRepository,
            UserMembershipRepository userMembershipRepository,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock,
            ZoneId institutionalTimezone
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.codeSequenceRepository = Objects.requireNonNull(codeSequenceRepository, "codeSequenceRepository must not be null");
        this.assetTransferRepository = Objects.requireNonNull(assetTransferRepository, "assetTransferRepository must not be null");
        this.movementHistoryRepository = Objects.requireNonNull(movementHistoryRepository, "movementHistoryRepository must not be null");
        this.inventoryAssetLifecycleGateway = Objects.requireNonNull(inventoryAssetLifecycleGateway, "inventoryAssetLifecycleGateway must not be null");
        this.userRoleRepository = Objects.requireNonNull(userRoleRepository, "userRoleRepository must not be null");
        this.userMembershipRepository = Objects.requireNonNull(userMembershipRepository, "userMembershipRepository must not be null");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.institutionalTimezone = Objects.requireNonNull(institutionalTimezone, "institutionalTimezone must not be null");
        this.projectionLoader = new M05ReadProjectionLoader();
    }

    public AssetTransferDto createTransfer(
            AuthenticatedPrincipal principal,
            CreateAssetTransferRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.TRANSFER_REQUEST,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                "CREATE",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Transfer creation payload is required.");
        }
        long assetId = M05ServiceSupport.requirePositiveId(request.assetId(), "assetId");
        if (request.transferMode() == null) {
            throw ApiException.validation("transferMode is required.", Map.of("field", "transferMode"));
        }
        long destDepartmentId = M05ServiceSupport.requirePositiveId(
                request.destinationDepartmentId(), "destinationDepartmentId");
        long destLocationId = M05ServiceSupport.requirePositiveId(
                request.destinationLocationId(), "destinationLocationId");
        Long destCustodianUserId = M05ServiceSupport.validateOptionalPositiveId(
                request.destinationCustodianUserId(), "destinationCustodianUserId");
        String reason = M05ServiceSupport.requireNonBlank(request.reason(), "reason", 500);

        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);
        if (request.transferMode() == TransferMode.TEMPORARY) {
            if (request.expectedReturnDate() == null) {
                throw ApiException.validation(
                        "expectedReturnDate is required for TEMPORARY transfers.",
                        Map.of("field", "expectedReturnDate")
                );
            }
            if (request.expectedReturnDate().isBefore(today)) {
                throw ApiException.validation(
                        "expectedReturnDate must not be in the past.",
                        Map.of("field", "expectedReturnDate")
                );
            }
        } else if (request.expectedReturnDate() != null) {
            throw ApiException.validation(
                    "expectedReturnDate must be null for PERMANENT transfers.",
                    Map.of("field", "expectedReturnDate")
            );
        }

        Instant now = clock.instant();
        int seqYear = today.getYear();

        return transactionManager.executeInTransaction(conn -> {
            List<Long> destCustodianLocks = destCustodianUserId != null ? List.of(destCustodianUserId) : List.of();
            List<Long> notifyRecipients = new java.util.ArrayList<>();
            notifyRecipients.addAll(NotificationRecipientSupport.findActiveUsersWithRole(
                    conn, "ASSET_MANAGER", principal.userId(), null));
            notifyRecipients.addAll(NotificationRecipientSupport.findActiveSupervisorsForDepartment(
                    conn, destDepartmentId, principal.userId()));
            List<Long> actorAndRecipients = new java.util.ArrayList<>();
            actorAndRecipients.add(principal.userId());
            actorAndRecipients.addAll(notifyRecipients);
            InventoryAssetLifecycleGateway.TypedAssetLockResult locked =
                    inventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate(
                            conn,
                            new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                                    actorAndRecipients,
                                    List.of(),
                                    destCustodianLocks,
                                    List.of(),
                                    List.of(),
                                    List.of(destLocationId),
                                    List.of(destDepartmentId),
                                    List.of(assetId)
                            )
                    );

            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            authorizeTransferInitiator(principal, asset, assetType.categoryId(), destDepartmentId, requestId);

            if (asset.responsibleDepartmentId() == null) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Central Institutional Pool assets cannot enter interdepartmental transfers; allocate instead.",
                        Map.of("assetId", assetId)
                );
            }
            if (asset.responsibleDepartmentId() == destDepartmentId) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Source and destination departments must differ for an interdepartmental transfer.",
                        Map.of("assetId", assetId, "departmentId", destDepartmentId)
                );
            }
            if (assetType.inventoryMode() != InventoryMode.INDIVIDUALLY_TRACKED) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Transfers workflow applies only to INDIVIDUALLY_TRACKED assets.",
                        Map.of("assetId", assetId)
                );
            }
            if (asset.operationalState() == OperationalState.RETIRED
                    || asset.operationalState() == OperationalState.UNDER_MAINTENANCE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Asset operational state does not allow transfer initiation.",
                        Map.of("assetId", assetId, "operationalState", asset.operationalState().name())
                );
            }
            if (asset.allocationState() != AllocationState.ALLOCATED) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Only ALLOCATED assets without open workflows can initiate an interdepartmental transfer.",
                        Map.of("assetId", assetId, "allocationState", asset.allocationState().name())
                );
            }
            if (asset.reviewerHoldActive()) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Assets with an active reviewer hold cannot initiate transfers.",
                        Map.of("assetId", assetId)
                );
            }
            if (!M05ServiceSupport.findOpenTransferAssetIdsForUpdate(conn, List.of(assetId)).isEmpty()) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Individual asset already has an open interdepartmental transfer.",
                        Map.of("assetId", assetId)
                );
            }

            if (assetType.mandatoryCustodian() && destCustodianUserId == null) {
                throw ApiException.validation(
                        "destinationCustodianUserId is required for asset types with mandatory custodian.",
                        Map.of("field", "destinationCustodianUserId", "assetTypeId", assetType.assetTypeId())
                );
            }
            if (destCustodianUserId != null) {
                UserAccountRecord lockedDestCust = locked.users().get(destCustodianUserId);
                M05ServiceSupport.requireEligibleCustodian(
                        conn,
                        lockedDestCust,
                        destDepartmentId,
                        userRoleRepository,
                        userMembershipRepository,
                        "destinationCustodianUserId"
                );
            }

            String transferCode = codeSequenceRepository.nextTransferCode(conn, seqYear);

            inventoryAssetLifecycleGateway.updateAssetState(
                    conn,
                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset.assetId(),
                            asset.operationalState(),
                            asset.condition(),
                            AllocationState.RESERVED,
                            asset.reviewerHoldActive(),
                            asset.reviewerHoldReason(),
                            asset.responsibleDepartmentId(),
                            asset.individualCustodianUserId(),
                            asset.locationId(),
                            asset.verificationState(),
                            asset.lastVerifiedAtUtc(),
                            null,
                            principal.userId(),
                            now
                    )
            );

            AssetTransferRecord created = assetTransferRepository.insertRequested(
                    conn,
                    transferCode,
                    M05ServiceSupport.toInternal(request.transferMode()),
                    asset.assetId(),
                    asset.responsibleDepartmentId(),
                    destDepartmentId,
                    asset.locationId(),
                    destLocationId,
                    asset.individualCustodianUserId(),
                    destCustodianUserId,
                    request.expectedReturnDate(),
                    principal.userId(),
                    principal.institutionalPersonId(),
                    reason,
                    now
            );

            if (!notifyRecipients.isEmpty()) {
                notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                        "XFER_REQ:" + created.transferId(),
                        notifyRecipients,
                        "ASSET_TRANSFER_REQUESTED",
                        "ASSET_TRANSFER",
                        created.transferId(),
                        "New Transfer Request: " + asset.assetTag(),
                        created.transferCode() + " (" + created.transferMode().name() + ") requested by "
                                + principal.displayName() + " awaits approval.",
                        now
                ));
            }
            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "ASSET_TRANSFER_REQUESTED",
                    "ASSET_TRANSFER",
                    String.valueOf(created.transferId()),
                    Map.of("allocationState", asset.allocationState().name()),
                    Map.of(
                            "transferCode", created.transferCode(),
                            "transferMode", created.transferMode().name(),
                            "assetId", asset.assetId(),
                            "sourceDepartmentId", asset.responsibleDepartmentId(),
                            "destinationDepartmentId", destDepartmentId,
                            "allocationState", AllocationState.RESERVED.name()
                    ),
                    reason,
                    requestId
            );

            return projectionLoader.hydrateTransferSummary(conn, created, today);
        });
    }

    public AssetTransferDetailDto approveTransfer(
            AuthenticatedPrincipal principal,
            long transferId,
            TransferDecisionRequest request,
            String requestId
    ) {
        return decideInitialTransfer(principal, transferId, request, ApprovalDecision.APPROVE, requestId);
    }

    public AssetTransferDetailDto rejectTransfer(
            AuthenticatedPrincipal principal,
            long transferId,
            TransferDecisionRequest request,
            String requestId
    ) {
        return decideInitialTransfer(principal, transferId, request, ApprovalDecision.REJECT, requestId);
    }

    private AssetTransferDetailDto decideInitialTransfer(
            AuthenticatedPrincipal principal,
            long transferId,
            TransferDecisionRequest request,
            ApprovalDecision requiredEndpointDecision,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.TRANSFER_APPROVE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                String.valueOf(transferId),
                requestId
        );
        long validatedTransferId = M05ServiceSupport.requirePositiveId(transferId, "transferId");
        if (request == null) {
            throw ApiException.malformedJson("Transfer decision payload is required.");
        }
        if (request.requiredParty() == null) {
            throw ApiException.validation("requiredParty is required.", Map.of("field", "requiredParty"));
        }
        if (request.decision() != null && request.decision() != requiredEndpointDecision) {
            throw ApiException.validation(
                    "decision must match endpoint operation (" + requiredEndpointDecision.name() + ").",
                    Map.of("field", "decision")
            );
        }
        String notes = requiredEndpointDecision == ApprovalDecision.REJECT
                ? M05ServiceSupport.requireNonBlank(request.notes(), "notes", 500)
                : M05ServiceSupport.normalizeOptionalReason(request.notes(), "notes", 500);
        Instant now = clock.instant();
        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);

        return transactionManager.executeInTransaction(conn -> {
            AssetTransferRecord preRead = assetTransferRepository.findById(conn, validatedTransferId)
                    .orElseThrow(() -> ApiException.notFound("Asset transfer not found."));

            InventoryAssetLifecycleGateway.TypedAssetLockResult locked = lockTransferParentGraph(
                    conn, principal.userId(), preRead, false, false, null);

            AssetTransferRecord transfer = lockAndVerifyTransfer(
                    conn, preRead, TransferStatus.REQUESTED, request.expectedVersion());
            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            authorizeApprovalParty(
                    principal,
                    request.requiredParty(),
                    transfer.sourceDepartmentId(),
                    transfer.destinationDepartmentId(),
                    assetType.categoryId(),
                    transfer.requestedByUserId(),
                    transfer.requestedByPersonId(),
                    "ASSET_TRANSFER",
                    String.valueOf(validatedTransferId),
                    requestId
            );

            List<AssetTransferApprovalRecord> existingApprovals = assetTransferRepository.findApprovalsForShare(
                    conn, validatedTransferId, M05WorkflowEnums.TransferApprovalPhase.INITIAL_TRANSFER);

            String canonicalActorPerson = principal.institutionalPersonIdCanonical();
            for (AssetTransferApprovalRecord existing : existingApprovals) {
                if (existing.requiredParty().name().equals(request.requiredParty().name())) {
                    throw new ApiException(
                            409,
                            ApiErrorCodes.CONFLICT,
                            "Approval decision already recorded for party " + request.requiredParty().name() + ".",
                            Map.of("transferId", validatedTransferId, "requiredParty", request.requiredParty().name())
                    );
                }
                if (existing.decidedByPersonId().trim().toUpperCase(Locale.ROOT).equals(canonicalActorPerson)) {
                    throw ApiException.forbidden(
                            "Separation of duties prevents the same person from deciding multiple approval parties in this phase.");
                }
            }

            if (requiredEndpointDecision == ApprovalDecision.APPROVE) {
                requireUndecidedSupervisorSlotsHaveEligibleActors(
                        conn,
                        validatedTransferId,
                        transfer.sourceDepartmentId(),
                        transfer.destinationDepartmentId(),
                        transfer.requestedByPersonId(),
                        existingApprovals,
                        request.requiredParty(),
                        canonicalActorPerson
                );
            }

            M05WorkflowEnums.TransferApprovalParty internalParty = M05ServiceSupport.toInternal(request.requiredParty());
            M05WorkflowEnums.ApprovalDecision internalDecision = M05ServiceSupport.toInternal(requiredEndpointDecision);

            assetTransferRepository.insertApproval(
                    conn,
                    validatedTransferId,
                    M05WorkflowEnums.TransferApprovalPhase.INITIAL_TRANSFER,
                    internalParty,
                    internalDecision,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    notes,
                    requestId,
                    now
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "ASSET_TRANSFER_APPROVAL_RECORDED",
                    "ASSET_TRANSFER",
                    String.valueOf(validatedTransferId),
                    Map.of("status", transfer.status().name()),
                    Map.of(
                            "approvalPhase", M05WorkflowEnums.TransferApprovalPhase.INITIAL_TRANSFER.name(),
                            "requiredParty", internalParty.name(),
                            "decision", internalDecision.name()
                    ),
                    notes,
                    requestId
            );

            AssetTransferRecord resultingTransfer = transfer;
            if (requiredEndpointDecision == ApprovalDecision.REJECT) {
                resultingTransfer = assetTransferRepository.markRejected(
                        conn, validatedTransferId, transfer.version(), notes, now);
                inventoryAssetLifecycleGateway.updateAssetState(
                        conn,
                        new InventoryAssetLifecycleGateway.AssetStateMutation(
                                asset.assetId(),
                                asset.operationalState(),
                                asset.condition(),
                                AllocationState.ALLOCATED,
                                asset.reviewerHoldActive(),
                                asset.reviewerHoldReason(),
                                asset.responsibleDepartmentId(),
                                asset.individualCustodianUserId(),
                                asset.locationId(),
                                asset.verificationState(),
                                asset.lastVerifiedAtUtc(),
                                null,
                                principal.userId(),
                                now
                        )
                );
                if (transfer.requestedByUserId() != principal.userId()) {
                    notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                            "XFER_REJ:" + validatedTransferId,
                            List.of(transfer.requestedByUserId()),
                            "ASSET_TRANSFER_REJECTED",
                            "ASSET_TRANSFER",
                            validatedTransferId,
                            "Transfer Rejected: " + transfer.transferCode(),
                            transfer.transferCode() + " was rejected by " + principal.displayName()
                                    + (notes != null && !notes.isBlank() ? ". Reason: " + notes : "."),
                            now
                    ));
                }
                M05ServiceSupport.auditBusiness(
                        auditWriter,
                        conn,
                        principal,
                        now,
                        "ASSET_TRANSFER_REJECTED",
                        "ASSET_TRANSFER",
                        String.valueOf(validatedTransferId),
                        Map.of("status", transfer.status().name()),
                        Map.of("status", TransferStatus.REJECTED.name(), "allocationState", AllocationState.ALLOCATED.name()),
                        notes,
                        requestId
                );
            } else {
                List<AssetTransferApprovalRecord> updatedApprovals = assetTransferRepository.findApprovalsForShare(
                        conn, validatedTransferId, M05WorkflowEnums.TransferApprovalPhase.INITIAL_TRANSFER);
                if (hasAllThreePartyApprovals(updatedApprovals)) {
                    resultingTransfer = assetTransferRepository.markApproved(
                            conn, validatedTransferId, transfer.version(), now);
                    if (transfer.requestedByUserId() != principal.userId()) {
                        notificationPublisher.publish(conn, new NotificationPublisher.NotificationCommand(
                                "XFER_APP:" + validatedTransferId,
                                List.of(transfer.requestedByUserId()),
                                "ASSET_TRANSFER_APPROVED",
                                "ASSET_TRANSFER",
                                validatedTransferId,
                                "Transfer Approved: " + transfer.transferCode(),
                                transfer.transferCode() + " has received all required approvals and is ready for dispatch.",
                                now
                        ));
                    }
                    M05ServiceSupport.auditBusiness(
                            auditWriter,
                            conn,
                            principal,
                            now,
                            "ASSET_TRANSFER_APPROVED",
                            "ASSET_TRANSFER",
                            String.valueOf(validatedTransferId),
                            Map.of("status", transfer.status().name()),
                            Map.of("status", TransferStatus.APPROVED.name()),
                            notes,
                            requestId
                    );
                }
            }

            return loadHydratedTransferDetail(conn, resultingTransfer, today, true);
        });
    }

    public AssetTransferDetailDto cancelTransfer(
            AuthenticatedPrincipal principal,
            long transferId,
            CancelTransferRequest request,
            String requestId
    ) {
        if (principal == null) {
            authorizationService.requireAuthorized(
                    null, Permission.TRANSFER_REQUEST, ResourceScope.forCollectionQuery(),
                    SeparationOfDutiesContext.none(), "ASSET_TRANSFER", String.valueOf(transferId), requestId);
        }
        long validatedTransferId = M05ServiceSupport.requirePositiveId(transferId, "transferId");
        if (request == null) {
            throw ApiException.malformedJson("Transfer cancellation payload is required.");
        }
        String reason = M05ServiceSupport.requireNonBlank(request.reason(), "reason", 500);
        Instant now = clock.instant();
        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);

        return transactionManager.executeInTransaction(conn -> {
            AssetTransferRecord preRead = assetTransferRepository.findById(conn, validatedTransferId)
                    .orElseThrow(() -> ApiException.notFound("Asset transfer not found."));

            InventoryAssetLifecycleGateway.TypedAssetLockResult locked = lockTransferParentGraph(
                    conn, principal.userId(), preRead, false, false, null);

            AssetTransferRecord transfer = lockAndVerifyTransferNoStatusCheck(conn, preRead, request.expectedVersion());
            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            authorizeCancelActor(
                    principal,
                    transfer,
                    assetType.categoryId(),
                    String.valueOf(validatedTransferId),
                    requestId
            );

            if (transfer.status() != M05WorkflowEnums.TransferStatus.REQUESTED
                    && transfer.status() != M05WorkflowEnums.TransferStatus.APPROVED) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Transfer cancellation is allowed strictly before DISPATCHED (OD-M05-11).",
                        Map.of("transferId", validatedTransferId, "status", transfer.status().name())
                );
            }

            AssetTransferRecord cancelled = assetTransferRepository.markCancelled(
                    conn, validatedTransferId, transfer.version(), reason, now);

            inventoryAssetLifecycleGateway.updateAssetState(
                    conn,
                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset.assetId(),
                            asset.operationalState(),
                            asset.condition(),
                            AllocationState.ALLOCATED,
                            asset.reviewerHoldActive(),
                            asset.reviewerHoldReason(),
                            asset.responsibleDepartmentId(),
                            asset.individualCustodianUserId(),
                            asset.locationId(),
                            asset.verificationState(),
                            asset.lastVerifiedAtUtc(),
                            null,
                            principal.userId(),
                            now
                    )
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "ASSET_TRANSFER_CANCELLED",
                    "ASSET_TRANSFER",
                    String.valueOf(validatedTransferId),
                    Map.of("status", transfer.status().name(), "allocationState", asset.allocationState().name()),
                    Map.of("status", TransferStatus.CANCELLED.name(), "allocationState", AllocationState.ALLOCATED.name()),
                    reason,
                    requestId
            );

            return loadHydratedTransferDetail(conn, cancelled, today);
        });
    }

    public AssetTransferDetailDto dispatchTransfer(
            AuthenticatedPrincipal principal,
            long transferId,
            DispatchTransferRequest request,
            String requestId
    ) {
        if (principal == null) {
            authorizationService.requireAuthorized(
                    null, Permission.TRANSFER_HANDOVER, ResourceScope.forCollectionQuery(),
                    SeparationOfDutiesContext.none(), "ASSET_TRANSFER", String.valueOf(transferId), requestId);
        }
        long validatedTransferId = M05ServiceSupport.requirePositiveId(transferId, "transferId");
        String notes = request != null ? M05ServiceSupport.normalizeOptionalReason(request.notes(), "notes", 500) : null;
        Long expectedVersion = request != null ? request.expectedVersion() : null;
        Instant now = clock.instant();
        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);

        return transactionManager.executeInTransaction(conn -> {
            // 1. Non-locking pre-read to resolve all Level 2/3/4/10/11/13 lock targets including destinationCustodianUserId
            AssetTransferRecord preRead = assetTransferRepository.findById(conn, validatedTransferId)
                    .orElseThrow(() -> ApiException.notFound("Asset transfer not found."));

            // 2. Lock destinationCustodianUserId at Level 2 (targetCustodianUserIds) & asset_type at Level 4
            InventoryAssetLifecycleGateway.TypedAssetLockResult locked = lockTransferParentGraph(
                    conn, principal.userId(), preRead, true, true, null);

            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            authorizeSendingHandover(
                    principal,
                    preRead.sourceDepartmentId(),
                    preRead.destinationDepartmentId(),
                    assetType.categoryId(),
                    asset.individualCustodianUserId(),
                    validatedTransferId,
                    requestId
            );

            // 3. Revalidate locked mandatory_custodian and Level-2 destination custodian eligibility before Level 14
            if (assetType.mandatoryCustodian() && preRead.destinationCustodianUserId() == null) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Cannot dispatch transfer for an asset type with mandatory custodian when destinationCustodianUserId is null.",
                        Map.of("transferId", validatedTransferId, "assetTypeId", assetType.assetTypeId())
                );
            }
            if (preRead.destinationCustodianUserId() != null) {
                UserAccountRecord lockedDestCust = locked.users().get(preRead.destinationCustodianUserId());
                M05ServiceSupport.requireEligibleCustodian(
                        conn,
                        lockedDestCust,
                        preRead.destinationDepartmentId(),
                        userRoleRepository,
                        userMembershipRepository,
                        "destinationCustodianUserId"
                );
            }

            // 4. Lock transfer at Level 14, verify pre-read consistency, status=APPROVED & version
            AssetTransferRecord transfer = lockAndVerifyTransfer(
                    conn, preRead, TransferStatus.APPROVED, expectedVersion);

            AssetTransferRecord dispatched = assetTransferRepository.markDispatched(
                    conn, validatedTransferId, transfer.version(), principal.userId(), now);

            movementHistoryRepository.insert(
                    conn,
                    M05WorkflowEnums.InventoryMovementEventType.TRANSFER_DISPATCHED,
                    asset.assetId(),
                    null,
                    dispatched.transferId(),
                    transfer.sourceDepartmentId(),
                    transfer.sourceDepartmentId(),
                    asset.locationId(),
                    asset.locationId(),
                    asset.individualCustodianUserId(),
                    asset.individualCustodianUserId(),
                    asset.allocationState(),
                    asset.allocationState(),
                    asset.condition(),
                    notes != null ? notes : transfer.requestReason(),
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId,
                    now
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "ASSET_TRANSFER_DISPATCHED",
                    "ASSET_TRANSFER",
                    String.valueOf(dispatched.transferId()),
                    Map.of("status", TransferStatus.APPROVED.name()),
                    Map.of(
                            "status", TransferStatus.DISPATCHED.name(),
                            "transferCode", dispatched.transferCode(),
                            "destinationCustodianUserId", dispatched.destinationCustodianUserId() != null
                                    ? dispatched.destinationCustodianUserId() : 0L
                    ),
                    notes,
                    requestId
            );

            return loadHydratedTransferDetail(conn, dispatched, today);
        });
    }

    public AssetTransferDetailDto acceptTransfer(
            AuthenticatedPrincipal principal,
            long transferId,
            AcceptTransferRequest request,
            String requestId
    ) {
        if (principal == null) {
            authorizationService.requireAuthorized(
                    null, Permission.TRANSFER_HANDOVER, ResourceScope.forCollectionQuery(),
                    SeparationOfDutiesContext.none(), "ASSET_TRANSFER", String.valueOf(transferId), requestId);
        }
        long validatedTransferId = M05ServiceSupport.requirePositiveId(transferId, "transferId");
        String notes = request != null ? M05ServiceSupport.normalizeOptionalReason(request.notes(), "notes", 500) : null;
        Long expectedVersion = request != null ? request.expectedVersion() : null;
        Instant now = clock.instant();
        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);

        return transactionManager.executeInTransaction(conn -> {
            AssetTransferRecord preRead = assetTransferRepository.findById(conn, validatedTransferId)
                    .orElseThrow(() -> ApiException.notFound("Asset transfer not found."));

            InventoryAssetLifecycleGateway.TypedAssetLockResult locked = lockTransferParentGraph(
                    conn, principal.userId(), preRead, true, true, null);

            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            authorizeReceivingHandover(
                    principal,
                    preRead.sourceDepartmentId(),
                    preRead.destinationDepartmentId(),
                    assetType.categoryId(),
                    preRead.destinationCustodianUserId(),
                    validatedTransferId,
                    requestId
            );

            if (assetType.mandatoryCustodian() && preRead.destinationCustodianUserId() == null) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Cannot accept transfer without an assigned destination custodian when mandatoryCustodian is enabled.",
                        Map.of("transferId", validatedTransferId, "assetTypeId", assetType.assetTypeId())
                );
            }
            if (preRead.destinationCustodianUserId() != null) {
                UserAccountRecord lockedDestCust = locked.users().get(preRead.destinationCustodianUserId());
                M05ServiceSupport.requireEligibleCustodian(
                        conn,
                        lockedDestCust,
                        preRead.destinationDepartmentId(),
                        userRoleRepository,
                        userMembershipRepository,
                        "destinationCustodianUserId"
                );
            }

            AssetTransferRecord transfer = lockAndVerifyTransfer(
                    conn, preRead, TransferStatus.DISPATCHED, expectedVersion);

            boolean isTemporary = transfer.transferMode() == M05WorkflowEnums.TransferMode.TEMPORARY;
            AssetTransferRecord accepted = isTemporary
                    ? assetTransferRepository.markAcceptedTemporary(
                            conn, validatedTransferId, transfer.version(), principal.userId(), now)
                    : assetTransferRepository.markAcceptedPermanent(
                            conn, validatedTransferId, transfer.version(), principal.userId(), now);

            long nextResponsibleDeptId = isTemporary
                    ? transfer.sourceDepartmentId()
                    : transfer.destinationDepartmentId();
            AllocationState nextAllocationState = isTemporary
                    ? AllocationState.RESERVED
                    : AllocationState.ALLOCATED;

            inventoryAssetLifecycleGateway.updateAssetState(
                    conn,
                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset.assetId(),
                            asset.operationalState(),
                            asset.condition(),
                            nextAllocationState,
                            asset.reviewerHoldActive(),
                            asset.reviewerHoldReason(),
                            nextResponsibleDeptId,
                            transfer.destinationCustodianUserId(),
                            transfer.destinationLocationId(),
                            asset.verificationState(),
                            asset.lastVerifiedAtUtc(),
                            null,
                            principal.userId(),
                            now
                    )
            );

            movementHistoryRepository.insert(
                    conn,
                    M05WorkflowEnums.InventoryMovementEventType.TRANSFER_ACCEPTED,
                    asset.assetId(),
                    null,
                    accepted.transferId(),
                    asset.responsibleDepartmentId(),
                    nextResponsibleDeptId,
                    asset.locationId(),
                    transfer.destinationLocationId(),
                    asset.individualCustodianUserId(),
                    transfer.destinationCustodianUserId(),
                    asset.allocationState(),
                    nextAllocationState,
                    asset.condition(),
                    notes,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId,
                    now
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "ASSET_TRANSFER_ACCEPTED",
                    "ASSET_TRANSFER",
                    String.valueOf(accepted.transferId()),
                    Map.of("status", TransferStatus.DISPATCHED.name(), "responsibleDepartmentId", asset.responsibleDepartmentId()),
                    Map.of(
                            "status", accepted.status().name(),
                            "transferMode", accepted.transferMode().name(),
                            "responsibleDepartmentId", nextResponsibleDeptId,
                            "locationId", transfer.destinationLocationId(),
                            "allocationState", nextAllocationState.name()
                    ),
                    notes,
                    requestId
            );

            return loadHydratedTransferDetail(conn, accepted, today);
        });
    }

    public AssetTransferDetailDto returnTransfer(
            AuthenticatedPrincipal principal,
            long transferId,
            ReturnTransferRequest request,
            String requestId
    ) {
        if (principal == null) {
            authorizationService.requireAuthorized(
                    null, Permission.TRANSFER_HANDOVER, ResourceScope.forCollectionQuery(),
                    SeparationOfDutiesContext.none(), "ASSET_TRANSFER", String.valueOf(transferId), requestId);
        }
        long validatedTransferId = M05ServiceSupport.requirePositiveId(transferId, "transferId");
        if (request == null) {
            throw ApiException.malformedJson("Transfer return payload is required.");
        }
        long returnLocationId = M05ServiceSupport.requirePositiveId(request.returnLocationId(), "returnLocationId");
        if (request.returnCondition() == null) {
            throw ApiException.validation("returnCondition is required.", Map.of("field", "returnCondition"));
        }
        String returnNotes = M05ServiceSupport.normalizeOptionalReason(request.returnNotes(), "returnNotes", 500);
        Instant now = clock.instant();
        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);

        return transactionManager.executeInTransaction(conn -> {
            AssetTransferRecord preRead = assetTransferRepository.findById(conn, validatedTransferId)
                    .orElseThrow(() -> ApiException.notFound("Asset transfer not found."));

            // Step 1 locks sourceCustodianUserId in userIds (NOT targetCustodianUserIds) so an ineligible former custodian clears cleanly
            InventoryAssetLifecycleGateway.TypedAssetLockResult locked = lockTransferParentGraph(
                    conn, principal.userId(), preRead, false, true, returnLocationId);

            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            authorizeReceivingHandover(
                    principal,
                    preRead.sourceDepartmentId(),
                    preRead.destinationDepartmentId(),
                    assetType.categoryId(),
                    asset.individualCustodianUserId(),
                    validatedTransferId,
                    requestId
            );

            AssetTransferRecord transfer = lockAndVerifyTransfer(
                    conn, preRead, TransferStatus.ACTIVE, request.expectedVersion());
            if (transfer.transferMode() != M05WorkflowEnums.TransferMode.TEMPORARY) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Only TEMPORARY transfers can be returned.",
                        Map.of("transferId", validatedTransferId, "transferMode", transfer.transferMode().name())
                );
            }

            // Evaluate atomic source custodian restoration under Level 2 user_account lock
            Long restoredCustodianId = null;
            String restorationOutcome;
            List<String> restorationFailureReasons = List.of();
            if (transfer.sourceCustodianUserId() == null) {
                restorationOutcome = "CLEARED_NO_SOURCE_CUSTODIAN";
            } else {
                UserAccountRecord lockedFormerCustodian = locked.users().get(transfer.sourceCustodianUserId());
                restorationFailureReasons = M05ServiceSupport.evaluateCustodianEligibility(
                        conn,
                        lockedFormerCustodian,
                        asset.responsibleDepartmentId(),
                        userRoleRepository,
                        userMembershipRepository
                );
                if (restorationFailureReasons.isEmpty()) {
                    restoredCustodianId = transfer.sourceCustodianUserId();
                    restorationOutcome = "RESTORED";
                } else {
                    restorationOutcome = "CLEARED_INELIGIBLE";
                }
            }

            boolean damagedReturn = request.returnCondition() == AssetCondition.DAMAGED
                    || request.returnCondition() == AssetCondition.UNUSABLE;
            boolean nextHoldActive = asset.reviewerHoldActive() || damagedReturn;
            String nextHoldReason = damagedReturn
                    ? (returnNotes != null
                            ? "Damaged on transfer return (" + transfer.transferCode() + "): " + returnNotes
                            : "Asset returned in " + request.returnCondition().name() + " condition (" + transfer.transferCode() + ").")
                    : asset.reviewerHoldReason();

            inventoryAssetLifecycleGateway.updateAssetState(
                    conn,
                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset.assetId(),
                            asset.operationalState(),
                            request.returnCondition(),
                            AllocationState.RESERVED,
                            nextHoldActive,
                            nextHoldReason,
                            asset.responsibleDepartmentId(),
                            restoredCustodianId,
                            returnLocationId,
                            asset.verificationState(),
                            asset.lastVerifiedAtUtc(),
                            null,
                            principal.userId(),
                            now
                    )
            );

            AssetTransferRecord returned = assetTransferRepository.markReturned(
                    conn,
                    validatedTransferId,
                    transfer.version(),
                    returnLocationId,
                    request.returnCondition(),
                    returnNotes,
                    principal.userId(),
                    now
            );

            movementHistoryRepository.insert(
                    conn,
                    M05WorkflowEnums.InventoryMovementEventType.TRANSFER_RETURN_RECEIVED,
                    asset.assetId(),
                    null,
                    returned.transferId(),
                    asset.responsibleDepartmentId(),
                    asset.responsibleDepartmentId(),
                    asset.locationId(),
                    returnLocationId,
                    asset.individualCustodianUserId(),
                    restoredCustodianId,
                    asset.allocationState(),
                    AllocationState.RESERVED,
                    request.returnCondition(),
                    returnNotes,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId,
                    now
            );

            Map<String, Object> beforeMap = new LinkedHashMap<>();
            beforeMap.put("status", TransferStatus.ACTIVE.name());
            beforeMap.put("locationId", asset.locationId());
            if (asset.individualCustodianUserId() != null) {
                beforeMap.put("custodianUserId", asset.individualCustodianUserId());
            }

            Map<String, Object> afterMap = new LinkedHashMap<>();
            afterMap.put("status", TransferStatus.RETURNED.name());
            afterMap.put("returnLocationId", returnLocationId);
            afterMap.put("returnCondition", request.returnCondition().name());
            afterMap.put("reviewerHoldActive", nextHoldActive);
            afterMap.put("sourceCustodianUserId", transfer.sourceCustodianUserId());
            afterMap.put("restoredCustodianUserId", restoredCustodianId);
            afterMap.put("custodianRestorationOutcome", restorationOutcome);
            afterMap.put("custodianRestorationFailureReasons", restorationFailureReasons);

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "ASSET_TRANSFER_RETURN_RECEIVED",
                    "ASSET_TRANSFER",
                    String.valueOf(returned.transferId()),
                    beforeMap,
                    afterMap,
                    returnNotes,
                    requestId
            );

            if (transfer.sourceCustodianUserId() != null) {
                if ("RESTORED".equals(restorationOutcome)) {
                    M05ServiceSupport.auditBusiness(
                            auditWriter,
                            conn,
                            principal,
                            now,
                            "ASSET_CUSTODIAN_RESTORED_ON_RETURN",
                            "INDIVIDUAL_ASSET",
                            String.valueOf(asset.assetId()),
                            asset.individualCustodianUserId() != null
                                    ? Map.of("individualCustodianUserId", asset.individualCustodianUserId())
                                    : Map.of(),
                            Map.of(
                                    "individualCustodianUserId", restoredCustodianId,
                                    "transferId", returned.transferId(),
                                    "transferCode", returned.transferCode()
                            ),
                            returnNotes,
                            requestId
                    );
                } else {
                    Map<String, Object> failBefore = new LinkedHashMap<>();
                    failBefore.put("previousCustodianUserId", asset.individualCustodianUserId());
                    failBefore.put("attemptedRestoreCustodianUserId", transfer.sourceCustodianUserId());
                    failBefore.put("responsibleDepartmentId", asset.responsibleDepartmentId());

                    Map<String, Object> failAfter = new LinkedHashMap<>();
                    failAfter.put("individualCustodianUserId", null);
                    failAfter.put("failureReasons", restorationFailureReasons);
                    failAfter.put("transferId", returned.transferId());
                    failAfter.put("transferCode", returned.transferCode());

                    M05ServiceSupport.auditBusiness(
                            auditWriter,
                            conn,
                            principal,
                            now,
                            "ASSET_CUSTODIAN_RESTORATION_FAILED",
                            "INDIVIDUAL_ASSET",
                            String.valueOf(asset.assetId()),
                            failBefore,
                            failAfter,
                            "Former source custodian ineligible for automatic restoration on return; cleared to NULL.",
                            requestId
                    );
                }
            }

            return loadHydratedTransferDetail(conn, returned, today);
        });
    }

    public AssetTransferDetailDto closeTransferReturn(
            AuthenticatedPrincipal principal,
            long transferId,
            CloseTransferReturnRequest request,
            String requestId
    ) {
        if (principal == null) {
            authorizationService.requireAuthorized(
                    null, Permission.TRANSFER_APPROVE, ResourceScope.forCollectionQuery(),
                    SeparationOfDutiesContext.none(), "ASSET_TRANSFER", String.valueOf(transferId), requestId);
        }
        long validatedTransferId = M05ServiceSupport.requirePositiveId(transferId, "transferId");
        String closureNotes = request != null
                ? M05ServiceSupport.normalizeOptionalReason(request.closureNotes(), "closureNotes", 500)
                : null;
        Long expectedVersion = request != null ? request.expectedVersion() : null;
        Instant now = clock.instant();
        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);

        return transactionManager.executeInTransaction(conn -> {
            AssetTransferRecord preRead = assetTransferRepository.findById(conn, validatedTransferId)
                    .orElseThrow(() -> ApiException.notFound("Asset transfer not found."));

            InventoryAssetLifecycleGateway.TypedAssetLockResult locked = lockTransferParentGraph(
                    conn, principal.userId(), preRead, false, false, preRead.returnLocationId());

            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            authorizeOwningDepartmentClosure(
                    principal,
                    preRead.sourceDepartmentId(),
                    preRead.destinationDepartmentId(),
                    assetType.categoryId(),
                    validatedTransferId,
                    requestId
            );

            AssetTransferRecord transfer = lockAndVerifyTransfer(
                    conn, preRead, TransferStatus.RETURNED, expectedVersion);

            AssetTransferRecord completed = assetTransferRepository.markCompletedReturn(
                    conn, validatedTransferId, transfer.version(), principal.userId(), now, closureNotes);

            // Step 2 strictly transitions RESERVED -> ALLOCATED while preserving reviewer hold and Step 1 custodian
            inventoryAssetLifecycleGateway.updateAssetState(
                    conn,
                    new InventoryAssetLifecycleGateway.AssetStateMutation(
                            asset.assetId(),
                            asset.operationalState(),
                            asset.condition(),
                            AllocationState.ALLOCATED,
                            asset.reviewerHoldActive(),
                            asset.reviewerHoldReason(),
                            asset.responsibleDepartmentId(),
                            asset.individualCustodianUserId(),
                            asset.locationId(),
                            asset.verificationState(),
                            asset.lastVerifiedAtUtc(),
                            null,
                            principal.userId(),
                            now
                    )
            );

            movementHistoryRepository.insert(
                    conn,
                    M05WorkflowEnums.InventoryMovementEventType.TRANSFER_RETURN_CLOSED,
                    asset.assetId(),
                    null,
                    completed.transferId(),
                    asset.responsibleDepartmentId(),
                    asset.responsibleDepartmentId(),
                    asset.locationId(),
                    asset.locationId(),
                    asset.individualCustodianUserId(),
                    asset.individualCustodianUserId(),
                    asset.allocationState(),
                    AllocationState.ALLOCATED,
                    asset.condition(),
                    closureNotes,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    requestId,
                    now
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "ASSET_TRANSFER_RETURN_CLOSED",
                    "ASSET_TRANSFER",
                    String.valueOf(completed.transferId()),
                    Map.of("status", TransferStatus.RETURNED.name(), "allocationState", AllocationState.RESERVED.name()),
                    Map.of(
                            "status", TransferStatus.COMPLETED.name(),
                            "allocationState", AllocationState.ALLOCATED.name(),
                            "reviewerHoldActive", asset.reviewerHoldActive()
                    ),
                    closureNotes,
                    requestId
            );

            return loadHydratedTransferDetail(conn, completed, today);
        });
    }

    public AssetTransferDetailDto requestConversion(
            AuthenticatedPrincipal principal,
            long transferId,
            ConvertTransferRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.TRANSFER_APPROVE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                String.valueOf(transferId),
                requestId
        );
        long validatedTransferId = M05ServiceSupport.requirePositiveId(transferId, "transferId");
        String reason = request != null
                ? M05ServiceSupport.normalizeOptionalReason(request.reason(), "reason", 500)
                : null;
        Long expectedVersion = request != null ? request.expectedVersion() : null;
        Instant now = clock.instant();
        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);

        return transactionManager.executeInTransaction(conn -> {
            AssetTransferRecord preRead = assetTransferRepository.findById(conn, validatedTransferId)
                    .orElseThrow(() -> ApiException.notFound("Asset transfer not found."));

            InventoryAssetLifecycleGateway.TypedAssetLockResult locked = lockTransferParentGraph(
                    conn, principal.userId(), preRead, false, false, null);
            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            authorizeConversionInitiator(
                    principal,
                    preRead.sourceDepartmentId(),
                    preRead.destinationDepartmentId(),
                    assetType.categoryId(),
                    validatedTransferId,
                    requestId
            );

            AssetTransferRecord transfer = lockAndVerifyTransfer(
                    conn, preRead, TransferStatus.ACTIVE, expectedVersion);
            if (transfer.transferMode() != M05WorkflowEnums.TransferMode.TEMPORARY
                    || transfer.conversionStatus() != M05WorkflowEnums.ConversionStatus.NONE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Temporary-to-permanent conversion is allowed only once while transfer is ACTIVE.",
                        Map.of(
                                "transferId", validatedTransferId,
                                "transferMode", transfer.transferMode().name(),
                                "conversionStatus", transfer.conversionStatus().name()
                        )
                );
            }

            AssetTransferRecord updated = assetTransferRepository.markConversionRequested(
                    conn,
                    validatedTransferId,
                    transfer.version(),
                    principal.userId(),
                    principal.institutionalPersonId(),
                    now,
                    reason
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "ASSET_TRANSFER_CONVERSION_REQUESTED",
                    "ASSET_TRANSFER",
                    String.valueOf(updated.transferId()),
                    Map.of("conversionStatus", M05WorkflowEnums.ConversionStatus.NONE.name()),
                    Map.of("conversionStatus", M05WorkflowEnums.ConversionStatus.PENDING.name()),
                    reason,
                    requestId
            );

            return loadHydratedTransferDetail(conn, updated, today);
        });
    }

    public AssetTransferDetailDto decideConversion(
            AuthenticatedPrincipal principal,
            long transferId,
            TransferDecisionRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.TRANSFER_APPROVE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                String.valueOf(transferId),
                requestId
        );
        long validatedTransferId = M05ServiceSupport.requirePositiveId(transferId, "transferId");
        if (request == null) {
            throw ApiException.malformedJson("Conversion decision payload is required.");
        }
        if (request.requiredParty() == null) {
            throw ApiException.validation("requiredParty is required.", Map.of("field", "requiredParty"));
        }
        if (request.decision() == null) {
            throw ApiException.validation("decision is required.", Map.of("field", "decision"));
        }
        String notes = request.decision() == ApprovalDecision.REJECT
                ? M05ServiceSupport.requireNonBlank(request.notes(), "notes", 500)
                : M05ServiceSupport.normalizeOptionalReason(request.notes(), "notes", 500);
        Instant now = clock.instant();
        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);

        return transactionManager.executeInTransaction(conn -> {
            AssetTransferRecord preRead = assetTransferRepository.findById(conn, validatedTransferId)
                    .orElseThrow(() -> ApiException.notFound("Asset transfer not found."));

            InventoryAssetLifecycleGateway.TypedAssetLockResult locked = lockTransferParentGraph(
                    conn, principal.userId(), preRead, true, true, null);
            IndividualAssetRecord asset = locked.assets().get(0);
            AssetTypeRecord assetType = locked.assetTypes().get(asset.assetTypeId());

            AssetTransferRecord transfer = lockAndVerifyTransfer(
                    conn, preRead, TransferStatus.ACTIVE, request.expectedVersion());
            if (transfer.transferMode() != M05WorkflowEnums.TransferMode.TEMPORARY
                    || transfer.conversionStatus() != M05WorkflowEnums.ConversionStatus.PENDING) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Transfer is not awaiting a pending permanent-conversion decision.",
                        Map.of("transferId", validatedTransferId, "conversionStatus", transfer.conversionStatus().name())
                );
            }

            authorizeApprovalParty(
                    principal,
                    request.requiredParty(),
                    transfer.sourceDepartmentId(),
                    transfer.destinationDepartmentId(),
                    assetType.categoryId(),
                    transfer.conversionRequestedByUserId(),
                    transfer.conversionRequestedByPersonId(),
                    "ASSET_TRANSFER",
                    String.valueOf(validatedTransferId),
                    requestId
            );

            List<AssetTransferApprovalRecord> existingApprovals = assetTransferRepository.findApprovalsForShare(
                    conn, validatedTransferId, M05WorkflowEnums.TransferApprovalPhase.PERMANENT_CONVERSION);
            String canonicalActorPerson = principal.institutionalPersonIdCanonical();
            for (AssetTransferApprovalRecord existing : existingApprovals) {
                if (existing.requiredParty().name().equals(request.requiredParty().name())) {
                    throw new ApiException(
                            409,
                            ApiErrorCodes.CONFLICT,
                            "Conversion decision already recorded for party " + request.requiredParty().name() + ".",
                            Map.of("transferId", validatedTransferId, "requiredParty", request.requiredParty().name())
                    );
                }
                if (existing.decidedByPersonId().trim().toUpperCase(Locale.ROOT).equals(canonicalActorPerson)) {
                    throw ApiException.forbidden(
                            "Separation of duties prevents the same person from deciding multiple conversion parties.");
                }
            }

            if (request.decision() == ApprovalDecision.APPROVE) {
                requireUndecidedSupervisorSlotsHaveEligibleActors(
                        conn,
                        validatedTransferId,
                        transfer.sourceDepartmentId(),
                        transfer.destinationDepartmentId(),
                        transfer.conversionRequestedByPersonId(),
                        existingApprovals,
                        request.requiredParty(),
                        canonicalActorPerson
                );
            }

            M05WorkflowEnums.TransferApprovalParty internalParty = M05ServiceSupport.toInternal(request.requiredParty());
            M05WorkflowEnums.ApprovalDecision internalDecision = M05ServiceSupport.toInternal(request.decision());

            assetTransferRepository.insertApproval(
                    conn,
                    validatedTransferId,
                    M05WorkflowEnums.TransferApprovalPhase.PERMANENT_CONVERSION,
                    internalParty,
                    internalDecision,
                    principal.userId(),
                    principal.institutionalPersonId(),
                    notes,
                    requestId,
                    now
            );

            M05ServiceSupport.auditBusiness(
                    auditWriter,
                    conn,
                    principal,
                    now,
                    "ASSET_TRANSFER_CONVERSION_DECIDED",
                    "ASSET_TRANSFER",
                    String.valueOf(validatedTransferId),
                    Map.of("conversionStatus", transfer.conversionStatus().name()),
                    Map.of("requiredParty", internalParty.name(), "decision", internalDecision.name()),
                    notes,
                    requestId
            );

            AssetTransferRecord resultingTransfer = transfer;
            if (request.decision() == ApprovalDecision.REJECT) {
                resultingTransfer = assetTransferRepository.markConversionRejected(
                        conn, validatedTransferId, transfer.version(), now);
            } else {
                List<AssetTransferApprovalRecord> updatedApprovals = assetTransferRepository.findApprovalsForShare(
                        conn, validatedTransferId, M05WorkflowEnums.TransferApprovalPhase.PERMANENT_CONVERSION);
                if (hasAllThreePartyApprovals(updatedApprovals)) {
                    if (assetType.mandatoryCustodian() && transfer.destinationCustodianUserId() == null) {
                        throw new ApiException(
                                409,
                                ApiErrorCodes.CONFLICT,
                                "Cannot complete conversion without a destination custodian when mandatoryCustodian is enabled.",
                                Map.of("transferId", validatedTransferId)
                        );
                    }
                    if (transfer.destinationCustodianUserId() != null) {
                        M05ServiceSupport.requireEligibleCustodian(
                                conn,
                                locked.users().get(transfer.destinationCustodianUserId()),
                                transfer.destinationDepartmentId(),
                                userRoleRepository,
                                userMembershipRepository,
                                "destinationCustodianUserId"
                        );
                    }
                    resultingTransfer = assetTransferRepository.markConvertedPermanent(
                            conn, validatedTransferId, transfer.version(), principal.userId(), now);

                    inventoryAssetLifecycleGateway.updateAssetState(
                            conn,
                            new InventoryAssetLifecycleGateway.AssetStateMutation(
                                    asset.assetId(),
                                    asset.operationalState(),
                                    asset.condition(),
                                    AllocationState.ALLOCATED,
                                    asset.reviewerHoldActive(),
                                    asset.reviewerHoldReason(),
                                    transfer.destinationDepartmentId(),
                                    transfer.destinationCustodianUserId(),
                                    asset.locationId(),
                                    asset.verificationState(),
                                    asset.lastVerifiedAtUtc(),
                                    null,
                                    principal.userId(),
                                    now
                            )
                    );

                    movementHistoryRepository.insert(
                            conn,
                            M05WorkflowEnums.InventoryMovementEventType.TRANSFER_CONVERTED_PERMANENT,
                            asset.assetId(),
                            null,
                            resultingTransfer.transferId(),
                            asset.responsibleDepartmentId(),
                            transfer.destinationDepartmentId(),
                            asset.locationId(),
                            asset.locationId(),
                            asset.individualCustodianUserId(),
                            transfer.destinationCustodianUserId(),
                            asset.allocationState(),
                            AllocationState.ALLOCATED,
                            asset.condition(),
                            notes,
                            principal.userId(),
                            principal.institutionalPersonId(),
                            requestId,
                            now
                    );

                    M05ServiceSupport.auditBusiness(
                            auditWriter,
                            conn,
                            principal,
                            now,
                            "ASSET_TRANSFER_CONVERTED_PERMANENT",
                            "ASSET_TRANSFER",
                            String.valueOf(resultingTransfer.transferId()),
                            Map.of(
                                    "transferMode", M05WorkflowEnums.TransferMode.TEMPORARY.name(),
                                    "responsibleDepartmentId", asset.responsibleDepartmentId()
                            ),
                            Map.of(
                                    "transferMode", M05WorkflowEnums.TransferMode.PERMANENT.name(),
                                    "originalTransferMode", M05WorkflowEnums.TransferMode.TEMPORARY.name(),
                                    "responsibleDepartmentId", transfer.destinationDepartmentId(),
                                    "allocationState", AllocationState.ALLOCATED.name()
                            ),
                            notes,
                            requestId
                    );
                }
            }

            return loadHydratedTransferDetail(conn, resultingTransfer, today, true);
        });
    }

    public AssetTransferListResponse listTransfers(
            AuthenticatedPrincipal principal,
            TransferStatus statusFilter,
            TransferMode modeFilter,
            boolean overdueOnly,
            Long sourceDepartmentId,
            Long destinationDepartmentId,
            Integer page,
            Integer size,
            String requestId
    ) {
        return listTransfers(
                principal, null, statusFilter, modeFilter, overdueOnly,
                sourceDepartmentId, destinationDepartmentId, page, size, requestId);
    }

    public AssetTransferListResponse listTransfers(
            AuthenticatedPrincipal principal,
            Long assetId,
            TransferStatus statusFilter,
            TransferMode modeFilter,
            boolean overdueOnly,
            Long sourceDepartmentId,
            Long destinationDepartmentId,
            Integer page,
            Integer size,
            String requestId
    ) {
        Long validatedAssetId = M05ServiceSupport.validateOptionalPositiveId(assetId, "assetId");
        Long validatedSourceDept = M05ServiceSupport.validateOptionalPositiveId(
                sourceDepartmentId, "sourceDepartmentId");
        Long validatedDestDept = M05ServiceSupport.validateOptionalPositiveId(
                destinationDepartmentId, "destinationDepartmentId");
        int normalizedPage = M05ServiceSupport.normalizePage(page);
        int normalizedSize = M05ServiceSupport.normalizeSize(size);

        Long scopeFilterDept;
        if (validatedSourceDept != null && validatedDestDept != null) {
            boolean sourceSideAuthorized = authorizationService.evaluate(
                    principal,
                    Permission.ALLOCATION_READ,
                    ResourceScope.forDepartment(validatedSourceDept),
                    SeparationOfDutiesContext.none()
            ).allowed();
            scopeFilterDept = sourceSideAuthorized ? validatedSourceDept : validatedDestDept;
        } else {
            scopeFilterDept = validatedSourceDept != null ? validatedSourceDept : validatedDestDept;
        }
        InventoryCollectionScope scope = authorizationService.authorizeInventoryCollectionQuery(
                principal,
                scopeFilterDept,
                null,
                false,
                "ASSET_TRANSFER",
                requestId
        );

        M05WorkflowEnums.TransferStatus internalStatus = M05ServiceSupport.toInternal(statusFilter);
        M05WorkflowEnums.TransferMode internalMode = M05ServiceSupport.toInternal(modeFilter);
        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);
        LocalDate overdueCutoff = overdueOnly ? today : null;

        return transactionManager.executeInTransaction(conn -> {
            long totalElements = projectionLoader.countTransfers(
                    conn, scope, validatedAssetId, internalStatus, internalMode,
                    validatedSourceDept, validatedDestDept, overdueCutoff);
            long offset = (long) normalizedPage * (long) normalizedSize;
            List<AssetTransferRecord> rows = assetTransferRepository.listTransfers(
                    conn, scope, validatedAssetId, internalStatus, internalMode,
                    validatedSourceDept, validatedDestDept, overdueCutoff, offset, normalizedSize);
            return new AssetTransferListResponse(
                    projectionLoader.hydrateTransferSummaries(conn, rows, today),
                    normalizedPage,
                    normalizedSize,
                    totalElements,
                    M05ServiceSupport.computeTotalPages(totalElements, normalizedSize)
            );
        });
    }

    public AssetTransferDetailDto getTransferDetail(
            AuthenticatedPrincipal principal,
            long transferId,
            String requestId
    ) {
        long validatedTransferId = M05ServiceSupport.requirePositiveId(transferId, "transferId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ALLOCATION_READ,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                String.valueOf(validatedTransferId),
                requestId
        );

        LocalDate today = M05ServiceSupport.currentInstitutionalDate(clock, institutionalTimezone);
        return transactionManager.executeInTransaction(conn -> {
            AssetTransferRecord transfer = assetTransferRepository.findById(conn, validatedTransferId)
                    .orElseThrow(() -> ApiException.notFound("Asset transfer not found."));
            Long categoryId = projectionLoader.loadAssetCategoryId(conn, transfer.assetId());

            boolean sourceAllowed = canReadDepartmentTransfer(
                    principal, transfer.sourceDepartmentId(), categoryId, transfer.sourceCustodianUserId());
            boolean destAllowed = canReadDepartmentTransfer(
                    principal, transfer.destinationDepartmentId(), categoryId, transfer.destinationCustodianUserId());
            if (!sourceAllowed && !destAllowed) {
                authorizationService.authorizeInventoryRead(
                        principal,
                        transfer.sourceDepartmentId(),
                        categoryId,
                        transfer.sourceCustodianUserId(),
                        "ASSET_TRANSFER",
                        String.valueOf(validatedTransferId),
                        requestId
                );
            }
            return loadHydratedTransferDetail(conn, transfer, today);
        });
    }

    private boolean canReadDepartmentTransfer(
            AuthenticatedPrincipal principal,
            long departmentId,
            Long categoryId,
            Long custodianUserId
    ) {
        return authorizationService.evaluate(
                principal,
                Permission.ALLOCATION_READ,
                new ResourceScope(Set.of(departmentId), categoryId, custodianUserId, false, true),
                SeparationOfDutiesContext.none()
        ).allowed();
    }

    private InventoryAssetLifecycleGateway.TypedAssetLockResult lockTransferParentGraph(
            Connection conn,
            long actingUserId,
            AssetTransferRecord preRead,
            boolean destinationCustodianAsTarget,
            boolean includeCustodians,
            Long extraLocationId
    ) {
        List<Long> userIds = new ArrayList<>();
        if (preRead.requestedByUserId() > 0) {
            userIds.add(preRead.requestedByUserId());
        }
        List<Long> targetCustodians = new ArrayList<>();
        if (includeCustodians) {
            if (preRead.sourceCustodianUserId() != null) {
                userIds.add(preRead.sourceCustodianUserId());
            }
            if (preRead.destinationCustodianUserId() != null) {
                if (destinationCustodianAsTarget) {
                    targetCustodians.add(preRead.destinationCustodianUserId());
                } else {
                    userIds.add(preRead.destinationCustodianUserId());
                }
            }
        }
        List<Long> locationIds = new ArrayList<>(3);
        locationIds.add(preRead.sourceLocationId());
        locationIds.add(preRead.destinationLocationId());
        if (extraLocationId != null) {
            locationIds.add(extraLocationId);
        }

        return inventoryAssetLifecycleGateway.lockDependenciesAndTypesForUpdate(
                conn,
                new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                        List.of(actingUserId),
                        userIds,
                        targetCustodians,
                        List.of(),
                        List.of(),
                        locationIds,
                        List.of(preRead.sourceDepartmentId(), preRead.destinationDepartmentId()),
                        List.of(preRead.assetId())
                )
        );
    }

    private AssetTransferRecord lockAndVerifyTransfer(
            Connection conn,
            AssetTransferRecord preRead,
            TransferStatus expectedStatus,
            Long expectedVersion
    ) {
        AssetTransferRecord locked = lockAndVerifyTransferNoStatusCheck(conn, preRead, expectedVersion);
        if (!locked.status().name().equals(expectedStatus.name())) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Transfer status must be " + expectedStatus.name() + " (found " + locked.status().name() + ").",
                    Map.of("transferId", locked.transferId(), "status", locked.status().name())
            );
        }
        return locked;
    }

    private AssetTransferRecord lockAndVerifyTransferNoStatusCheck(
            Connection conn,
            AssetTransferRecord preRead,
            Long expectedVersion
    ) {
        AssetTransferRecord locked = assetTransferRepository.lockByIdForUpdate(conn, preRead.transferId())
                .orElseThrow(() -> ApiException.notFound("Asset transfer not found."));
        if (locked.assetId() != preRead.assetId()
                || locked.sourceDepartmentId() != preRead.sourceDepartmentId()
                || locked.destinationDepartmentId() != preRead.destinationDepartmentId()
                || locked.sourceLocationId() != preRead.sourceLocationId()
                || locked.destinationLocationId() != preRead.destinationLocationId()
                || !Objects.equals(locked.sourceCustodianUserId(), preRead.sourceCustodianUserId())
                || !Objects.equals(locked.destinationCustodianUserId(), preRead.destinationCustodianUserId())) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Transfer dependencies changed concurrently; retry transaction.",
                    Map.of("transferId", locked.transferId())
            );
        }
        if (expectedVersion != null && locked.version() != expectedVersion) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Transfer was modified concurrently (expected version " + expectedVersion
                            + ", current version " + locked.version() + ").",
                    Map.of("transferId", locked.transferId(), "currentVersion", locked.version())
            );
        }
        return locked;
    }

    private void authorizeTransferInitiator(
            AuthenticatedPrincipal principal,
            IndividualAssetRecord asset,
            long categoryId,
            long destDepartmentId,
            String requestId
    ) {
        authorizationService.authorizeDualBoundaryMutation(
                principal,
                Permission.TRANSFER_REQUEST,
                asset.responsibleDepartmentId(),
                categoryId,
                destDepartmentId,
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                String.valueOf(asset.assetId()),
                requestId
        );
        boolean mgrOrSupCoversSource = principal.roles().contains(OperationalRoleCode.ASSET_MANAGER)
                || (principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR)
                && asset.responsibleDepartmentId() != null
                && principal.departmentIds().contains(asset.responsibleDepartmentId()));
        if (!mgrOrSupCoversSource
                && asset.individualCustodianUserId() != null
                && asset.individualCustodianUserId() != principal.userId()) {
            throw ApiException.forbidden(
                    "Only the assigned Asset Custodian, Department Supervisor, or scoped Asset Manager may request a transfer.");
        }
    }

    private void authorizeApprovalParty(
            AuthenticatedPrincipal principal,
            TransferApprovalParty party,
            long sourceDeptId,
            long destDeptId,
            long categoryId,
            Long requesterUserId,
            String requesterPersonId,
            String targetEntityType,
            String targetEntityId,
            String requestId
    ) {
        SeparationOfDutiesContext sod = SeparationOfDutiesContext.distinctFromActors(
                requesterUserId != null ? Set.of(requesterUserId) : Set.of(),
                requesterPersonId != null ? Set.of(requesterPersonId) : Set.of()
        );

        switch (party) {
            case ASSET_MANAGER -> {
                if (!principal.roles().contains(OperationalRoleCode.ASSET_MANAGER)) {
                    throw ApiException.forbidden("ASSET_MANAGER role is required for ASSET_MANAGER approval slot.");
                }
                authorizationService.authorizeDualBoundaryMutation(
                        principal,
                        Permission.TRANSFER_APPROVE,
                        sourceDeptId,
                        categoryId,
                        destDeptId,
                        sod,
                        targetEntityType,
                        targetEntityId,
                        requestId
                );
            }
            case SENDING_DEPARTMENT -> {
                if (!principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR)) {
                    throw ApiException.forbidden(
                            "DEPARTMENT_SUPERVISOR role in sending department is required for SENDING_DEPARTMENT slot.");
                }
                authorizationService.requireAuthorized(
                        principal,
                        Permission.TRANSFER_APPROVE,
                        ResourceScope.forDepartment(sourceDeptId),
                        sod,
                        targetEntityType,
                        targetEntityId,
                        requestId
                );
            }
            case RECEIVING_DEPARTMENT -> {
                if (!principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR)) {
                    throw ApiException.forbidden(
                            "DEPARTMENT_SUPERVISOR role in receiving department is required for RECEIVING_DEPARTMENT slot.");
                }
                authorizationService.requireAuthorized(
                        principal,
                        Permission.TRANSFER_APPROVE,
                        ResourceScope.forDepartment(destDeptId),
                        sod,
                        targetEntityType,
                        targetEntityId,
                        requestId
                );
            }
        }
    }

    private void authorizeCancelActor(
            AuthenticatedPrincipal principal,
            AssetTransferRecord transfer,
            long categoryId,
            String targetId,
            String requestId
    ) {
        if (principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR)
                && principal.departmentIds().contains(transfer.sourceDepartmentId())
                && authorizationService.evaluate(
                        principal,
                        Permission.TRANSFER_APPROVE,
                        ResourceScope.forDepartment(transfer.sourceDepartmentId()),
                        SeparationOfDutiesContext.none()
                ).allowed()) {
            return;
        }
        if (principal.roles().contains(OperationalRoleCode.ASSET_MANAGER)
                && transfer.requestedByUserId() != principal.userId()) {
            authorizationService.authorizeDualBoundaryMutation(
                    principal,
                    Permission.ALLOCATION_MANAGE,
                    transfer.sourceDepartmentId(),
                    categoryId,
                    transfer.destinationDepartmentId(),
                    SeparationOfDutiesContext.none(),
                    "ASSET_TRANSFER",
                    targetId,
                    requestId
            );
            return;
        }
        if (transfer.requestedByUserId() == principal.userId()) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.TRANSFER_REQUEST,
                    ResourceScope.forDepartment(transfer.sourceDepartmentId()),
                    SeparationOfDutiesContext.none(),
                    "ASSET_TRANSFER",
                    targetId,
                    requestId
            );
            return;
        }
        if (principal.roles().contains(OperationalRoleCode.ASSET_MANAGER)) {
            authorizationService.authorizeDualBoundaryMutation(
                    principal,
                    Permission.ALLOCATION_MANAGE,
                    transfer.sourceDepartmentId(),
                    categoryId,
                    transfer.destinationDepartmentId(),
                    SeparationOfDutiesContext.none(),
                    "ASSET_TRANSFER",
                    targetId,
                    requestId
            );
            return;
        }
        authorizationService.requireAuthorized(
                principal,
                Permission.TRANSFER_APPROVE,
                ResourceScope.forDepartment(transfer.sourceDepartmentId()),
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                targetId,
                requestId
        );
    }

    private void authorizeSendingHandover(
            AuthenticatedPrincipal principal,
            long sourceDeptId,
            long destDeptId,
            long categoryId,
            Long currentCustodianUserId,
            long transferId,
            String requestId
    ) {
        if (principal.roles().contains(OperationalRoleCode.ASSET_CUSTODIAN)
                && currentCustodianUserId != null
                && currentCustodianUserId == principal.userId()) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.TRANSFER_HANDOVER,
                    new ResourceScope(Set.of(sourceDeptId), categoryId, currentCustodianUserId, false, true),
                    SeparationOfDutiesContext.none(),
                    "ASSET_TRANSFER",
                    String.valueOf(transferId),
                    requestId
            );
            return;
        }
        if (principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR)
                && principal.departmentIds().contains(sourceDeptId)) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.TRANSFER_APPROVE,
                    ResourceScope.forDepartment(sourceDeptId),
                    SeparationOfDutiesContext.none(),
                    "ASSET_TRANSFER",
                    String.valueOf(transferId),
                    requestId
            );
            return;
        }
        authorizationService.authorizeDualBoundaryMutation(
                principal,
                Permission.ALLOCATION_MANAGE,
                sourceDeptId,
                categoryId,
                destDeptId,
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                String.valueOf(transferId),
                requestId
        );
    }

    private void authorizeReceivingHandover(
            AuthenticatedPrincipal principal,
            long sourceDeptId,
            long destDeptId,
            long categoryId,
            Long destinationCustodianUserId,
            long transferId,
            String requestId
    ) {
        if (principal.roles().contains(OperationalRoleCode.ASSET_CUSTODIAN)
                && destinationCustodianUserId != null
                && destinationCustodianUserId == principal.userId()) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.TRANSFER_HANDOVER,
                    new ResourceScope(Set.of(destDeptId), categoryId, destinationCustodianUserId, false, true),
                    SeparationOfDutiesContext.none(),
                    "ASSET_TRANSFER",
                    String.valueOf(transferId),
                    requestId
            );
            return;
        }
        if (principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR)
                && principal.departmentIds().contains(destDeptId)) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.TRANSFER_APPROVE,
                    ResourceScope.forDepartment(destDeptId),
                    SeparationOfDutiesContext.none(),
                    "ASSET_TRANSFER",
                    String.valueOf(transferId),
                    requestId
            );
            return;
        }
        authorizationService.authorizeDualBoundaryMutation(
                principal,
                Permission.ALLOCATION_MANAGE,
                sourceDeptId,
                categoryId,
                destDeptId,
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                String.valueOf(transferId),
                requestId
        );
    }

    private void authorizeOwningDepartmentClosure(
            AuthenticatedPrincipal principal,
            long sourceDeptId,
            long destDeptId,
            long categoryId,
            long transferId,
            String requestId
    ) {
        if (principal.roles().contains(OperationalRoleCode.DEPARTMENT_SUPERVISOR)
                && principal.departmentIds().contains(sourceDeptId)) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.TRANSFER_APPROVE,
                    ResourceScope.forDepartment(sourceDeptId),
                    SeparationOfDutiesContext.none(),
                    "ASSET_TRANSFER",
                    String.valueOf(transferId),
                    requestId
            );
            return;
        }
        authorizationService.authorizeDualBoundaryMutation(
                principal,
                Permission.ALLOCATION_MANAGE,
                sourceDeptId,
                categoryId,
                destDeptId,
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                String.valueOf(transferId),
                requestId
        );
    }

    private void authorizeConversionInitiator(
            AuthenticatedPrincipal principal,
            long sourceDeptId,
            long destDeptId,
            long categoryId,
            long transferId,
            String requestId
    ) {
        if (principal.roles().contains(OperationalRoleCode.ASSET_MANAGER)) {
            authorizationService.authorizeDualBoundaryMutation(
                    principal,
                    Permission.TRANSFER_APPROVE,
                    sourceDeptId,
                    categoryId,
                    destDeptId,
                    SeparationOfDutiesContext.none(),
                    "ASSET_TRANSFER",
                    String.valueOf(transferId),
                    requestId
            );
            return;
        }
        Long actorDept = principal.departmentIds().contains(sourceDeptId)
                ? sourceDeptId
                : (principal.departmentIds().contains(destDeptId) ? destDeptId : sourceDeptId);
        authorizationService.requireAuthorized(
                principal,
                Permission.TRANSFER_APPROVE,
                ResourceScope.forDepartment(actorDept),
                SeparationOfDutiesContext.none(),
                "ASSET_TRANSFER",
                String.valueOf(transferId),
                requestId
        );
    }

    private void requireUndecidedSupervisorSlotsHaveEligibleActors(
            Connection conn,
            long transferId,
            long sourceDepartmentId,
            long destDepartmentId,
            String requesterPersonId,
            List<AssetTransferApprovalRecord> existingApprovals,
            TransferApprovalParty currentParty,
            String currentDeciderPersonCanonical
    ) {
        Set<String> excludedPersons = new java.util.LinkedHashSet<>();
        if (requesterPersonId != null) {
            excludedPersons.add(requesterPersonId.trim().toUpperCase(Locale.ROOT));
        }
        excludedPersons.add(currentDeciderPersonCanonical);
        for (AssetTransferApprovalRecord r : existingApprovals) {
            excludedPersons.add(r.decidedByPersonId().trim().toUpperCase(Locale.ROOT));
        }

        boolean sendingDecided = currentParty == TransferApprovalParty.SENDING_DEPARTMENT
                || existingApprovals.stream().anyMatch(
                        a -> a.requiredParty() == M05WorkflowEnums.TransferApprovalParty.SENDING_DEPARTMENT);
        boolean receivingDecided = currentParty == TransferApprovalParty.RECEIVING_DEPARTMENT
                || existingApprovals.stream().anyMatch(
                        a -> a.requiredParty() == M05WorkflowEnums.TransferApprovalParty.RECEIVING_DEPARTMENT);

        if (!sendingDecided && !existsEligibleActiveSupervisorInDepartment(conn, sourceDepartmentId, excludedPersons)) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Sending department has no active distinct eligible supervisor to approve this transfer.",
                    Map.of("transferId", transferId, "departmentId", sourceDepartmentId)
            );
        }
        if (!receivingDecided && !existsEligibleActiveSupervisorInDepartment(conn, destDepartmentId, excludedPersons)) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Receiving department has no active distinct eligible supervisor to approve this transfer.",
                    Map.of("transferId", transferId, "departmentId", destDepartmentId)
            );
        }
    }

    private static boolean existsEligibleActiveSupervisorInDepartment(
            Connection conn,
            long departmentId,
            Set<String> excludedCanonicalPersonIds
    ) {
        String sql = """
                SELECT ua.institutional_person_id
                FROM user_account ua
                INNER JOIN user_role_assignment ura
                    ON ura.user_id = ua.user_id AND ura.revoked_at_utc IS NULL
                INNER JOIN operational_role r
                    ON r.role_id = ura.role_id AND r.role_code = 'DEPARTMENT_SUPERVISOR'
                INNER JOIN user_department_membership udm
                    ON udm.user_id = ua.user_id AND udm.department_id = ? AND udm.revoked_at_utc IS NULL
                WHERE ua.account_status = 'ACTIVE'
                """;
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setLong(1, departmentId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String person = rs.getString("institutional_person_id");
                    if (person != null
                            && !excludedCanonicalPersonIds.contains(person.trim().toUpperCase(Locale.ROOT))) {
                        return true;
                    }
                }
            }
            return false;
        } catch (SQLException ex) {
            throw MovementSqlSupport.translateException(
                    "Failed to verify department supervisor eligibility.", ex);
        }
    }

    private static boolean hasAllThreePartyApprovals(List<AssetTransferApprovalRecord> approvals) {
        EnumSet<M05WorkflowEnums.TransferApprovalParty> approvedParties =
                EnumSet.noneOf(M05WorkflowEnums.TransferApprovalParty.class);
        for (AssetTransferApprovalRecord a : approvals) {
            if (a.decision() == M05WorkflowEnums.ApprovalDecision.APPROVE) {
                approvedParties.add(a.requiredParty());
            }
        }
        return approvedParties.containsAll(EnumSet.allOf(M05WorkflowEnums.TransferApprovalParty.class));
    }

    private AssetTransferDetailDto loadHydratedTransferDetail(
            Connection conn,
            AssetTransferRecord transfer,
            LocalDate institutionalToday
    ) {
        return loadHydratedTransferDetail(conn, transfer, institutionalToday, false);
    }

    private AssetTransferDetailDto loadHydratedTransferDetail(
            Connection conn,
            AssetTransferRecord transfer,
            LocalDate institutionalToday,
            boolean currentReadApprovals
    ) {
        List<AssetTransferApprovalRecord> initialApprovals = currentReadApprovals
                ? assetTransferRepository.findApprovalsForShare(
                        conn, transfer.transferId(), M05WorkflowEnums.TransferApprovalPhase.INITIAL_TRANSFER)
                : assetTransferRepository.findApprovals(
                        conn, transfer.transferId(), M05WorkflowEnums.TransferApprovalPhase.INITIAL_TRANSFER);
        List<AssetTransferApprovalRecord> conversionApprovals = currentReadApprovals
                ? assetTransferRepository.findApprovalsForShare(
                        conn, transfer.transferId(), M05WorkflowEnums.TransferApprovalPhase.PERMANENT_CONVERSION)
                : assetTransferRepository.findApprovals(
                        conn, transfer.transferId(), M05WorkflowEnums.TransferApprovalPhase.PERMANENT_CONVERSION);
        List<MovementHistoryRecord> movements = projectionLoader.findMovementsByTransferId(conn, transfer.transferId());
        return projectionLoader.hydrateTransferDetail(
                conn, transfer, initialApprovals, conversionApprovals, movements, institutionalToday);
    }
}
