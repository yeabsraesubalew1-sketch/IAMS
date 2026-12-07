package et.edu.dbu.iams.server.authorization;

/**
 * Non-sensitive authorization outcome returned by {@link AuthorizationService}.
 */
public record AuthorizationDecision(
        boolean allowed,
        String reasonCode,
        String auditActionType,
        String message
) {
    public static AuthorizationDecision allow() {
        return new AuthorizationDecision(true, "ALLOWED", null, "Allowed");
    }

    public static AuthorizationDecision deny(String reasonCode, String auditActionType, String message) {
        return new AuthorizationDecision(false, reasonCode, auditActionType, message);
    }
}
