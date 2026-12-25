package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AllocateIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.AllocateIndividualAssetsResponse;
import et.edu.dbu.iams.contracts.AllocateStockRequest;
import et.edu.dbu.iams.contracts.AllocateStockResponse;
import et.edu.dbu.iams.contracts.BulkAllocationBatchDetailDto;
import et.edu.dbu.iams.contracts.BulkAllocationBatchItemDto;
import et.edu.dbu.iams.contracts.BulkAllocationBatchListResponse;
import et.edu.dbu.iams.contracts.BulkAllocationBatchSummaryDto;
import et.edu.dbu.iams.contracts.BulkBatchKind;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * M05 Allocation Management desktop pane:
 * supports atomic Individual Asset Allocations, Quantity-Stock Allocations from Central Pool,
 * scoped batch listing, batch detail inspection (strictly separated between individual items
 * and quantity-stock ledger entries), and explicit failure/conflict visibility.
 */
public final class AllocationsViewPane {

    private static final String ALL_OPTION = "ALL";

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private ReferenceDataStore refStore;
    private boolean manageEnabled;
    private boolean mutationInFlight;
    private boolean updatingFilterDeptPicker;
    private final Map<Long, String> assetNameById = new ConcurrentHashMap<>();
    private final Map<Long, String> bucketLabelById = new ConcurrentHashMap<>();

    private final ScrollPane rootScroll;

    // Batch listing & filters
    private final TextField filterDeptIdField;
    private final ComboBox<UiSupport.EntityOption<et.edu.dbu.iams.contracts.DepartmentDto>> filterDeptPicker;
    private final ComboBox<String> filterBatchKindBox;
    private final Button refreshBatchesButton;
    private final ObservableList<BulkAllocationBatchSummaryDto> batchSummaries = FXCollections.observableArrayList();
    private final TableView<BulkAllocationBatchSummaryDto> batchTable;

    // Batch detail & kind-separated items vs ledger
    private final Label batchDetailSummaryLabel;
    private final ObservableList<BulkAllocationBatchItemDto> batchItemRows = FXCollections.observableArrayList();
    private final TableView<BulkAllocationBatchItemDto> batchItemsTable;
    private final ObservableList<StockLedgerEntryDto> batchLedgerRows = FXCollections.observableArrayList();
    private final TableView<StockLedgerEntryDto> batchLedgerTable;

    // Modal action launchers (ASSET_MANAGER / ALLOCATION_MANAGE)
    private final HBox formsCard;
    private final Button allocateIndividualButton;
    private final Button allocateStockButton;

    // Feedback & 409 refresh
    private final Label feedbackLabel;
    private final Button conflictRefreshButton;

    public AllocationsViewPane(Consumer<String> beginLoading, Consumer<String> endLoading) {
        this.beginLoading = Objects.requireNonNull(beginLoading, "beginLoading must not be null");
        this.endLoading = Objects.requireNonNull(endLoading, "endLoading must not be null");

        VBox container = new VBox(14);
        container.setPadding(new Insets(16));

        Label heading = new Label("Allocations & Batches");
        heading.getStyleClass().add("section-heading");
        Label subtitle = new Label("Assign Central Pool assets and quantity stock to departments using guided pickers.");
        subtitle.getStyleClass().add("muted-text");

        // --- Modal Launch Bar ---
        allocateIndividualButton = new Button("+ Allocate Individual Assets...");
        allocateIndividualButton.getStyleClass().add("action-button");
        allocateIndividualButton.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        allocateIndividualButton.setOnAction(e -> openIndividualAllocationDialog());

        allocateStockButton = new Button("+ Allocate Quantity Stock...");
        allocateStockButton.getStyleClass().add("secondary-button");
        allocateStockButton.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        allocateStockButton.setOnAction(e -> openStockAllocationDialog());

        formsCard = new HBox(8, allocateIndividualButton, allocateStockButton);
        formsCard.setAlignment(javafx.geometry.Pos.CENTER_RIGHT);

        javafx.scene.layout.Region hdrSpacer = new javafx.scene.layout.Region();
        HBox.setHgrow(hdrSpacer, Priority.ALWAYS);
        HBox headerRow = new HBox(12, new VBox(2, heading, subtitle), hdrSpacer, formsCard);
        headerRow.setAlignment(javafx.geometry.Pos.CENTER_LEFT);

        // --- Batch Listing Card ---
        VBox listCard = new VBox(10);
        listCard.getStyleClass().add("content-card");
        listCard.setPadding(new Insets(14));
        Label listHeading = new Label("Allocation Batches");
        listHeading.getStyleClass().add("form-heading");

        filterDeptIdField = new TextField();
        filterDeptIdField.setVisible(false);
        filterDeptIdField.setManaged(false);
        filterDeptPicker = UiSupport.createEntityPicker("All Departments", 240);
        filterDeptPicker.setOnAction(e -> {
            if (updatingFilterDeptPicker) {
                return;
            }
            Long id = UiSupport.selectedIdOrNull(filterDeptPicker);
            String nextText = id != null ? String.valueOf(id) : "";
            if (!nextText.equals(filterDeptIdField.getText())) {
                filterDeptIdField.setText(nextText);
                refreshBatchesAsync();
            }
        });
        filterBatchKindBox = new ComboBox<>(FXCollections.observableArrayList(
                ALL_OPTION, BulkBatchKind.INDIVIDUAL_ASSETS.name(), BulkBatchKind.QUANTITY_STOCK.name()));
        filterBatchKindBox.setValue(ALL_OPTION);
        filterBatchKindBox.setOnAction(e -> refreshBatchesAsync());
        refreshBatchesButton = new Button("Refresh");
        refreshBatchesButton.getStyleClass().add("action-button");
        refreshBatchesButton.setOnAction(e -> refreshBatchesAsync());
        HBox filterRow = new HBox(10, filterDeptPicker, filterBatchKindBox, refreshBatchesButton);

        batchTable = buildBatchTable();
        batchTable.setItems(batchSummaries);
        batchTable.setPlaceholder(new Label("No allocation batches found."));
        batchTable.setPrefHeight(200);
        batchTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) -> {
            if (selected != null) {
                loadBatchDetailAsync(selected.batchId());
            } else {
                clearBatchDetail();
            }
        });
        listCard.getChildren().addAll(listHeading, filterRow, batchTable);

        // --- Batch Detail Card ---
        VBox detailCard = new VBox(10);
        detailCard.getStyleClass().add("content-card");
        detailCard.setPadding(new Insets(14));
        Label detailHeading = new Label("Selected Batch Details");
        detailHeading.getStyleClass().add("form-heading");
        batchDetailSummaryLabel = new Label("Select an allocation batch above to inspect its allocated items or stock ledger entries.");
        batchDetailSummaryLabel.setWrapText(true);
        batchDetailSummaryLabel.getStyleClass().add("muted-text");

        batchItemsTable = buildBatchItemsTable(assetNameById);
        batchItemsTable.setItems(batchItemRows);
        batchItemsTable.setPlaceholder(new Label("No individual asset items for selected batch."));
        batchItemsTable.setPrefHeight(175);

        batchLedgerTable = buildBatchLedgerTable(bucketLabelById);
        batchLedgerTable.setItems(batchLedgerRows);
        batchLedgerTable.setPlaceholder(new Label("No quantity-stock ledger entries for selected batch."));
        batchLedgerTable.setPrefHeight(175);
        setTableVisibility(batchItemsTable, false);
        setTableVisibility(batchLedgerTable, false);

        detailCard.getChildren().addAll(detailHeading, batchDetailSummaryLabel, batchItemsTable, batchLedgerTable);

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);
        conflictRefreshButton = new Button("Refresh Latest Data");
        conflictRefreshButton.getStyleClass().add("secondary-button");
        conflictRefreshButton.setVisible(false);
        conflictRefreshButton.setManaged(false);
        conflictRefreshButton.setOnAction(e -> refreshAllAsync());

        HBox feedbackBar = new HBox(10, feedbackLabel, conflictRefreshButton);
        HBox.setHgrow(feedbackLabel, Priority.ALWAYS);

        container.getChildren().addAll(headerRow, listCard, detailCard, feedbackBar);
        rootScroll = new ScrollPane(container);
        rootScroll.setFitToWidth(true);
        setManageEnabled(false);
    }

    public Node getView() {
        return rootScroll;
    }

    public void setHttpClient(IamsHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public void setReferenceDataStore(ReferenceDataStore refStore) {
        this.refStore = refStore;
    }

    public void clearState() {
        batchSummaries.clear();
        clearBatchDetail();
        DesktopErrorSupport.clearFeedback(feedbackLabel);
        conflictRefreshButton.setVisible(false);
        conflictRefreshButton.setManaged(false);
    }

    public void setManageEnabled(boolean enabled) {
        this.manageEnabled = enabled;
        formsCard.setVisible(enabled);
        formsCard.setManaged(enabled);
        updateButtonState();
    }

    public CompletableFuture<Void> refreshAllAsync() {
        BulkAllocationBatchSummaryDto selected = batchTable.getSelectionModel().getSelectedItem();
        CompletableFuture<Void> listFuture = refreshBatchesAsync();
        if (selected != null) {
            return listFuture.thenCompose(ignored -> loadBatchDetailAsync(selected.batchId()));
        }
        return listFuture;
    }

    public CompletableFuture<Void> refreshBatchesAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        Long deptFilter;
        try {
            deptFilter = DesktopErrorSupport.parseOptionalPositiveLong(filterDeptIdField.getText(), "Target Department ID");
        } catch (IllegalArgumentException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, ex);
            return CompletableFuture.completedFuture(null);
        }
        String rawKind = filterBatchKindBox.getValue();
        BulkBatchKind kind = (rawKind != null && !ALL_OPTION.equals(rawKind)) ? BulkBatchKind.valueOf(rawKind) : null;

        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading allocation batches..."));
        refreshNameCachesAsync();
        syncFilterDepartmentsPicker();
        return httpClient.listAllocationBatches(deptFilter, kind, 0, 50)
                .handle((BulkAllocationBatchListResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            batchSummaries.setAll(res.batches());
                            DesktopErrorSupport.applySuccessFeedback(
                                    feedbackLabel, conflictRefreshButton,
                                    "Loaded " + res.batches().size() + " allocation batch(es).");
                        }
                        endLoading.accept("Allocation batches loaded.");
                    });
                    return null;
                });
    }

    public CompletableFuture<Void> loadBatchDetailAsync(long batchId) {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading batch #" + batchId + " detail..."));
        return httpClient.getAllocationBatchDetail(batchId)
                .handle((BulkAllocationBatchDetailDto detail, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) {
                            clearBatchDetail();
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            renderBatchDetail(detail);
                        }
                        endLoading.accept("Batch detail loaded.");
                    });
                    return null;
                });
    }

    private void openIndividualAllocationDialog() {
        if (httpClient == null || mutationInFlight) return;
        ReferenceDataStore store = refStore != null ? refStore : new ReferenceDataStore();
        store.setHttpClient(httpClient);
        store.refreshAllAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(() -> {
            List<IndividualAssetDto> poolAssets = store.getAssets().stream()
                    .filter(a -> a.responsibleDepartmentId() == null)
                    .filter(a -> a.derivedAvailability().allocationEligibility() == et.edu.dbu.iams.contracts.AllocationEligibility.AVAILABLE)
                    .toList();
            long totalPoolAssets = store.getAssets().stream()
                    .filter(a -> a.responsibleDepartmentId() == null)
                    .count();
            javafx.scene.control.ListView<IndividualAssetDto> assetList = new javafx.scene.control.ListView<>(
                    FXCollections.observableArrayList(poolAssets));
            assetList.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
            assetList.setPrefHeight(165);
            assetList.setCellFactory(lv -> new javafx.scene.control.ListCell<>() {
                @Override
                protected void updateItem(IndividualAssetDto item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null : ReferenceDataStore.formatAssetOption(item));
                }
            });

            ComboBox<UiSupport.EntityOption<et.edu.dbu.iams.contracts.DepartmentDto>> deptPicker =
                    UiSupport.createEntityPicker("Target department...", 320);
            UiSupport.populatePicker(deptPicker, store.activeDepartments(),
                    et.edu.dbu.iams.contracts.DepartmentDto::departmentId,
                    d -> d.name() + " (" + d.code() + ")", false);
            if (!deptPicker.getItems().isEmpty()) deptPicker.getSelectionModel().selectFirst();

            ComboBox<UiSupport.EntityOption<et.edu.dbu.iams.contracts.LocationDto>> locPicker =
                    UiSupport.createEntityPicker("Destination location...", 320);
            UiSupport.populatePicker(locPicker, store.activeLocations(),
                    et.edu.dbu.iams.contracts.LocationDto::locationId,
                    l -> l.name() + " (" + l.code() + ")", false);
            if (!locPicker.getItems().isEmpty()) locPicker.getSelectionModel().selectFirst();

            ComboBox<UiSupport.EntityOption<et.edu.dbu.iams.contracts.UserSummaryDto>> custPicker =
                    UiSupport.createEntityPicker("Optional custodian...", 320);
            Runnable syncCust = () -> UiSupport.populatePickerWithNone(custPicker, "None (department pool)",
                    store.activeCustodiansForDepartment(UiSupport.selectedIdOrNull(deptPicker)),
                    et.edu.dbu.iams.contracts.UserSummaryDto::userId,
                    ReferenceDataStore::formatUserOption, false);
            deptPicker.setOnAction(e -> syncCust.run());
            syncCust.run();

            TextField reasonField = new TextField();
            reasonField.setPromptText("Reason for allocation *");
            TextField codeField = new TextField();
            codeField.setPromptText("Auto-generated if blank");

            javafx.scene.layout.GridPane grid = UiSupport.createFormGrid();
            UiSupport.addFormRow(grid, 0, "Available Assets *", assetList,
                    poolAssets.isEmpty()
                            ? (totalPoolAssets > 0
                                    ? "0 of " + totalPoolAssets + " Central Pool asset(s) are currently available to allocate (check holds, maintenance, or reservations)."
                                    : "No Central Pool assets found.")
                            : "Hold Ctrl to select multiple items (" + poolAssets.size() + " available).");
            UiSupport.addFormRow(grid, 1, "Target Department *", deptPicker, null);
            UiSupport.addFormRow(grid, 2, "Destination Location *", locPicker, null);
            UiSupport.addFormRow(grid, 3, "Custodian", custPicker, "Filtered to active Asset Custodians in the selected department.");
            UiSupport.addFormRow(grid, 4, "Reason *", reasonField, null);
            UiSupport.addFormRow(grid, 5, "Batch Code", codeField, null);

            javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dlg = UiSupport.createTaskDialog(
                    rootScroll, "Allocate Individual Assets",
                    "Move selected tagged assets atomically from the Central Pool to a department.",
                    grid, "Allocate Assets", false);
            java.util.Optional<javafx.scene.control.ButtonType> res = dlg.showAndWait();
            if (res.isEmpty() || res.get().getButtonData() != javafx.scene.control.ButtonBar.ButtonData.OK_DONE) return;

            List<Long> ids = assetList.getSelectionModel().getSelectedItems().stream()
                    .map(IndividualAssetDto::assetId).toList();
            Long deptId = UiSupport.selectedIdOrNull(deptPicker);
            Long locId = UiSupport.selectedIdOrNull(locPicker);
            String reason = DesktopErrorSupport.optionalText(reasonField.getText());
            if (ids.isEmpty() || deptId == null || locId == null || reason == null) {
                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton,
                        new IllegalArgumentException("Select at least one asset, a department, a location, and enter a reason."));
                return;
            }
            submitIndividualAllocation(new AllocateIndividualAssetsRequest(
                    DesktopErrorSupport.optionalText(codeField.getText()),
                    deptId, locId, UiSupport.selectedIdOrNull(custPicker), reason, ids));
        }));
    }

    public CompletableFuture<AllocateIndividualAssetsResponse> submitIndividualAllocation(
            AllocateIndividualAssetsRequest request
    ) {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        setMutationInFlight(true);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Allocating individual assets..."));
        return httpClient.allocateIndividualAssets(request)
                .handle((AllocateIndividualAssetsResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        setMutationInFlight(false);
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                            batchDetailSummaryLabel.setText(
                                    "Last allocation batch aborted atomically - no items were partially allocated.");
                        } else {
                            BulkAllocationBatchSummaryDto b = res.batch();
                            DesktopErrorSupport.applySuccessFeedback(
                                    feedbackLabel, conflictRefreshButton,
                                    "Allocated " + res.allocatedAssets().size() + " individual asset(s) in batch #"
                                            + b.batchId() + " [" + b.batchCode() + ", status=" + b.status() + "].");
                            refreshBatchesAsync();
                            loadBatchDetailAsync(b.batchId());
                        }
                        endLoading.accept("Individual asset allocation finished.");
                    });
                    return err == null ? res : null;
                });
    }

    private void openStockAllocationDialog() {
        if (httpClient == null || mutationInFlight) return;
        ReferenceDataStore store = refStore != null ? refStore : new ReferenceDataStore();
        store.setHttpClient(httpClient);
        store.refreshAllAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(() -> {
            List<QuantityStockBucketDto> poolBuckets = store.getStockBuckets().stream()
                    .filter(b -> b.responsibleDepartmentId() == null && b.availableQuantity() > 0)
                    .toList();
            ComboBox<UiSupport.EntityOption<QuantityStockBucketDto>> bucketPicker =
                    UiSupport.createEntityPicker("Central Pool stock bucket...", 360);
            UiSupport.populatePicker(bucketPicker, poolBuckets,
                    QuantityStockBucketDto::bucketId, ReferenceDataStore::formatBucketOption, false);
            if (!poolBuckets.isEmpty()) bucketPicker.getSelectionModel().selectFirst();

            ComboBox<UiSupport.EntityOption<et.edu.dbu.iams.contracts.DepartmentDto>> deptPicker =
                    UiSupport.createEntityPicker("Target department...", 320);
            UiSupport.populatePicker(deptPicker, store.activeDepartments(),
                    et.edu.dbu.iams.contracts.DepartmentDto::departmentId,
                    d -> d.name() + " (" + d.code() + ")", false);
            if (!deptPicker.getItems().isEmpty()) deptPicker.getSelectionModel().selectFirst();

            ComboBox<UiSupport.EntityOption<et.edu.dbu.iams.contracts.LocationDto>> locPicker =
                    UiSupport.createEntityPicker("Destination location...", 320);
            UiSupport.populatePicker(locPicker, store.activeLocations(),
                    et.edu.dbu.iams.contracts.LocationDto::locationId,
                    l -> l.name() + " (" + l.code() + ")", false);
            if (!locPicker.getItems().isEmpty()) locPicker.getSelectionModel().selectFirst();

            javafx.scene.control.Spinner<Integer> qtySpinner = new javafx.scene.control.Spinner<>(1, 100000, 1);
            qtySpinner.setEditable(true);
            bucketPicker.setOnAction(e -> {
                if (bucketPicker.getValue() != null && bucketPicker.getValue().value() != null) {
                    int max = Math.max(1, bucketPicker.getValue().value().availableQuantity());
                    qtySpinner.setValueFactory(new javafx.scene.control.SpinnerValueFactory.IntegerSpinnerValueFactory(1, max, 1));
                }
            });

            TextField reasonField = new TextField();
            reasonField.setPromptText("Reason for stock allocation *");
            TextField codeField = new TextField();
            codeField.setPromptText("Auto-generated if blank");

            javafx.scene.layout.GridPane grid = UiSupport.createFormGrid();
            UiSupport.addFormRow(grid, 0, "Source Stock *", bucketPicker,
                    poolBuckets.isEmpty() ? "No Central Pool stock buckets with available quantity." : null);
            UiSupport.addFormRow(grid, 1, "Target Department *", deptPicker, null);
            UiSupport.addFormRow(grid, 2, "Destination Location *", locPicker, null);
            UiSupport.addFormRow(grid, 3, "Quantity *", qtySpinner, null);
            UiSupport.addFormRow(grid, 4, "Reason *", reasonField, null);
            UiSupport.addFormRow(grid, 5, "Batch Code", codeField, null);

            javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dlg = UiSupport.createTaskDialog(
                    rootScroll, "Allocate Quantity Stock",
                    "Move available stock from the Central Pool into a department bucket.",
                    grid, "Allocate Stock", false);
            java.util.Optional<javafx.scene.control.ButtonType> res = dlg.showAndWait();
            if (res.isEmpty() || res.get().getButtonData() != javafx.scene.control.ButtonBar.ButtonData.OK_DONE) return;

            Long bucketId = UiSupport.selectedIdOrNull(bucketPicker);
            Long deptId = UiSupport.selectedIdOrNull(deptPicker);
            Long locId = UiSupport.selectedIdOrNull(locPicker);
            String reason = DesktopErrorSupport.optionalText(reasonField.getText());
            if (bucketId == null || deptId == null || locId == null || reason == null) {
                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton,
                        new IllegalArgumentException("Select source stock, department, location, and enter a reason."));
                return;
            }
            submitStockAllocation(new AllocateStockRequest(
                    DesktopErrorSupport.optionalText(codeField.getText()),
                    bucketId, deptId, locId, qtySpinner.getValue(), reason));
        }));
    }

    public CompletableFuture<AllocateStockResponse> submitStockAllocation(AllocateStockRequest request) {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        setMutationInFlight(true);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Allocating quantity stock..."));
        return httpClient.allocateQuantityStock(request)
                .handle((AllocateStockResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        setMutationInFlight(false);
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            BulkAllocationBatchSummaryDto b = res.batch();
                            DesktopErrorSupport.applySuccessFeedback(
                                    feedbackLabel, conflictRefreshButton,
                                    "Allocated " + b.totalQuantity() + " unit(s) in stock batch #"
                                            + b.batchId() + " [" + b.batchCode() + ", status=" + b.status()
                                            + "]. Source on-hand: " + res.movement().sourceBucket().onHandQuantity()
                                            + ", Destination on-hand: " + res.movement().destinationBucket().onHandQuantity());
                            refreshBatchesAsync();
                            loadBatchDetailAsync(b.batchId());
                        }
                        endLoading.accept("Stock allocation finished.");
                    });
                    return err == null ? res : null;
                });
    }

    private void renderBatchDetail(BulkAllocationBatchDetailDto detail) {
        BulkAllocationBatchSummaryDto b = detail.batch();
        batchDetailSummaryLabel.setText(String.format(
                "Batch #%d (%s) | Kind: %s | Status: %s | Target Dept: %s (%d) | Target Location: %s (%d) | Items: %d | Qty: %d | Actor: %s | Req: %s%nReason: %s",
                b.batchId(), b.batchCode(), b.batchKind(), b.status(),
                b.targetDepartmentName(), b.targetDepartmentId(),
                b.targetLocationName(), b.targetLocationId(),
                b.itemCount(), b.totalQuantity(), b.actedByPersonId(), b.requestId(),
                b.reason() != null ? b.reason() : "-"
        ));
        if (b.batchKind() == BulkBatchKind.INDIVIDUAL_ASSETS) {
            batchItemRows.setAll(detail.items());
            batchLedgerRows.clear();
            setTableVisibility(batchItemsTable, true);
            setTableVisibility(batchLedgerTable, false);
        } else {
            batchItemRows.clear();
            batchLedgerRows.setAll(detail.ledgerEntries());
            setTableVisibility(batchItemsTable, false);
            setTableVisibility(batchLedgerTable, true);
        }
    }

    private void clearBatchDetail() {
        batchDetailSummaryLabel.setText("Select an allocation batch to inspect status, items, or stock ledger entries.");
        batchItemRows.clear();
        batchLedgerRows.clear();
        setTableVisibility(batchItemsTable, false);
        setTableVisibility(batchLedgerTable, false);
    }

    private void setMutationInFlight(boolean inFlight) {
        this.mutationInFlight = inFlight;
        updateButtonState();
    }

    private void updateButtonState() {
        boolean disableSubmit = !manageEnabled || mutationInFlight;
        allocateIndividualButton.setDisable(disableSubmit);
        allocateStockButton.setDisable(disableSubmit);
    }

    private static void setTableVisibility(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    // Accessors for headless tests
    public ObservableList<BulkAllocationBatchSummaryDto> getBatchSummaries() {
        return batchSummaries;
    }

    public ObservableList<BulkAllocationBatchItemDto> getBatchItemRows() {
        return batchItemRows;
    }

    public ObservableList<StockLedgerEntryDto> getBatchLedgerRows() {
        return batchLedgerRows;
    }

    public TableView<BulkAllocationBatchSummaryDto> getBatchTable() {
        return batchTable;
    }

    public String getBatchDetailSummaryText() {
        return batchDetailSummaryLabel.getText();
    }

    public String getFeedbackText() {
        return feedbackLabel.getText();
    }

    public boolean isConflictRefreshVisible() {
        return conflictRefreshButton.isVisible();
    }

    public boolean isMutationButtonsDisabled() {
        return allocateIndividualButton.isDisabled() && allocateStockButton.isDisabled();
    }

    public boolean isManageSectionVisible() {
        return formsCard.isVisible();
    }

    @SuppressWarnings("unchecked")
    private static TableView<BulkAllocationBatchSummaryDto> buildBatchTable() {
        TableView<BulkAllocationBatchSummaryDto> table = new TableView<>();
        TableColumn<BulkAllocationBatchSummaryDto, Long> idCol = new TableColumn<>("Batch ID");
        idCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().batchId()));
        TableColumn<BulkAllocationBatchSummaryDto, String> codeCol = new TableColumn<>("Code");
        codeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().batchCode()));
        TableColumn<BulkAllocationBatchSummaryDto, String> kindCol = new TableColumn<>("Kind");
        kindCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().batchKind().name()));
        TableColumn<BulkAllocationBatchSummaryDto, String> deptCol = new TableColumn<>("Target Dept");
        deptCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().targetDepartmentName()));
        TableColumn<BulkAllocationBatchSummaryDto, String> locCol = new TableColumn<>("Target Location");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().targetLocationName()));
        TableColumn<BulkAllocationBatchSummaryDto, Integer> cntCol = new TableColumn<>("Items");
        cntCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().itemCount()));
        TableColumn<BulkAllocationBatchSummaryDto, Integer> qtyCol = new TableColumn<>("Qty");
        qtyCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().totalQuantity()));
        TableColumn<BulkAllocationBatchSummaryDto, String> statusCol = new TableColumn<>("Status");
        statusCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().status()));
        table.getColumns().addAll(idCol, codeCol, kindCol, deptCol, locCol, cntCol, qtyCol, statusCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    private void syncFilterDepartmentsPicker() {
        if (refStore == null) {
            return;
        }
        Runnable apply = () -> {
            updatingFilterDeptPicker = true;
            try {
                UiSupport.populatePickerWithNone(filterDeptPicker, "All Departments",
                        refStore.activeDepartments(),
                        et.edu.dbu.iams.contracts.DepartmentDto::departmentId,
                        d -> d.name() + " (" + d.code() + ")", true);
            } finally {
                updatingFilterDeptPicker = false;
            }
        };
        if (refStore.getDepartments().isEmpty()) {
            refStore.refreshDepartmentsAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(apply));
        } else {
            DesktopErrorSupport.runOnFxThread(apply);
        }
    }

    private void refreshNameCachesAsync() {
        if (httpClient == null) {
            return;
        }
        httpClient.listIndividualAssets(null, null, null, null, false, null, null, null, null, null, null, 0, 100)
                .handle((resp, err) -> {
                    if (err == null && resp != null && resp.assets() != null) {
                        for (IndividualAssetDto a : resp.assets()) {
                            String label = a.assetTypeName() != null ? a.assetTypeName() : a.assetTag();
                            assetNameById.put(a.assetId(), label);
                        }
                        DesktopErrorSupport.runOnFxThread(batchItemsTable::refresh);
                    }
                    return null;
                });
        httpClient.listStockBuckets(null, null, null, null, false, null, false, 0, 100)
                .handle((resp, err) -> {
                    if (err == null && resp != null && resp.buckets() != null) {
                        for (QuantityStockBucketDto b : resp.buckets()) {
                            String type = b.assetTypeName() != null ? b.assetTypeName() : ("Type #" + b.assetTypeId());
                            String loc = b.locationName() != null ? (" @ " + b.locationName()) : "";
                            bucketLabelById.put(b.bucketId(), type + loc);
                        }
                        DesktopErrorSupport.runOnFxThread(batchLedgerTable::refresh);
                    }
                    return null;
                });
    }

    @SuppressWarnings("unchecked")
    private static TableView<BulkAllocationBatchItemDto> buildBatchItemsTable(Map<Long, String> assetNameById) {
        TableView<BulkAllocationBatchItemDto> table = new TableView<>();
        TableColumn<BulkAllocationBatchItemDto, Integer> ordCol = new TableColumn<>("#");
        ordCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().itemOrder()));
        TableColumn<BulkAllocationBatchItemDto, Long> assetIdCol = new TableColumn<>("Asset ID");
        assetIdCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().assetId()));
        TableColumn<BulkAllocationBatchItemDto, String> tagCol = new TableColumn<>("Asset Tag");
        tagCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTag()));
        TableColumn<BulkAllocationBatchItemDto, String> nameCol = new TableColumn<>("Asset Name");
        nameCol.setCellValueFactory(c -> new SimpleStringProperty(
                assetNameById.getOrDefault(c.getValue().assetId(), "-")));
        TableColumn<BulkAllocationBatchItemDto, String> srcCol = new TableColumn<>("Source Loc");
        srcCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().sourceLocationName()));
        TableColumn<BulkAllocationBatchItemDto, String> dstCol = new TableColumn<>("Target Loc");
        dstCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().targetLocationName()));
        TableColumn<BulkAllocationBatchItemDto, String> custCol = new TableColumn<>("Custodian");
        custCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().assignedCustodianName() != null ? c.getValue().assignedCustodianName() : "-"));
        table.getColumns().addAll(ordCol, assetIdCol, tagCol, nameCol, srcCol, dstCol, custCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    @SuppressWarnings("unchecked")
    private static TableView<StockLedgerEntryDto> buildBatchLedgerTable(Map<Long, String> bucketLabelById) {
        TableView<StockLedgerEntryDto> table = new TableView<>();
        TableColumn<StockLedgerEntryDto, Long> idCol = new TableColumn<>("Entry ID");
        idCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().ledgerEntryId()));
        TableColumn<StockLedgerEntryDto, Long> bktCol = new TableColumn<>("Bucket ID");
        bktCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().bucketId()));
        TableColumn<StockLedgerEntryDto, String> nameCol = new TableColumn<>("Asset / Bucket");
        nameCol.setCellValueFactory(c -> new SimpleStringProperty(
                bucketLabelById.getOrDefault(c.getValue().bucketId(), "-")));
        TableColumn<StockLedgerEntryDto, String> typeCol = new TableColumn<>("Movement");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().movementType().name()));
        TableColumn<StockLedgerEntryDto, Integer> qtyCol = new TableColumn<>("Qty Delta");
        qtyCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().quantityDelta()));
        TableColumn<StockLedgerEntryDto, String> actorCol = new TableColumn<>("Actor");
        actorCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().actedByPersonId()));
        TableColumn<StockLedgerEntryDto, String> timeCol = new TableColumn<>("Occurred At UTC");
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue().occurredAtUtc())));
        table.getColumns().addAll(idCol, bktCol, nameCol, typeCol, qtyCol, actorCol, timeCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }
}
