package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.StockMovementType;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.server.auth.AuthenticatedPrincipal;
import et.edu.dbu.iams.server.authorization.RolePermissionCatalog;
import et.edu.dbu.iams.server.integration.DeactivationTransferGuard;
import et.edu.dbu.iams.server.integration.DepartmentCustodyReferenceQuery;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.integration.OpenWorkflowAssignmentGateway;
import et.edu.dbu.iams.server.integration.StockLedgerGateway;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Slice 1 contract preservation and token-lifecycle unit checks.
 */
class M05Slice1ContractsAndGuardsTest {

    @Test
    void acceptedM04GatewayContractsAndOpenWorkflowFunctionalContractRemainIntact() throws NoSuchMethodException {
        // Existing InventoryAssetLifecycleGateway signatures & AssetLockRequest record components remain untouched
        assertEquals(6, InventoryAssetLifecycleGateway.AssetLockRequest.class.getRecordComponents().length);
        InventoryAssetLifecycleGateway.class.getMethod("lockAssetsForUpdate", Connection.class, List.class);
        InventoryAssetLifecycleGateway.class.getMethod(
                "lockActiveLocationsAndAssetsForUpdate", Connection.class, List.class, List.class);
        InventoryAssetLifecycleGateway.class.getMethod(
                "lockDependenciesAndAssetsForUpdate",
                Connection.class,
                InventoryAssetLifecycleGateway.AssetLockRequest.class);
        InventoryAssetLifecycleGateway.class.getMethod(
                "updateAssetState",
                Connection.class,
                InventoryAssetLifecycleGateway.AssetStateMutation.class);

        // Existing StockLedgerGateway signatures remain untouched
        StockLedgerGateway.class.getMethod(
                "recordSingleBucketMovement", Connection.class, StockLedgerGateway.SingleBucketMovementCommand.class);
        StockLedgerGateway.class.getMethod(
                "recordPairedMovement", Connection.class, StockLedgerGateway.PairedMovementCommand.class);

        // OpenWorkflowAssignmentGateway remains usable as a functional interface for existing test lambdas
        OpenWorkflowAssignmentGateway lambda = (conn, uid, roles) -> List.of("MNT-1");
        assertEquals(List.of("MNT-1"), lambda.findAndLockOpenAssignments(null, 1L, Set.of()));

        // Unified DeactivationTransferGuard contract
        DeactivationTransferGuard.DeactivationTransferCheck check =
                new DeactivationTransferGuard.DeactivationTransferCheck(1L, "DBU-1", true, true, Set.of(10L));
        assertTrue(check.checkDispatchedDestinationCustody());
        assertTrue(check.checkSupervisorResponsibilities());
        assertEquals(Set.of(10L), check.targetUserDepartmentIds());

        // TypedAssetLockRequest defensive normalization
        InventoryAssetLifecycleGateway.TypedAssetLockRequest req =
                new InventoryAssetLifecycleGateway.TypedAssetLockRequest(
                        null, List.of(2L), null, null, List.of(5L), null, List.of(9L), List.of(11L));
        assertTrue(req.actingUserIds().isEmpty());
        assertEquals(List.of(2L), req.userIds());
        assertEquals(List.of(5L), req.assetTypeIds());
        assertEquals(List.of(9L), req.targetDepartmentIds());
        assertEquals(List.of(11L), req.assetIds());
        assertThrows(UnsupportedOperationException.class, () -> req.assetIds().add(99L));

        // DepartmentCustodyReferences distinction
        DepartmentCustodyReferenceQuery.DepartmentCustodyReferences empty =
                DepartmentCustodyReferenceQuery.DepartmentCustodyReferences.empty();
        assertTrue(empty.isEmpty());
        assertFalse(new DepartmentCustodyReferenceQuery.DepartmentCustodyReferences(
                List.of(), List.of("AST-2"), List.of(), List.of()).isEmpty());
    }

    @Test
    void preparedPairedMovementEnforcesSingleUseAndConnectionAndTransactionState() throws Exception {
        Connection connA = stubConnection(false, false);
        Connection connB = stubConnection(false, false);
        Connection autoCommitConn = stubConnection(false, true);

        Instant now = Instant.parse("2026-12-17T17:00:00Z");
        QuantityStockBucketRecord source = new QuantityStockBucketRecord(
                10L, 4L, 1L, null, 0L, 20, 0, VerificationState.PENDING, null, now, now);
        QuantityStockBucketRecord dest = new QuantityStockBucketRecord(
                11L, 4L, 2L, 3L, 3L, 0, 0, VerificationState.PENDING, null, now, now);
        AuthenticatedPrincipal actor = new AuthenticatedPrincipal(
                1L, 5L, "DBU-5", "DBU-5", "mgr", "Manager", 1L,
                Set.of(OperationalRoleCode.ASSET_MANAGER), Set.of(AffiliationCode.EMPLOYEE),
                Set.of(), null, RolePermissionCatalog.capabilitiesForRoles(Set.of(OperationalRoleCode.ASSET_MANAGER)), 30);

        StockLedgerGateway.PreparedPairedMovement token = new StockLedgerGateway.PreparedPairedMovement(
                connA, 2L, 4L, source, dest, true, StockMovementType.ALLOCATION, 5, null, null, actor, now);

        assertFalse(token.isConsumed());
        assertThrows(IllegalStateException.class, () -> token.validateAndConsumeFor(connB));
        assertFalse(token.isConsumed());

        StockLedgerGateway.PreparedPairedMovement autoToken = new StockLedgerGateway.PreparedPairedMovement(
                autoCommitConn, 2L, 4L, source, dest, false, StockMovementType.ALLOCATION, 5, null, null, actor, now);
        assertThrows(IllegalStateException.class, () -> autoToken.validateAndConsumeFor(autoCommitConn));
        assertFalse(autoToken.isConsumed());

        token.validateAndConsumeFor(connA);
        assertTrue(token.isConsumed());
        assertThrows(IllegalStateException.class, () -> token.validateAndConsumeFor(connA));
    }

    private static Connection stubConnection(boolean closed, boolean autoCommit) {
        return (Connection) Proxy.newProxyInstance(
                M05Slice1ContractsAndGuardsTest.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isClosed" -> closed;
                    case "getAutoCommit" -> autoCommit;
                    default -> null;
                }
        );
    }
}
