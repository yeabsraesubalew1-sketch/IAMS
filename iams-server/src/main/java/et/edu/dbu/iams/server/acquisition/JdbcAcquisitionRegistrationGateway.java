package et.edu.dbu.iams.server.acquisition;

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
import et.edu.dbu.iams.server.integration.AcquisitionRegistrationGateway;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Trusted server-internal M03 provenance gateway called by M04 inside M04's active
 * {@code TransactionManager} transaction. Strictly follows the Global Lock Hierarchy:
 * {@code 1. asset_type -> 2. acquisition -> 3. acquisition_line -> [M04] -> audit_log}.
 * M04 exclusively owns M04 authorization and asset-tag uniqueness.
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
    public AcquisitionLineProvenance lockAndConsumeRegistrableQuantity(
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
                    et.edu.dbu.iams.contracts.ApiErrorCodes.CONFLICT,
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
        try {
            if (lockedJustNow) {
                Map<String, Object> lockBefore = new LinkedHashMap<>();
                lockBefore.put("inventoryModeLocked", false);
                lockBefore.put("inventoryMode", lockedType.inventoryMode().name());
                Map<String, Object> lockAfter = new LinkedHashMap<>();
                lockAfter.put("inventoryModeLocked", true);
                lockAfter.put("inventoryMode", lockedType.inventoryMode().name());
                lockAfter.put("acquisitionLineId", acquisitionLineId);

                auditWriter.append(connection, AuditEvent.builder()
                        .occurredAt(now)
                        .actorType("USER")
                        .actingUserId(actor.userId())
                        .institutionalPersonId(actor.institutionalPersonId())
                        .category(AuditCategory.BUSINESS)
                        .actionType("ASSET_TYPE_MODE_LOCKED")
                        .targetEntityType("ASSET_TYPE")
                        .targetEntityId(String.valueOf(lockedType.assetTypeId()))
                        .beforeSummary(lockBefore)
                        .afterSummary(lockAfter)
                        .reason("Inventory mode permanently locked upon first M04 registration")
                        .requestId(requestId)
                        .build());
            }

            Map<String, Object> regBefore = new LinkedHashMap<>();
            regBefore.put("cumulativeRegisteredQuantity", beforeRegistered);
            regBefore.put("cumulativeReceivedQuantity", received);
            Map<String, Object> regAfter = new LinkedHashMap<>();
            regAfter.put("quantityDelta", quantityDelta);
            regAfter.put("cumulativeRegisteredQuantity", newRegistered);
            regAfter.put("cumulativeReceivedQuantity", received);
            regAfter.put("expectedInventoryMode", expectedInventoryMode.name());

            auditWriter.append(connection, AuditEvent.builder()
                    .occurredAt(now)
                    .actorType("USER")
                    .actingUserId(actor.userId())
                    .institutionalPersonId(actor.institutionalPersonId())
                    .category(AuditCategory.BUSINESS)
                    .actionType("ACQUISITION_REGISTRATION_CONSUMED")
                    .targetEntityType("ACQUISITION_LINE")
                    .targetEntityId(String.valueOf(acquisitionLineId))
                    .beforeSummary(regBefore)
                    .afterSummary(regAfter)
                    .reason("M04 inventory registration consumed acquisition line capacity")
                    .requestId(requestId)
                    .build());
        } catch (AuditWriteException ex) {
            throw new DatabaseException("Failed to persist M03 registration audit event.", ex);
        }

        return new AcquisitionLineProvenance(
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
    }
}
