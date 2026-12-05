package et.edu.dbu.iams.server.audit;

import java.sql.Connection;

/**
 * Transactional append-only audit persistence contract. Implementations must use the
 * caller-supplied {@link Connection} and must never independently commit or roll back.
 */
public interface AuditWriter {

    void append(Connection connection, AuditEvent event) throws AuditWriteException;
}
