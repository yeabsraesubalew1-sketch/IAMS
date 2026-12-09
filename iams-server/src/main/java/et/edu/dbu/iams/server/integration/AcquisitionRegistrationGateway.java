package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;

import java.sql.Connection;

/**
 * Server-internal transactional SPI invoked by M04 inside M04's active {@code TransactionManager}
 * connection after M04 has verified caller authorization for inventory registration.
 * M03 owns line provenance, received-quantity ceiling enforcement, inventory mode locking,
 * and M03 provenance auditing; M04 exclusively owns M04 authorization and tag uniqueness.
 */
public interface AcquisitionRegistrationGateway {

    /**
     * Locks rows in global order ({@code asset_type -> acquisition -> acquisition_line}),
     * verifies the acquisition line exists, matches {@code expectedInventoryMode}, and has sufficient
     * unregistered received quantity ({@code cumulative_registered_quantity + quantityDelta <= cumulative_received_quantity}),
     * increments {@code cumulative_registered_quantity}, permanently locks {@code asset_type.inventory_mode_locked = 1}
     * if unlocked, and appends M03 provenance audit events on the caller's transaction connection.
     */
    AcquisitionLineProvenance lockAndConsumeRegistrableQuantity(
            Connection connection,
            long acquisitionLineId,
            InventoryMode expectedInventoryMode,
            int quantityDelta,
            AuthenticatedPrincipal actor,
            String requestId
    );
}
