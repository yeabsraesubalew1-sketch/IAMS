package et.edu.dbu.iams.contracts;

import java.util.List;

public record Stage2DecisionRequest(
        long expectedVersion,
        ProvisionDecision decision,
        String reason,
        List<Stage2LineDecision> lineDecisions
) {
    public Stage2DecisionRequest {
        lineDecisions = lineDecisions == null ? List.of() : List.copyOf(lineDecisions);
    }

    public record Stage2LineDecision(long lineId, int approvedQuantity) {
    }
}
