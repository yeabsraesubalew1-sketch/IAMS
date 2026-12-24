package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionLineDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryDto;
import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Shared client-side lookup cache used by desktop forms and dialogs so users pick
 * real names and codes instead of typing raw database IDs.
 * Every fetch fails gracefully (leaving lists empty) when the active role lacks scope.
 */
public final class ReferenceDataStore {

    public record PendingAcquisitionLine(
            long acquisitionId,
            String acquisitionCode,
            AcquisitionLineDto line
    ) {
        public String label() {
            String mode = line.inventoryMode() == InventoryMode.INDIVIDUALLY_TRACKED ? "Tagged" : "Bulk";
            return acquisitionCode
                    + " | Line " + line.lineNumber()
                    + " | " + line.assetTypeName()
                    + " (" + mode + ") - "
                    + line.remainingRegistrableQuantity() + " ready";
        }
    }

    private volatile IamsHttpClient httpClient;

    private final ObservableList<DepartmentDto> departments = FXCollections.observableArrayList();
    private final ObservableList<LocationDto> locations = FXCollections.observableArrayList();
    private final ObservableList<AssetCategoryDto> categories = FXCollections.observableArrayList();
    private final ObservableList<AssetTypeDto> assetTypes = FXCollections.observableArrayList();
    private final ObservableList<UserSummaryDto> users = FXCollections.observableArrayList();
    private final ObservableList<AcquisitionSummaryDto> acquisitions = FXCollections.observableArrayList();
    private final ObservableList<IndividualAssetDto> assets = FXCollections.observableArrayList();
    private final ObservableList<QuantityStockBucketDto> stockBuckets = FXCollections.observableArrayList();
    private final Map<Long, AcquisitionDetailDto> acquisitionDetails = new ConcurrentHashMap<>();

    public void setHttpClient(IamsHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public void clear() {
        runOnFx(() -> {
            departments.clear();
            locations.clear();
            categories.clear();
            assetTypes.clear();
            users.clear();
            acquisitions.clear();
            assets.clear();
            stockBuckets.clear();
        });
        acquisitionDetails.clear();
    }

    public ObservableList<DepartmentDto> getDepartments() { return departments; }
    public ObservableList<LocationDto> getLocations() { return locations; }
    public ObservableList<AssetCategoryDto> getCategories() { return categories; }
    public ObservableList<AssetTypeDto> getAssetTypes() { return assetTypes; }
    public ObservableList<UserSummaryDto> getUsers() { return users; }
    public ObservableList<AcquisitionSummaryDto> getAcquisitions() { return acquisitions; }
    public ObservableList<IndividualAssetDto> getAssets() { return assets; }
    public ObservableList<QuantityStockBucketDto> getStockBuckets() { return stockBuckets; }

    public CompletableFuture<Void> refreshAllAsync() {
        return CompletableFuture.allOf(
                refreshDepartmentsAsync(),
                refreshLocationsAsync(),
                refreshCategoriesAsync(),
                refreshAssetTypesAsync(),
                refreshUsersAsync(),
                refreshAcquisitionsAsync(),
                refreshAssetsAsync(),
                refreshStockBucketsAsync()
        );
    }

    public CompletableFuture<Void> refreshCoreAsync() {
        return CompletableFuture.allOf(
                refreshDepartmentsAsync(),
                refreshLocationsAsync(),
                refreshCategoriesAsync(),
                refreshAssetTypesAsync(),
                refreshUsersAsync()
        );
    }

    public CompletableFuture<Void> refreshDepartmentsAsync() {
        IamsHttpClient c = httpClient;
        if (c == null) return CompletableFuture.completedFuture(null);
        return c.listDepartments(null, null)
                .thenAccept(r -> runOnFx(() -> departments.setAll(r != null ? r.departments() : List.of())))
                .exceptionally(ex -> null);
    }

    public CompletableFuture<Void> refreshLocationsAsync() {
        IamsHttpClient c = httpClient;
        if (c == null) return CompletableFuture.completedFuture(null);
        return c.listLocations(null, null, false, null, null)
                .thenAccept(r -> runOnFx(() -> locations.setAll(r != null ? r.locations() : List.of())))
                .exceptionally(ex -> null);
    }

    public CompletableFuture<Void> refreshCategoriesAsync() {
        IamsHttpClient c = httpClient;
        if (c == null) return CompletableFuture.completedFuture(null);
        return c.listCategories(null, null)
                .thenAccept(r -> runOnFx(() -> categories.setAll(r != null ? r.categories() : List.of())))
                .exceptionally(ex -> null);
    }

    public CompletableFuture<Void> refreshAssetTypesAsync() {
        IamsHttpClient c = httpClient;
        if (c == null) return CompletableFuture.completedFuture(null);
        return c.listAssetTypes(null, null, null, null, null)
                .thenAccept(r -> runOnFx(() -> assetTypes.setAll(r != null ? r.assetTypes() : List.of())))
                .exceptionally(ex -> null);
    }

    public CompletableFuture<Void> refreshUsersAsync() {
        IamsHttpClient c = httpClient;
        if (c == null) return CompletableFuture.completedFuture(null);
        return c.listUsers(null)
                .thenAccept(r -> runOnFx(() -> users.setAll(r != null ? r.users() : List.of())))
                .exceptionally(ex -> null);
    }

    public CompletableFuture<Void> refreshAcquisitionsAsync() {
        IamsHttpClient c = httpClient;
        if (c == null) return CompletableFuture.completedFuture(null);
        return c.listAcquisitions(null, null, null, null, null, null, false)
                .thenAccept(r -> runOnFx(() -> acquisitions.setAll(r != null ? r.acquisitions() : List.of())))
                .exceptionally(ex -> null);
    }

    public CompletableFuture<Void> refreshAssetsAsync() {
        IamsHttpClient c = httpClient;
        if (c == null) return CompletableFuture.completedFuture(null);
        return c.listIndividualAssets(null, null, null, null, false, null, null, null, null, null, null, 0, 500)
                .thenAccept(r -> runOnFx(() -> assets.setAll(r != null ? r.assets() : List.of())))
                .exceptionally(ex -> null);
    }

    public CompletableFuture<Void> refreshStockBucketsAsync() {
        IamsHttpClient c = httpClient;
        if (c == null) return CompletableFuture.completedFuture(null);
        return c.listStockBuckets(null, null, null, null, false, null, false, 0, 500)
                .thenAccept(r -> runOnFx(() -> stockBuckets.setAll(r != null ? r.buckets() : List.of())))
                .exceptionally(ex -> null);
    }

    public CompletableFuture<List<PendingAcquisitionLine>> loadPendingAcquisitionLinesAsync() {
        IamsHttpClient c = httpClient;
        if (c == null) return CompletableFuture.completedFuture(List.of());
        return c.listAcquisitions(null, null, null, null, null, null, true)
                .thenCompose(resp -> {
                    if (resp == null || resp.acquisitions().isEmpty()) {
                        return CompletableFuture.completedFuture(List.<PendingAcquisitionLine>of());
                    }
                    List<CompletableFuture<AcquisitionDetailDto>> detailFutures = new ArrayList<>();
                    for (AcquisitionSummaryDto summary : resp.acquisitions()) {
                        detailFutures.add(c.getAcquisition(summary.acquisitionId())
                                .exceptionally(ex -> null));
                    }
                    return CompletableFuture.allOf(detailFutures.toArray(new CompletableFuture[0]))
                            .thenApply(ignored -> {
                                List<PendingAcquisitionLine> ready = new ArrayList<>();
                                for (CompletableFuture<AcquisitionDetailDto> f : detailFutures) {
                                    AcquisitionDetailDto detail = f.join();
                                    if (detail == null) continue;
                                    acquisitionDetails.put(detail.acquisitionId(), detail);
                                    for (AcquisitionLineDto line : detail.lines()) {
                                        if (line.remainingRegistrableQuantity() > 0) {
                                            ready.add(new PendingAcquisitionLine(
                                                    detail.acquisitionId(),
                                                    detail.acquisitionCode(),
                                                    line
                                            ));
                                        }
                                    }
                                }
                                return ready;
                            });
                })
                .exceptionally(ex -> List.of());
    }

    // --- Convenience label lookups ---

    public List<DepartmentDto> activeDepartments() {
        return departments.stream().filter(d -> d.status() == OrganizationStatus.ACTIVE).toList();
    }

    public List<LocationDto> activeLocations() {
        return locations.stream().filter(l -> l.status() == OrganizationStatus.ACTIVE).toList();
    }

    public List<AssetCategoryDto> activeCategories() {
        return categories.stream().filter(c -> c.status() == OrganizationStatus.ACTIVE).toList();
    }

    public List<AssetTypeDto> activeAssetTypes() {
        return assetTypes.stream().filter(t -> t.status() == OrganizationStatus.ACTIVE).toList();
    }

    public List<UserSummaryDto> activeUsersForDepartment(Long departmentId) {
        return users.stream()
                .filter(u -> u.accountStatus() == et.edu.dbu.iams.contracts.AccountStatus.ACTIVE)
                .filter(u -> departmentId == null || (u.departmentIds() != null && u.departmentIds().contains(departmentId)))
                .toList();
    }

    public List<UserSummaryDto> activeUsersWithRole(OperationalRoleCode role) {
        return users.stream()
                .filter(u -> u.accountStatus() == et.edu.dbu.iams.contracts.AccountStatus.ACTIVE)
                .filter(u -> u.roles() != null && u.roles().contains(role))
                .toList();
    }

    public String deptLabel(Long id) {
        if (id == null) return "Central Pool";
        return departments.stream()
                .filter(d -> d.departmentId() == id)
                .map(d -> d.name() + " (" + d.code() + ")")
                .findFirst()
                .orElse("Dept #" + id);
    }

    public String locationLabel(Long id) {
        if (id == null) return "-";
        return locations.stream()
                .filter(l -> l.locationId() == id)
                .map(l -> l.name() + " (" + l.code() + ")")
                .findFirst()
                .orElse("Location #" + id);
    }

    public String categoryLabel(Long id) {
        if (id == null) return "-";
        return categories.stream()
                .filter(c -> c.categoryId() == id)
                .map(c -> c.name() + " (" + c.code() + ")")
                .findFirst()
                .orElse("Category #" + id);
    }

    public String assetTypeLabel(Long id) {
        if (id == null) return "-";
        return assetTypes.stream()
                .filter(t -> t.assetTypeId() == id)
                .map(t -> t.name() + " (" + t.code() + ")")
                .findFirst()
                .orElse("Type #" + id);
    }

    public String userLabel(Long id) {
        if (id == null) return "-";
        return users.stream()
                .filter(u -> u.userId() == id)
                .map(u -> u.displayName() + " (" + u.username() + ")")
                .findFirst()
                .orElse("User #" + id);
    }

    public Map<Long, DepartmentDto> departmentMap() {
        return departments.stream().collect(Collectors.toMap(DepartmentDto::departmentId, Function.identity(), (a, b) -> a));
    }

    public Map<Long, AssetTypeDto> assetTypeMap() {
        return assetTypes.stream().collect(Collectors.toMap(AssetTypeDto::assetTypeId, Function.identity(), (a, b) -> a));
    }

    public static String formatUserOption(UserSummaryDto u) {
        return u.displayName() + " (" + u.username() + ")";
    }

    public static String formatAssetOption(IndividualAssetDto a) {
        String where = a.responsibleDepartmentName() != null ? a.responsibleDepartmentName() : "Central Pool";
        return a.assetTag() + " - " + a.assetTypeName() + " @ " + a.locationName() + " [" + where + "]";
    }

    public static String formatBucketOption(QuantityStockBucketDto b) {
        String where = b.responsibleDepartmentName() != null ? b.responsibleDepartmentName() : "Central Pool";
        return b.assetTypeName() + " @ " + b.locationName()
                + " [" + where + "] - " + b.availableQuantity() + " avail";
    }

    private static void runOnFx(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            try {
                Platform.runLater(action);
            } catch (IllegalStateException ignored) {
                action.run();
            }
        }
    }
}
