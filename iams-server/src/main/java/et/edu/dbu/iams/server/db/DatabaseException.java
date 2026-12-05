package et.edu.dbu.iams.server.db;

/**
 * Unchecked exception representing database connectivity, migration, or transaction errors.
 */
public class DatabaseException extends RuntimeException {

    public DatabaseException(String message) {
        super(message);
    }

    public DatabaseException(String message, Throwable cause) {
        super(message, cause);
    }
}
