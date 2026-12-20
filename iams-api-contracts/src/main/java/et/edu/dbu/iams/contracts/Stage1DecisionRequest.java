package et.edu.dbu.iams.contracts;

public record Stage1DecisionRequest(
        long expectedVersion,
        ProvisionDecision decision,
        String reason
) {
}
