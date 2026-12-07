package et.edu.dbu.iams.server.authorization;

import et.edu.dbu.iams.server.audit.AuditCategory;
import et.edu.dbu.iams.server.audit.AuditEvent;
import et.edu.dbu.iams.server.audit.AuditWriter;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.db.TransactionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Persists {@code AUTHORIZATION_DENIAL} and authentication failure/throttle audit events
 * in an independent short transaction so denial evidence survives rejected/rolled-back operations.
 */
public class AuthorizationDenialRecorder {

    private static final Logger log = LoggerFactory.getLogger(AuthorizationDenialRecorder.class);

    private final TransactionManager transactionManager;
    private final AuditWriter auditWriter;

    public AuthorizationDenialRecorder(TransactionManager transactionManager, AuditWriter auditWriter) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.auditWriter = Objects.requireNonNull(auditWriter, "auditWriter must not be null");
    }

    public void recordAuthorizationDenial(
            AuthenticatedPrincipal principal,
            String actionType,
            String targetEntityType,
            String targetEntityId,
            String reasonCode,
            String reasonMessage,
            String requestId
    ) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("reasonCode", reasonCode);
        AuditEvent event = AuditEvent.builder()
                .occurredAt(Instant.now())
                .actorType(principal != null ? "USER" : "ANONYMOUS")
                .actingUserId(principal != null ? principal.userId() : null)
                .institutionalPersonId(principal != null ? principal.institutionalPersonId() : null)
                .category(AuditCategory.AUTHORIZATION_DENIAL)
                .actionType(actionType)
                .targetEntityType(targetEntityType)
                .targetEntityId(targetEntityId)
                .afterSummary(summary)
                .reason(reasonMessage)
                .requestId(requestId)
                .build();
        appendInIndependentTransaction(event);
    }

    public void recordAnonymousDenial(
            AuditCategory category,
            String actionType,
            String targetEntityType,
            String targetEntityId,
            Map<String, Object> summary,
            String reasonMessage,
            String requestId
    ) {
        AuditEvent event = AuditEvent.builder()
                .occurredAt(Instant.now())
                .actorType("ANONYMOUS")
                .actingUserId(null)
                .institutionalPersonId(null)
                .category(category)
                .actionType(actionType)
                .targetEntityType(targetEntityType)
                .targetEntityId(targetEntityId)
                .afterSummary(summary)
                .reason(reasonMessage)
                .requestId(requestId)
                .build();
        appendInIndependentTransaction(event);
    }

    public void appendInIndependentTransaction(AuditEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        try {
            transactionManager.executeVoid(conn -> auditWriter.append(conn, event));
        } catch (RuntimeException ex) {
            log.error("CRITICAL: Failed to persist mandatory security audit event (category={}, actionType={}, requestId={}).",
                    event.category(), event.actionType(), event.requestId(), ex);
            throw ex;
        }
    }
}
