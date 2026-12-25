package et.edu.dbu.iams.server.acquisition;

import et.edu.dbu.iams.contracts.AcquisitionDeliveryDto;
import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionLineDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryListResponse;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.CorrectionNoteDto;
import et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.PatchAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.PatchAcquisitionRequest;
import et.edu.dbu.iams.contracts.RecordDeliveryRequest;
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
import et.edu.dbu.iams.server.integration.ProvisionRequestLineDirectory;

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
 * Transactional domain service managing multi-line acquisitions and immutable append-only deliveries.
 */
public class AcquisitionService {

    private static final String TARGET_ACQUISITION = "ACQUISITION";
    private static final String TARGET_ACQUISITION_LINE = "ACQUISITION_LINE";

    private final TransactionManager transactionManager;
    private final AssetTypeRepository assetTypeRepository;
    private final AcquisitionRepository acquisitionRepository;
    private final CorrectionNoteRepository correctionNoteRepository;
    private final ProvisionRequestLineDirectory provisionRequestLineDirectory;
    private final AuthorizationService authorizationService;
    private final AuditWriter auditWriter;
    private final Clock clock;
    private final ZoneId institutionalTimezone;

    public AcquisitionService(
            TransactionManager transactionManager,
            AssetTypeRepository assetTypeRepository,
            AcquisitionRepository acquisitionRepository,
            CorrectionNoteRepository correctionNoteRepository,
            ProvisionRequestLineDirectory provisionRequestLineDirectory,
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
        this.provisionRequestLineDirectory = Objects.requireNonNull(
                provisionRequestLineDirectory, "provisionRequestLineDirectory must not be null");
        this.authorizationService = Objects.requireNonNull(authorizationService, "authorizationService must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.institutionalTimezone = Objects.requireNonNull(institutionalTimezone, "institutionalTimezone must not be null");
    }

    public AcquisitionSummaryListResponse listAcquisitions(
            AuthenticatedPrincipal principal,
            String searchQuery,
            AcquisitionType typeFilter,
            Long categoryId,
            Long assetTypeId,
            LocalDate fromDate,
            LocalDate toDate,
            boolean pendingRegistrationOnly,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ACQUISITION,
                "LIST",
                requestId
        );
        if (categoryId != null && categoryId <= 0) {
            throw ApiException.validation("categoryId must be positive.", Map.of("field", "categoryId"));
        }
        if (assetTypeId != null && assetTypeId <= 0) {
            throw ApiException.validation("assetTypeId must be positive.", Map.of("field", "assetTypeId"));
        }
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw ApiException.validation("fromDate must not be after toDate.", Map.of("field", "fromDate"));
        }

        return transactionManager.executeInTransaction(connection -> {
            List<AcquisitionSummaryDto> summaries = acquisitionRepository.listSummaries(
                    connection, searchQuery, typeFilter, categoryId, assetTypeId, fromDate, toDate,
                    pendingRegistrationOnly);
            return new AcquisitionSummaryListResponse(summaries);
        });
    }

    public AcquisitionDetailDto getAcquisition(
            AuthenticatedPrincipal principal,
            long acquisitionId,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_READ,
                ResourceScope.global(),
                SeparationOfDutiesContext.none(),
                TARGET_ACQUISITION,
                String.valueOf(acquisitionId),
                requestId
        );
        validatePositiveId(acquisitionId, "acquisitionId");

        return transactionManager.executeInTransaction(connection -> {
            List<CorrectionNoteDto> notes = correctionNoteRepository.findByAcquisitionId(connection, acquisitionId)
                    .stream()
                    .map(CorrectionNoteRecord::toDto)
                    .toList();
            return loadDetail(connection, acquisitionId, notes);
        });
    }

    public AcquisitionDetailDto patchAcquisitionNotes(
            AuthenticatedPrincipal principal,
            long acquisitionId,
            PatchAcquisitionRequest request,
            String requestId
    ) {
        validatePositiveId(acquisitionId, "acquisitionId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                TARGET_ACQUISITION,
                String.valueOf(acquisitionId),
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Acquisition update payload is required.");
        }

        List<AcquisitionLineRecord> preLines = transactionManager.executeInTransaction(connection -> {
            acquisitionRepository.findById(connection, acquisitionId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition not found."));
            return acquisitionRepository.findLinesByAcquisitionId(connection, acquisitionId);
        });
        Set<Long> categoryIds = new LinkedHashSet<>();
        for (AcquisitionLineRecord line : preLines) {
            categoryIds.add(line.categoryId());
        }
        if (categoryIds.isEmpty()) {
            authorizationService.requireAuthorized(
                    principal,
                    Permission.ASSET_CATALOGUE_MANAGE,
                    ResourceScope.global(),
                    SeparationOfDutiesContext.none(),
                    TARGET_ACQUISITION,
                    String.valueOf(acquisitionId),
                    requestId
            );
        } else {
            for (Long categoryId : categoryIds) {
                authorizationService.requireAuthorized(
                        principal,
                        Permission.ASSET_CATALOGUE_MANAGE,
                        ResourceScope.forInventory(null, categoryId),
                        SeparationOfDutiesContext.none(),
                        TARGET_ACQUISITION,
                        String.valueOf(acquisitionId),
                        requestId
                );
            }
        }

        List<String> protectedFields = request.presentProtectedFields();
        if (!protectedFields.isEmpty()) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Direct PATCH of immutable acquisition fields is forbidden; use a Correction Adjustment workflow.",
                    Map.of("protectedFields", protectedFields)
            );
        }

        if (!request.isNotesPresent()) {
            return getAcquisition(principal, acquisitionId, requestId);
        }

        String normalizedNotes = AcquisitionNormalizer.normalizeOptionalHeaderNotes(request.notes());
        Set<Long> sortedDistinctTypeIds = new TreeSet<>();
        for (AcquisitionLineRecord line : preLines) {
            sortedDistinctTypeIds.add(line.assetTypeId());
        }
        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            // Canonical lock hierarchy: 1. asset_type (ASC) -> 2. acquisition -> 3. acquisition_line (ASC)
            for (Long typeId : sortedDistinctTypeIds) {
                assetTypeRepository.lockByIdForUpdate(connection, typeId);
            }
            AcquisitionRecord existing = acquisitionRepository.lockAcquisitionForUpdate(connection, acquisitionId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition not found."));
            List<AcquisitionLineRecord> lockedLines = acquisitionRepository.lockLinesByAcquisitionForUpdate(
                    connection, acquisitionId);
            if (!sameCategories(preLines, lockedLines)) {
                throw ApiException.conflict("Acquisition line categories changed concurrently; please retry.");
            }
            List<CorrectionNoteDto> notesList = correctionNoteRepository.findByAcquisitionId(connection, acquisitionId)
                    .stream()
                    .map(CorrectionNoteRecord::toDto)
                    .toList();
            if (Objects.equals(existing.notes(), normalizedNotes)) {
                return loadDetail(connection, acquisitionId, notesList);
            }
            acquisitionRepository.updateHeaderNotes(connection, acquisitionId, normalizedNotes, now);

            Map<String, Object> before = new LinkedHashMap<>();
            before.put("notes", existing.notes());
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("notes", normalizedNotes);
            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACQUISITION_NOTES_UPDATED")
                    .targetEntityType(TARGET_ACQUISITION)
                    .targetEntityId(String.valueOf(acquisitionId))
                    .beforeSummary(before)
                    .afterSummary(after)
                    .reason("Acquisition header notes updated")
                    .requestId(requestId)
                    .build());

            return loadDetail(connection, acquisitionId, notesList);
        });
    }

    public AcquisitionLineDto patchAcquisitionLineNotes(
            AuthenticatedPrincipal principal,
            long acquisitionId,
            long lineId,
            PatchAcquisitionLineRequest request,
            String requestId
    ) {
        validatePositiveId(acquisitionId, "acquisitionId");
        validatePositiveId(lineId, "lineId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                TARGET_ACQUISITION_LINE,
                String.valueOf(lineId),
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Acquisition line update payload is required.");
        }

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
                TARGET_ACQUISITION_LINE,
                String.valueOf(lineId),
                requestId
        );

        List<String> protectedFields = request.presentProtectedFields();
        if (!protectedFields.isEmpty()) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Direct PATCH of immutable acquisition line fields is forbidden; use a Correction Adjustment workflow.",
                    Map.of("protectedFields", protectedFields)
            );
        }

        String normalizedLineNotes = request.isLineNotesPresent()
                ? AcquisitionNormalizer.normalizeOptionalLineNotes(request.lineNotes(), "lineNotes")
                : null;
        Instant now = clock.instant();

        return transactionManager.executeInTransaction(connection -> {
            // Canonical lock hierarchy: 1. asset_type -> 2. acquisition -> 3. acquisition_line
            AssetTypeRecord lockedType = assetTypeRepository.lockByIdForUpdate(connection, preLine.assetTypeId())
                    .orElseThrow(() -> ApiException.notFound("Referenced asset type not found."));
            acquisitionRepository.lockAcquisitionForUpdate(connection, acquisitionId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition not found."));
            AcquisitionLineRecord lockedLine = acquisitionRepository.lockLineForUpdate(connection, lineId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition line not found."));
            if (lockedLine.acquisitionId() != acquisitionId) {
                throw ApiException.notFound("Acquisition line does not belong to the specified acquisition.");
            }
            if (lockedLine.assetTypeId() != preLine.assetTypeId()
                    || lockedType.categoryId() != preLine.categoryId()) {
                throw ApiException.conflict("Acquisition line category changed concurrently; please retry.");
            }

            if (request.isLineNotesPresent() && !Objects.equals(lockedLine.lineNotes(), normalizedLineNotes)) {
                acquisitionRepository.updateLineNotes(connection, lineId, normalizedLineNotes, now);

                Map<String, Object> before = new LinkedHashMap<>();
                before.put("acquisitionLineId", lineId);
                before.put("lineNotes", lockedLine.lineNotes());
                Map<String, Object> after = new LinkedHashMap<>();
                after.put("acquisitionLineId", lineId);
                after.put("lineNotes", normalizedLineNotes);
                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(now)
                        .actorType("USER")
                        .actingUserId(principal.userId())
                        .institutionalPersonId(principal.institutionalPersonId())
                        .category(AuditCategory.BUSINESS)
                        .actionType("ACQUISITION_NOTES_UPDATED")
                        .targetEntityType(TARGET_ACQUISITION)
                        .targetEntityId(String.valueOf(acquisitionId))
                        .beforeSummary(before)
                        .afterSummary(after)
                        .reason("Acquisition line notes updated")
                        .requestId(requestId)
                        .build());
            }

            AcquisitionLineRecord refreshed = acquisitionRepository.findLineById(connection, lineId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition line not found."));
            List<AcquisitionDeliveryDto> deliveries = acquisitionRepository
                    .findDeliveriesByLineIds(connection, List.of(lineId))
                    .getOrDefault(lineId, List.of())
                    .stream()
                    .map(AcquisitionDeliveryRecord::toDto)
                    .toList();
            return refreshed.toDto(deliveries);
        });
    }

    public AcquisitionDetailDto createAcquisition(
            AuthenticatedPrincipal principal,
            CreateAcquisitionRequest request,
            String requestId
    ) {
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                TARGET_ACQUISITION,
                "NEW",
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Acquisition creation payload is required.");
        }
        if (request.acquisitionType() == null) {
            throw ApiException.validation("acquisitionType is required.", Map.of("field", "acquisitionType"));
        }
        LocalDate institutionalToday = LocalDate.now(clock.withZone(institutionalTimezone));
        LocalDate acquisitionDate = AcquisitionNormalizer.validateBusinessDate(
                request.acquisitionDate(), institutionalToday, "acquisitionDate");
        String manualCode = AcquisitionNormalizer.normalizeOptionalManualCode(request.acquisitionCode());
        String sourceDetails = AcquisitionNormalizer.normalizeRequiredSourceDetails(request.sourceDetails());
        String notes = AcquisitionNormalizer.normalizeOptionalHeaderNotes(request.notes());

        List<CreateAcquisitionLineRequest> rawLines = request.lines();
        if (rawLines == null || rawLines.isEmpty()) {
            throw ApiException.validation("At least one acquisition line is required.", Map.of("field", "lines"));
        }

        List<ValidatedLine> validatedLines = new ArrayList<>(rawLines.size());
        Set<Long> sortedDistinctAssetTypeIds = new TreeSet<>();
        for (int i = 0; i < rawLines.size(); i++) {
            CreateAcquisitionLineRequest rawLine = rawLines.get(i);
            if (rawLine == null) {
                throw ApiException.validation("Acquisition line must not be null.", Map.of("lineIndex", i));
            }
            if (rawLine.assetTypeId() == null || rawLine.assetTypeId() <= 0) {
                throw ApiException.validation(
                        "assetTypeId must be a positive identifier.",
                        Map.of("field", "lines[" + i + "].assetTypeId")
                );
            }
            BigDecimal unitCost = AcquisitionNormalizer.normalizeUnitCost(
                    rawLine.unitCost(), "lines[" + i + "].unitCost");
            String currency = AcquisitionNormalizer.normalizeCurrency(
                    rawLine.currency(), "lines[" + i + "].currency");
            Integer expectedQty = rawLine.expectedQuantity();
            if (expectedQty != null && expectedQty < 1) {
                throw ApiException.validation(
                        "expectedQuantity must be >= 1 when provided.",
                        Map.of("field", "lines[" + i + "].expectedQuantity")
                );
            }
            int initialReceived = rawLine.initialReceivedQuantity() != null ? rawLine.initialReceivedQuantity() : 0;
            if (initialReceived < 0) {
                throw ApiException.validation(
                        "initialReceivedQuantity must not be negative.",
                        Map.of("field", "lines[" + i + "].initialReceivedQuantity")
                );
            }
            LocalDate initialDeliveryDate = null;
            String initialDeliveryRef = null;
            String initialDeliveryNotes = null;
            if (initialReceived > 0) {
                LocalDate rawDelivDate = rawLine.initialDeliveryDate() != null
                        ? rawLine.initialDeliveryDate()
                        : acquisitionDate;
                initialDeliveryDate = AcquisitionNormalizer.validateBusinessDate(
                        rawDelivDate, institutionalToday, "lines[" + i + "].initialDeliveryDate");
                initialDeliveryRef = AcquisitionNormalizer.normalizeOptionalDeliveryReference(
                        rawLine.initialDeliveryReference());
                initialDeliveryNotes = AcquisitionNormalizer.normalizeOptionalLineNotes(
                        rawLine.initialDeliveryNotes(), "lines[" + i + "].initialDeliveryNotes");
            }
            Long provLineId = rawLine.originatingProvisionRequestLineId();
            if (provLineId != null && provLineId <= 0) {
                throw ApiException.validation(
                        "originatingProvisionRequestLineId must be positive when provided.",
                        Map.of("field", "lines[" + i + "].originatingProvisionRequestLineId")
                );
            }
            String lineNotes = AcquisitionNormalizer.normalizeOptionalLineNotes(
                    rawLine.lineNotes(), "lines[" + i + "].lineNotes");

            sortedDistinctAssetTypeIds.add(rawLine.assetTypeId());
            validatedLines.add(new ValidatedLine(
                    i + 1,
                    rawLine.assetTypeId(),
                    unitCost,
                    currency,
                    expectedQty,
                    initialReceived,
                    initialDeliveryDate,
                    initialDeliveryRef,
                    initialDeliveryNotes,
                    provLineId,
                    lineNotes
            ));
        }

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            // Global lock hierarchy: 1. asset_type (sorted IDs ASC) -> 2. acquisition_code_sequence
            Map<Long, AssetTypeRecord> lockedTypes = new LinkedHashMap<>();
            Set<Long> distinctCategoryIds = new LinkedHashSet<>();
            for (Long typeId : sortedDistinctAssetTypeIds) {
                AssetTypeRecord type = assetTypeRepository.lockByIdForUpdate(connection, typeId)
                        .orElseThrow(() -> ApiException.notFound("Referenced asset type not found: " + typeId));
                lockedTypes.put(typeId, type);
                distinctCategoryIds.add(type.categoryId());
            }

            // Verify ASSET_CATALOGUE_MANAGE across every line category
            for (Long categoryId : distinctCategoryIds) {
                authorizationService.requireAuthorized(
                        principal,
                        Permission.ASSET_CATALOGUE_MANAGE,
                        ResourceScope.forInventory(null, categoryId),
                        SeparationOfDutiesContext.none(),
                        TARGET_ACQUISITION,
                        "NEW",
                        requestId
                );
            }

            for (AssetTypeRecord type : lockedTypes.values()) {
                if (type.status() == OrganizationStatus.ARCHIVED) {
                    throw ApiException.conflict(
                            "Archived asset type '" + type.name() + "' cannot be referenced by new acquisition lines.");
                }
            }

            String effectiveCode = manualCode != null
                    ? manualCode
                    : acquisitionRepository.nextAcquisitionCode(connection, institutionalToday.getYear());

            AcquisitionRecord header = acquisitionRepository.insertAcquisition(
                    connection,
                    effectiveCode,
                    effectiveCode,
                    request.acquisitionType(),
                    acquisitionDate,
                    sourceDetails,
                    notes,
                    principal.userId(),
                    now
            );

            // Narrow insertion/FK exception (docs/database-lock-order.md §3.1):
            // Validate optional M06 provision request lines strictly AFTER Level 5/6 new header insert
            // and BEFORE Level 7 acquisition_line insert (which checks fk_acq_line_prov_req_line).
            for (ValidatedLine line : validatedLines) {
                if (line.originatingProvisionRequestLineId() != null) {
                    provisionRequestLineDirectory.validateApprovedLine(
                            connection, line.originatingProvisionRequestLineId(), line.assetTypeId());
                }
            }

            int totalInitialReceived = 0;
            for (ValidatedLine line : validatedLines) {
                AcquisitionLineRecord createdLine = acquisitionRepository.insertLine(
                        connection,
                        header.acquisitionId(),
                        line.lineNumber(),
                        line.assetTypeId(),
                        line.unitCost(),
                        line.currency(),
                        line.expectedQuantity(),
                        line.initialReceivedQuantity(),
                        line.originatingProvisionRequestLineId(),
                        line.lineNotes(),
                        now
                );
                if (line.initialReceivedQuantity() > 0) {
                    totalInitialReceived += line.initialReceivedQuantity();
                    acquisitionRepository.insertDelivery(
                            connection,
                            createdLine.acquisitionLineId(),
                            1,
                            line.initialDeliveryDate(),
                            line.initialReceivedQuantity(),
                            line.initialDeliveryReference(),
                            line.initialDeliveryNotes(),
                            principal.userId(),
                            now
                    );
                }
            }

            Map<String, Object> after = new LinkedHashMap<>();
            after.put("acquisitionId", header.acquisitionId());
            after.put("acquisitionCode", header.acquisitionCode());
            after.put("acquisitionType", header.acquisitionType().name());
            after.put("originalAcquisitionDate", header.originalAcquisitionDate().toString());
            after.put("lineCount", validatedLines.size());
            after.put("totalInitialReceivedQuantity", totalInitialReceived);

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACQUISITION_CREATED")
                    .targetEntityType(TARGET_ACQUISITION)
                    .targetEntityId(String.valueOf(header.acquisitionId()))
                    .afterSummary(after)
                    .reason("Acquisition created")
                    .requestId(requestId)
                    .build());

            return loadDetail(connection, header.acquisitionId(), List.of());
        });
    }

    public AcquisitionLineDto recordDelivery(
            AuthenticatedPrincipal principal,
            long acquisitionId,
            long lineId,
            RecordDeliveryRequest request,
            String requestId
    ) {
        validatePositiveId(acquisitionId, "acquisitionId");
        validatePositiveId(lineId, "lineId");
        authorizationService.requireAuthorized(
                principal,
                Permission.ASSET_CATALOGUE_MANAGE,
                ResourceScope.forCollectionQuery(),
                SeparationOfDutiesContext.none(),
                TARGET_ACQUISITION_LINE,
                String.valueOf(lineId),
                requestId
        );
        if (request == null) {
            throw ApiException.malformedJson("Delivery payload is required.");
        }
        if (request.quantityReceived() < 1) {
            throw ApiException.validation("quantityReceived must be >= 1.", Map.of("field", "quantityReceived"));
        }
        LocalDate institutionalToday = LocalDate.now(clock.withZone(institutionalTimezone));
        LocalDate deliveryDate = AcquisitionNormalizer.validateBusinessDate(
                request.deliveryDate(), institutionalToday, "deliveryDate");
        String deliveryReference = AcquisitionNormalizer.normalizeOptionalDeliveryReference(request.deliveryReference());
        String notes = AcquisitionNormalizer.normalizeOptionalLineNotes(request.notes(), "notes");

        AcquisitionLineRecord preRead = transactionManager.executeInTransaction(connection -> {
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
                ResourceScope.forInventory(null, preRead.categoryId()),
                SeparationOfDutiesContext.none(),
                TARGET_ACQUISITION_LINE,
                String.valueOf(lineId),
                requestId
        );

        Instant now = clock.instant();
        return transactionManager.executeInTransaction(connection -> {
            // Level 2: pre-lock acting user_account FOR SHARE before L4/L6/L7 so the implicit FK check
            // fk_acq_delivery_user on INSERT INTO acquisition_delivery never acquires L2 out of order.
            lockUserForShare(connection, principal.userId());
            // Canonical lock hierarchy: L4 asset_type -> L6 acquisition -> L7 acquisition_line
            AssetTypeRecord lockedType = assetTypeRepository.lockByIdForUpdate(connection, preRead.assetTypeId())
                    .orElseThrow(() -> ApiException.notFound("Referenced asset type not found."));
            acquisitionRepository.lockAcquisitionForUpdate(connection, acquisitionId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition not found."));
            AcquisitionLineRecord lockedLine = acquisitionRepository.lockLineForUpdate(connection, lineId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition line not found."));
            if (lockedLine.acquisitionId() != acquisitionId) {
                throw ApiException.notFound("Acquisition line does not belong to the specified acquisition.");
            }
            if (lockedLine.assetTypeId() != preRead.assetTypeId()
                    || lockedType.categoryId() != preRead.categoryId()) {
                throw ApiException.conflict("Acquisition line category changed concurrently; please retry.");
            }

            int beforeReceived = lockedLine.cumulativeReceivedQuantity();
            int newReceived;
            try {
                newReceived = Math.addExact(beforeReceived, request.quantityReceived());
            } catch (ArithmeticException ex) {
                throw ApiException.validation("Cumulative received quantity exceeds supported range.",
                        Map.of("field", "quantityReceived"));
            }

            int nextSequence = acquisitionRepository.nextDeliverySequence(connection, lineId);
            AcquisitionDeliveryRecord createdDelivery = acquisitionRepository.insertDelivery(
                    connection,
                    lineId,
                    nextSequence,
                    deliveryDate,
                    request.quantityReceived(),
                    deliveryReference,
                    notes,
                    principal.userId(),
                    now
            );
            acquisitionRepository.updateReceivedQuantity(connection, lineId, newReceived, now);

            Map<String, Object> before = new LinkedHashMap<>();
            before.put("cumulativeReceivedQuantity", beforeReceived);
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("deliveryId", createdDelivery.deliveryId());
            after.put("deliverySequence", createdDelivery.deliverySequence());
            after.put("quantityReceived", request.quantityReceived());
            after.put("newCumulativeReceivedQuantity", newReceived);
            after.put("deliveryDate", deliveryDate.toString());

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(principal.userId())
                    .institutionalPersonId(principal.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACQUISITION_DELIVERY_RECORDED")
                    .targetEntityType(TARGET_ACQUISITION_LINE)
                    .targetEntityId(String.valueOf(lineId))
                    .beforeSummary(before)
                    .afterSummary(after)
                    .reason(notes != null ? notes : "Physical delivery recorded")
                    .requestId(requestId)
                    .build());

            AcquisitionLineRecord updatedLine = acquisitionRepository.findLineById(connection, lineId)
                    .orElseThrow(() -> ApiException.notFound("Acquisition line not found."));
            List<AcquisitionDeliveryDto> deliveries = acquisitionRepository
                    .findDeliveriesByLineIds(connection, List.of(lineId))
                    .getOrDefault(lineId, List.of())
                    .stream()
                    .map(AcquisitionDeliveryRecord::toDto)
                    .toList();
            return updatedLine.toDto(deliveries);
        });
    }

    public AcquisitionDetailDto loadDetail(
            java.sql.Connection connection,
            long acquisitionId,
            List<CorrectionNoteDto> correctionNotes
    ) {
        AcquisitionRecord header = acquisitionRepository.findById(connection, acquisitionId)
                .orElseThrow(() -> ApiException.notFound("Acquisition not found."));
        List<AcquisitionLineRecord> lines = acquisitionRepository.findLinesByAcquisitionId(connection, acquisitionId);
        List<Long> lineIds = lines.stream().map(AcquisitionLineRecord::acquisitionLineId).toList();
        Map<Long, List<AcquisitionDeliveryRecord>> deliveriesByLine = acquisitionRepository
                .findDeliveriesByLineIds(connection, lineIds);

        List<AcquisitionLineDto> lineDtos = lines.stream()
                .map(line -> line.toDto(
                        deliveriesByLine.getOrDefault(line.acquisitionLineId(), List.of()).stream()
                                .map(AcquisitionDeliveryRecord::toDto)
                                .toList()
                ))
                .toList();

        return new AcquisitionDetailDto(
                header.acquisitionId(),
                header.acquisitionCode(),
                header.acquisitionType(),
                header.originalAcquisitionDate(),
                header.effectiveAcquisitionDate(),
                header.sourceDetails(),
                header.notes(),
                header.createdByUserId(),
                header.createdByDisplayName(),
                header.createdAtUtc(),
                header.updatedAtUtc(),
                lineDtos,
                correctionNotes
        );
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

    private static void lockUserForShare(Connection connection, long userId) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT user_id FROM user_account WHERE user_id = ? FOR SHARE")) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw ApiException.notFound("Acting user account not found.");
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to lock acting user account.", ex);
        }
    }

    private static void validatePositiveId(long id, String fieldName) {
        if (id <= 0) {
            throw ApiException.validation("Identifier must be positive.", Map.of("field", fieldName));
        }
    }

    private record ValidatedLine(
            int lineNumber,
            long assetTypeId,
            BigDecimal unitCost,
            String currency,
            Integer expectedQuantity,
            int initialReceivedQuantity,
            LocalDate initialDeliveryDate,
            String initialDeliveryReference,
            String initialDeliveryNotes,
            Long originatingProvisionRequestLineId,
            String lineNotes
    ) {
    }
}
