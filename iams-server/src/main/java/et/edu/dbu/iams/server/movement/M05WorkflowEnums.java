package et.edu.dbu.iams.server.movement;

/**
 * Server-internal V8 enums aligned strictly with M05 database CHECK constraints.
 * Public HTTP API enums/DTOs are deferred to Slice 3.
 */
public final class M05WorkflowEnums {

    private M05WorkflowEnums() {
    }

    public enum BulkBatchKind {
        INDIVIDUAL_ASSETS,
        QUANTITY_STOCK
    }

    public enum TransferMode {
        PERMANENT,
        TEMPORARY
    }

    public enum TransferStatus {
        REQUESTED(true),
        APPROVED(true),
        DISPATCHED(true),
        ACTIVE(true),
        RETURNED(true),
        COMPLETED(false),
        REJECTED(false),
        CANCELLED(false);

        private final boolean open;

        TransferStatus(boolean open) {
            this.open = open;
        }

        public boolean isOpen() {
            return open;
        }
    }

    public enum TransferApprovalPhase {
        INITIAL_TRANSFER,
        PERMANENT_CONVERSION
    }

    public enum TransferApprovalParty {
        SENDING_DEPARTMENT,
        RECEIVING_DEPARTMENT,
        ASSET_MANAGER
    }

    public enum ApprovalDecision {
        APPROVE,
        REJECT
    }

    public enum ConversionStatus {
        NONE,
        PENDING,
        APPROVED,
        REJECTED
    }

    public enum InventoryMovementEventType {
        CENTRAL_POOL_ALLOCATION,
        BULK_ALLOCATION,
        LOCATION_MOVE,
        CUSTODIAN_ASSIGNED,
        CUSTODIAN_CHANGED,
        CUSTODIAN_REMOVED,
        TRANSFER_DISPATCHED,
        TRANSFER_ACCEPTED,
        TRANSFER_RETURN_RECEIVED,
        TRANSFER_RETURN_CLOSED,
        TRANSFER_CONVERTED_PERMANENT
    }
}
