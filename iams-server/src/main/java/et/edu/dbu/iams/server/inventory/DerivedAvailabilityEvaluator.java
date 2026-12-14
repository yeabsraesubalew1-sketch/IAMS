package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.AllocationEligibility;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.BorrowingEligibility;
import et.edu.dbu.iams.contracts.DerivedAvailabilityDto;
import et.edu.dbu.iams.contracts.OperationalState;

import java.util.Objects;

/**
 * Pure stateless evaluator for SRS Table 2.2 Derived Availability (New Permanent Allocation vs.
 * Temporary Borrowing). Verification State never overrides healthy availability.
 */
public final class DerivedAvailabilityEvaluator {

    private DerivedAvailabilityEvaluator() {
    }

    public static DerivedAvailabilityDto evaluate(
            OperationalState operationalState,
            AssetCondition condition,
            AllocationState allocationState,
            boolean reviewerHoldActive,
            Long responsibleDepartmentId,
            boolean borrowEligible
    ) {
        return evaluate(
                operationalState,
                condition,
                allocationState,
                reviewerHoldActive,
                false,
                false,
                responsibleDepartmentId,
                borrowEligible
        );
    }

    public static DerivedAvailabilityDto evaluate(
            OperationalState operationalState,
            AssetCondition condition,
            AllocationState allocationState,
            boolean reviewerHoldActive,
            boolean activeReservation,
            boolean activeBorrowing,
            Long responsibleDepartmentId,
            boolean borrowEligible
    ) {
        Objects.requireNonNull(operationalState, "operationalState must not be null");
        Objects.requireNonNull(condition, "condition must not be null");
        Objects.requireNonNull(allocationState, "allocationState must not be null");

        if (operationalState == OperationalState.RETIRED) {
            return new DerivedAvailabilityDto(
                    AllocationEligibility.UNAVAILABLE,
                    BorrowingEligibility.UNAVAILABLE,
                    "Unavailable (Retired)",
                    "Unavailable (Retired)"
            );
        }

        if (condition == AssetCondition.DAMAGED || condition == AssetCondition.UNUSABLE) {
            String reason = "Unavailable (Condition: " + condition.name() + ")";
            return new DerivedAvailabilityDto(
                    AllocationEligibility.UNAVAILABLE,
                    BorrowingEligibility.UNAVAILABLE,
                    reason,
                    reason
            );
        }

        if (operationalState == OperationalState.UNDER_MAINTENANCE) {
            return new DerivedAvailabilityDto(
                    AllocationEligibility.TEMPORARILY_UNAVAILABLE,
                    borrowEligible ? BorrowingEligibility.TEMPORARILY_UNAVAILABLE : BorrowingEligibility.UNAVAILABLE,
                    "Temporarily unavailable (Under Maintenance)",
                    borrowEligible
                            ? "Temporarily unavailable (Under Maintenance)"
                            : "Asset type is not borrow-eligible"
            );
        }

        // OperationalState == IN_SERVICE and Condition in {NEW, GOOD, FAIR}
        if (reviewerHoldActive || activeReservation || activeBorrowing || allocationState == AllocationState.RESERVED) {
            String holdReason = reviewerHoldActive
                    ? "Temporarily unavailable (Active Reviewer Hold)"
                    : activeBorrowing
                    ? "Temporarily unavailable (Active Borrowing)"
                    : "Temporarily unavailable (Active Reservation)";
            return new DerivedAvailabilityDto(
                    AllocationEligibility.TEMPORARILY_UNAVAILABLE,
                    borrowEligible ? BorrowingEligibility.TEMPORARILY_UNAVAILABLE : BorrowingEligibility.UNAVAILABLE,
                    holdReason,
                    borrowEligible ? holdReason : "Asset type is not borrow-eligible"
            );
        }

        if (allocationState == AllocationState.ALLOCATED || responsibleDepartmentId != null) {
            return new DerivedAvailabilityDto(
                    AllocationEligibility.UNAVAILABLE,
                    borrowEligible ? BorrowingEligibility.AVAILABLE_DEPARTMENT_SCOPED : BorrowingEligibility.UNAVAILABLE,
                    "Unavailable (Already Allocated)",
                    borrowEligible
                            ? "Available (Department-Scoped: Owning Department Supervisor approves)"
                            : "Asset type is not borrow-eligible"
            );
        }

        return new DerivedAvailabilityDto(
                AllocationEligibility.AVAILABLE,
                borrowEligible ? BorrowingEligibility.AVAILABLE_CENTRAL_POOL : BorrowingEligibility.UNAVAILABLE,
                "Available in Central Pool",
                borrowEligible
                        ? "Available (Central Pool: Asset Manager approves)"
                        : "Asset type is not borrow-eligible"
        );
    }
}
