package et.edu.dbu.iams.contracts;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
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

/**
 * Serialization, deserialization, immutability, and contract boundary tests for M05 API contracts.
 */
class M05ContractsSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    @Test
    void m05EnumsMatchApprovedDesignAndSerializeAsCanonicalStrings() throws Exception {
        assertEquals(Set.of(
                BulkBatchKind.INDIVIDUAL_ASSETS,
                BulkBatchKind.QUANTITY_STOCK
        ), Set.of(BulkBatchKind.values()));
        assertThrows(IllegalArgumentException.class, () -> BulkBatchKind.valueOf("MIXED"));

        assertEquals(Set.of(TransferMode.PERMANENT, TransferMode.TEMPORARY), Set.of(TransferMode.values()));
        assertEquals(Set.of(
                TransferStatus.REQUESTED,
                TransferStatus.APPROVED,
                TransferStatus.DISPATCHED,
                TransferStatus.ACTIVE,
                TransferStatus.RETURNED,
                TransferStatus.COMPLETED,
                TransferStatus.REJECTED,
                TransferStatus.CANCELLED
        ), Set.of(TransferStatus.values()));
        assertTrue(TransferStatus.REQUESTED.isOpen());
        assertTrue(TransferStatus.APPROVED.isOpen());
        assertTrue(TransferStatus.DISPATCHED.isOpen());
        assertTrue(TransferStatus.ACTIVE.isOpen());
        assertTrue(TransferStatus.RETURNED.isOpen());
        assertFalse(TransferStatus.COMPLETED.isOpen());
        assertFalse(TransferStatus.REJECTED.isOpen());
        assertFalse(TransferStatus.CANCELLED.isOpen());

        assertEquals(Set.of(
                TransferApprovalPhase.INITIAL_TRANSFER,
                TransferApprovalPhase.PERMANENT_CONVERSION
        ), Set.of(TransferApprovalPhase.values()));
        assertEquals(Set.of(
                TransferApprovalParty.SENDING_DEPARTMENT,
                TransferApprovalParty.RECEIVING_DEPARTMENT,
                TransferApprovalParty.ASSET_MANAGER
        ), Set.of(TransferApprovalParty.values()));
        assertEquals(Set.of(ApprovalDecision.APPROVE, ApprovalDecision.REJECT), Set.of(ApprovalDecision.values()));
        assertEquals(Set.of(
                ConversionStatus.NONE,
                ConversionStatus.PENDING,
                ConversionStatus.APPROVED,
                ConversionStatus.REJECTED
        ), Set.of(ConversionStatus.values()));
        assertEquals(Set.of(
                InventoryMovementEventType.CENTRAL_POOL_ALLOCATION,
                InventoryMovementEventType.BULK_ALLOCATION,
                InventoryMovementEventType.LOCATION_MOVE,
                InventoryMovementEventType.CUSTODIAN_ASSIGNED,
                InventoryMovementEventType.CUSTODIAN_CHANGED,
                InventoryMovementEventType.CUSTODIAN_REMOVED,
                InventoryMovementEventType.TRANSFER_DISPATCHED,
                InventoryMovementEventType.TRANSFER_ACCEPTED,
                InventoryMovementEventType.TRANSFER_RETURN_RECEIVED,
                InventoryMovementEventType.TRANSFER_RETURN_CLOSED,
                InventoryMovementEventType.TRANSFER_CONVERTED_PERMANENT
        ), Set.of(InventoryMovementEventType.values()));

        assertEquals("\"DISPATCHED\"", mapper.writeValueAsString(TransferStatus.DISPATCHED));
        assertEquals(TransferStatus.DISPATCHED, mapper.readValue("\"DISPATCHED\"", TransferStatus.class));
        assertEquals("\"PERMANENT_CONVERSION\"", mapper.writeValueAsString(TransferApprovalPhase.PERMANENT_CONVERSION));
    }

    @Test
    void allocationMovementAndTransferDtosRoundTripWithIsoDatesAndOverdueField() throws Exception {
        Instant now = Instant.parse("2026-12-17T18:30:00Z");
        LocalDate expectedReturn = LocalDate.of(2026, 12, 31);

        AllocateIndividualAssetsRequest indReq = new AllocateIndividualAssetsRequest(
                "BAT-2026-0001", 10L, 20L, 30L, "Lab setup", List.of(101L, 102L));
        String indReqJson = mapper.writeValueAsString(indReq);
        assertEquals(indReq, mapper.readValue(indReqJson, AllocateIndividualAssetsRequest.class));

        BulkAllocationBatchSummaryDto indBatch = new BulkAllocationBatchSummaryDto(
                1L, "BAT-2026-0001", BulkBatchKind.INDIVIDUAL_ASSETS,
                10L, "Computer Science", 20L, "CS Lab 1", 30L, "Lab Custodian",
                2, 2, "COMPLETED", "Lab setup", 2L, "DBU-MGR-01", "req-01", now);
        String batchJson = mapper.writeValueAsString(indBatch);
        assertTrue(batchJson.contains("\"2026-12-17T18:30:00Z\""));
        assertEquals(indBatch, mapper.readValue(batchJson, BulkAllocationBatchSummaryDto.class));

        IndividualAssetDto asset = new IndividualAssetDto(
                101L, "AST-00101", "AST-00101", "SN-101",
                5L, "Desktop PC", 1L, "Computing", false, true,
                8L, 3L, "ACQ-2026-0003",
                OperationalState.IN_SERVICE, AssetCondition.NEW, AllocationState.ALLOCATED,
                false, null, 10L, "Computer Science", 30L, "Lab Custodian",
                20L, "CS Lab 1", VerificationState.PENDING, null, null,
                new DerivedAvailabilityDto(
                        AllocationEligibility.UNAVAILABLE,
                        BorrowingEligibility.UNAVAILABLE,
                        "Allocated to department",
                        "Not borrow eligible"
                ),
                2L, 2L, now, now);
        AllocateIndividualAssetsResponse indResp = new AllocateIndividualAssetsResponse(indBatch, List.of(asset));
        assertEquals(indResp, mapper.readValue(mapper.writeValueAsString(indResp), AllocateIndividualAssetsResponse.class));

        BulkAllocationBatchItemDto itemDto = new BulkAllocationBatchItemDto(
                11L, 1L, 0, 101L, "AST-00101", 7L, "Central Store", 20L, "CS Lab 1", 30L, "Lab Custodian");
        BulkAllocationBatchDetailDto indDetail = new BulkAllocationBatchDetailDto(indBatch, List.of(itemDto), null);
        assertEquals(indDetail, mapper.readValue(mapper.writeValueAsString(indDetail), BulkAllocationBatchDetailDto.class));
        assertTrue(indDetail.ledgerEntries().isEmpty());

        QuantityStockBucketDto srcBucket = new QuantityStockBucketDto(
                50L, 11L, "Chair", 2L, "Furniture", 7L, "Central Store", null, null,
                40, 0, 40, VerificationState.VERIFIED, now, now, now);
        QuantityStockBucketDto dstBucket = new QuantityStockBucketDto(
                51L, 11L, "Chair", 2L, "Furniture", 20L, "CS Lab 1", 10L, "Computer Science",
                10, 0, 10, VerificationState.PENDING, null, now, now);
        StockLedgerEntryDto srcEntry = new StockLedgerEntryDto(
                60L, 50L, StockMovementType.ALLOCATION, -10, 0, null, "CENTRAL_POOL_ALLOCATION",
                "Batch", null, 2L, "BULK_ALLOCATION_BATCH", "BAT-2026-0002", 2L, "DBU-MGR-01", "req-02", now);
        StockLedgerEntryDto dstEntry = new StockLedgerEntryDto(
                61L, 51L, StockMovementType.ALLOCATION, 10, 0, null, "CENTRAL_POOL_ALLOCATION",
                "Batch", null, 2L, "BULK_ALLOCATION_BATCH", "BAT-2026-0002", 2L, "DBU-MGR-01", "req-02", now);
        PairedStockMovementResponse paired = new PairedStockMovementResponse(
                true, srcBucket, dstBucket, srcEntry, dstEntry);

        AllocateStockRequest stockReq = new AllocateStockRequest(null, 50L, 10L, 20L, 10, null);
        assertEquals(stockReq, mapper.readValue(mapper.writeValueAsString(stockReq), AllocateStockRequest.class));
        BulkAllocationBatchSummaryDto stockBatch = new BulkAllocationBatchSummaryDto(
                2L, "BAT-2026-0002", BulkBatchKind.QUANTITY_STOCK,
                10L, "Computer Science", 20L, "CS Lab 1", null, null,
                1, 10, "COMPLETED", "Stock batch", 2L, "DBU-MGR-01", "req-02", now);
        AllocateStockResponse stockResp = new AllocateStockResponse(stockBatch, paired);
        assertEquals(stockResp, mapper.readValue(mapper.writeValueAsString(stockResp), AllocateStockResponse.class));

        BulkAllocationBatchListResponse batchList = new BulkAllocationBatchListResponse(
                List.of(indBatch, stockBatch), 0, 25, 2L, 1);
        assertEquals(batchList, mapper.readValue(mapper.writeValueAsString(batchList), BulkAllocationBatchListResponse.class));

        MoveAssetLocationRequest moveAssetReq = new MoveAssetLocationRequest(21L, "Room change");
        assertEquals(moveAssetReq, mapper.readValue(mapper.writeValueAsString(moveAssetReq), MoveAssetLocationRequest.class));
        AssignAssetCustodianRequest removeCustReq = new AssignAssetCustodianRequest(null, "Reassign pending");
        assertEquals(removeCustReq, mapper.readValue(mapper.writeValueAsString(removeCustReq), AssignAssetCustodianRequest.class));

        MovementHistoryDto hist = new MovementHistoryDto(
                90L, InventoryMovementEventType.LOCATION_MOVE, 101L, "AST-00101", null, null,
                10L, "Computer Science", 10L, "Computer Science", 20L, "CS Lab 1", 21L, "CS Lab 2",
                30L, "Lab Custodian", 30L, "Lab Custodian", AllocationState.ALLOCATED, AllocationState.ALLOCATED,
                AssetCondition.NEW, "Room change", 2L, "DBU-MGR-01", "req-03", now);
        AssetMovementResultDto moveResult = new AssetMovementResultDto(asset, hist);
        assertEquals(moveResult, mapper.readValue(mapper.writeValueAsString(moveResult), AssetMovementResultDto.class));
        AssetMovementResultDto noopCustResult = new AssetMovementResultDto(asset, null);
        assertEquals(noopCustResult, mapper.readValue(mapper.writeValueAsString(noopCustResult), AssetMovementResultDto.class));
        assertNull(noopCustResult.movement());

        MovementHistoryListResponse histList = new MovementHistoryListResponse(List.of(hist), 0, 25, 1L, 1);
        assertEquals(histList, mapper.readValue(mapper.writeValueAsString(histList), MovementHistoryListResponse.class));

        MoveStockLocationRequest moveStockReq = new MoveStockLocationRequest(21L, 5, "Shelf shift");
        StockTransferRequest stockTrfReq = new StockTransferRequest(51L, 11L, 25L, 4, "Share chairs");
        StockReturnRequest stockRetReq = new StockReturnRequest(51L, 7L, 2, "Surplus");
        assertEquals(moveStockReq, mapper.readValue(mapper.writeValueAsString(moveStockReq), MoveStockLocationRequest.class));
        assertEquals(stockTrfReq, mapper.readValue(mapper.writeValueAsString(stockTrfReq), StockTransferRequest.class));
        assertEquals(stockRetReq, mapper.readValue(mapper.writeValueAsString(stockRetReq), StockReturnRequest.class));

        CreateAssetTransferRequest createTemp = new CreateAssetTransferRequest(
                101L, TransferMode.TEMPORARY, 11L, 25L, 31L, expectedReturn, "Workshop loan");
        String createTempJson = mapper.writeValueAsString(createTemp);
        assertTrue(createTempJson.contains("\"2026-12-31\""));
        assertEquals(createTemp, mapper.readValue(createTempJson, CreateAssetTransferRequest.class));

        CreateAssetTransferRequest createPerm = new CreateAssetTransferRequest(
                101L, TransferMode.PERMANENT, 11L, 25L, null, null, "Permanent move");
        assertEquals(createPerm, mapper.readValue(mapper.writeValueAsString(createPerm), CreateAssetTransferRequest.class));

        TransferDecisionRequest decisionReq = new TransferDecisionRequest(
                TransferApprovalParty.SENDING_DEPARTMENT, ApprovalDecision.APPROVE, "Approved", 0L);
        CancelTransferRequest cancelReq = new CancelTransferRequest("No longer needed", 1L);
        DispatchTransferRequest dispatchReq = new DispatchTransferRequest("Handed to courier", 1L);
        AcceptTransferRequest acceptReq = new AcceptTransferRequest("Received intact", 2L);
        ReturnTransferRequest returnReq = new ReturnTransferRequest(20L, AssetCondition.DAMAGED, "Cracked bezel", 3L);
        CloseTransferReturnRequest closeReq = new CloseTransferReturnRequest("Verified damage hold", 4L);
        ConvertTransferRequest convertReq = new ConvertTransferRequest("Department retained", 3L);
        assertEquals(decisionReq, mapper.readValue(mapper.writeValueAsString(decisionReq), TransferDecisionRequest.class));
        assertEquals(cancelReq, mapper.readValue(mapper.writeValueAsString(cancelReq), CancelTransferRequest.class));
        assertEquals(dispatchReq, mapper.readValue(mapper.writeValueAsString(dispatchReq), DispatchTransferRequest.class));
        assertEquals(acceptReq, mapper.readValue(mapper.writeValueAsString(acceptReq), AcceptTransferRequest.class));
        assertEquals(returnReq, mapper.readValue(mapper.writeValueAsString(returnReq), ReturnTransferRequest.class));
        assertEquals(closeReq, mapper.readValue(mapper.writeValueAsString(closeReq), CloseTransferReturnRequest.class));
        assertEquals(convertReq, mapper.readValue(mapper.writeValueAsString(convertReq), ConvertTransferRequest.class));

        AssetTransferDto transferDto = new AssetTransferDto(
                500L, "TRF-2026-0001", TransferMode.PERMANENT, TransferMode.TEMPORARY,
                101L, "AST-00101", TransferStatus.COMPLETED,
                10L, "Computer Science", 11L, "Physics",
                20L, "CS Lab 1", 25L, "Physics Lab",
                30L, "CS Custodian", 31L, "Physics Custodian",
                expectedReturn, true, ConversionStatus.APPROVED,
                2L, "DBU-MGR-01", "Workshop loan",
                now, now.plusSeconds(10), now.plusSeconds(20), now.plusSeconds(30),
                null, now.plusSeconds(40), 5L, now.plusSeconds(40));
        String transferJson = mapper.writeValueAsString(transferDto);
        assertTrue(transferJson.contains("\"isOverdue\":true"));
        assertTrue(transferJson.contains("\"originalTransferMode\":\"TEMPORARY\""));
        assertTrue(transferJson.contains("\"expectedReturnDate\":\"2026-12-31\""));
        assertEquals(transferDto, mapper.readValue(transferJson, AssetTransferDto.class));

        AssetTransferApprovalDto approvalDto = new AssetTransferApprovalDto(
                700L, 500L, TransferApprovalPhase.PERMANENT_CONVERSION,
                TransferApprovalParty.RECEIVING_DEPARTMENT, ApprovalDecision.APPROVE,
                15L, "DBU-SUP-B", "Confirmed permanent", "req-09", now);
        AssetTransferListResponse transferList = new AssetTransferListResponse(List.of(transferDto), 0, 25, 1L, 1);
        assertEquals(transferList, mapper.readValue(mapper.writeValueAsString(transferList), AssetTransferListResponse.class));

        AssetTransferDetailDto detailDto = new AssetTransferDetailDto(
                transferDto, 20L, "CS Lab 1", AssetCondition.DAMAGED, "Cracked bezel",
                15L, "DBU-SUP-B", now.plusSeconds(35), "Keep permanently",
                30L, 31L, null, 2L, null,
                List.of(approvalDto), List.of(approvalDto), List.of(hist));
        assertEquals(detailDto, mapper.readValue(mapper.writeValueAsString(detailDto), AssetTransferDetailDto.class));
    }

    @Test
    void contractsEnforceImmutableCollectionsSnapshotIntegrityAndRejectForbiddenDerivedAvailability() throws Exception {
        // 1. Defensive collection copies & null-list normalization
        List<Long> mutableIds = new ArrayList<>(List.of(1L, 2L));
        AllocateIndividualAssetsRequest req = new AllocateIndividualAssetsRequest(
                null, 10L, 20L, null, null, mutableIds);
        mutableIds.add(99L);
        assertEquals(List.of(1L, 2L), req.assetIds());
        assertThrows(UnsupportedOperationException.class, () -> req.assetIds().add(3L));

        AssetTransferDetailDto emptyCollections = new AssetTransferDetailDto(
                null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null);
        assertTrue(emptyCollections.initialApprovals().isEmpty());
        assertTrue(emptyCollections.conversionApprovals().isEmpty());
        assertTrue(emptyCollections.movements().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> emptyCollections.movements().clear());

        // 2. All M05 DTOs remain immutable records with zero setter/wither mutators (snapshot integrity)
        for (Class<?> dtoClass : List.of(
                AllocateIndividualAssetsRequest.class, AllocateIndividualAssetsResponse.class,
                AllocateStockRequest.class, AllocateStockResponse.class,
                BulkAllocationBatchSummaryDto.class, BulkAllocationBatchItemDto.class,
                BulkAllocationBatchListResponse.class, BulkAllocationBatchDetailDto.class,
                MoveAssetLocationRequest.class, AssignAssetCustodianRequest.class,
                MovementHistoryDto.class, MovementHistoryListResponse.class,
                AssetMovementResultDto.class, MoveStockLocationRequest.class,
                StockTransferRequest.class, StockReturnRequest.class,
                PairedStockMovementResponse.class, CreateAssetTransferRequest.class,
                TransferDecisionRequest.class, CancelTransferRequest.class,
                DispatchTransferRequest.class, AcceptTransferRequest.class,
                ReturnTransferRequest.class, CloseTransferReturnRequest.class,
                ConvertTransferRequest.class, AssetTransferApprovalDto.class,
                AssetTransferDto.class, AssetTransferListResponse.class,
                AssetTransferDetailDto.class)) {
            assertTrue(dtoClass.isRecord(), dtoClass.getSimpleName() + " must be an immutable Java record");
            for (Method method : dtoClass.getDeclaredMethods()) {
                assertFalse(method.getName().startsWith("set"),
                        dtoClass.getSimpleName() + " must not expose mutator: " + method.getName());
            }
        }

        // 3. Reject client-supplied derivedAvailability via FAIL_ON_UNKNOWN_PROPERTIES
        assertThrows(UnrecognizedPropertyException.class, () -> mapper.readValue("""
                {
                  "targetDepartmentId": 10,
                  "targetLocationId": 20,
                  "assetIds": [1],
                  "derivedAvailability": {"allocationEligibility": "AVAILABLE"}
                }
                """, AllocateIndividualAssetsRequest.class));
        assertThrows(UnrecognizedPropertyException.class, () -> mapper.readValue("""
                {
                  "targetLocationId": 20,
                  "derivedAvailability": {"allocationEligibility": "AVAILABLE"}
                }
                """, MoveAssetLocationRequest.class));

        // 4. Backward-compatible omission of optional fields deserializes cleanly as null / empty
        AllocateIndividualAssetsRequest minimalAlloc = mapper.readValue("""
                {
                  "targetDepartmentId": 10,
                  "targetLocationId": 20,
                  "assetIds": [5]
                }
                """, AllocateIndividualAssetsRequest.class);
        assertNull(minimalAlloc.batchCode());
        assertNull(minimalAlloc.targetCustodianUserId());
        assertNull(minimalAlloc.reason());
        assertEquals(List.of(5L), minimalAlloc.assetIds());

        CreateAssetTransferRequest minimalTransfer = mapper.readValue("""
                {
                  "assetId": 5,
                  "transferMode": "PERMANENT",
                  "destinationDepartmentId": 11,
                  "destinationLocationId": 25,
                  "reason": "Reassignment"
                }
                """, CreateAssetTransferRequest.class);
        assertNull(minimalTransfer.destinationCustodianUserId());
        assertNull(minimalTransfer.expectedReturnDate());

        TransferDecisionRequest minimalDecision = mapper.readValue("""
                {
                  "requiredParty": "ASSET_MANAGER",
                  "decision": "APPROVE"
                }
                """, TransferDecisionRequest.class);
        assertNull(minimalDecision.notes());
        assertNull(minimalDecision.expectedVersion());
    }
}
