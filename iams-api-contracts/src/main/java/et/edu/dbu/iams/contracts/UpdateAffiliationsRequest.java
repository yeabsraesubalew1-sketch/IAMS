package et.edu.dbu.iams.contracts;

import java.util.Set;

/**
 * Request payload replacing a user's descriptive institutional affiliations.
 */
public record UpdateAffiliationsRequest(
        Set<AffiliationCode> affiliations,
        String reason
) {
    public UpdateAffiliationsRequest {
        affiliations = ContractCollections.immutableSet(affiliations);
    }
}
