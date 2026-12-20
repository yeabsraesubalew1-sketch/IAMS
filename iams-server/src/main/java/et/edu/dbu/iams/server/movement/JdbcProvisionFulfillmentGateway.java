package et.edu.dbu.iams.server.movement;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.BulkAllocationBatchSummaryDto;
import et.edu.dbu.iams.contracts.BulkBatchKind;
import et.edu.dbu.iams.server.db.DatabaseException;
import et.edu.dbu.iams.server.integration.ProvisionFulfillmentGateway;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * M05 concrete split-phase fulfillment gateway consumed by M06.
 * Writes {@code bulk_allocation_batch*} at Level 14 and {@code movement_and_custody_history} at Level 19.
 */
public final class JdbcProvisionFulfillmentGateway implements ProvisionFulfillmentGateway {

    private final M05CodeSequenceRepository codeSequenceRepository;
    private final BulkAllocationRepository bulkAllocationRepository;
    private final MovementHistoryRepository movementHistoryRepository;
    private final ZoneId institutionalTimezone;

    public JdbcProvisionFulfillmentGateway(
            M05CodeSequenceRepository codeSequenceRepository,
            BulkAllocationRepository bulkAllocationRepository,
            MovementHistoryRepository movementHistoryRepository,
            ZoneId institutionalTimezone
    ) {
        this.codeSequenceRepository = Objects.requireNonNull(codeSequenceRepository);
        this.bulkAllocationRepository = Objects.requireNonNull(bulkAllocationRepository);
        this.movementHistoryRepository = Objects.requireNonNull(movementHistoryRepository);
        this.institutionalTimezone = Objects.requireNonNull(institutionalTimezone);
    }

    @Override
    public PreparedFulfillmentBatch createFulfillmentBatchHeader(
            Connection connection,
            FulfillmentBatchHeaderCommand command
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(command, "command must not be null");
        int year = command.occurredAtUtc().atZone(institutionalTimezone).getYear();
        String batchCode = (command.optionalManualBatchCode() != null && !command.optionalManualBatchCode().isBlank())
                ? command.optionalManualBatchCode().trim().toUpperCase()
                : codeSequenceRepository.nextBatchCode(connection, year);

        M05WorkflowEnums.BulkBatchKind internalKind = command.batchKind() == BulkBatchKind.INDIVIDUAL_ASSETS
                ? M05WorkflowEnums.BulkBatchKind.INDIVIDUAL_ASSETS
                : M05WorkflowEnums.BulkBatchKind.QUANTITY_STOCK;
        int itemCount = command.batchKind() == BulkBatchKind.INDIVIDUAL_ASSETS
                ? command.individualAssets().size()
                : 1;

        BulkAllocationRecord batch = bulkAllocationRepository.insertBatch(
                connection,
                batchCode,
                internalKind,
                command.targetDepartmentId(),
                command.targetLocationId(),
                command.targetCustodianUserId(),
                itemCount,
                command.totalQuantity(),
                command.reason(),
                command.actor().userId(),
                command.actor().institutionalPersonId(),
                command.requestId(),
                command.occurredAtUtc()
        );

        if (command.batchKind() == BulkBatchKind.INDIVIDUAL_ASSETS) {
            List<BulkAllocationRepository.NewBatchItem> items = new ArrayList<>(command.individualAssets().size());
            for (int i = 0; i < command.individualAssets().size(); i++) {
                IndividualAssetRecord asset = command.individualAssets().get(i);
                items.add(new BulkAllocationRepository.NewBatchItem(
                        i,
                        asset.assetId(),
                        asset.locationId(),
                        command.targetLocationId(),
                        command.targetCustodianUserId()
                ));
            }
            bulkAllocationRepository.insertItems(connection, batch.batchId(), items);
        }

        BulkAllocationBatchSummaryDto summary = new BulkAllocationBatchSummaryDto(
                batch.batchId(),
                batch.batchCode(),
                command.batchKind(),
                batch.targetDepartmentId(),
                null,
                batch.targetLocationId(),
                null,
                batch.targetCustodianUserId(),
                null,
                batch.itemCount(),
                batch.totalQuantity(),
                batch.status(),
                batch.reason(),
                batch.actedByUserId(),
                batch.actedByPersonId(),
                batch.requestId(),
                batch.createdAtUtc()
        );

        return new PreparedFulfillmentBatch(
                connection,
                summary,
                command.targetDepartmentId(),
                command.targetLocationId(),
                command.targetCustodianUserId(),
                command.actor(),
                command.occurredAtUtc(),
                command.individualAssets()
        );
    }

    @Override
    public void appendFulfillmentHistory(
            Connection connection,
            PreparedFulfillmentBatch prepared,
            String reason,
            String requestId
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(prepared, "prepared must not be null");
        try {
            prepared.validateAndConsumeFor(connection);
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to verify transaction state for fulfillment history.", ex);
        }

        List<IndividualAssetRecord> beforeAssets = prepared.beforeAssets();
        if (beforeAssets.isEmpty()) {
            return;
        }
        M05WorkflowEnums.InventoryMovementEventType eventType = beforeAssets.size() == 1
                ? M05WorkflowEnums.InventoryMovementEventType.CENTRAL_POOL_ALLOCATION
                : M05WorkflowEnums.InventoryMovementEventType.BULK_ALLOCATION;

        for (IndividualAssetRecord before : beforeAssets) {
            movementHistoryRepository.insert(
                    connection,
                    eventType,
                    before.assetId(),
                    prepared.batchSummary().batchId(),
                    null,
                    before.responsibleDepartmentId(),
                    prepared.targetDepartmentId(),
                    before.locationId(),
                    prepared.targetLocationId(),
                    before.individualCustodianUserId(),
                    prepared.targetCustodianUserId(),
                    before.allocationState(),
                    AllocationState.ALLOCATED,
                    before.condition(),
                    reason,
                    prepared.actor().userId(),
                    prepared.actor().institutionalPersonId(),
                    requestId,
                    prepared.occurredAtUtc()
            );
        }
    }
}
