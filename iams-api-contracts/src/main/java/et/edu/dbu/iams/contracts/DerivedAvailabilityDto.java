package et.edu.dbu.iams.contracts;

/**
 * Server-computed Derived Availability projection per SRS Table 2.2. Never persisted or manually writable.
 */
public record DerivedAvailabilityDto(
        AllocationEligibility allocationEligibility,
        BorrowingEligibility borrowingEligibility,
        String allocationDetail,
        String borrowingDetail
) {
}
