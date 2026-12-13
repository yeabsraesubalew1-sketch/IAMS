package et.edu.dbu.iams.server.acquisition;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriteException;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.catalogue.AssetTypeRecord;
import et.edu.dbu.iams.server.catalogue.AssetTypeRepository;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.AcquisitionLineProvenance;
import et.edu.dbu.iams.server.integration.AcquisitionRegistrationConsumptionResult;
import et.edu.dbu.iams.server.integration.AcquisitionRegistrationGateway;
import et.edu.dbu.iams.server.integration.PendingRegistrationAudit;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Trusted server-internal M03 split-phase provenance gateway called by M04 inside M04's active
 * {@code TransactionManager} transaction. Strictly follows the canonical Global Lock Hierarchy:
 * Phase 1 locks {@code asset_type -> acquisition -> acquisition_line} and updates M03 state;
 * M04 completes its location/inventory/ledger writes; Phase 2 ({@link #appendRegistrationAudits})
 * appends M03's audit events once on the exact same {@link Connection}.
 */
public class JdbcAcquisitionRegistrationGateway implements AcquisitionRegistrationGateway {

    private final AssetTypeRepository assetTypeRepository;
    private final AcquisitionRepository acquisitionRepository;
    private final AuditWriter auditWriter;
    private final Clock clock;

    public JdbcAcquisitionRegistrationGateway(
            AssetTypeRepository assetTypeRepository,
            AcquisitionRepository acquisitionRepository,
            AuditWriter auditWriter,
            Clock clock
    ) {
        this.assetTypeRepository = Objects.requireNonNull(assetTypeRepository, "assetTypeRepository must not be null");
        this.acquisitionRepository = Objects.requireNonNull(acquisitionRepository, "acquisitionRepository must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public AcquisitionRegistrationConsumptionResult lockAndConsumeRegistrableQuantity(
            Connection connection,
            long acquisitionLineId,
            InventoryMode expectedInventoryMode,
            int quantityDelta,
            AuthenticatedPrincipal actor,
            String requestId
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(expectedInventoryMode, "expectedInventoryMode must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        if (acquisitionLineId <= 0) {
            throw ApiException.validation("acquisitionLineId must be positive.", Map.of("field", "acquisitionLineId"));
        }
        if (quantityDelta <= 0) {
            throw ApiException.validation("quantityDelta must be positive.", Map.of("field", "quantityDelta"));
        }

        // Pre-read keys without locking so we acquire locks strictly top-down:
        // 1. asset_type -> 2. acquisition -> 3. acquisition_line
        AcquisitionLineRecord preRead = acquisitionRepository.findLineById(connection, acquisitionLineId)
                .orElseThrow(() -> ApiException.notFound("Acquisition line not found."));

        AssetTypeRecord lockedType = assetTypeRepository.lockByIdForUpdate(connection, preRead.assetTypeId())
                .orElseThrow(() -> ApiException.notFound("Referenced asset type not found."));
        AcquisitionRecord lockedAcquisition = acquisitionRepository.lockAcquisitionForUpdate(
                        connection, preRead.acquisitionId())
                .orElseThrow(() -> ApiException.notFound("Parent acquisition not found."));
        AcquisitionLineRecord lockedLine = acquisitionRepository.lockLineForUpdate(connection, acquisitionLineId)
                .orElseThrow(() -> ApiException.notFound("Acquisition line not found."));

        if (lockedLine.assetTypeId() != lockedType.assetTypeId()
                || lockedLine.acquisitionId() != lockedAcquisition.acquisitionId()) {
            throw ApiException.conflict("Acquisition line provenance changed concurrently; please retry.");
        }

        if (lockedType.inventoryMode() != expectedInventoryMode) {
            throw ApiException.conflict(
                    "Asset type inventory mode (" + lockedType.inventoryMode()
                            + ") does not match expected mode (" + expectedInventoryMode + ").");
        }

        int beforeRegistered = lockedLine.cumulativeRegisteredQuantity();
        int received = lockedLine.cumulativeReceivedQuantity();
        long requestedTotal = (long) beforeRegistered + (long) quantityDelta;
        if (requestedTotal > received) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Registration exceeds cumulative received quantity for this acquisition line.",
                    Map.of(
                            "acquisitionLineId", acquisitionLineId,
                            "cumulativeReceivedQuantity", received,
                            "cumulativeRegisteredQuantity", beforeRegistered,
                            "requestedDelta", quantityDelta,
                            "remainingRegistrableQuantity", Math.max(0, received - beforeRegistered)
                    )
            );
        }

        int newRegistered = (int) requestedTotal;
        Instant now = clock.instant();

        acquisitionRepository.updateRegisteredQuantity(connection, acquisitionLineId, newRegistered, now);
        boolean lockedJustNow = assetTypeRepository.lockInventoryModeIfUnlocked(
                connection, lockedType.assetTypeId(), now);

        List<PendingRegistrationAudit> pendingAudits = new ArrayList<>(2);
        if (lockedJustNow) {
            Map<String, Object> lockBefore = new LinkedHashMap<>();
            lockBefore.put("inventoryModeLocked", false);
            lockBefore.put("inventoryMode", lockedType.inventoryMode().name());
            Map<String, Object> lockAfter = new LinkedHashMap<>();
            lockAfter.put("inventoryModeLocked", true);
            lockAfter.put("inventoryMode", lockedType.inventoryMode().name());
            lockAfter.put("acquisitionLineId", acquisitionLineId);

            pendingAudits.add(new PendingRegistrationAudit(
                    now,
                    "ASSET_TYPE_MODE_LOCKED",
                    "ASSET_TYPE",
                    String.valueOf(lockedType.assetTypeId()),
                    lockBefore,
                    lockAfter,
                    "Inventory mode permanently locked upon first M04 registration"
            ));
        }

        Map<String, Object> regBefore = new LinkedHashMap<>();
        regBefore.put("cumulativeRegisteredQuantity", beforeRegistered);
        regBefore.put("cumulativeReceivedQuantity", received);
        Map<String, Object> regAfter = new LinkedHashMap<>();
        regAfter.put("quantityDelta", quantityDelta);
        regAfter.put("cumulativeRegisteredQuantity", newRegistered);
        regAfter.put("cumulativeReceivedQuantity", received);
        regAfter.put("expectedInventoryMode", expectedInventoryMode.name());

        pendingAudits.add(new PendingRegistrationAudit(
                now,
                "ACQUISITION_REGISTRATION_CONSUMED",
                "ACQUISITION_LINE",
                String.valueOf(acquisitionLineId),
                regBefore,
                regAfter,
                "M04 inventory registration consumed acquisition line capacity"
        ));

        AcquisitionLineProvenance provenance = new AcquisitionLineProvenance(
                lockedAcquisition.acquisitionId(),
                lockedAcquisition.acquisitionCode(),
                lockedLine.acquisitionLineId(),
                lockedLine.lineNumber(),
                lockedType.assetTypeId(),
                lockedType.categoryId(),
                lockedType.inventoryMode(),
                lockedType.borrowEligible(),
                lockedType.mandatoryCustodian(),
                lockedLine.effectiveUnitCost(),
                lockedLine.effectiveCurrency(),
                received,
                newRegistered,
                received - newRegistered
        );

        return new AcquisitionRegistrationConsumptionResult(
                provenance,
                quantityDelta,
                pendingAudits,
                connection,
                actor,
                requestId
        );
    }

    @Override
    public void appendRegistrationAudits(
            Connection connection,
            AcquisitionRegistrationConsumptionResult consumptionResult,
            AuthenticatedPrincipal actor,
            String requestId
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(consumptionResult, "consumptionResult must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }

        consumptionResult.consumeAppendToken(connection, actor, requestId);

        try {
            for (PendingRegistrationAudit descriptor : consumptionResult.pendingAudits()) {
                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(descriptor.occurredAt())
                        .actorType("USER")
                        .actingUserId(actor.userId())
                        .institutionalPersonId(actor.institutionalPersonId())
                        .category(AuditCategory.BUSINESS)
                        .actionType(descriptor.actionType())
                        .targetEntityType(descriptor.targetEntityType())
                        .targetEntityId(descriptor.targetEntityId())
                        .beforeSummary(descriptor.beforeSummary())
                        .afterSummary(descriptor.afterSummary())
                        .reason(descriptor.reason())
                        .requestId(requestId)
                        .build());
            }
        } catch (AuditWriteException ex) {
            throw new DatabaseException("Failed to persist M03 registration audit event.", ex);
        }
    }
}
