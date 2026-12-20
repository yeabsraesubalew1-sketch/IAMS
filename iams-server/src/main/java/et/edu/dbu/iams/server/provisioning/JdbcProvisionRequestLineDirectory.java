package et.edu.dbu.iams.server.provisioning;

import et.edu.dbu.iams.contracts.ProvisionApprovalState;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.ProvisionRequestLineDirectory;
import et.edu.dbu.iams.server.integration.ProvisionRequestLineSummary;

import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Live M06 implementation of M03 {@link ProvisionRequestLineDirectory} replacing
 * {@code FailClosedProvisionRequestLineDirectory}. Acquires {@code 15c -> 15d FOR SHARE}
 * inside {@code AcquisitionService.createAcquisition}'s documented insertion/FK exception.
 */
public final class JdbcProvisionRequestLineDirectory implements ProvisionRequestLineDirectory {

    private final ProvisionRepository repository;

    public JdbcProvisionRequestLineDirectory(ProvisionRepository repository) {
        this.repository = Objects.requireNonNull(repository);
    }

    @Override
    public ProvisionRequestLineSummary validateApprovedLine(
            Connection connection,
            long provisionRequestLineId,
            long assetTypeId
    ) {
        ProvisionRepository.LineRow preLine = repository.findLineById(connection, provisionRequestLineId)
                .orElseThrow(() -> ApiException.notFound("Provision request line not found: " + provisionRequestLineId));
        ProvisionRepository.RequestRow request = repository.lockRequestById(connection, preLine.requestId(), true)
                .orElseThrow(() -> ApiException.notFound("Parent provision request not found."));
        ProvisionRepository.LineRow line = repository.lockLinesAscending(
                connection, List.of(provisionRequestLineId), true).get(provisionRequestLineId);
        if (line == null || line.removed() || line.requestId() != request.requestId()) {
            throw ApiException.conflict("Provision request line changed concurrently; retry transaction.");
        }
        if (request.approvalState() != ProvisionApprovalState.APPROVED
                && request.approvalState() != ProvisionApprovalState.PARTIALLY_APPROVED) {
            throw ApiException.conflict(
                    "Acquisition lines may only link to APPROVED or PARTIALLY_APPROVED provision requests.");
        }
        if (line.approvedQuantity() <= 0 || line.remainingQuantity() <= 0) {
            throw ApiException.conflict(
                    "Acquisition lines may only link to provision request lines with remaining unfulfilled quantity.");
        }
        if (line.assetTypeId() == null || line.assetTypeId() != assetTypeId) {
            throw ApiException.validation(
                    "Acquisition line assetTypeId does not match the linked provision request line.",
                    Map.of("provisionRequestLineId", provisionRequestLineId)
            );
        }
        return new ProvisionRequestLineSummary(
                line.provisionRequestLineId(),
                line.assetTypeId(),
                request.approvalState().name()
        );
    }
}
