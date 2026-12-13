package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;

import java.sql.Connection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Immutable split-phase M03 consumption handle tying locked acquisition-line consumption
 * to its pending M03 audit descriptors and enforcing exactly-once audit append on the same
 * JDBC {@link Connection}, actor, and request ID.
 */
public final class AcquisitionRegistrationConsumptionResult {

    private final AcquisitionLineProvenance provenance;
    private final int consumedQuantity;
    private final List<PendingRegistrationAudit> pendingAudits;
    private final Connection transactionConnection;
    private final long actorUserId;
    private final String actorInstitutionalPersonIdCanonical;
    private final String requestId;
    private final AtomicBoolean auditsAppended = new AtomicBoolean(false);

    public AcquisitionRegistrationConsumptionResult(
            AcquisitionLineProvenance provenance,
            int consumedQuantity,
            List<PendingRegistrationAudit> pendingAudits,
            Connection transactionConnection,
            AuthenticatedPrincipal actor,
            String requestId
    ) {
        this.provenance = Objects.requireNonNull(provenance, "provenance must not be null");
        if (consumedQuantity <= 0) {
            throw new IllegalArgumentException("consumedQuantity must be positive");
        }
        this.consumedQuantity = consumedQuantity;
        this.pendingAudits = pendingAudits == null ? List.of() : List.copyOf(pendingAudits);
        this.transactionConnection = Objects.requireNonNull(
                transactionConnection, "transactionConnection must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        this.actorUserId = actor.userId();
        this.actorInstitutionalPersonIdCanonical = Objects.requireNonNull(
                actor.institutionalPersonIdCanonical(), "actor institutionalPersonIdCanonical must not be null");
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        this.requestId = requestId;
    }

    public AcquisitionLineProvenance provenance() {
        return provenance;
    }

    public int consumedQuantity() {
        return consumedQuantity;
    }

    public List<PendingRegistrationAudit> pendingAudits() {
        return pendingAudits;
    }

    public long actorUserId() {
        return actorUserId;
    }

    public String requestId() {
        return requestId;
    }

    public boolean areAuditsAppended() {
        return auditsAppended.get();
    }

    /**
     * Atomically verifies transaction context identity and transitions this consumption result to appended state
     * so M03 pending audits execute at most once for the exact originating transaction, actor, and request.
     */
    public void consumeAppendToken(
            Connection connection,
            AuthenticatedPrincipal actor,
            String requestId
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        if (requestId == null || requestId.isBlank()) {
            throw new IllegalArgumentException("requestId must not be blank");
        }
        if (connection != this.transactionConnection) {
            throw new IllegalStateException(
                    "M03 registration audit append must execute on the exact originating JDBC connection.");
        }
        if (actor.userId() != this.actorUserId
                || !Objects.equals(actor.institutionalPersonIdCanonical(), this.actorInstitutionalPersonIdCanonical)) {
            throw new IllegalStateException(
                    "M03 registration audit append actor does not match the consuming actor.");
        }
        if (!Objects.equals(requestId, this.requestId)) {
            throw new IllegalStateException(
                    "M03 registration audit append requestId does not match the consuming request.");
        }
        if (!auditsAppended.compareAndSet(false, true)) {
            throw new IllegalStateException(
                    "M03 registration audit events have already been appended for this consumption.");
        }
    }
}
