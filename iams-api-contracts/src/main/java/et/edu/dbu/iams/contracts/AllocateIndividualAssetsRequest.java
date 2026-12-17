package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Atomic Central Pool allocation request for {@code 1..N} individually tracked assets
 * ({@code POST /api/v1/inventory/allocations}, separated from quantity stock per OD-M05-13).
 *
 * <p><b>Duplicate Submission Boundary (OD-M05-12):</b> Optional {@code batchCode} provides
 * duplicate-submission conflict protection only (returning HTTP {@code 409 CONFLICT} on collision
 * with an existing {@code bulk_allocation_batch.batch_code}). It does <em>not</em> provide full
 * response-replay idempotency.
 *
 * @param batchCode optional normalized batch code ({@code 409 CONFLICT} duplicate rejection only)
 * @param targetDepartmentId active destination department ID
 * @param targetLocationId active physical destination location ID
 * @param targetCustodianUserId optional destination custodian unless {@code mandatory_custodian} applies
 * @param reason optional allocation justification
 * @param assetIds ordered list of {@code 1..N} unallocated asset IDs (defensively copied as immutable)
 */
public record AllocateIndividualAssetsRequest(
        String batchCode,
        Long targetDepartmentId,
        Long targetLocationId,
        Long targetCustodianUserId,
        String reason,
        List<Long> assetIds
) {
    public AllocateIndividualAssetsRequest {
        assetIds = ContractCollections.immutableList(assetIds);
    }
}
