package et.edu.dbu.iams.contracts;

/**
 * Optional request payload supplying an audit reason when archiving an organizational entity.
 */
public record ArchiveOrganizationRequest(
        String reason
) {
}
