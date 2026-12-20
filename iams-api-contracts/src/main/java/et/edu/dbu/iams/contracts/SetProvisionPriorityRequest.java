package et.edu.dbu.iams.contracts;

public record SetProvisionPriorityRequest(
        long expectedVersion,
        int priorityRank,
        String justification
) {
}
