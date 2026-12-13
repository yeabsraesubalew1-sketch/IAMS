package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;

import java.sql.Connection;

/**
 * Server-internal split-phase transactional SPI invoked by M04 inside M04's active {@code TransactionManager}
 * connection after M04 has verified caller authorization and acquired sorted location locks.
 * <p>
 * Phase 1 ({@link #lockAndConsumeRegistrableQuantity}) locks M03 provenance, consumes registrable quantity,
 * locks {@code asset_type.inventory_mode_locked = 1} if unlocked, and returns an immutable
 * {@link AcquisitionRegistrationConsumptionResult} with pending M03 audit descriptors without writing to
 * {@code audit_log} prematurely. Phase 2 ({@link #appendRegistrationAudits}) is invoked on the exact same
 * {@code Connection} after all M04 state and ledger writes succeed so all audit inserts execute at the tail
 * of the canonical global lock hierarchy before the outer transaction commits.
 */
public interface AcquisitionRegistrationGateway {

    /**
     * Phase 1: Locks rows in global order ({@code asset_type -> acquisition -> acquisition_line}),
     * verifies the acquisition line exists, derives authoritative inventory mode from locked M03 provenance,
     * validates it matches {@code expectedInventoryMode} and has sufficient unregistered received quantity
     * ({@code cumulative_registered_quantity + quantityDelta <= cumulative_received_quantity}),
     * increments {@code cumulative_registered_quantity}, permanently locks {@code asset_type.inventory_mode_locked = 1}
     * if unlocked, and returns an immutable handle containing pending M03 audit descriptors.
     */
    AcquisitionRegistrationConsumptionResult lockAndConsumeRegistrableQuantity(
            Connection connection,
            long acquisitionLineId,
            InventoryMode expectedInventoryMode,
            int quantityDelta,
            AuthenticatedPrincipal actor,
            String requestId
    );

    /**
     * Phase 2: Constructs and appends M03's pending audit events via {@code AuditWriter} exactly once on the
     * exact same {@link Connection}, actor, and {@code requestId} after M04's inventory/ledger writes succeed.
     */
    void appendRegistrationAudits(
            Connection connection,
            AcquisitionRegistrationConsumptionResult consumptionResult,
            AuthenticatedPrincipal actor,
            String requestId
    );
}
