package et.edu.dbu.iams.server.inventory;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.ApiErrorCodes;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.server.catalogue.AssetCategoryRecord;
import et.edu.dbu.iams.server.catalogue.AssetCategoryRepository;
import et.edu.dbu.iams.server.catalogue.AssetTypeRecord;
import et.edu.dbu.iams.server.catalogue.AssetTypeRepository;
import et.edu.dbu.iams.server.error.ApiException;
import et.edu.dbu.iams.server.integration.InventoryAssetLifecycleGateway;
import et.edu.dbu.iams.server.organization.DepartmentRecord;
import et.edu.dbu.iams.server.organization.DepartmentRepository;
import et.edu.dbu.iams.server.organization.LocationRecord;
import et.edu.dbu.iams.server.organization.LocationRepository;
import et.edu.dbu.iams.server.user.UserAccountRecord;
import et.edu.dbu.iams.server.user.UserAccountRepository;

import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Concrete M04 implementation of {@link InventoryAssetLifecycleGateway} enforcing the global lock
 * hierarchy ({@code user_account (ASC) -> location (ASC) -> department (ASC) -> individual_asset (ASC)}),
 * active acting-user ({@code 403 FORBIDDEN}), target-custodian ({@code 409 CONFLICT}), location, and
 * department validation under row locks, pre-read-vs-locked dependency verification, and all
 * orthogonal state/pool/retirement invariants.
 */
public final class JdbcInventoryAssetLifecycleGateway implements InventoryAssetLifecycleGateway {

    private final IndividualAssetRepository individualAssetRepository;
    private final LocationRepository locationRepository;
    private final UserAccountRepository userAccountRepository;
    private final DepartmentRepository departmentRepository;
    private final AssetCategoryRepository assetCategoryRepository;
    private final AssetTypeRepository assetTypeRepository;

    public JdbcInventoryAssetLifecycleGateway(IndividualAssetRepository individualAssetRepository) {
        this(
                individualAssetRepository,
                new LocationRepository(),
                new UserAccountRepository(),
                new DepartmentRepository(),
                new AssetCategoryRepository(),
                new AssetTypeRepository()
        );
    }

    public JdbcInventoryAssetLifecycleGateway(
            IndividualAssetRepository individualAssetRepository,
            LocationRepository locationRepository
    ) {
        this(
                individualAssetRepository,
                locationRepository,
                new UserAccountRepository(),
                new DepartmentRepository(),
                new AssetCategoryRepository(),
                new AssetTypeRepository()
        );
    }

    public JdbcInventoryAssetLifecycleGateway(
            IndividualAssetRepository individualAssetRepository,
            LocationRepository locationRepository,
            UserAccountRepository userAccountRepository,
            DepartmentRepository departmentRepository
    ) {
        this(
                individualAssetRepository,
                locationRepository,
                userAccountRepository,
                departmentRepository,
                new AssetCategoryRepository(),
                new AssetTypeRepository()
        );
    }

    public JdbcInventoryAssetLifecycleGateway(
            IndividualAssetRepository individualAssetRepository,
            LocationRepository locationRepository,
            UserAccountRepository userAccountRepository,
            DepartmentRepository departmentRepository,
            AssetCategoryRepository assetCategoryRepository,
            AssetTypeRepository assetTypeRepository
    ) {
        this.individualAssetRepository = Objects.requireNonNull(
                individualAssetRepository, "individualAssetRepository must not be null");
        this.locationRepository = Objects.requireNonNull(
                locationRepository, "locationRepository must not be null");
        this.userAccountRepository = Objects.requireNonNull(
                userAccountRepository, "userAccountRepository must not be null");
        this.departmentRepository = Objects.requireNonNull(
                departmentRepository, "departmentRepository must not be null");
        this.assetCategoryRepository = Objects.requireNonNull(
                assetCategoryRepository, "assetCategoryRepository must not be null");
        this.assetTypeRepository = Objects.requireNonNull(
                assetTypeRepository, "assetTypeRepository must not be null");
    }

    @Override
    public List<IndividualAssetRecord> lockAssetsForUpdate(Connection connection, List<Long> assetIds) {
        return lockDependenciesAndAssetsForUpdate(
                connection,
                new AssetLockRequest(List.of(), List.of(), List.of(), List.of(), assetIds)
        );
    }

    @Override
    public List<IndividualAssetRecord> lockActiveLocationsAndAssetsForUpdate(
            Connection connection,
            List<Long> targetLocationIds,
            List<Long> assetIds
    ) {
        return lockDependenciesAndAssetsForUpdate(
                connection,
                new AssetLockRequest(List.of(), List.of(), targetLocationIds, List.of(), assetIds)
        );
    }

    @Override
    public List<IndividualAssetRecord> lockDependenciesAndAssetsForUpdate(
            Connection connection,
            AssetLockRequest request
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(request, "request must not be null");

        validatePositiveIds(request.actingUserIds(), "actingUserId");
        validatePositiveIds(request.userIds(), "userId");
        validatePositiveIds(request.targetCustodianUserIds(), "individualCustodianUserId");
        validatePositiveIds(request.targetLocationIds(), "locationId");
        validatePositiveIds(request.targetDepartmentIds(), "responsibleDepartmentId");

        // 1. Non-locking pre-reads only to determine all existing parent dependencies
        List<IndividualAssetRepository.AssetLockHints> hints =
                individualAssetRepository.findLockHintsByAssetIds(connection, request.assetIds());

        Set<Long> sortedUserIds = new TreeSet<>(request.actingUserIds());
        sortedUserIds.addAll(request.userIds());
        sortedUserIds.addAll(request.targetCustodianUserIds());
        Set<Long> sortedLocationIds = new TreeSet<>(request.targetLocationIds());
        Set<Long> sortedDepartmentIds = new TreeSet<>(request.targetDepartmentIds());
        for (IndividualAssetRepository.AssetLockHints hint : hints) {
            if (hint.individualCustodianUserId() != null) {
                sortedUserIds.add(hint.individualCustodianUserId());
            }
            sortedLocationIds.add(hint.locationId());
            if (hint.responsibleDepartmentId() != null) {
                sortedDepartmentIds.add(hint.responsibleDepartmentId());
            }
        }

        // 2-4. Lock user_account ASC, validate acting users are ACTIVE (403), then validate target custodians are ACTIVE (409)
        Map<Long, UserAccountRecord> lockedUsers = lockUsersAscending(connection, sortedUserIds);
        for (Long actingUserId : request.actingUserIds()) {
            UserAccountRecord actingUser = lockedUsers.get(actingUserId);
            if (actingUser.accountStatus() != AccountStatus.ACTIVE) {
                throw new ApiException(
                        403,
                        ApiErrorCodes.FORBIDDEN,
                        "Acting user account is deactivated and is not permitted to mutate inventory.",
                        Map.of("userId", actingUserId)
                );
            }
        }
        for (Long custodianId : request.targetCustodianUserIds()) {
            UserAccountRecord custodian = lockedUsers.get(custodianId);
            if (custodian.accountStatus() != AccountStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Deactivated user account cannot be assigned as individual asset custodian.",
                        Map.of("userId", custodianId)
                );
            }
        }

        // 5. Lock location ASC and validate target locations are ACTIVE
        Map<Long, LocationRecord> lockedLocations = lockLocationsAscending(connection, sortedLocationIds);
        for (Long targetLocationId : request.targetLocationIds()) {
            LocationRecord targetLocation = lockedLocations.get(targetLocationId);
            if (targetLocation.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Physical location is archived and cannot receive or retain active individual assets.",
                        Map.of("locationId", targetLocationId)
                );
            }
        }

        // 6-7. Lock department ASC and validate target departments are ACTIVE
        Map<Long, DepartmentRecord> lockedDepartments = lockDepartmentsAscending(connection, sortedDepartmentIds);
        for (Long targetDeptId : request.targetDepartmentIds()) {
            DepartmentRecord targetDept = lockedDepartments.get(targetDeptId);
            if (targetDept.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Archived department cannot be assigned responsible custody of an individual asset.",
                        Map.of("departmentId", targetDeptId)
                );
            }
        }

        // 8-9. Lock individual_asset ASC and verify pre-read dependencies still match
        List<IndividualAssetRecord> lockedAssets = individualAssetRepository.lockByIdsForUpdate(
                connection, request.assetIds());
        for (IndividualAssetRecord asset : lockedAssets) {
            verifyLockedParentDependencies(asset, lockedUsers, lockedLocations, lockedDepartments);
            LocationRecord currentLocation = lockedLocations.get(asset.locationId());
            if (asset.operationalState() != OperationalState.RETIRED
                    && currentLocation.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Physical location is archived and cannot retain active individual assets.",
                        Map.of("assetId", asset.assetId(), "locationId", asset.locationId())
                );
            }
        }
        return lockedAssets;
    }

    @Override
    public TypedAssetLockResult lockDependenciesAndTypesForUpdate(
            Connection connection,
            TypedAssetLockRequest request
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(request, "request must not be null");

        validatePositiveIds(request.actingUserIds(), "actingUserId");
        validatePositiveIds(request.userIds(), "userId");
        validatePositiveIds(request.targetCustodianUserIds(), "individualCustodianUserId");
        validatePositiveIds(request.categoryIds(), "categoryId");
        validatePositiveIds(request.assetTypeIds(), "assetTypeId");
        validatePositiveIds(request.targetLocationIds(), "locationId");
        validatePositiveIds(request.targetDepartmentIds(), "responsibleDepartmentId");
        validatePositiveIds(request.assetIds(), "assetId");

        // 1. Non-locking pre-reads ONLY to resolve parent category/type/user/location/department hints
        List<IndividualAssetRepository.TypedAssetLockHints> hints =
                individualAssetRepository.findTypedLockHintsByAssetIds(connection, request.assetIds());
        Map<Long, IndividualAssetRepository.TypedAssetLockHints> hintsByAssetId = new LinkedHashMap<>();
        for (IndividualAssetRepository.TypedAssetLockHints hint : hints) {
            hintsByAssetId.put(hint.assetId(), hint);
        }
        Set<Long> requestedDistinctAssetIds = new TreeSet<>(request.assetIds());
        if (hintsByAssetId.size() < requestedDistinctAssetIds.size()) {
            throw ApiException.notFound("Individual asset not found.");
        }

        Map<Long, Long> requestedTypeCategories = assetTypeRepository.findCategoryIdsByTypeIds(
                connection, request.assetTypeIds());

        Set<Long> sortedUserIds = new TreeSet<>(request.actingUserIds());
        sortedUserIds.addAll(request.userIds());
        sortedUserIds.addAll(request.targetCustodianUserIds());

        Set<Long> sortedCategoryIds = new TreeSet<>(request.categoryIds());
        sortedCategoryIds.addAll(requestedTypeCategories.values());

        Set<Long> sortedAssetTypeIds = new TreeSet<>(request.assetTypeIds());
        Set<Long> sortedLocationIds = new TreeSet<>(request.targetLocationIds());
        Set<Long> sortedDepartmentIds = new TreeSet<>(request.targetDepartmentIds());

        for (IndividualAssetRepository.TypedAssetLockHints hint : hints) {
            if (hint.individualCustodianUserId() != null) {
                sortedUserIds.add(hint.individualCustodianUserId());
            }
            sortedCategoryIds.add(hint.categoryId());
            sortedAssetTypeIds.add(hint.assetTypeId());
            sortedLocationIds.add(hint.locationId());
            if (hint.responsibleDepartmentId() != null) {
                sortedDepartmentIds.add(hint.responsibleDepartmentId());
            }
        }

        // 2. Lock user_account ASC (Level 2) and validate active acting users (403) & target custodians (409)
        Map<Long, UserAccountRecord> lockedUsers = lockUsersAscending(connection, sortedUserIds);
        for (Long actingUserId : request.actingUserIds()) {
            UserAccountRecord actingUser = lockedUsers.get(actingUserId);
            if (actingUser.accountStatus() != AccountStatus.ACTIVE) {
                throw new ApiException(
                        403,
                        ApiErrorCodes.FORBIDDEN,
                        "Acting user account is deactivated and is not permitted to mutate inventory.",
                        Map.of("userId", actingUserId)
                );
            }
        }
        for (Long custodianId : request.targetCustodianUserIds()) {
            UserAccountRecord custodian = lockedUsers.get(custodianId);
            if (custodian.accountStatus() != AccountStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Deactivated user account cannot be assigned as individual asset custodian.",
                        Map.of("userId", custodianId)
                );
            }
        }

        // 3. Lock asset_category ASC (Level 3)
        Map<Long, AssetCategoryRecord> lockedCategories =
                assetCategoryRepository.lockByIdsAscendingForUpdate(connection, sortedCategoryIds);
        if (lockedCategories.size() < sortedCategoryIds.size()) {
            throw ApiException.notFound("Asset category not found.");
        }

        // 4. Lock asset_type ASC (Level 4) and verify category_id matches locked Level-3 categories
        Map<Long, AssetTypeRecord> lockedAssetTypes =
                assetTypeRepository.lockByIdsAscendingForUpdate(connection, sortedAssetTypeIds);
        if (lockedAssetTypes.size() < sortedAssetTypeIds.size()) {
            throw ApiException.notFound("Asset type not found.");
        }
        for (AssetTypeRecord lockedType : lockedAssetTypes.values()) {
            Long hintedCat = requestedTypeCategories.get(lockedType.assetTypeId());
            if ((hintedCat != null && hintedCat.longValue() != lockedType.categoryId())
                    || !lockedCategories.containsKey(lockedType.categoryId())) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Asset type category changed concurrently; retry transaction.",
                        Map.of("assetTypeId", lockedType.assetTypeId(), "categoryId", lockedType.categoryId())
                );
            }
        }

        // 5. Lock location ASC (Level 10) and validate target locations ACTIVE
        Map<Long, LocationRecord> lockedLocations = lockLocationsAscending(connection, sortedLocationIds);
        for (Long targetLocationId : request.targetLocationIds()) {
            LocationRecord targetLocation = lockedLocations.get(targetLocationId);
            if (targetLocation.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Physical location is archived and cannot receive or retain active individual assets.",
                        Map.of("locationId", targetLocationId)
                );
            }
        }

        // 6. Lock department ASC (Level 11) and validate target departments ACTIVE
        Map<Long, DepartmentRecord> lockedDepartments = lockDepartmentsAscending(connection, sortedDepartmentIds);
        for (Long targetDeptId : request.targetDepartmentIds()) {
            DepartmentRecord targetDept = lockedDepartments.get(targetDeptId);
            if (targetDept.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Archived department cannot be assigned responsible custody of an individual asset.",
                        Map.of("departmentId", targetDeptId)
                );
            }
        }

        // 7. Lock individual_asset ASC (Level 13) and compare strictly against pre-read hints (no late locks)
        List<IndividualAssetRecord> lockedAssets = individualAssetRepository.lockByIdsForUpdate(
                connection, request.assetIds());
        if (lockedAssets.size() < requestedDistinctAssetIds.size()) {
            throw ApiException.notFound("Individual asset not found.");
        }
        for (IndividualAssetRecord asset : lockedAssets) {
            IndividualAssetRepository.TypedAssetLockHints hint = hintsByAssetId.get(asset.assetId());
            if (hint == null
                    || asset.assetTypeId() != hint.assetTypeId()
                    || !lockedAssetTypes.containsKey(asset.assetTypeId())
                    || !lockedCategories.containsKey(lockedAssetTypes.get(asset.assetTypeId()).categoryId())) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Individual asset type changed concurrently; retry transaction.",
                        Map.of("assetId", asset.assetId(), "assetTypeId", asset.assetTypeId())
                );
            }
            if (asset.locationId() != hint.locationId()
                    || !Objects.equals(asset.responsibleDepartmentId(), hint.responsibleDepartmentId())
                    || !Objects.equals(asset.individualCustodianUserId(), hint.individualCustodianUserId())) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Individual asset parent dependencies changed concurrently; retry transaction.",
                        Map.of("assetId", asset.assetId())
                );
            }
            verifyLockedParentDependencies(asset, lockedUsers, lockedLocations, lockedDepartments);
            LocationRecord currentLocation = lockedLocations.get(asset.locationId());
            if (asset.operationalState() != OperationalState.RETIRED
                    && currentLocation.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Physical location is archived and cannot retain active individual assets.",
                        Map.of("assetId", asset.assetId(), "locationId", asset.locationId())
                );
            }
        }

        return new TypedAssetLockResult(
                lockedAssets,
                lockedCategories,
                lockedAssetTypes,
                lockedUsers,
                lockedLocations,
                lockedDepartments
        );
    }

    @Override
    public IndividualAssetRecord updateAssetState(Connection connection, AssetStateMutation mutation) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(mutation, "mutation must not be null");
        Objects.requireNonNull(mutation.operationalState(), "operationalState must not be null");
        Objects.requireNonNull(mutation.condition(), "condition must not be null");
        Objects.requireNonNull(mutation.allocationState(), "allocationState must not be null");
        Objects.requireNonNull(mutation.verificationState(), "verificationState must not be null");
        Objects.requireNonNull(mutation.updatedAtUtc(), "updatedAtUtc must not be null");

        if (mutation.locationId() <= 0) {
            throw ApiException.validation("locationId must be positive.", Map.of("field", "locationId"));
        }
        if (mutation.updatedByUserId() <= 0) {
            throw ApiException.validation("updatedByUserId must be positive.", Map.of("field", "updatedByUserId"));
        }
        if (mutation.individualCustodianUserId() != null && mutation.individualCustodianUserId() <= 0) {
            throw ApiException.validation(
                    "individualCustodianUserId must be positive.", Map.of("field", "individualCustodianUserId"));
        }
        if (mutation.responsibleDepartmentId() != null && mutation.responsibleDepartmentId() <= 0) {
            throw ApiException.validation(
                    "responsibleDepartmentId must be positive.", Map.of("field", "responsibleDepartmentId"));
        }

        // 1. Non-locking pre-read to determine all parent dependencies before acquiring any lock
        IndividualAssetRecord preRead = individualAssetRepository.findById(connection, mutation.assetId())
                .orElseThrow(() -> ApiException.notFound("Individual asset not found."));

        Set<Long> sortedUserIds = new TreeSet<>();
        sortedUserIds.add(mutation.updatedByUserId());
        if (preRead.individualCustodianUserId() != null) {
            sortedUserIds.add(preRead.individualCustodianUserId());
        }
        if (mutation.individualCustodianUserId() != null) {
            sortedUserIds.add(mutation.individualCustodianUserId());
        }

        Set<Long> sortedLocationIds = new TreeSet<>();
        sortedLocationIds.add(preRead.locationId());
        sortedLocationIds.add(mutation.locationId());

        Set<Long> sortedDepartmentIds = new TreeSet<>();
        if (preRead.responsibleDepartmentId() != null) {
            sortedDepartmentIds.add(preRead.responsibleDepartmentId());
        }
        if (mutation.responsibleDepartmentId() != null) {
            sortedDepartmentIds.add(mutation.responsibleDepartmentId());
        }

        // 2-4. Lock user_account rows in ascending user_id order before locations, validate acting user ACTIVE (403) & custodian ACTIVE (409)
        Map<Long, UserAccountRecord> lockedUsers = lockUsersAscending(connection, sortedUserIds);
        UserAccountRecord actingUser = lockedUsers.get(mutation.updatedByUserId());
        if (actingUser.accountStatus() != AccountStatus.ACTIVE) {
            throw new ApiException(
                    403,
                    ApiErrorCodes.FORBIDDEN,
                    "Acting user account is deactivated and is not permitted to mutate inventory.",
                    Map.of("userId", actingUser.userId(), "assetId", mutation.assetId())
            );
        }
        if (mutation.individualCustodianUserId() != null) {
            UserAccountRecord targetCustodian = lockedUsers.get(mutation.individualCustodianUserId());
            if (targetCustodian.accountStatus() != AccountStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Deactivated user account cannot be assigned as individual asset custodian.",
                        Map.of("userId", targetCustodian.userId(), "assetId", mutation.assetId())
                );
            }
        }

        // 5. Lock location rows in ascending location_id order
        Map<Long, LocationRecord> lockedLocations = lockLocationsAscending(connection, sortedLocationIds);

        // 6-7. Lock department rows in ascending department_id order & validate target department ACTIVE
        Map<Long, DepartmentRecord> lockedDepartments = lockDepartmentsAscending(connection, sortedDepartmentIds);
        if (mutation.responsibleDepartmentId() != null) {
            DepartmentRecord targetDepartment = lockedDepartments.get(mutation.responsibleDepartmentId());
            if (targetDepartment.status() != OrganizationStatus.ACTIVE) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Archived department cannot be assigned responsible custody of an individual asset.",
                        Map.of("departmentId", targetDepartment.departmentId(), "assetId", mutation.assetId())
                );
            }
        }

        // 8-9. Lock individual_asset in ascending asset_id order and verify pre-read parent dependencies
        List<IndividualAssetRecord> locked = individualAssetRepository.lockByIdsForUpdate(
                connection, List.of(mutation.assetId()));
        if (locked.isEmpty()) {
            throw ApiException.notFound("Individual asset not found.");
        }
        IndividualAssetRecord existing = locked.get(0);
        verifyLockedParentDependencies(existing, lockedUsers, lockedLocations, lockedDepartments);

        LocationRecord targetLocation = lockedLocations.get(mutation.locationId());
        if (mutation.operationalState() != OperationalState.RETIRED
                && targetLocation.status() != OrganizationStatus.ACTIVE) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Physical location is archived and cannot assign or retain active individual assets.",
                    Map.of("locationId", targetLocation.locationId(), "assetId", existing.assetId())
            );
        }
        if (mutation.locationId() != existing.locationId()
                && targetLocation.status() != OrganizationStatus.ACTIVE) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Destination physical location is archived and cannot receive individual assets.",
                    Map.of("locationId", targetLocation.locationId(), "assetId", existing.assetId())
            );
        }

        if (existing.operationalState() == OperationalState.RETIRED) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Retired individual asset is terminal and cannot be modified.",
                    Map.of("assetId", existing.assetId(), "assetTag", existing.assetTag())
            );
        }

        String normalizedHoldReason = mutation.reviewerHoldReason() != null && !mutation.reviewerHoldReason().isBlank()
                ? mutation.reviewerHoldReason().trim()
                : null;
        if (mutation.reviewerHoldActive() && normalizedHoldReason == null) {
            throw ApiException.validation(
                    "reviewerHoldReason is required when reviewerHoldActive is true.",
                    Map.of("field", "reviewerHoldReason")
            );
        }

        if (mutation.allocationState() == AllocationState.ALLOCATED && mutation.responsibleDepartmentId() == null) {
            throw ApiException.validation(
                    "ALLOCATED assets require a responsibleDepartmentId.",
                    Map.of("field", "responsibleDepartmentId")
            );
        }
        if (mutation.allocationState() == AllocationState.UNALLOCATED && mutation.responsibleDepartmentId() != null) {
            throw ApiException.validation(
                    "UNALLOCATED Central Pool assets must have null responsibleDepartmentId.",
                    Map.of("field", "responsibleDepartmentId")
            );
        }

        if (mutation.operationalState() == OperationalState.RETIRED) {
            if (mutation.retiredAtUtc() == null) {
                throw ApiException.validation(
                        "retiredAtUtc is required when transitioning an asset to RETIRED.",
                        Map.of("field", "retiredAtUtc")
                );
            }
            if (mutation.allocationState() != AllocationState.UNALLOCATED
                    || mutation.responsibleDepartmentId() != null
                    || mutation.reviewerHoldActive()
                    || mutation.individualCustodianUserId() != null) {
                throw new ApiException(
                        409,
                        ApiErrorCodes.CONFLICT,
                        "Cannot retire individual asset while allocation, department responsibility, hold, or custody remains active.",
                        Map.of("assetId", existing.assetId(), "assetTag", existing.assetTag())
                );
            }
        } else if (mutation.retiredAtUtc() != null) {
            throw ApiException.validation(
                    "retiredAtUtc may only be set when operationalState is RETIRED.",
                    Map.of("field", "retiredAtUtc")
            );
        }

        // 10. Apply state update with all parent locks already held
        return individualAssetRepository.updateState(
                connection,
                mutation.assetId(),
                mutation.operationalState(),
                mutation.condition(),
                mutation.allocationState(),
                mutation.reviewerHoldActive(),
                normalizedHoldReason,
                mutation.responsibleDepartmentId(),
                mutation.individualCustodianUserId(),
                mutation.locationId(),
                mutation.verificationState(),
                mutation.lastVerifiedAtUtc(),
                mutation.retiredAtUtc(),
                mutation.updatedByUserId(),
                mutation.updatedAtUtc()
        );
    }

    @Override
    public IndividualAssetRecord updatePreLockedAssetState(
            Connection connection,
            TypedAssetLockResult preLocked,
            AssetStateMutation mutation
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(preLocked, "preLocked must not be null");
        Objects.requireNonNull(mutation, "mutation must not be null");

        IndividualAssetRecord existing = preLocked.assets().stream()
                .filter(a -> a.assetId() == mutation.assetId())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Asset " + mutation.assetId() + " was not pre-locked in TypedAssetLockResult."));
        if (!preLocked.users().containsKey(mutation.updatedByUserId())) {
            throw new IllegalStateException("updatedByUserId not pre-locked.");
        }
        if (!preLocked.locations().containsKey(mutation.locationId())) {
            throw new IllegalStateException("locationId not pre-locked.");
        }
        if (mutation.responsibleDepartmentId() != null
                && !preLocked.departments().containsKey(mutation.responsibleDepartmentId())) {
            throw new IllegalStateException("responsibleDepartmentId not pre-locked.");
        }
        if (mutation.individualCustodianUserId() != null
                && !preLocked.users().containsKey(mutation.individualCustodianUserId())) {
            throw new IllegalStateException("individualCustodianUserId not pre-locked.");
        }

        if (existing.operationalState() == OperationalState.RETIRED) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Retired individual asset is terminal and cannot be modified.",
                    Map.of("assetId", existing.assetId(), "assetTag", existing.assetTag())
            );
        }

        String normalizedHoldReason = mutation.reviewerHoldReason() != null && !mutation.reviewerHoldReason().isBlank()
                ? mutation.reviewerHoldReason().trim()
                : null;
        if (mutation.reviewerHoldActive() && normalizedHoldReason == null) {
            throw ApiException.validation(
                    "reviewerHoldReason is required when reviewerHoldActive is true.",
                    Map.of("field", "reviewerHoldReason")
            );
        }
        if (mutation.allocationState() == AllocationState.ALLOCATED && mutation.responsibleDepartmentId() == null) {
            throw ApiException.validation(
                    "ALLOCATED assets require a responsibleDepartmentId.",
                    Map.of("field", "responsibleDepartmentId")
            );
        }
        if (mutation.allocationState() == AllocationState.UNALLOCATED && mutation.responsibleDepartmentId() != null) {
            throw ApiException.validation(
                    "UNALLOCATED Central Pool assets must have null responsibleDepartmentId.",
                    Map.of("field", "responsibleDepartmentId")
            );
        }

        return individualAssetRepository.updateState(
                connection,
                mutation.assetId(),
                mutation.operationalState(),
                mutation.condition(),
                mutation.allocationState(),
                mutation.reviewerHoldActive(),
                normalizedHoldReason,
                mutation.responsibleDepartmentId(),
                mutation.individualCustodianUserId(),
                mutation.locationId(),
                mutation.verificationState(),
                mutation.lastVerifiedAtUtc(),
                mutation.retiredAtUtc(),
                mutation.updatedByUserId(),
                mutation.updatedAtUtc()
        );
    }

    @Override
    public IndividualAssetRecord releaseReservedAssetBySystem(
            Connection connection,
            TypedAssetLockResult preLocked,
            long assetId,
            long systemUserId,
            java.time.Instant updatedAtUtc
    ) {
        Objects.requireNonNull(connection, "connection must not be null");
        Objects.requireNonNull(preLocked, "preLocked must not be null");
        Objects.requireNonNull(updatedAtUtc, "updatedAtUtc must not be null");

        UserAccountRecord sysUser = preLocked.users().get(systemUserId);
        if (sysUser == null || !SYSTEM_SCHEDULER_USERNAME.equals(sysUser.usernameCanonical())) {
            throw new ApiException(
                    403,
                    ApiErrorCodes.FORBIDDEN,
                    "System reservation release requires the dedicated non-login scheduler account."
            );
        }
        IndividualAssetRecord existing = preLocked.assets().stream()
                .filter(a -> a.assetId() == assetId)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Asset " + assetId + " was not pre-locked."));
        if (existing.operationalState() == OperationalState.RETIRED) {
            throw ApiException.conflict("Retired asset cannot have reservation released.");
        }
        if (existing.allocationState() != AllocationState.RESERVED || existing.responsibleDepartmentId() != null) {
            throw ApiException.conflict(
                    "Asset " + existing.assetTag() + " is not an active Central Pool reservation.");
        }

        return individualAssetRepository.updateState(
                connection,
                existing.assetId(),
                existing.operationalState(),
                existing.condition(),
                AllocationState.UNALLOCATED,
                existing.reviewerHoldActive(),
                existing.reviewerHoldReason(),
                null,
                existing.individualCustodianUserId(),
                existing.locationId(),
                existing.verificationState(),
                existing.lastVerifiedAtUtc(),
                null,
                systemUserId,
                updatedAtUtc
        );
    }

    private static void validatePositiveIds(List<Long> ids, String field) {
        for (Long id : ids) {
            if (id == null || id <= 0) {
                throw ApiException.validation(field + " must be positive.", Map.of("field", field));
            }
        }
    }

    private static void verifyLockedParentDependencies(
            IndividualAssetRecord lockedAsset,
            Map<Long, UserAccountRecord> lockedUsers,
            Map<Long, LocationRecord> lockedLocations,
            Map<Long, DepartmentRecord> lockedDepartments
    ) {
        if (!lockedLocations.containsKey(lockedAsset.locationId())) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Individual asset location changed concurrently; retry transaction.",
                    Map.of("assetId", lockedAsset.assetId(), "locationId", lockedAsset.locationId())
            );
        }
        if (lockedAsset.individualCustodianUserId() != null
                && !lockedUsers.containsKey(lockedAsset.individualCustodianUserId())) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Individual asset custodian changed concurrently; retry transaction.",
                    Map.of("assetId", lockedAsset.assetId(), "userId", lockedAsset.individualCustodianUserId())
            );
        }
        if (lockedAsset.responsibleDepartmentId() != null
                && !lockedDepartments.containsKey(lockedAsset.responsibleDepartmentId())) {
            throw new ApiException(
                    409,
                    ApiErrorCodes.CONFLICT,
                    "Individual asset responsible department changed concurrently; retry transaction.",
                    Map.of("assetId", lockedAsset.assetId(), "departmentId", lockedAsset.responsibleDepartmentId())
            );
        }
    }

    private Map<Long, UserAccountRecord> lockUsersAscending(Connection connection, Set<Long> sortedUserIds) {
        Map<Long, UserAccountRecord> lockedUsers = new LinkedHashMap<>();
        for (Long userId : sortedUserIds) {
            UserAccountRecord locked = userAccountRepository.lockByIdForUpdate(connection, userId)
                    .orElseThrow(() -> ApiException.notFound("User account not found."));
            lockedUsers.put(userId, locked);
        }
        return lockedUsers;
    }

    private Map<Long, LocationRecord> lockLocationsAscending(Connection connection, Set<Long> sortedLocationIds) {
        Map<Long, LocationRecord> lockedLocations = new LinkedHashMap<>();
        for (Long locationId : sortedLocationIds) {
            LocationRecord locked = locationRepository.lockByIdForUpdate(connection, locationId)
                    .orElseThrow(() -> ApiException.notFound("Physical location not found."));
            lockedLocations.put(locationId, locked);
        }
        return lockedLocations;
    }

    private Map<Long, DepartmentRecord> lockDepartmentsAscending(Connection connection, Set<Long> sortedDepartmentIds) {
        Map<Long, DepartmentRecord> lockedDepartments = new LinkedHashMap<>();
        for (Long departmentId : sortedDepartmentIds) {
            DepartmentRecord locked = departmentRepository.lockByIdForUpdate(connection, departmentId)
                    .orElseThrow(() -> ApiException.notFound("Department not found."));
            lockedDepartments.put(departmentId, locked);
        }
        return lockedDepartments;
    }
}
