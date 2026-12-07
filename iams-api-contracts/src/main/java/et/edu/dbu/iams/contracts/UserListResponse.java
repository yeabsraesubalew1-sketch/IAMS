package et.edu.dbu.iams.contracts;

import java.util.List;

/**
 * Collection envelope for account listing and search responses.
 */
public record UserListResponse(List<UserSummaryDto> users) {

    public UserListResponse {
        users = ContractCollections.immutableList(users);
    }
}
