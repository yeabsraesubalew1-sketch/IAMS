package et.edu.dbu.iams.server.db;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Explicit JDBC transaction boundary manager guaranteeing atomic commit/rollback
 * and deterministic connection cleanup.
 */
public final class TransactionManager {

    private final DataSource dataSource;

    public TransactionManager(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
    }

    public <T> T executeInTransaction(TransactionCallback<T> action) {
        Objects.requireNonNull(action, "action must not be null");
        try (Connection connection = dataSource.getConnection()) {
            boolean originalAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                T result = action.execute(connection);
                connection.commit();
                return result;
            } catch (Throwable ex) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackEx) {
                    ex.addSuppressed(rollbackEx);
                }
                if (ex instanceof RuntimeException runtimeEx) {
                    throw runtimeEx;
                }
                if (ex instanceof Error err) {
                    throw err;
                }
                throw new DatabaseException("Transaction failed and was rolled back.", ex);
            } finally {
                try {
                    if (!connection.isClosed()) {
                        connection.setAutoCommit(originalAutoCommit);
                    }
                } catch (SQLException ignored) {
                    // Connection will be closed/discarded by try-with-resources.
                }
            }
        } catch (SQLException ex) {
            throw new DatabaseException("Failed to acquire or manage database transaction.", ex);
        }
    }

    public void executeVoid(TransactionVoidCallback action) {
        Objects.requireNonNull(action, "action must not be null");
        executeInTransaction(connection -> {
            action.execute(connection);
            return null;
        });
    }

    @FunctionalInterface
    public interface TransactionCallback<T> {
        T execute(Connection connection) throws Exception;
    }

    @FunctionalInterface
    public interface TransactionVoidCallback {
        void execute(Connection connection) throws Exception;
    }
}
