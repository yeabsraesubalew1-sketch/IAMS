package et.edu.dbu.iams.contracts;

/**
 * Seven canonical operational roles defined in IAMS SRS Section 3.1.
 */
public enum OperationalRoleCode {
    INSTITUTIONAL_ADMINISTRATOR("Institutional Administrator"),
    ASSET_MANAGER("Asset Manager"),
    DEPARTMENT_SUPERVISOR("Department Supervisor"),
    ASSET_CUSTODIAN("Asset Custodian"),
    TECHNICIAN("Technician"),
    INSPECTOR("Inspector"),
    REQUESTER("Requester");

    private final String displayName;

    OperationalRoleCode(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}
