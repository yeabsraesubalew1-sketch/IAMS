package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.AllocationEligibility;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.BorrowingEligibility;
import et.edu.dbu.iams.contracts.DerivedAvailabilityDto;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.server.error.ApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class M04DomainLogicTest {

    @Test
    void assetTagNormalizerTrimsUppercasesAndRejectsInvalidFormats() {
        AssetTagNormalizer.NormalizedAssetTag norm = AssetTagNormalizer.normalize("  dbu-Lab.01_pc  ");
        assertEquals("dbu-Lab.01_pc", norm.displayTag());
        assertEquals("DBU-LAB.01_PC", norm.canonicalTag());

        assertThrows(ApiException.class, () -> AssetTagNormalizer.normalize(null));
        assertThrows(ApiException.class, () -> AssetTagNormalizer.normalize("   "));
        assertThrows(ApiException.class, () -> AssetTagNormalizer.normalize("-AST-01"));
        assertThrows(ApiException.class, () -> AssetTagNormalizer.normalize("AST 01"));
        assertThrows(ApiException.class, () -> AssetTagNormalizer.normalize("AST/01"));
        assertThrows(ApiException.class, () -> AssetTagNormalizer.normalize("A".repeat(65)));
    }

    @Test
    void assetTagAutoGenerationHelpersFormatSanitizeAndValidateProperly() {
        assertEquals("DBU", AssetTagNormalizer.resolveInstitutionPrefix(null));
        assertEquals("DBU", AssetTagNormalizer.resolveInstitutionPrefix("  "));
        assertEquals("AAU", AssetTagNormalizer.resolveInstitutionPrefix("aau"));
        assertThrows(IllegalArgumentException.class, () -> AssetTagNormalizer.resolveInstitutionPrefix("A"));
        assertThrows(IllegalArgumentException.class, () -> AssetTagNormalizer.resolveInstitutionPrefix("DBU-"));

        assertEquals("LT-DELL", AssetTagNormalizer.deriveTypeSegment("lt-dell", "Dell Latitude", 5L));
        assertEquals("DELL-LAT-5540", AssetTagNormalizer.deriveTypeSegment("  dell/lat #5540! ", "Laptop", 5L));
        assertEquals("ERGONOMIC-LAB-CH", AssetTagNormalizer.deriveTypeSegment(null, "Ergonomic Lab Chair", 9L));
        assertEquals("T42", AssetTagNormalizer.deriveTypeSegment("///", "   ", 42L));

        AssetTagNormalizer.NormalizedAssetTag t1 = AssetTagNormalizer.formatGeneratedTag("DBU", "LT-DELL", 1L);
        assertEquals("DBU-LT-DELL-0001", t1.displayTag());
        assertEquals("DBU-LT-DELL-0001", t1.canonicalTag());

        AssetTagNormalizer.NormalizedAssetTag t10k = AssetTagNormalizer.formatGeneratedTag("DBU", "LT", 10_005L);
        assertEquals("DBU-LT-10005", t10k.displayTag());
    }

    @Test
    void derivedAvailabilityEvaluatorCoversAllSrsTable22Rows() {
        // Row 1: In Service + New/Good/Fair + Unallocated (Central Pool) -> Available / Available (Central Pool)
        DerivedAvailabilityDto centralBorrowable = DerivedAvailabilityEvaluator.evaluate(
                OperationalState.IN_SERVICE, AssetCondition.NEW, AllocationState.UNALLOCATED,
                false, null, true);
        assertEquals(AllocationEligibility.AVAILABLE, centralBorrowable.allocationEligibility());
        assertEquals(BorrowingEligibility.AVAILABLE_CENTRAL_POOL, centralBorrowable.borrowingEligibility());

        DerivedAvailabilityDto centralNonBorrowable = DerivedAvailabilityEvaluator.evaluate(
                OperationalState.IN_SERVICE, AssetCondition.GOOD, AllocationState.UNALLOCATED,
                false, null, false);
        assertEquals(AllocationEligibility.AVAILABLE, centralNonBorrowable.allocationEligibility());
        assertEquals(BorrowingEligibility.UNAVAILABLE, centralNonBorrowable.borrowingEligibility());

        // Row 2: In Service + Good/Fair + Allocated -> Unavailable / Available (Dept-Scoped)
        DerivedAvailabilityDto deptBorrowable = DerivedAvailabilityEvaluator.evaluate(
                OperationalState.IN_SERVICE, AssetCondition.FAIR, AllocationState.ALLOCATED,
                false, 10L, true);
        assertEquals(AllocationEligibility.UNAVAILABLE, deptBorrowable.allocationEligibility());
        assertEquals(BorrowingEligibility.AVAILABLE_DEPARTMENT_SCOPED, deptBorrowable.borrowingEligibility());

        // Row 3: Active Reviewer Hold or Reservation -> Temporarily Unavailable / Temporarily Unavailable
        DerivedAvailabilityDto held = DerivedAvailabilityEvaluator.evaluate(
                OperationalState.IN_SERVICE, AssetCondition.GOOD, AllocationState.UNALLOCATED,
                true, null, true);
        assertEquals(AllocationEligibility.TEMPORARILY_UNAVAILABLE, held.allocationEligibility());
        assertEquals(BorrowingEligibility.TEMPORARILY_UNAVAILABLE, held.borrowingEligibility());

        DerivedAvailabilityDto reserved = DerivedAvailabilityEvaluator.evaluate(
                OperationalState.IN_SERVICE, AssetCondition.GOOD, AllocationState.RESERVED,
                false, null, true);
        assertEquals(AllocationEligibility.TEMPORARILY_UNAVAILABLE, reserved.allocationEligibility());
        assertEquals(BorrowingEligibility.TEMPORARILY_UNAVAILABLE, reserved.borrowingEligibility());

        // Row 4: Under Maintenance -> Temporarily Unavailable / Temporarily Unavailable
        DerivedAvailabilityDto maintenance = DerivedAvailabilityEvaluator.evaluate(
                OperationalState.UNDER_MAINTENANCE, AssetCondition.GOOD, AllocationState.ALLOCATED,
                false, 10L, true);
        assertEquals(AllocationEligibility.TEMPORARILY_UNAVAILABLE, maintenance.allocationEligibility());
        assertEquals(BorrowingEligibility.TEMPORARILY_UNAVAILABLE, maintenance.borrowingEligibility());

        // Row 5: Damaged / Unusable -> Unavailable / Unavailable
        DerivedAvailabilityDto damaged = DerivedAvailabilityEvaluator.evaluate(
                OperationalState.IN_SERVICE, AssetCondition.DAMAGED, AllocationState.UNALLOCATED,
                false, null, true);
        assertEquals(AllocationEligibility.UNAVAILABLE, damaged.allocationEligibility());
        assertEquals(BorrowingEligibility.UNAVAILABLE, damaged.borrowingEligibility());

        DerivedAvailabilityDto unusable = DerivedAvailabilityEvaluator.evaluate(
                OperationalState.IN_SERVICE, AssetCondition.UNUSABLE, AllocationState.RESERVED,
                true, null, true);
        assertEquals(AllocationEligibility.UNAVAILABLE, unusable.allocationEligibility());
        assertEquals(BorrowingEligibility.UNAVAILABLE, unusable.borrowingEligibility());

        // Row 6: Retired -> Unavailable / Unavailable
        DerivedAvailabilityDto retired = DerivedAvailabilityEvaluator.evaluate(
                OperationalState.RETIRED, AssetCondition.GOOD, AllocationState.UNALLOCATED,
                false, null, true);
        assertEquals(AllocationEligibility.UNAVAILABLE, retired.allocationEligibility());
        assertEquals(BorrowingEligibility.UNAVAILABLE, retired.borrowingEligibility());
    }
}
