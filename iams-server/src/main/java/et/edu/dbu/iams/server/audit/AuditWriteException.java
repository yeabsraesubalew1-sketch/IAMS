package et.edu.dbu.iams.server.audit;

/**
 * Exception raised when persisting an audit record fails.
 */
public class AuditWriteException extends Exception {

    public AuditWriteException(String message) {
        super(message);
    }

    public AuditWriteException(String message, Throwable cause) {
        super(message, cause);
    }
}
