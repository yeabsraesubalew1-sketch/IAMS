package et.edu.dbu.iams.server.integration;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.VerificationState;
import et.edu.dbu.iams.server.catalogue.AssetCategoryRecord;
import et.edu.dbu.iams.server.catalogue.AssetTypeRecord;
import et.edu.dbu.iams.server.inventory.IndividualAssetRecord;
import et.edu.dbu.iams.server.organization.DepartmentRecord;
import et.edu.dbu.iams.server.organization.LocationRecord;
import et.edu.dbu.iams.server.user.UserAccountRecord;

import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * M04-owned transactional SPI boundary through which future modules (M05–M10) mutate
 * {@code individual_asset} state dimensions inside their {@code TransactionManager} transaction.
 *
 * <p>Enforces the approved global lock hierarchy
 * ({@code user_account (ASC) -> location (ASC) -> department (ASC) -> individual_asset (ASC)}),
 * active user/location/department validation for active/assigned inventory, and all orthogonal
 * state/pool/retirement invariants without ever acquiring user, location, or department locks
 * after asset locks.
 *
 * <p><strong>Enforceable caller contract:</strong>
 * <ul>
 *   <li>Callers executing {@link #updateAssetState(Connection, AssetStateMutation)} directly inside
 *   a transaction without prior {@code individual_asset} locks get full automatic canonical parent-to-child
 *   locking inside {@code updateAssetState}.</li>
 *   <li>Callers that pre-lock assets before inspecting and mutating them MUST pre-lock all planned
 *   parent dependencies ({@code actingUserIds} for the mutating actor such as {@code updatedByUserId},
 *   optional additional {@code userIds}, {@code targetCustodianUserIds}, {@code targetLocationIds},
 *   and {@code targetDepartmentIds}) together with {@code assetIds} via
 *   {@link #lockDependenciesAndAssetsForUpdate(Connection, AssetLockRequest)} so every parent lock
 *   is acquired strictly before any {@code individual_asset} lock and actor authorization is
 *   re-verified under row locks.</li>
 * </ul>
 */
public interface InventoryAssetLifecycleGateway {

    /**
     * Convenience pre-lock for read/inspect flows that do not introduce new user, location, or
     * department assignments: locks each asset's current custodian ({@code user_account ASC}), current
     * location ({@code location ASC}, verified {@code ACTIVE} for non-retired assets), and current
     * responsible department ({@code department ASC}), then locks {@code assetIds} in ascending
     * {@code asset_id ASC} order using {@code FOR UPDATE}. Callers that subsequently mutate assets must
     * use {@link #lockDependenciesAndAssetsForUpdate(Connection, AssetLockRequest)} with explicit
     * {@code actingUserIds}.
     */
    List<IndividualAssetRecord> lockAssetsForUpdate(Connection connection, List<Long> assetIds);

    /**
     * Convenience pre-lock adding destination {@code targetLocationIds} (validated {@code ACTIVE})
     * alongside existing asset custodian, location, and department dependencies in canonical
     * {@code user_account ASC -> location ASC -> department ASC -> individual_asset ASC} order.
     * Callers that also introduce an acting user ({@code updatedByUserId}), new custodian, or new
     * department must use {@link #lockDependenciesAndAssetsForUpdate(Connection, AssetLockRequest)}.
     */
    List<IndividualAssetRecord> lockActiveLocationsAndAssetsForUpdate(
            Connection connection,
            List<Long> targetLocationIds,
            List<Long> assetIds
    );

    /**
     * Pre-locks all caller-supplied and pre-existing parent dependencies together with {@code assetIds}
     * in canonical global lock order:
     * {@code user_account (ASC) -> location (ASC) -> department (ASC) -> individual_asset (ASC)},
     * validating after acquiring row locks that every user in {@code actingUserIds} is
     * {@code ACTIVE} (throwing {@code 403 FORBIDDEN} before locking downstream tables if deactivated),
     * every target custodian is {@code ACTIVE} (throwing {@code 409 CONFLICT} if deactivated), and
     * every target location, non-retired current location, and target department is {@code ACTIVE}
     * (throwing {@code 409 CONFLICT} on archived dependencies or concurrent parent shifts).
     */
    List<IndividualAssetRecord> lockDependenciesAndAssetsForUpdate(
            Connection connection,
            AssetLockRequest request
    );

    /**
     * Additive typed pre-lock for M05 workflows enforcing canonical
     * {@code user_account ASC (2) -> asset_category ASC (3) -> asset_type ASC (4) -> location ASC (10)
     * -> department ASC (11) -> individual_asset ASC (13)} ordering, non-locking pre-reads before any locks,
     * and strict pre-read-vs-locked drift checks with zero late lower-level locks.
     */
    TypedAssetLockResult lockDependenciesAndTypesForUpdate(
            Connection connection,
            TypedAssetLockRequest request
    );

    String SYSTEM_SCHEDULER_USERNAME = "__iams_system_scheduler__";

    /**
     * Validates and applies a state mutation to an individual asset on the caller's transaction
     * connection, executing non-locking pre-reads first, then locking affected
     * {@code user_account (ASC) -> location (ASC) -> department (ASC) -> individual_asset (ASC)},
     * validating that the locked {@code updatedByUserId} actor is still {@code ACTIVE}
     * ({@code 403 FORBIDDEN} if deactivated), verifying pre-read dependencies against the locked
     * asset row, validating active custodian, location, and department rules, and updating
     * {@code individual_asset}.
     */
    IndividualAssetRecord updateAssetState(Connection connection, AssetStateMutation mutation);

    /**
     * Applies a state mutation against an asset already locked via {@link #lockDependenciesAndTypesForUpdate}
     * with ZERO additional {@code SELECT ... FOR UPDATE} calls, preserving top-down lock order after Level 14/15 writes.
     */
    IndividualAssetRecord updatePreLockedAssetState(
            Connection connection,
            TypedAssetLockResult preLocked,
            AssetStateMutation mutation
    );

    /**
     * Releases a Central Pool {@code RESERVED -> UNALLOCATED} hold on behalf of the non-login
     * system scheduler account ({@code __iams_system_scheduler__}) for {@code FR-PRV-07} expiry.
     * Caller must already hold Level 2..13 locks on the asset and system user.
     */
    IndividualAssetRecord releaseReservedAssetBySystem(
            Connection connection,
            TypedAssetLockResult preLocked,
            long assetId,
            long systemUserId,
            Instant updatedAtUtc
    );

    record AssetLockRequest(
            List<Long> actingUserIds,
            List<Long> userIds,
            List<Long> targetCustodianUserIds,
            List<Long> targetLocationIds,
            List<Long> targetDepartmentIds,
            List<Long> assetIds
    ) {
        public AssetLockRequest {
            actingUserIds = actingUserIds == null ? List.of() : List.copyOf(actingUserIds);
            userIds = userIds == null ? List.of() : List.copyOf(userIds);
            targetCustodianUserIds = targetCustodianUserIds == null ? List.of() : List.copyOf(targetCustodianUserIds);
            targetLocationIds = targetLocationIds == null ? List.of() : List.copyOf(targetLocationIds);
            targetDepartmentIds = targetDepartmentIds == null ? List.of() : List.copyOf(targetDepartmentIds);
            assetIds = assetIds == null ? List.of() : List.copyOf(assetIds);
        }

        public AssetLockRequest(
                List<Long> actingUserIds,
                List<Long> targetCustodianUserIds,
                List<Long> targetLocationIds,
                List<Long> targetDepartmentIds,
                List<Long> assetIds
        ) {
            this(actingUserIds, List.of(), targetCustodianUserIds, targetLocationIds, targetDepartmentIds, assetIds);
        }
    }

    record TypedAssetLockRequest(
            List<Long> actingUserIds,
            List<Long> userIds,
            List<Long> targetCustodianUserIds,
            List<Long> categoryIds,
            List<Long> assetTypeIds,
            List<Long> targetLocationIds,
            List<Long> targetDepartmentIds,
            List<Long> assetIds
    ) {
        public TypedAssetLockRequest {
            actingUserIds = actingUserIds == null ? List.of() : List.copyOf(actingUserIds);
            userIds = userIds == null ? List.of() : List.copyOf(userIds);
            targetCustodianUserIds = targetCustodianUserIds == null ? List.of() : List.copyOf(targetCustodianUserIds);
            categoryIds = categoryIds == null ? List.of() : List.copyOf(categoryIds);
            assetTypeIds = assetTypeIds == null ? List.of() : List.copyOf(assetTypeIds);
            targetLocationIds = targetLocationIds == null ? List.of() : List.copyOf(targetLocationIds);
            targetDepartmentIds = targetDepartmentIds == null ? List.of() : List.copyOf(targetDepartmentIds);
            assetIds = assetIds == null ? List.of() : List.copyOf(assetIds);
        }
    }

    record TypedAssetLockResult(
            List<IndividualAssetRecord> assets,
            Map<Long, AssetCategoryRecord> categories,
            Map<Long, AssetTypeRecord> assetTypes,
            Map<Long, UserAccountRecord> users,
            Map<Long, LocationRecord> locations,
            Map<Long, DepartmentRecord> departments
    ) {
        public TypedAssetLockResult {
            assets = assets == null ? List.of() : List.copyOf(assets);
            categories = categories == null ? Map.of() : Map.copyOf(categories);
            assetTypes = assetTypes == null ? Map.of() : Map.copyOf(assetTypes);
            users = users == null ? Map.of() : Map.copyOf(users);
            locations = locations == null ? Map.of() : Map.copyOf(locations);
            departments = departments == null ? Map.of() : Map.copyOf(departments);
        }
    }

    record AssetStateMutation(
            long assetId,
            OperationalState operationalState,
            AssetCondition condition,
            AllocationState allocationState,
            boolean reviewerHoldActive,
            String reviewerHoldReason,
            Long responsibleDepartmentId,
            Long individualCustodianUserId,
            long locationId,
            VerificationState verificationState,
            Instant lastVerifiedAtUtc,
            Instant retiredAtUtc,
            long updatedByUserId,
            Instant updatedAtUtc
    ) {
    }
}
