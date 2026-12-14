package et.edu.dbu.iams.contracts;

/**
 * Append-only quantity stock ledger movement types (SRS FR-ALL-04).
 */
public enum StockMovementType {
    RECEIPT,
    ALLOCATION,
    RESERVATION,
    TRANSFER,
    RETURN,
    DISPOSAL,
    ADJUSTMENT
}
