package et.edu.dbu.iams.server.catalogue;

import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.server.acquisition.AcquisitionNormalizer;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.FailClosedProvisionRequestLineDirectory;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class M03ValidationTest {

    @Test
    void catalogueNormalizerHandlesOptionalManufacturerModelAndWhitespaceCollapsing() {
        assertEquals("Laptop Computer", CatalogueNormalizer.normalizeRequiredName("  Laptop   Computer  ", "name"));
        assertEquals("LAPTOP COMPUTER", CatalogueNormalizer.canonicalName("Laptop Computer"));

        assertNull(CatalogueNormalizer.normalizeOptionalManufacturerOrModel("   ", "manufacturer"));
        assertEquals("", CatalogueNormalizer.canonicalManufacturerOrModel(null));
        assertEquals("Dell Inc.", CatalogueNormalizer.normalizeOptionalManufacturerOrModel("  Dell   Inc. ", "manufacturer"));
        assertEquals("DELL INC.", CatalogueNormalizer.canonicalManufacturerOrModel("Dell Inc."));

        assertNull(CatalogueNormalizer.normalizeOptionalCode("  ", "code"));
        assertEquals("Comp-01", CatalogueNormalizer.normalizeOptionalCode(" Comp-01 ", "code"));
        assertEquals("COMP-01", CatalogueNormalizer.canonicalCode("Comp-01"));

        ApiException badCode = assertThrows(ApiException.class,
                () -> CatalogueNormalizer.normalizeOptionalCode("COMP 01", "code"));
        assertEquals(400, badCode.getHttpStatus());
    }

    @Test
    void acquisitionNormalizerValidatesCodesCostsCurrenciesAndBusinessDates() {
        assertNull(AcquisitionNormalizer.normalizeOptionalManualCode("   "));
        assertEquals("ACQ-MANUAL-01", AcquisitionNormalizer.normalizeOptionalManualCode("  acq-manual-01 "));
        assertThrows(ApiException.class, () -> AcquisitionNormalizer.normalizeOptionalManualCode("bad code!"));

        assertEquals(new BigDecimal("0.00"), AcquisitionNormalizer.normalizeUnitCost(BigDecimal.ZERO, "unitCost"));
        assertEquals(new BigDecimal("125.50"), AcquisitionNormalizer.normalizeUnitCost(new BigDecimal("125.5"), "unitCost"));
        assertThrows(ApiException.class,
                () -> AcquisitionNormalizer.normalizeUnitCost(new BigDecimal("-0.01"), "unitCost"));
        assertThrows(ApiException.class,
                () -> AcquisitionNormalizer.normalizeUnitCost(new BigDecimal("10.125"), "unitCost"));

        assertEquals("ETB", AcquisitionNormalizer.normalizeCurrency(" etb ", "currency"));
        assertThrows(ApiException.class, () -> AcquisitionNormalizer.normalizeCurrency("ZZZ", "currency"));
        assertThrows(ApiException.class, () -> AcquisitionNormalizer.normalizeCurrency("US", "currency"));

        LocalDate today = LocalDate.of(2026, 12, 9);
        assertEquals(LocalDate.of(2026, 12, 1),
                AcquisitionNormalizer.validateBusinessDate(LocalDate.of(2026, 12, 1), today, "acquisitionDate"));
        assertThrows(ApiException.class,
                () -> AcquisitionNormalizer.validateBusinessDate(LocalDate.of(2026, 12, 10), today, "deliveryDate"));
        assertThrows(ApiException.class,
                () -> AcquisitionNormalizer.validateBusinessDate(LocalDate.of(1969, 12, 31), today, "deliveryDate"));
    }

    @Test
    void failClosedProvisionRequestDirectoryRejectsWith503UntilM06() {
        FailClosedProvisionRequestLineDirectory dir = new FailClosedProvisionRequestLineDirectory();
        ApiException ex = assertThrows(ApiException.class, () -> dir.validateApprovedLine(null, 42L, 1L));
        assertEquals(503, ex.getHttpStatus());
        assertEquals(ApiErrorCodes.SERVICE_UNAVAILABLE, ex.getErrorCode());
    }
}
