package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.util.List;

/**
 * Cross-module transactional guard querying active individual asset custody.
 * Future owning custody module implements this against {@code individual_asset} using
 * {@code FOR UPDATE} on the caller's active JDBC transaction connection.
 */
public interface ActiveCustodyQuery {

    /**
     * Locks and returns active asset tags for which {@code userId} is currently
     * the individual custodian ({@code operational_state <> 'RETIRED'}).
     */
    List<String> findAndLockActiveCustodyTags(Connection connection, long userId);
}
