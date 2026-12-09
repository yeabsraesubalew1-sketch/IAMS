package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class M03ContractsSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void m03EnumsMatchFrozenSpecifications() {
        assertEquals(Set.of(InventoryMode.INDIVIDUALLY_TRACKED, InventoryMode.QUANTITY_TRACKED),
                Set.of(InventoryMode.values()));
        assertEquals(Set.of(
                AcquisitionType.PURCHASE,
                AcquisitionType.DONATION,
                AcquisitionType.TRANSFER_IN,
                AcquisitionType.OPENING_INVENTORY,
                AcquisitionType.OTHER
        ), Set.of(AcquisitionType.values()));
        assertEquals(Set.of(
                CorrectionType.COST_CORRECTION,
                CorrectionType.RECEIVED_QUANTITY_CORRECTION,
                CorrectionType.DATE_CORRECTION
        ), Set.of(CorrectionType.values()));
        assertEquals(Set.of(
                CorrectionStatus.PENDING_APPROVAL,
                CorrectionStatus.APPLIED,
                CorrectionStatus.REJECTED,
                CorrectionStatus.CANCELLED
        ), Set.of(CorrectionStatus.values()));
    }

    @Test
    void catalogueDtosAndRequestsSerializeImmutablyWithPresenceSemantics() throws Exception {
        Instant now = Instant.parse("2026-12-09T10:15:30Z");
        AssetCategoryDto cat = new AssetCategoryDto(
                1L, "COMP", "Computing", "IT & lab computing", OrganizationStatus.ACTIVE, 2, 2, now, now);
        List<AssetCategoryDto> mutableCats = new ArrayList<>(List.of(cat));
        AssetCategoryListResponse catList = new AssetCategoryListResponse(mutableCats);
        mutableCats.clear();
        assertEquals(1, catList.categories().size());
        assertThrows(UnsupportedOperationException.class, () -> catList.categories().add(cat));
        assertEquals(catList, mapper.readValue(mapper.writeValueAsString(catList), AssetCategoryListResponse.class));

        AssetTypeDto type = new AssetTypeDto(
                10L, 1L, "Computing", "LAPTOP", "Laptop Computer", null, null,
                "Standard laptop", InventoryMode.INDIVIDUALLY_TRACKED, false, true, true,
                OrganizationStatus.ACTIVE, now, now
        );
        List<AssetTypeDto> mutableTypes = new ArrayList<>(List.of(type));
        AssetTypeListResponse typeList = new AssetTypeListResponse(mutableTypes);
        mutableTypes.clear();
        assertEquals(1, typeList.assetTypes().size());
        assertThrows(UnsupportedOperationException.class, () -> typeList.assetTypes().add(type));
        assertEquals(typeList, mapper.readValue(mapper.writeValueAsString(typeList), AssetTypeListResponse.class));

        UpdateAssetCategoryRequest catPatch = mapper.readValue(
                "{\"description\":null,\"name\":\"Computing Hardware\"}", UpdateAssetCategoryRequest.class);
        assertFalse(catPatch.isCodePresent());
        assertTrue(catPatch.isNamePresent());
        assertEquals("Computing Hardware", catPatch.name());
        assertTrue(catPatch.isDescriptionPresent());
        assertNull(catPatch.description());

        UpdateAssetTypeRequest typePatch = UpdateAssetTypeRequest.builder()
                .manufacturer(null)
                .model("ThinkPad T14")
                .borrowEligible(false)
                .build();
        String typePatchJson = mapper.writeValueAsString(typePatch);
        assertTrue(typePatchJson.contains("\"manufacturer\":null"));
        assertFalse(typePatchJson.contains("\"inventoryMode\""));
        UpdateAssetTypeRequest parsedTypePatch = mapper.readValue(typePatchJson, UpdateAssetTypeRequest.class);
        assertEquals(typePatch, parsedTypePatch);
        assertTrue(parsedTypePatch.isManufacturerPresent());
        assertNull(parsedTypePatch.manufacturer());
        assertFalse(parsedTypePatch.isInventoryModePresent());
    }

    @Test
    void acquisitionAndCorrectionContractsRoundTripAndTrackProtectedPatchFields() throws Exception {
        Instant now = Instant.parse("2026-12-09T10:15:30Z");
        LocalDate acqDate = LocalDate.of(2026, 12, 1);
        LocalDate deliveryDate = LocalDate.of(2026, 11, 25);

        AcquisitionDeliveryDto delivery = new AcquisitionDeliveryDto(
                100L, 20L, 1, deliveryDate, 10, "GRN-001", "Initial consignment", 2L, "Asset Mgr", now);
        AcquisitionLineDto line = new AcquisitionLineDto(
                20L, 5L, 1, 10L, "Laptop Computer", 1L, "Computing", InventoryMode.INDIVIDUALLY_TRACKED,
                new BigDecimal("45000.50"), "ETB", new BigDecimal("46000.00"), "ETB",
                12, 10, 4, 6, false, null, "Batch A", now, now, List.of(delivery)
        );
        CorrectionNoteDto note = new CorrectionNoteDto(
                50L, "CORR-2026-0001", 5L, "ACQ-2026-0001", 20L, 1,
                CorrectionType.COST_CORRECTION, CorrectionStatus.APPLIED, true,
                new BigDecimal("45000.50"), new BigDecimal("46000.00"), "ETB", "ETB",
                null, null, null, null, "Updated invoice freight",
                2L, "Asset Mgr", "DBU-MGR-01", now,
                1L, "Admin", "DBU-ADM-01", now, "Verified invoice", now
        );
        AcquisitionDetailDto detail = new AcquisitionDetailDto(
                5L, "ACQ-2026-0001", AcquisitionType.PURCHASE,
                acqDate, LocalDate.of(2026, 12, 2), "DBU Procurement PO-9", "Notes",
                2L, "Asset Mgr", now, now, List.of(line), List.of(note)
        );

        String detailJson = mapper.writeValueAsString(detail);
        AcquisitionDetailDto roundTripped = mapper.readValue(detailJson, AcquisitionDetailDto.class);
        assertEquals(detail, roundTripped);
        assertEquals(0, new BigDecimal("45000.50").compareTo(roundTripped.lines().get(0).originalUnitCost()));
        assertEquals(deliveryDate, roundTripped.lines().get(0).deliveries().get(0).deliveryDate());

        CreateAcquisitionRequest createAcq = new CreateAcquisitionRequest(
                null,
                AcquisitionType.OPENING_INVENTORY,
                acqDate,
                "Physical Opening Count",
                "Initial stock",
                List.of(new CreateAcquisitionLineRequest(
                        10L, BigDecimal.ZERO, "ETB", 5, 5, deliveryDate, "OPEN-01", "Initial", null, "Line 1"
                ))
        );
        assertEquals(createAcq, mapper.readValue(mapper.writeValueAsString(createAcq), CreateAcquisitionRequest.class));

        PatchAcquisitionRequest acqPatch = mapper.readValue(
                "{\"notes\":\"Updated remark\",\"acquisitionDate\":\"2026-12-05\",\"sourceDetails\":\"Changed\"}",
                PatchAcquisitionRequest.class
        );
        assertTrue(acqPatch.isNotesPresent());
        assertEquals("Updated remark", acqPatch.notes());
        assertEquals(List.of("acquisitionDate", "sourceDetails"), acqPatch.presentProtectedFields());

        PatchAcquisitionLineRequest linePatch = mapper.readValue(
                "{\"lineNotes\":\"Fine\",\"unitCost\":99.50,\"expectedQuantity\":20}",
                PatchAcquisitionLineRequest.class
        );
        assertTrue(linePatch.isLineNotesPresent());
        assertEquals(List.of("unitCost", "expectedQuantity"), linePatch.presentProtectedFields());
    }
}
