package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class M04ContractsSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void m04EnumsMatchSpecifications() {
        assertEquals(Set.of(
                OperationalState.IN_SERVICE,
                OperationalState.UNDER_MAINTENANCE,
                OperationalState.RETIRED
        ), Set.of(OperationalState.values()));
        assertEquals(Set.of(
                AssetCondition.NEW,
                AssetCondition.GOOD,
                AssetCondition.FAIR,
                AssetCondition.DAMAGED,
                AssetCondition.UNUSABLE
        ), Set.of(AssetCondition.values()));
        assertEquals(Set.of(
                AllocationState.UNALLOCATED,
                AllocationState.ALLOCATED,
                AllocationState.RESERVED
        ), Set.of(AllocationState.values()));
        assertEquals(Set.of(
                VerificationState.VERIFIED,
                VerificationState.PENDING,
                VerificationState.DISCREPANCY
        ), Set.of(VerificationState.values()));
        assertEquals(Set.of(
                StockMovementType.RECEIPT,
                StockMovementType.ALLOCATION,
                StockMovementType.RESERVATION,
                StockMovementType.TRANSFER,
                StockMovementType.RETURN,
                StockMovementType.DISPOSAL,
                StockMovementType.ADJUSTMENT
        ), Set.of(StockMovementType.values()));
        assertEquals(Set.of(
                AllocationEligibility.AVAILABLE,
                AllocationEligibility.TEMPORARILY_UNAVAILABLE,
                AllocationEligibility.UNAVAILABLE
        ), Set.of(AllocationEligibility.values()));
        assertEquals(Set.of(
                BorrowingEligibility.AVAILABLE_CENTRAL_POOL,
                BorrowingEligibility.AVAILABLE_DEPARTMENT_SCOPED,
                BorrowingEligibility.TEMPORARILY_UNAVAILABLE,
                BorrowingEligibility.UNAVAILABLE
        ), Set.of(BorrowingEligibility.values()));
    }

    @Test
    void registrationItemDetectsForbiddenDerivedAvailabilityAndRequestsAreImmutable() throws Exception {
        RegisterIndividualAssetItemRequest cleanItem = new RegisterIndividualAssetItemRequest(
                "AST-00031", "SN-1001", 5L, AssetCondition.NEW);
        String cleanJson = mapper.writeValueAsString(cleanItem);
        assertFalse(cleanJson.contains("derivedAvailability"));
        RegisterIndividualAssetItemRequest parsedClean = mapper.readValue(
                cleanJson, RegisterIndividualAssetItemRequest.class);
        assertEquals(cleanItem, parsedClean);
        assertFalse(parsedClean.isDerivedAvailabilityPresent());

        RegisterIndividualAssetItemRequest forbiddenItem = mapper.readValue("""
                {
                  "assetTag": "AST-00032",
                  "serialNumber": null,
                  "locationId": 5,
                  "condition": "GOOD",
                  "derivedAvailability": {
                    "allocationEligibility": "AVAILABLE"
                  }
                }
                """, RegisterIndividualAssetItemRequest.class);
        assertTrue(forbiddenItem.isDerivedAvailabilityPresent());

        List<RegisterIndividualAssetItemRequest> mutableItems = new ArrayList<>(List.of(cleanItem));
        RegisterIndividualAssetsRequest batchReq = new RegisterIndividualAssetsRequest(10L, 20L, 30L, mutableItems);
        mutableItems.clear();
        assertEquals(1, batchReq.items().size());
        assertThrows(UnsupportedOperationException.class, () -> batchReq.items().add(cleanItem));
        assertEquals(batchReq, mapper.readValue(mapper.writeValueAsString(batchReq), RegisterIndividualAssetsRequest.class));
    }

    @Test
    void assetBucketAndLedgerResponsesRoundTripWithImmutableCollections() throws Exception {
        Instant now = Instant.parse("2026-12-14T01:00:00Z");
        DerivedAvailabilityDto availability = new DerivedAvailabilityDto(
                AllocationEligibility.AVAILABLE,
                BorrowingEligibility.AVAILABLE_CENTRAL_POOL,
                "Available in Central Pool",
                "Available (Central Pool: Asset Manager approves)"
        );
        IndividualAssetDto asset = new IndividualAssetDto(
                100L, "AST-00031", "AST-00031", "SN-001",
                10L, "Laptop Computer", 1L, "Computing", true, true,
                20L, 5L, "ACQ-2026-0001",
                OperationalState.IN_SERVICE, AssetCondition.NEW, AllocationState.UNALLOCATED,
                false, null, null, null, null, null,
                7L, "Central Store", VerificationState.PENDING, null, null,
                availability, 2L, 2L, now, now
        );
        IndividualAssetListResponse assetList = new IndividualAssetListResponse(List.of(asset), 0, 25, 1, 1);
        assertEquals(assetList, mapper.readValue(mapper.writeValueAsString(assetList), IndividualAssetListResponse.class));
        assertThrows(UnsupportedOperationException.class, () -> assetList.assets().add(asset));

        RegisterIndividualAssetsResponse regResp = new RegisterIndividualAssetsResponse(
                5L, 20L, 10L, 20, 1, 19, List.of(asset));
        assertEquals(regResp, mapper.readValue(mapper.writeValueAsString(regResp), RegisterIndividualAssetsResponse.class));

        QuantityStockBucketDto bucket = new QuantityStockBucketDto(
                200L, 11L, "Classroom Chair", 2L, "Furniture",
                7L, "Central Store", null, null,
                50, 0, 50, VerificationState.PENDING, null, now, now
        );
        QuantityStockBucketListResponse bucketList = new QuantityStockBucketListResponse(List.of(bucket), 0, 25, 1, 1);
        assertEquals(bucketList, mapper.readValue(mapper.writeValueAsString(bucketList), QuantityStockBucketListResponse.class));

        StockLedgerEntryDto ledger = new StockLedgerEntryDto(
                300L, 200L, StockMovementType.RECEIPT, 50, 0,
                21L, null, null, null, null,
                "ACQUISITION_LINE", "21", 2L, "DBU-MGR-01", "req-123", now
        );
        StockLedgerListResponse ledgerList = new StockLedgerListResponse(bucket, List.of(ledger), 0, 25, 1, 1);
        assertEquals(ledgerList, mapper.readValue(mapper.writeValueAsString(ledgerList), StockLedgerListResponse.class));

        RecordStockReceiptRequest receiptReq = new RecordStockReceiptRequest(5L, 21L, 11L, 7L, 50);
        assertEquals(receiptReq, mapper.readValue(mapper.writeValueAsString(receiptReq), RecordStockReceiptRequest.class));

        RecordStockReceiptResponse receiptResp = new RecordStockReceiptResponse(
                5L, 21L, 11L, 50, 50, 0, true, bucket, ledger);
        assertEquals(receiptResp, mapper.readValue(mapper.writeValueAsString(receiptResp), RecordStockReceiptResponse.class));
    }
}
