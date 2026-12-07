package et.edu.dbu.iams.contracts;

/**
 * Result of deactivating a user account, including escalated open workflow item count.
 */
public record DeactivateUserResponse(
        UserSummaryDto user,
        int escalatedWorkflowItemCount
) {
}
