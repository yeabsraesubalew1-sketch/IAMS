package et.edu.dbu.iams.server.integration;

import java.sql.Connection;
import java.util.List;

/**
 * Safe pre-M05 implementation used before V8 transfer tables exist.
 */
public final class DefaultDispatchedTransferCustodyQuery implements DispatchedTransferCustodyQuery {

    @Override
    public List<String> findAndLockDispatchedDestinationTransferCodes(Connection connection, long userId) {
        return List.of();
    }
}
