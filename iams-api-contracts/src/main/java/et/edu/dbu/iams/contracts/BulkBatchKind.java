package et.edu.dbu.iams.contracts;

/**
 * Strictly separated Central Pool bulk allocation batch kinds (OD-M05-13).
 * Individual-asset and quantity-stock batches must never be mixed.
 */
public enum BulkBatchKind {
    INDIVIDUAL_ASSETS,
    QUANTITY_STOCK
}
