package et.edu.dbu.iams.contracts;

/**
 * Inventory tracking mode enforced at the AssetType level and locked upon first M04 registration.
 */
public enum InventoryMode {
    INDIVIDUALLY_TRACKED,
    QUANTITY_TRACKED
}
