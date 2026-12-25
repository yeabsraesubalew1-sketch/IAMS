package et.edu.dbu.iams.server.acquisition;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.ApproveCorrectionRequest;
import et.edu.dbu.iams.contracts.CorrectionNoteDto;
import et.edu.dbu.iams.contracts.CorrectionNoteListResponse;
import et.edu.dbu.iams.contracts.CorrectionStatus;
import et.edu.dbu.iams.contracts.CorrectionType;
import et.edu.dbu.iams.contracts.CreateDateCorrectionRequest;
import et.edu.dbu.iams.contracts.CreateLineCorrectionRequest;
import et.edu.dbu.iams.contracts.RejectCorrectionRequest;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.AuthorizationService;
import et.edu.dbu.iams.server.authorization.Permission;
import et.edu.dbu.iams.server.authorization.ResourceScope;
import et.edu.dbu.iams.server.authorization.SeparationOfDutiesContext;
import et.edu.dbu.iams.server.catalogue.AssetTypeRecord;
import et.edu.dbu.iams.server.catalogue.AssetTypeRepository;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.db.TransactionManager;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.NotificationPublisher;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Transactional domain service implementing audited acquisition correction workflows (OD-M03-07):
 * <ul>
 *   <li>{@code COST_CORRECTION}: submitted by {@code ASSET_MANAGER}, approved/rejected by distinct
 *       {@code INSTITUTIONAL_ADMINISTRATOR} ({@code ACQUISITION_COST_CORRECTION_APPROVE} + SoD), or cancelled.</li>
 *   <li>{@code RECEIVED_QUANTITY_CORRECTION} & {@code DATE_CORRECTION}: applied atomically on submission
 *       by authorized {@code ASSET_MANAGER} without administrator approval.</li>
 * </ul>
 * Every multi-row lock strictly obeys the Global Lock Hierarchy:
 * {@code asset_type -> acquisition -> acquisition_line -> acquisition_correction_note -> audit_log}.
 */
public class CorrectionAdjustmentService {

    private static final String TARGET_CORRECTION_NOTE = "CORRECTION_NOTE";

    private final TransactionManager transactionManager;
    private final AssetTypeRepository assetTypeRepository;
    private final AcquisitionRepository acquisitionRepository;
    private final CorrectionNoteRepository correctionNoteRepository;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;
    private final ZoneId institutionalTimezone;
    private volatile NotificationPublisher notificationPublisher = NotificationPublisher.NO_OP;

    public void setNotificationPublisher(NotificationPublisher notificationPublisher) {
        this.notificationPublisher = notificationPublisher != null
                ? notificationPublisher
                : NotificationPublisher.NO_OP;
    }

    public CorrectionAdjustmentService(
            TransactionManager transactionManager,
            AssetTypeRepository assetTypeRepository,
            AcquisitionRepository acquisitionRepository,
            CorrectionNoteRepository correctionNoteRepository,
            AuthorizationService authorizationService,
            AuditWriter auditWriter,
            Clock clock,
            ZoneId institutionalTimezone
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.assetTypeRepository = Objects.requireNonNull(assetTypeRepository, "assetTypeRepository must not be null");
        this.acquisitionRepository = Objects.requireNonNull(acquisitionRepository, "acquisitionRepository must not be null");
        this.correctionNoteRepository = Objects.requireNonNull(
                correctionNoteRepository, "correctionNoteRepository must not be null");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.institutionalTimezone = Objects.requireNonNull(institutionalTimezone, "institutionalTimezone must not be null");
    }

    public CorrectionNoteListResponse listCorrections(
            AuthenticatedPrincipal principal,
            CorrectionStatus statusFilter,
            CorrectionType typeFilter,
            Long acquisitionId,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_CORRECTION_NOTE,
                "LIST",
                requestId
        );
        if (acquisitionId != null && acquisitionId <= 0) {
            throw ApiException.validation("acquisitionId must be positive.", Map.of("field", "acquisitionId"));
        }

        return transactionManager.executeInTransaction(connection -> {
            List<CorrectionNoteDto> items = correctionNoteRepository
                    .list(connection, statusFilter, typeFilter, acquisitionId)
                    .stream()
                    .map(CorrectionNoteRecord::toDto)
                    .toList();
            return new CorrectionNoteListResponse(items);
        });
    }

    public CorrectionNoteDto getCorrection(
            AuthenticatedPrincipal principal,
            long noteId,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_CORRECTION_NOTE,
                String.valueOf(noteId),
                requestId
        );
        validatePositiveId(noteId, "noteId");

        return transactionManager.executeInTransaction(connection ->
                correctionNoteRepository.findById(connection, noteId)
                        .map(CorrectionNoteRecord::toDto)
                        .orElseThrow(() -> ApiException.notFound("Correction note not found."))
        );
    }

    public CorrectionNoteDto applyDateCorrection(
            AuthenticatedPrincipal principal,
            long acquisitionId,
            CreateDateCorrectionRequest request,
            String requestId
    ) {
        validatePositiveId(acquisitionId, "acquisitionId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                TARGET_CORRECTION_NOTE,
                "NEW",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Date correction payload is required.");
        }
        LocalDate institutionalToday = LocalDate.now(clock.withZone(institutionalTimezone));
        LocalDate newDate = AcquisitionNormalizer.validateBusinessDate(
                request.newAcquisitionDate(), institutionalToday, "newAcquisitionDate");
        String reason = AcquisitionNormalizer.normalizeRequiredReason(request.reason());

        List<AcquisitionLineRecord> preLines = transactionManager.executeInTransaction(connection -> {
            acquisitionRepository.findById(connection, acquisitionId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition not found."));
            return acquisitionRepository.findLinesByAcquisitionId(connection, acquisitionId);
        });
        authorizeLineCategories(principal, preLines, acquisitionId, requestId);

        Set<Long> sortedDistinctTypeIds = new TreeSet<>();
        for (AcquisitionLineRecord line : preLines) {
            sortedDistinctTypeIds.add(line.assetTypeId());
        }

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            // Global lock hierarchy: 1. asset_type (ASC) -> 2. acquisition -> 3. all acquisition_line (ID ASC)
            for (Long typeId : sortedDistinctTypeIds) {
                assetTypeRepository.lockByIdForUpdate(connection, typeId);
            }
            AcquisitionRecord header = acquisitionRepository.lockAcquisitionForUpdate(connection, acquisitionId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition not found."));
            List<AcquisitionLineRecord> lockedLines = acquisitionRepository.lockLinesByAcquisitionForUpdate(
                    connection, acquisitionId);
            if (!sameCategories(preLines, lockedLines)) {
                throw ApiException.conflict("Acquisition line categories changed concurrently; please retry.");
            }
            if (newDate.equals(header.effectiveAcquisitionDate())) {
                throw ApiException.validation(
                        "newAcquisitionDate must differ from the current effective acquisition date.",
                        Map.of("field", "newAcquisitionDate")
                );
            }

            LocalDate beforeDate = header.effectiveAcquisitionDate();
            String noteCode = correctionNoteRepository.nextNoteCode(connection, acquisitionId);
            CorrectionNoteRecord note = correctionNoteRepository.insert(
                    connection,
                    noteCode,
                    acquisitionId,
                    null,
                    CorrectionType.DATE_CORRECTION,
                    CorrectionStatus.APPLIED,
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    beforeDate,
                    newDate,
                    reason,
                    principal.userId(),
                    principal.institutionalPersonIdCanonical(),
                    now,
                    now
            );

            acquisitionRepository.updateEffectiveAcquisitionDate(connection, acquisitionId, newDate, now);

            Map<String, Object> before = new LinkedHashMap<>();
            before.put("effectiveAcquisitionDate", beforeDate.toString());
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("acquisitionId", acquisitionId);
            after.put("originalAcquisitionDate", header.originalAcquisitionDate().toString());
            after.put("effectiveAcquisitionDate", newDate.toString());
            after.put("correctionStatus", CorrectionStatus.APPLIED.name());

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACQUISITION_DATE_CORRECTION_APPLIED")
                    .targetEntityType(TARGET_CORRECTION_NOTE)
                    .targetEntityId(String.valueOf(note.correctionNoteId()))
                    .beforeSummary(before)
                    .afterSummary(after)
                    .reason(reason)
                    .requestId(requestId)
                    .build());

            return note.toDto();
        });
    }

    public CorrectionNoteDto submitLineCorrection(
            AuthenticatedPrincipal principal,
            long acquisitionId,
            long lineId,
            CreateLineCorrectionRequest request,
            String requestId
    ) {
        validatePositiveId(acquisitionId, "acquisitionId");
        validatePositiveId(lineId, "lineId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                TARGET_CORRECTION_NOTE,
                "NEW",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Line correction payload is required.");
        }
        if (request.correctionType() == null) {
            throw ApiException.validation("correctionType is required.", Map.of("field", "correctionType"));
        }
        if (request.correctionType() == CorrectionType.DATE_CORRECTION) {
            throw ApiException.validation(
                    "DATE_CORRECTION must be submitted at the acquisition header endpoint.",
                    Map.of("field", "correctionType")
            );
        }
        String reason = AcquisitionNormalizer.normalizeRequiredReason(request.reason());

        AcquisitionLineRecord preLine = transactionManager.executeInTransaction(connection -> {
            AcquisitionLineRecord line = acquisitionRepository.findLineById(connection, lineId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition line not found."));
            if (line.acquisitionId() != acquisitionId) {
                throw ApiException.notFound("Acquisition line does not belong to the specified acquisition.");
            }
            return line;
        });

        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forInventory(null, preLine.categoryId()),
                SeparationOfDutiesContext.none(),
                TARGET_CORRECTION_NOTE,
                "NEW",
                requestId
        );

        if (request.correctionType() == CorrectionType.COST_CORRECTION) {
            return submitCostCorrection(principal, acquisitionId, lineId, preLine, request, reason, requestId);
        }
        return applyReceivedQuantityCorrection(principal, acquisitionId, lineId, preLine, request, reason, requestId);
    }

    public CorrectionNoteDto approveCostCorrection(
            AuthenticatedPrincipal principal,
            long noteId,
            ApproveCorrectionRequest request,
            String requestId
    ) {
        validatePositiveId(noteId, "noteId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ACQUISITION_COST_CORRECTION_APPROVE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_CORRECTION_NOTE,
                String.valueOf(noteId),
                requestId
        );

        String reviewNotes = request != null
                ? AcquisitionNormalizer.normalizeOptionalReviewNotes(request.reviewNotes())
                : null;

        CorrectionNoteRecord preNote = transactionManager.executeInTransaction(connection ->
                correctionNoteRepository.findById(connection, noteId)
                        .orElseThrow(() -> ApiException.notFound("Correction note not found.")));

        if (preNote.correctionType() != CorrectionType.COST_CORRECTION) {
            throw ApiException.conflict("Only COST_CORRECTION notes require administrator approval.");
        }

        // Enforce Separation of Duties (Submitter != Reviewer by User ID and canonical Person ID)
        authorizationService.requireAuthorized(
                principal,
                Permission.ACQUISITION_COST_CORRECTION_APPROVE,
                ResourceScope.global(),
                SeparationOfDutiesContext.distinctFromActors(
                        Set.of(preNote.submittedByUserId()),
                        Set.of(preNote.submittedByPersonId())
                ),
                TARGET_CORRECTION_NOTE,
                String.valueOf(noteId),
                requestId
        );

        long acquisitionId = preNote.acquisitionId();
        long lineId = preNote.acquisitionLineId();
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            // Level 2: pre-lock proposing Asset Manager account ASC before downstream locks for M07 notification.
            List<Long> notifyRecipients = lockUsersAscending(connection, List.of(preNote.submittedByUserId()));
            // Global lock hierarchy: 1. acquisition -> 2. acquisition_line -> 3. acquisition_correction_note
            acquisitionRepository.lockAcquisitionForUpdate(connection, acquisitionId)
                    .orElseThrow(() -> ApiException.notFound("Parent acquisition not found."));
            AcquisitionLineRecord lockedLine = acquisitionRepository.lockLineForUpdate(connection, lineId)
                    .orElseThrow(() -> ApiException.notFound("Target acquisition line not found."));
            CorrectionNoteRecord lockedNote = correctionNoteRepository.lockByIdForUpdate(connection, noteId)
                    .orElseThrow(() -> ApiException.notFound("Correction note not found."));

            if (!Objects.equals(lockedNote.acquisitionLineId(), lockedLine.acquisitionLineId())) {
                throw ApiException.conflict("Correction note target line mismatch.");
            }
            if (lockedNote.correctionType() != CorrectionType.COST_CORRECTION) {
                throw ApiException.conflict("Only COST_CORRECTION notes require administrator approval.");
            }
            if (lockedNote.correctionStatus() != CorrectionStatus.PENDING_APPROVAL) {
                throw ApiException.conflict(
                        "Correction note is already in terminal state: " + lockedNote.correctionStatus());
            }

            // Stale baseline protection
            if (lockedLine.effectiveUnitCost().compareTo(lockedNote.beforeUnitCost()) != 0
                    || !lockedLine.effectiveCurrency().equals(lockedNote.beforeCurrency())) {
                throw ApiException.conflict(
                        "Correction baseline is stale; submit a new correction note against current effective values.");
            }

            boolean transitioned = correctionNoteRepository.markApproved(
                    connection, noteId, principal.userId(), principal.institutionalPersonIdCanonical(),
                    reviewNotes, now);
            if (!transitioned) {
                throw ApiException.conflict("Correction note is no longer pending approval.");
            }

            acquisitionRepository.updateEffectiveCost(
                    connection, lineId, lockedNote.afterUnitCost(), lockedNote.afterCurrency(), now);

            // Level 17: notify proposing Asset Manager strictly before Level 20 audit write.
            if (!notifyRecipients.isEmpty()) {
                String acqLabel = lockedNote.acquisitionCode() != null && !lockedNote.acquisitionCode().isBlank()
                        ? lockedNote.acquisitionCode() : ("acquisition #" + acquisitionId);
                String noteMsg = lockedNote.noteCode() + " on " + acqLabel + " was approved by "
                        + principal.displayName() + ". Effective unit cost is now "
                        + lockedNote.afterCurrency() + " " + lockedNote.afterUnitCost().toPlainString() + ".";
                if (reviewNotes != null && !reviewNotes.isBlank()) {
                    noteMsg += " Comment: " + reviewNotes;
                }
                notificationPublisher.publish(connection, new NotificationPublisher.NotificationCommand(
                        "ACQ_COST_APPROVE:" + noteId,
                        notifyRecipients,
                        "ACQUISITION_COST_CORRECTION_APPROVED",
                        TARGET_CORRECTION_NOTE,
                        noteId,
                        "Cost Correction Approved",
                        noteMsg,
                        now
                ));
            }

            Map<String, Object> before = new LinkedHashMap<>();
            before.put("effectiveUnitCost", lockedLine.effectiveUnitCost().toPlainString());
            before.put("effectiveCurrency", lockedLine.effectiveCurrency());
            before.put("correctionStatus", CorrectionStatus.PENDING_APPROVAL.name());

            Map<String, Object> after = new LinkedHashMap<>();
            after.put("acquisitionLineId", lineId);
            after.put("originalUnitCost", lockedLine.originalUnitCost().toPlainString());
            after.put("originalCurrency", lockedLine.originalCurrency());
            after.put("effectiveUnitCost", lockedNote.afterUnitCost().toPlainString());
            after.put("effectiveCurrency", lockedNote.afterCurrency());
            after.put("correctionStatus", CorrectionStatus.APPLIED.name());

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACQUISITION_COST_CORRECTION_APPROVED")
                    .targetEntityType(TARGET_CORRECTION_NOTE)
                    .targetEntityId(String.valueOf(noteId))
                    .beforeSummary(before)
                    .afterSummary(after)
                    .reason(reviewNotes != null ? reviewNotes : "Cost correction approved")
                    .requestId(requestId)
                    .build());

            return correctionNoteRepository.findById(connection, noteId)
                    .orElseThrow(() -> ApiException.notFound("Correction note not found."))
                    .toDto();
        });
    }

    public CorrectionNoteDto rejectCostCorrection(
            AuthenticatedPrincipal principal,
            long noteId,
            RejectCorrectionRequest request,
            String requestId
    ) {
        validatePositiveId(noteId, "noteId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ACQUISITION_COST_CORRECTION_APPROVE,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_CORRECTION_NOTE,
                String.valueOf(noteId),
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Rejection payload is required.");
        }
        String reason = AcquisitionNormalizer.normalizeRequiredReason(request.reason());

        CorrectionNoteRecord preNote = transactionManager.executeInTransaction(connection ->
                correctionNoteRepository.findById(connection, noteId)
                        .orElseThrow(() -> ApiException.notFound("Correction note not found.")));

        if (preNote.correctionType() != CorrectionType.COST_CORRECTION) {
            throw ApiException.conflict("Only COST_CORRECTION notes can be rejected by an administrator.");
        }

        authorizationService.requireAuthorized(
                principal,
                Permission.ACQUISITION_COST_CORRECTION_APPROVE,
                ResourceScope.global(),
                SeparationOfDutiesContext.distinctFromActors(
                        Set.of(preNote.submittedByUserId()),
                        Set.of(preNote.submittedByPersonId())
                ),
                TARGET_CORRECTION_NOTE,
                String.valueOf(noteId),
                requestId
        );

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            // Level 2: pre-lock proposing Asset Manager account ASC before downstream locks for M07 notification.
            List<Long> notifyRecipients = lockUsersAscending(connection, List.of(preNote.submittedByUserId()));
            // Global lock hierarchy: 1. acquisition -> 2. acquisition_line -> 3. acquisition_correction_note
            acquisitionRepository.lockAcquisitionForUpdate(connection, preNote.acquisitionId())
                    .orElseThrow(() -> ApiException.notFound("Parent acquisition not found."));
            acquisitionRepository.lockLineForUpdate(connection, preNote.acquisitionLineId())
                    .orElseThrow(() -> ApiException.notFound("Target acquisition line not found."));
            CorrectionNoteRecord lockedNote = correctionNoteRepository.lockByIdForUpdate(connection, noteId)
                    .orElseThrow(() -> ApiException.notFound("Correction note not found."));

            if (lockedNote.correctionStatus() != CorrectionStatus.PENDING_APPROVAL) {
                throw ApiException.conflict(
                        "Correction note is already in terminal state: " + lockedNote.correctionStatus());
            }

            boolean transitioned = correctionNoteRepository.markRejected(
                    connection, noteId, principal.userId(), principal.institutionalPersonIdCanonical(), reason, now);
            if (!transitioned) {
                throw ApiException.conflict("Correction note is no longer pending approval.");
            }

            // Level 17: notify proposing Asset Manager strictly before Level 20 audit write.
            if (!notifyRecipients.isEmpty()) {
                String acqLabel = lockedNote.acquisitionCode() != null && !lockedNote.acquisitionCode().isBlank()
                        ? lockedNote.acquisitionCode() : ("acquisition #" + preNote.acquisitionId());
                notificationPublisher.publish(connection, new NotificationPublisher.NotificationCommand(
                        "ACQ_COST_REJECT:" + noteId,
                        notifyRecipients,
                        "ACQUISITION_COST_CORRECTION_REJECTED",
                        TARGET_CORRECTION_NOTE,
                        noteId,
                        "Cost Correction Rejected",
                        lockedNote.noteCode() + " on " + acqLabel + " was rejected by "
                                + principal.displayName() + ". Reason: " + reason,
                        now
                ));
            }

            Map<String, Object> before = Map.of("correctionStatus", CorrectionStatus.PENDING_APPROVAL.name());
            Map<String, Object> after = Map.of("correctionStatus", CorrectionStatus.REJECTED.name());
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACQUISITION_COST_CORRECTION_REJECTED")
                    .targetEntityType(TARGET_CORRECTION_NOTE)
                    .targetEntityId(String.valueOf(noteId))
                    .beforeSummary(before)
                    .afterSummary(after)
                    .reason(reason)
                    .requestId(requestId)
                    .build());

            return correctionNoteRepository.findById(connection, noteId)
                    .orElseThrow(() -> ApiException.notFound("Correction note not found."))
                    .toDto();
        });
    }

    public CorrectionNoteDto cancelCostCorrection(
            AuthenticatedPrincipal principal,
            long noteId,
            String reason,
            String requestId
    ) {
        validatePositiveId(noteId, "noteId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                TARGET_CORRECTION_NOTE,
                String.valueOf(noteId),
                requestId
        );

        String normalizedReason = reason != null && !reason.isBlank()
                ? AcquisitionNormalizer.normalizeRequiredReason(reason)
                : "Cancelled by asset manager";

        CorrectionNoteRecord preNote = transactionManager.executeInTransaction(connection ->
                correctionNoteRepository.findById(connection, noteId)
                        .orElseThrow(() -> ApiException.notFound("Correction note not found.")));
        if (preNote.correctionType() != CorrectionType.COST_CORRECTION || preNote.acquisitionLineId() == null) {
            throw ApiException.conflict("Only pending COST_CORRECTION notes can be cancelled.");
        }

        AcquisitionLineRecord preLine = transactionManager.executeInTransaction(connection ->
                acquisitionRepository.findLineById(connection, preNote.acquisitionLineId())
                        .orElseThrow(() -> ApiException.notFound("Target acquisition line not found.")));

        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forInventory(null, preLine.categoryId()),
                SeparationOfDutiesContext.none(),
                TARGET_CORRECTION_NOTE,
                String.valueOf(noteId),
                requestId
        );

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            // Global lock hierarchy: 1. asset_type -> 2. acquisition -> 3. acquisition_line -> 4. acquisition_correction_note
            AssetTypeRecord lockedType = assetTypeRepository.lockByIdForUpdate(connection, preLine.assetTypeId())
                    .orElseThrow(() -> ApiException.notFound("Referenced asset type not found."));
            acquisitionRepository.lockAcquisitionForUpdate(connection, preNote.acquisitionId())
                    .orElseThrow(() -> ApiException.notFound("Parent acquisition not found."));
            AcquisitionLineRecord lockedLine = acquisitionRepository.lockLineForUpdate(
                            connection, preNote.acquisitionLineId())
                    .orElseThrow(() -> ApiException.notFound("Target acquisition line not found."));
            if (lockedLine.assetTypeId() != preLine.assetTypeId()
                    || lockedType.categoryId() != preLine.categoryId()) {
                throw ApiException.conflict("Target line category changed concurrently; please retry.");
            }
            CorrectionNoteRecord lockedNote = correctionNoteRepository.lockByIdForUpdate(connection, noteId)
                    .orElseThrow(() -> ApiException.notFound("Correction note not found."));

            if (lockedNote.correctionStatus() != CorrectionStatus.PENDING_APPROVAL) {
                throw ApiException.conflict(
                        "Correction note is already in terminal state: " + lockedNote.correctionStatus());
            }

            boolean transitioned = correctionNoteRepository.markCancelled(connection, noteId, normalizedReason);
            if (!transitioned) {
                throw ApiException.conflict("Correction note is no longer pending approval.");
            }

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACQUISITION_COST_CORRECTION_CANCELLED")
                    .targetEntityType(TARGET_CORRECTION_NOTE)
                    .targetEntityId(String.valueOf(noteId))
                    .beforeSummary(Map.of("correctionStatus", CorrectionStatus.PENDING_APPROVAL.name()))
                    .afterSummary(Map.of("correctionStatus", CorrectionStatus.CANCELLED.name()))
                    .reason(normalizedReason)
                    .requestId(requestId)
                    .build());

            return correctionNoteRepository.findById(connection, noteId)
                    .orElseThrow(() -> ApiException.notFound("Correction note not found."))
                    .toDto();
        });
    }

    private CorrectionNoteDto submitCostCorrection(
            AuthenticatedPrincipal principal,
            long acquisitionId,
            long lineId,
            AcquisitionLineRecord preLine,
            CreateLineCorrectionRequest request,
            String reason,
            String requestId
    ) {
        boolean hasCost = request.newUnitCost() != null;
        boolean hasCurrency = request.newCurrency() != null && !request.newCurrency().isBlank();
        if (!hasCost && !hasCurrency) {
            throw ApiException.validation(
                    "At least one of newUnitCost or newCurrency must be provided for COST_CORRECTION.",
                    Map.of("field", "newUnitCost")
            );
        }
        BigDecimal requestedCost = hasCost
                ? AcquisitionNormalizer.normalizeUnitCost(request.newUnitCost(), "newUnitCost")
                : null;
        String requestedCurrency = hasCurrency
                ? AcquisitionNormalizer.normalizeCurrency(request.newCurrency(), "newCurrency")
                : null;

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            // Level 2: pre-lock SoD-eligible active Institutional Administrators ASC before downstream locks.
            List<Long> adminRecipients = findActiveAdminReviewerIds(
                    connection, principal.userId(), principal.institutionalPersonIdCanonical());
            List<Long> lockedAdmins = lockUsersAscending(connection, adminRecipients);

            // Global lock hierarchy: 1. asset_type -> 2. acquisition -> 3. acquisition_line -> 4. pending note check
            AssetTypeRecord lockedType = assetTypeRepository.lockByIdForUpdate(connection, preLine.assetTypeId())
                    .orElseThrow(() -> ApiException.notFound("Referenced asset type not found."));
            acquisitionRepository.lockAcquisitionForUpdate(connection, acquisitionId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition not found."));
            AcquisitionLineRecord lockedLine = acquisitionRepository.lockLineForUpdate(connection, lineId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition line not found."));
            if (lockedLine.acquisitionId() != acquisitionId
                    || lockedLine.assetTypeId() != preLine.assetTypeId()
                    || lockedType.categoryId() != preLine.categoryId()) {
                throw ApiException.conflict("Acquisition line state changed concurrently; please retry.");
            }

            BigDecimal targetCost = requestedCost != null ? requestedCost : lockedLine.effectiveUnitCost();
            String targetCurrency = requestedCurrency != null ? requestedCurrency : lockedLine.effectiveCurrency();
            if (targetCost.compareTo(lockedLine.effectiveUnitCost()) == 0
                    && targetCurrency.equals(lockedLine.effectiveCurrency())) {
                throw ApiException.validation(
                        "Proposed unit cost and currency match the current effective values.",
                        Map.of("field", "newUnitCost")
                );
            }

            if (correctionNoteRepository.hasPendingCostCorrection(connection, acquisitionId, lineId)) {
                throw ApiException.conflict(
                        "A pending cost correction already exists for this acquisition line.");
            }

            String noteCode = correctionNoteRepository.nextNoteCode(connection, acquisitionId);
            CorrectionNoteRecord created = correctionNoteRepository.insert(
                    connection,
                    noteCode,
                    acquisitionId,
                    lineId,
                    CorrectionType.COST_CORRECTION,
                    CorrectionStatus.PENDING_APPROVAL,
                    true,
                    lockedLine.effectiveUnitCost(),
                    targetCost,
                    lockedLine.effectiveCurrency(),
                    targetCurrency,
                    null,
                    null,
                    null,
                    null,
                    reason,
                    principal.userId(),
                    principal.institutionalPersonIdCanonical(),
                    now,
                    null
            );

            // Level 17: notify eligible Institutional Administrators strictly before Level 20 audit write.
            if (!lockedAdmins.isEmpty()) {
                String acqLabel = created.acquisitionCode() != null && !created.acquisitionCode().isBlank()
                        ? created.acquisitionCode() : ("acquisition #" + acquisitionId);
                notificationPublisher.publish(connection, new NotificationPublisher.NotificationCommand(
                        "ACQ_COST_SUBMIT:" + created.correctionNoteId(),
                        lockedAdmins,
                        "ACQUISITION_COST_CORRECTION_SUBMITTED",
                        TARGET_CORRECTION_NOTE,
                        created.correctionNoteId(),
                        "Cost Correction Pending Review",
                        created.noteCode() + " on " + acqLabel + " ("
                                + lockedLine.effectiveCurrency() + " " + lockedLine.effectiveUnitCost().toPlainString()
                                + " -> " + targetCurrency + " " + targetCost.toPlainString()
                                + ") submitted by " + principal.displayName() + ". Reason: " + reason,
                        now
                ));
            }

            Map<String, Object> before = new LinkedHashMap<>();
            before.put("effectiveUnitCost", lockedLine.effectiveUnitCost().toPlainString());
            before.put("effectiveCurrency", lockedLine.effectiveCurrency());
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("acquisitionLineId", lineId);
            after.put("proposedUnitCost", targetCost.toPlainString());
            after.put("proposedCurrency", targetCurrency);
            after.put("correctionStatus", CorrectionStatus.PENDING_APPROVAL.name());

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACQUISITION_COST_CORRECTION_SUBMITTED")
                    .targetEntityType(TARGET_CORRECTION_NOTE)
                    .targetEntityId(String.valueOf(created.correctionNoteId()))
                    .beforeSummary(before)
                    .afterSummary(after)
                    .reason(reason)
                    .requestId(requestId)
                    .build());

            return created.toDto();
        });
    }

    private List<Long> findActiveAdminReviewerIds(
            Connection connection,
            long submitterUserId,
            String submitterPersonIdCanonical
    ) {
        String sql = """
                SELECT DISTINCT u.user_id
                FROM user_account u
                JOIN user_role_assignment ura
                  ON ura.user_id = u.user_id AND ura.revoked_at_utc IS NULL
                JOIN operational_role r
                  ON r.role_id = ura.role_id AND r.role_code = 'INSTITUTIONAL_ADMINISTRATOR'
                WHERE u.account_status = 'ACTIVE'
                  AND u.user_id <> ?
                  AND u.institutional_person_id_canonical <> ?
                ORDER BY u.user_id ASC
                """;
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            stmt.setLong(1, submitterUserId);
            stmt.setString(2, submitterPersonIdCanonical);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            return ids;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to resolve eligible cost-correction reviewers.", ex);
        }
    }

    private List<Long> lockUsersAscending(Connection connection, List<Long> candidateUserIds) {
        if (candidateUserIds == null || candidateUserIds.isEmpty()) {
            return List.of();
        }
        TreeSet<Long> sorted = new TreeSet<>();
        for (Long id : candidateUserIds) {
            if (id != null && id > 0) {
                sorted.add(id);
            }
        }
        if (sorted.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", sorted.stream().map(id -> "?").toList());
        // FOR SHARE prevents concurrent deactivation (FOR UPDATE) without blocking concurrent FK S-locks
        // from unrelated acquisition/delivery transactions; this service never upgrades user_account locks.
        String sql = "SELECT user_id FROM user_account WHERE user_id IN (" + placeholders
                + ") AND account_status = 'ACTIVE' ORDER BY user_id ASC FOR SHARE";
        List<Long> locked = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(sql)) {
            int idx = 1;
            for (Long id : sorted) {
                stmt.setLong(idx++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    locked.add(rs.getLong(1));
                }
            }
            return locked;
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock notification recipient accounts.", ex);
        }
    }

    private CorrectionNoteDto applyReceivedQuantityCorrection(
            AuthenticatedPrincipal principal,
            long acquisitionId,
            long lineId,
            AcquisitionLineRecord preLine,
            CreateLineCorrectionRequest request,
            String reason,
            String requestId
    ) {
        if (request.newCumulativeReceivedQuantity() == null) {
            throw ApiException.validation(
                    "newCumulativeReceivedQuantity is required for RECEIVED_QUANTITY_CORRECTION.",
                    Map.of("field", "newCumulativeReceivedQuantity")
            );
        }
        int newQty = request.newCumulativeReceivedQuantity();
        if (newQty < 0) {
            throw ApiException.validation(
                    "newCumulativeReceivedQuantity must not be negative.",
                    Map.of("field", "newCumulativeReceivedQuantity")
            );
        }

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            // Global lock hierarchy: 1. asset_type -> 2. acquisition -> 3. acquisition_line
            AssetTypeRecord lockedType = assetTypeRepository.lockByIdForUpdate(connection, preLine.assetTypeId())
                    .orElseThrow(() -> ApiException.notFound("Referenced asset type not found."));
            acquisitionRepository.lockAcquisitionForUpdate(connection, acquisitionId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition not found."));
            AcquisitionLineRecord lockedLine = acquisitionRepository.lockLineForUpdate(connection, lineId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition line not found."));
            if (lockedLine.acquisitionId() != acquisitionId
                    || lockedLine.assetTypeId() != preLine.assetTypeId()
                    || lockedType.categoryId() != preLine.categoryId()) {
                throw ApiException.conflict("Acquisition line state changed concurrently; please retry.");
            }
            if (newQty == lockedLine.cumulativeReceivedQuantity()) {
                throw ApiException.validation(
                        "newCumulativeReceivedQuantity must differ from current cumulativeReceivedQuantity.",
                        Map.of("field", "newCumulativeReceivedQuantity")
                );
            }
            if (newQty < lockedLine.cumulativeRegisteredQuantity()) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Corrected received quantity cannot be less than cumulative registered quantity.",
                        Map.of(
                                "cumulativeRegisteredQuantity", lockedLine.cumulativeRegisteredQuantity(),
                                "requestedReceivedQuantity", newQty
                        )
                );
            }

            String noteCode = correctionNoteRepository.nextNoteCode(connection, acquisitionId);
            CorrectionNoteRecord created = correctionNoteRepository.insert(
                    connection,
                    noteCode,
                    acquisitionId,
                    lineId,
                    CorrectionType.RECEIVED_QUANTITY_CORRECTION,
                    CorrectionStatus.APPLIED,
                    false,
                    null,
                    null,
                    null,
                    null,
                    lockedLine.cumulativeReceivedQuantity(),
                    newQty,
                    null,
                    null,
                    reason,
                    principal.userId(),
                    principal.institutionalPersonIdCanonical(),
                    now,
                    now
            );

            acquisitionRepository.updateReceivedQuantity(connection, lineId, newQty, now);

            Map<String, Object> before = new LinkedHashMap<>();
            before.put("cumulativeReceivedQuantity", lockedLine.cumulativeReceivedQuantity());
            before.put("cumulativeRegisteredQuantity", lockedLine.cumulativeRegisteredQuantity());
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("acquisitionLineId", lineId);
            after.put("cumulativeReceivedQuantity", newQty);
            after.put("correctionStatus", CorrectionStatus.APPLIED.name());

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACQUISITION_QUANTITY_CORRECTION_APPLIED")
                    .targetEntityType(TARGET_CORRECTION_NOTE)
                    .targetEntityId(String.valueOf(created.correctionNoteId()))
                    .beforeSummary(before)
                    .afterSummary(after)
                    .reason(reason)
                    .requestId(requestId)
                    .build());

            return created.toDto();
        });
    }

    private void authorizeLineCategories(
            AuthenticatedPrincipal principal,
            List<AcquisitionLineRecord> lines,
            long acquisitionId,
            String requestId
    ) {
        Set<Long> categoryIds = new LinkedHashSet<>();
        for (AcquisitionLineRecord line : lines) {
            categoryIds.add(line.categoryId());
        }
        if (categoryIds.isEmpty()) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.ASSET_CATALOGUE_MANAGE,
                    ResourceScope.global(),
                    SeparationOfDutiesContext.none(),
                    TARGET_CORRECTION_NOTE,
                    String.valueOf(acquisitionId),
                    requestId
            );
            return;
        }
        for (Long categoryId : categoryIds) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.ASSET_CATALOGUE_MANAGE,
                    ResourceScope.forInventory(null, categoryId),
                    SeparationOfDutiesContext.none(),
                    TARGET_CORRECTION_NOTE,
                    String.valueOf(acquisitionId),
                    requestId
            );
        }
    }

    private static boolean sameCategories(List<AcquisitionLineRecord> first, List<AcquisitionLineRecord> second) {
        if (first.size() != second.size()) {
            return false;
        }
        Set<Long> c1 = new LinkedHashSet<>();
        Set<Long> c2 = new LinkedHashSet<>();
        for (AcquisitionLineRecord l : first) {
            c1.add(l.categoryId());
        }
        for (AcquisitionLineRecord l : second) {
            c2.add(l.categoryId());
        }
        return c1.equals(c2);
    }

    private static void validatePositiveId(long id, String fieldName) {
        if (id <= 0) {
            throw ApiException.validation("Identifier must be positive.", Map.of("field", fieldName));
        }
    }
}
