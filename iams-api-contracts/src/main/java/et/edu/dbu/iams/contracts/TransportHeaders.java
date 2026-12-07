package et.edu.dbu.iams.contracts;

/**
 * Shared HTTP transport header and media-type constants.
 */
public final class TransportHeaders {

    public static final String REQUEST_ID = "X-Request-ID";
    public static final String BOOTSTRAP_CHALLENGE = "X-IAMS-Bootstrap-Challenge";
    public static final String CONTENT_TYPE_JSON = "application/json; charset=UTF-8";

    private TransportHeaders() {
    }
}
