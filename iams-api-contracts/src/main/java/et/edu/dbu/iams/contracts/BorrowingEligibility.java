package et.edu.dbu.iams.contracts;

/**
 * Computed eligibility of an individual asset for temporary borrowing (SRS Table 2.2).
 */
public enum BorrowingEligibility {
    AVAILABLE_CENTRAL_POOL,
    AVAILABLE_DEPARTMENT_SCOPED,
    TEMPORARILY_UNAVAILABLE,
    UNAVAILABLE
}
