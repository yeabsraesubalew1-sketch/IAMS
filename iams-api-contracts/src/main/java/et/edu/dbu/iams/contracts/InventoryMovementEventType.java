package et.edu.dbu.iams.contracts;

/**
 * Append-only individual asset movement and custody timeline event types (V8).
 */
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
