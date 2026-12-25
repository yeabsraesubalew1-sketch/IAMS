package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AssetMovementResultDto;
import et.edu.dbu.iams.contracts.AssignAssetCustodianRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.IndividualAssetListResponse;
import et.edu.dbu.iams.contracts.InventoryMovementEventType;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.MoveAssetLocationRequest;
import et.edu.dbu.iams.contracts.MoveStockLocationRequest;
import et.edu.dbu.iams.contracts.MovementHistoryDto;
import et.edu.dbu.iams.contracts.MovementHistoryListResponse;
import et.edu.dbu.iams.contracts.PairedStockMovementResponse;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.QuantityStockBucketListResponse;
import et.edu.dbu.iams.contracts.StockReturnRequest;
import et.edu.dbu.iams.contracts.StockTransferRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Movements & Custody workspace using contextual modals with entity pickers, live stock
 * balance previews, and plain-language movement timelines (zero raw ID typing).
 */
public final class MovementsViewPane {

    private static final String ALL_OPTION = "ALL";

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private ReferenceDataStore refStore;
    private boolean assetMoveEnabled;
    private boolean custodyManageEnabled;
    private boolean stockMovementEnabled;
    private boolean mutationInFlight;

    private final ScrollPane rootScroll;

    // Individual assets & actions
    private final TextField assetTagFilterField;
    private final ObservableList<IndividualAssetDto> assetRows = FXCollections.observableArrayList();
    private final TableView<IndividualAssetDto> assetTable;
    private final Label selectedAssetSummaryLabel;
    private final Button moveLocationButton;
    private final Button assignCustodianButton;

    // Movement history
    private final ComboBox<String> historyEventTypeBox;
    private final ObservableList<MovementHistoryDto> movementRows = FXCollections.observableArrayList();
    private final TableView<MovementHistoryDto> movementHistoryTable;

    // Quantity stock & actions
    private final ObservableList<QuantityStockBucketDto> bucketRows = FXCollections.observableArrayList();
    private final TableView<QuantityStockBucketDto> bucketTable;
    private final Label stockResultLabel;
    private final Button stockMoveBtn;
    private final Button stockTransferBtn;
    private final Button stockReturnBtn;

    private final Label feedbackLabel;
    private final Button conflictRefreshButton;

    public MovementsViewPane(Consumer<String> beginLoading, Consumer<String> endLoading) {
        this.beginLoading = Objects.requireNonNull(beginLoading, "beginLoading must not be null");
        this.endLoading = Objects.requireNonNull(endLoading, "endLoading must not be null");

        VBox container = new VBox(14);
        container.setPadding(new Insets(20));
        container.getStyleClass().add("content-card");

        Label heading = new Label("Movements & Custody");
        heading.getStyleClass().add("section-heading");
        Label subtitle = new Label("Move assets between rooms, assign or clear custodians, transfer stock across departments, and return unused stock.");
        subtitle.getStyleClass().add("muted-text");
        subtitle.setWrapText(true);

        // ================= TAB 1: INDIVIDUAL ASSETS & CUSTODY =================
        VBox assetTab = new VBox(10);
        assetTab.setPadding(new Insets(12, 0, 0, 0));

        assetTagFilterField = new TextField();
        assetTagFilterField.setPromptText("Search assets by tag...");
        Button refreshAssetsBtn = new Button("Search");
        refreshAssetsBtn.getStyleClass().add("action-button");
        refreshAssetsBtn.setOnAction(e -> refreshAssetsAsync());
        DesktopErrorSupport.bindEnter(this::refreshAssetsAsync, assetTagFilterField);
        HBox assetFilterRow = new HBox(10, assetTagFilterField, refreshAssetsBtn);
        HBox.setHgrow(assetTagFilterField, Priority.ALWAYS);

        assetTable = buildAssetTable();
        assetTable.setItems(assetRows);
        assetTable.setPlaceholder(new Label("No individual assets loaded."));
        assetTable.setPrefHeight(185);
        assetTable.getSelectionModel().selectedItemProperty().addListener((obs, o, sel) -> {
            if (sel != null) {
                renderAssetSummary(sel);
                loadAssetMovementsAsync(sel.assetId());
            }
            updateButtonState();
        });

        selectedAssetSummaryLabel = new Label("Select an asset above to move it, update its custodian, or inspect its timeline.");
        selectedAssetSummaryLabel.setWrapText(true);
        selectedAssetSummaryLabel.getStyleClass().add("form-panel");
        selectedAssetSummaryLabel.setPadding(new Insets(8, 12, 8, 12));

        moveLocationButton = new Button("Move Location...");
        moveLocationButton.getStyleClass().add("action-button");
        moveLocationButton.setMinWidth(Region.USE_PREF_SIZE);
        moveLocationButton.setOnAction(e -> openMoveLocationDialog());

        assignCustodianButton = new Button("Change Custodian...");
        assignCustodianButton.getStyleClass().add("secondary-button");
        assignCustodianButton.setMinWidth(Region.USE_PREF_SIZE);
        assignCustodianButton.setOnAction(e -> openCustodianDialog());

        HBox assetActions = new HBox(8, moveLocationButton, assignCustodianButton);
        assetActions.setAlignment(Pos.CENTER_LEFT);

        ObservableList<String> eventOptions = FXCollections.observableArrayList(ALL_OPTION);
        for (InventoryMovementEventType et : InventoryMovementEventType.values()) {
            eventOptions.add(et.name());
        }
        historyEventTypeBox = new ComboBox<>(eventOptions);
        historyEventTypeBox.setValue(ALL_OPTION);
        historyEventTypeBox.setOnAction(e -> searchMovementsAsync());
        Button searchHistBtn = new Button("Show All Movements");
        searchHistBtn.getStyleClass().add("secondary-button");
        searchHistBtn.setOnAction(e -> searchMovementsAsync());

        Label histTitle = new Label("Movement & Custody Timeline");
        histTitle.getStyleClass().add("form-heading");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        movementHistoryTable = buildMovementHistoryTable();
        movementHistoryTable.setItems(movementRows);
        movementHistoryTable.setPlaceholder(new Label("No movement history entries found."));
        movementHistoryTable.setPrefHeight(175);

        assetTab.getChildren().addAll(
                assetFilterRow, assetTable, selectedAssetSummaryLabel, assetActions,
                new HBox(10, histTitle, sp, historyEventTypeBox, searchHistBtn),
                movementHistoryTable
        );

        // ================= TAB 2: QUANTITY STOCK MOVEMENTS =================
        VBox stockTab = new VBox(10);
        stockTab.setPadding(new Insets(12, 0, 0, 0));

        Button refreshBucketsBtn = new Button("Refresh Stock");
        refreshBucketsBtn.getStyleClass().add("action-button");
        refreshBucketsBtn.setOnAction(e -> refreshBucketsAsync());
        bucketTable = buildBucketTable();
        bucketTable.setItems(bucketRows);
        bucketTable.setPlaceholder(new Label("No quantity stock buckets loaded."));
        bucketTable.setPrefHeight(220);
        bucketTable.getSelectionModel().selectedItemProperty().addListener((obs, o, sel) -> updateButtonState());

        stockMoveBtn = new Button("Move Within Dept...");
        stockMoveBtn.getStyleClass().add("action-button");
        stockMoveBtn.setMinWidth(Region.USE_PREF_SIZE);
        stockMoveBtn.setOnAction(e -> openStockDialog("MOVE"));

        stockTransferBtn = new Button("Transfer to Dept...");
        stockTransferBtn.getStyleClass().add("secondary-button");
        stockTransferBtn.setMinWidth(Region.USE_PREF_SIZE);
        stockTransferBtn.setOnAction(e -> openStockDialog("TRANSFER"));

        stockReturnBtn = new Button("Return to Central Pool...");
        stockReturnBtn.getStyleClass().add("secondary-button");
        stockReturnBtn.setMinWidth(Region.USE_PREF_SIZE);
        stockReturnBtn.setOnAction(e -> openStockDialog("RETURN"));

        HBox stockActions = new HBox(8, stockMoveBtn, stockTransferBtn, stockReturnBtn, refreshBucketsBtn);
        stockResultLabel = new Label("Select a stock bucket above to move, transfer between departments, or return unused stock to the Central Pool.");
        stockResultLabel.setWrapText(true);
        stockResultLabel.getStyleClass().add("muted-text");

        stockTab.getChildren().addAll(bucketTable, stockActions, stockResultLabel);

        TabPane tabs = new TabPane(
                new Tab("Individual Assets & Custody", assetTab),
                new Tab("Quantity Stock Movements", stockTab)
        );
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);
        conflictRefreshButton = new Button("Refresh Latest Data");
        conflictRefreshButton.getStyleClass().add("secondary-button");
        conflictRefreshButton.setVisible(false);
        conflictRefreshButton.setManaged(false);
        conflictRefreshButton.setOnAction(e -> refreshAllAsync());

        HBox feedbackBar = new HBox(10, feedbackLabel, conflictRefreshButton);
        HBox.setHgrow(feedbackLabel, Priority.ALWAYS);

        container.getChildren().addAll(heading, subtitle, tabs, feedbackBar);
        rootScroll = new ScrollPane(container);
        rootScroll.setFitToWidth(true);
        setCapabilities(false, false, false);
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
        assetRows.clear();
        movementRows.clear();
        bucketRows.clear();
        selectedAssetSummaryLabel.setText("Select an asset above to move it, update its custodian, or inspect its timeline.");
        DesktopErrorSupport.clearFeedback(feedbackLabel);
        conflictRefreshButton.setVisible(false);
        conflictRefreshButton.setManaged(false);
    }

    public void setCapabilities(boolean assetMoveEnabled, boolean custodyManageEnabled, boolean stockMovementEnabled) {
        this.assetMoveEnabled = assetMoveEnabled;
        this.custodyManageEnabled = custodyManageEnabled;
        this.stockMovementEnabled = stockMovementEnabled;
        moveLocationButton.setVisible(assetMoveEnabled);
        moveLocationButton.setManaged(assetMoveEnabled);
        assignCustodianButton.setVisible(custodyManageEnabled);
        assignCustodianButton.setManaged(custodyManageEnabled);
        stockMoveBtn.setVisible(stockMovementEnabled);
        stockMoveBtn.setManaged(stockMovementEnabled);
        stockTransferBtn.setVisible(stockMovementEnabled);
        stockTransferBtn.setManaged(stockMovementEnabled);
        stockReturnBtn.setVisible(stockMovementEnabled);
        stockReturnBtn.setManaged(stockMovementEnabled);
        updateButtonState();
    }

    private void openMoveLocationDialog() {
        IndividualAssetDto asset = assetTable.getSelectionModel().getSelectedItem();
        if (asset == null || httpClient == null) return;
        ReferenceDataStore store = ensureRefStore();
        store.refreshLocationsAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(() -> {
            ComboBox<UiSupport.EntityOption<LocationDto>> locPicker = UiSupport.createEntityPicker("New location...", 320);
            UiSupport.populatePicker(locPicker, store.activeLocations(),
                    LocationDto::locationId, l -> l.name() + " (" + l.code() + ")", false);
            TextField reasonField = new TextField();
            reasonField.setPromptText("Reason for moving this asset *");

            GridPane grid = UiSupport.createFormGrid();
            UiSupport.addFormRow(grid, 0, "Current Location", new Label(asset.locationName()), null);
            UiSupport.addFormRow(grid, 1, "New Location *", locPicker, "Preserves department and custodian.");
            UiSupport.addFormRow(grid, 2, "Reason *", reasonField, null);

            Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, "Move Asset Location",
                    asset.assetTag() + " - " + asset.assetTypeName(), grid, "Move Asset", false);
            Optional<ButtonType> res = dlg.showAndWait();
            if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
            Long locId = UiSupport.selectedIdOrNull(locPicker);
            String reason = DesktopErrorSupport.optionalText(reasonField.getText());
            if (locId == null || reason == null) {
                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton,
                        new IllegalArgumentException("Choose a location and enter a reason."));
                return;
            }
            submitMoveAssetLocation(asset.assetId(), new MoveAssetLocationRequest(locId, reason));
        }));
    }

    private void openCustodianDialog() {
        IndividualAssetDto asset = assetTable.getSelectionModel().getSelectedItem();
        if (asset == null || httpClient == null) return;
        ReferenceDataStore store = ensureRefStore();
        store.refreshUsersAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(() -> {
            ComboBox<UiSupport.EntityOption<UserSummaryDto>> userPicker =
                    UiSupport.createEntityPicker("Choose custodian...", 320);
            java.util.List<UserSummaryDto> custodians = store.activeCustodiansForDepartment(asset.responsibleDepartmentId());
            UiSupport.populatePicker(userPicker, custodians,
                    UserSummaryDto::userId, ReferenceDataStore::formatUserOption, false);
            CheckBox clearCheck = new CheckBox("Clear custodian (leave unassigned)");
            userPicker.disableProperty().bind(clearCheck.selectedProperty());
            TextField reasonField = new TextField();
            reasonField.setPromptText("Reason for custody change *");

            GridPane grid = UiSupport.createFormGrid();
            UiSupport.addFormRow(grid, 0, "Current Custodian",
                    new Label(asset.individualCustodianName() != null ? asset.individualCustodianName() : "None"), null);
            String custHint = custodians.isEmpty()
                    ? "No active users with the Asset Custodian role in this department."
                    : "Filtered to active Asset Custodians in this department.";
            UiSupport.addFormRow(grid, 1, "New Custodian", new VBox(6, userPicker, clearCheck), custHint);
            UiSupport.addFormRow(grid, 2, "Reason *", reasonField, null);

            Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, "Update Asset Custodian",
                    asset.assetTag() + " - " + asset.assetTypeName(), grid, "Save Custodian", false);
            Optional<ButtonType> res = dlg.showAndWait();
            if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
            String reason = DesktopErrorSupport.optionalText(reasonField.getText());
            Long uid = clearCheck.isSelected() ? null : UiSupport.selectedIdOrNull(userPicker);
            if (reason == null || (!clearCheck.isSelected() && uid == null)) {
                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton,
                        new IllegalArgumentException("Select a custodian (or check clear) and enter a reason."));
                return;
            }
            submitUpdateCustodian(asset.assetId(), new AssignAssetCustodianRequest(uid, reason));
        }));
    }

    private void openStockDialog(String mode) {
        QuantityStockBucketDto bucket = bucketTable.getSelectionModel().getSelectedItem();
        if (bucket == null || httpClient == null) return;
        ReferenceDataStore store = ensureRefStore();
        store.refreshCoreAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(() -> {
            int max = Math.max(1, bucket.availableQuantity());
            Spinner<Integer> qtySpinner = new Spinner<>(1, max, 1);
            qtySpinner.setEditable(true);
            Label preview = UiSupport.createHintLabel("After move: Source " + bucket.availableQuantity()
                    + " -> " + (bucket.availableQuantity() - 1));
            qtySpinner.valueProperty().addListener((o, oldV, newV) -> {
                int v = newV != null ? newV : 0;
                preview.setText("After move: Source available " + bucket.availableQuantity()
                        + " -> " + Math.max(0, bucket.availableQuantity() - v));
            });

            ComboBox<UiSupport.EntityOption<DepartmentDto>> deptPicker =
                    UiSupport.createEntityPicker("Destination department...", 320);
            UiSupport.populatePicker(deptPicker, store.activeDepartments(),
                    DepartmentDto::departmentId, d -> d.name() + " (" + d.code() + ")", false);

            ComboBox<UiSupport.EntityOption<LocationDto>> locPicker =
                    UiSupport.createEntityPicker("Target location...", 320);
            UiSupport.populatePicker(locPicker, store.activeLocations(),
                    LocationDto::locationId, l -> l.name() + " (" + l.code() + ")", false);
            if (!locPicker.getItems().isEmpty()) locPicker.getSelectionModel().selectFirst();

            TextField reasonField = new TextField();
            reasonField.setPromptText("Reason *");

            GridPane grid = UiSupport.createFormGrid();
            int r = 0;
            if ("TRANSFER".equals(mode)) {
                UiSupport.addFormRow(grid, r++, "Destination Dept *", deptPicker, null);
            }
            UiSupport.addFormRow(grid, r++, "RETURN".equals(mode) ? "Central Pool Location *" : "Target Location *", locPicker, null);
            UiSupport.addFormRow(grid, r++, "Quantity *", new VBox(4, qtySpinner, preview), null);
            UiSupport.addFormRow(grid, r, "Reason *", reasonField, null);

            String title = switch (mode) {
                case "TRANSFER" -> "Transfer Stock to Department";
                case "RETURN" -> "Return Stock to Central Pool";
                default -> "Move Stock Within Department";
            };
            Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, title,
                    bucket.assetTypeName() + " @ " + bucket.locationName() + " (" + bucket.availableQuantity() + " available)",
                    grid, "Confirm", false);
            Optional<ButtonType> res = dlg.showAndWait();
            if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;

            Long locId = UiSupport.selectedIdOrNull(locPicker);
            String reason = DesktopErrorSupport.optionalText(reasonField.getText());
            if (locId == null || reason == null) {
                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton,
                        new IllegalArgumentException("Choose a location and enter a reason."));
                return;
            }
            if ("TRANSFER".equals(mode)) {
                Long deptId = UiSupport.selectedIdOrNull(deptPicker);
                if (deptId == null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton,
                            new IllegalArgumentException("Choose a destination department."));
                    return;
                }
                submitStockTransfer(new StockTransferRequest(bucket.bucketId(), deptId, locId, qtySpinner.getValue(), reason));
            } else if ("RETURN".equals(mode)) {
                submitStockReturn(new StockReturnRequest(bucket.bucketId(), locId, qtySpinner.getValue(), reason));
            } else {
                submitStockLocationMove(bucket.bucketId(), new MoveStockLocationRequest(locId, qtySpinner.getValue(), reason));
            }
        }));
    }

    public CompletableFuture<Void> refreshAllAsync() {
        return CompletableFuture.allOf(refreshAssetsAsync(), refreshBucketsAsync(), searchMovementsAsync());
    }

    public CompletableFuture<Void> refreshAssetsAsync() {
        if (httpClient == null) return CompletableFuture.completedFuture(null);
        String tag = DesktopErrorSupport.optionalText(assetTagFilterField.getText());
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading assets..."));
        return httpClient.listIndividualAssets(
                        null, null, null, null, false, null, null, null, null, tag, null, 0, 50)
                .handle((IndividualAssetListResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        else {
                            assetRows.setAll(res.assets());
                            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshButton,
                                    "Loaded " + res.assets().size() + " asset(s).");
                        }
                        endLoading.accept("Assets loaded.");
                    });
                    return null;
                });
    }

    public CompletableFuture<Void> loadAssetMovementsAsync(long assetId) {
        if (httpClient == null) return CompletableFuture.completedFuture(null);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading movement history..."));
        return httpClient.listAssetMovements(assetId, 0, 50)
                .handle((MovementHistoryListResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        else movementRows.setAll(res.movements());
                        endLoading.accept("Asset movements loaded.");
                    });
                    return null;
                });
    }

    public CompletableFuture<Void> searchMovementsAsync() {
        if (httpClient == null) return CompletableFuture.completedFuture(null);
        String rawType = historyEventTypeBox.getValue();
        InventoryMovementEventType eventType = (rawType != null && !ALL_OPTION.equals(rawType))
                ? InventoryMovementEventType.valueOf(rawType) : null;
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading movements..."));
        return httpClient.searchMovements(null, eventType, null, 0, 50)
                .handle((MovementHistoryListResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        else movementRows.setAll(res.movements());
                        endLoading.accept("Movement search complete.");
                    });
                    return null;
                });
    }

    public CompletableFuture<Void> refreshBucketsAsync() {
        if (httpClient == null) return CompletableFuture.completedFuture(null);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading stock buckets..."));
        return httpClient.listStockBuckets(null, null, null, null, false, null, false, 0, 50)
                .handle((QuantityStockBucketListResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        else bucketRows.setAll(res.buckets());
                        endLoading.accept("Stock buckets loaded.");
                    });
                    return null;
                });
    }

    public CompletableFuture<AssetMovementResultDto> submitMoveAssetLocation(long assetId, MoveAssetLocationRequest request) {
        if (httpClient == null || mutationInFlight) return CompletableFuture.completedFuture(null);
        setMutationInFlight(true);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Moving asset location..."));
        return httpClient.moveAssetLocation(assetId, request)
                .handle((AssetMovementResultDto res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        setMutationInFlight(false);
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        else {
                            renderAssetSummary(res.asset());
                            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshButton,
                                    "Moved " + res.asset().assetTag() + " to " + res.asset().locationName() + ".");
                            refreshAssetsAsync();
                            loadAssetMovementsAsync(assetId);
                        }
                        endLoading.accept("Location move finished.");
                    });
                    return err == null ? res : null;
                });
    }

    public CompletableFuture<AssetMovementResultDto> submitUpdateCustodian(
            long assetId, AssignAssetCustodianRequest request) {
        if (httpClient == null || mutationInFlight) return CompletableFuture.completedFuture(null);
        setMutationInFlight(true);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Updating custodian..."));
        return httpClient.assignOrUpdateCustodian(assetId, request)
                .handle((AssetMovementResultDto res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        setMutationInFlight(false);
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        else {
                            renderAssetSummary(res.asset());
                            String custDesc = res.asset().individualCustodianName() != null
                                    ? res.asset().individualCustodianName() : "None";
                            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshButton,
                                    "Updated custodian for " + res.asset().assetTag() + " -> " + custDesc + ".");
                            refreshAssetsAsync();
                            loadAssetMovementsAsync(assetId);
                        }
                        endLoading.accept("Custodian update finished.");
                    });
                    return err == null ? res : null;
                });
    }

    public CompletableFuture<PairedStockMovementResponse> submitStockLocationMove(
            long bucketId, MoveStockLocationRequest request) {
        return handleStockMovementFuture("Moving stock...", httpClient.moveStockLocation(bucketId, request));
    }

    public CompletableFuture<PairedStockMovementResponse> submitStockTransfer(StockTransferRequest request) {
        return handleStockMovementFuture("Transferring stock...", httpClient.transferStock(request));
    }

    public CompletableFuture<PairedStockMovementResponse> submitStockReturn(StockReturnRequest request) {
        return handleStockMovementFuture("Returning stock...", httpClient.returnStockToCentralPool(request));
    }

    private CompletableFuture<PairedStockMovementResponse> handleStockMovementFuture(
            String loadingMessage, CompletableFuture<PairedStockMovementResponse> future) {
        if (httpClient == null || mutationInFlight) return CompletableFuture.completedFuture(null);
        setMutationInFlight(true);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept(loadingMessage));
        return future.handle((PairedStockMovementResponse res, Throwable err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                setMutationInFlight(false);
                if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                else {
                    QuantityStockBucketDto src = res.sourceBucket();
                    QuantityStockBucketDto dst = res.destinationBucket();
                    String summary = String.format(
                            "Moved stock successfully | Source (%s @ %s): onHand=%d, avail=%d | Destination (%s @ %s): onHand=%d, avail=%d",
                            src.responsibleDepartmentName() != null ? src.responsibleDepartmentName() : "Central Pool",
                            src.locationName(), src.onHandQuantity(), src.availableQuantity(),
                            dst.responsibleDepartmentName() != null ? dst.responsibleDepartmentName() : "Central Pool",
                            dst.locationName(), dst.onHandQuantity(), dst.availableQuantity());
                    stockResultLabel.setText(summary);
                    DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshButton, summary);
                    refreshBucketsAsync();
                }
                endLoading.accept("Stock movement finished.");
            });
            return err == null ? res : null;
        });
    }

    private void renderAssetSummary(IndividualAssetDto asset) {
        selectedAssetSummaryLabel.setText(String.format(
                "%s (%s)  |  Dept: %s  |  Location: %s  |  Custodian: %s  |  Status: %s  |  Hold: %s",
                asset.assetTag(),
                asset.assetTypeName(),
                asset.responsibleDepartmentName() != null ? asset.responsibleDepartmentName() : "Central Pool",
                asset.locationName(),
                asset.individualCustodianName() != null ? asset.individualCustodianName() : "None",
                UiSupport.humanize(asset.operationalState()),
                asset.reviewerHoldActive() ? "Active - " + asset.reviewerHoldReason() : "None"
        ));
    }

    private ReferenceDataStore ensureRefStore() {
        ReferenceDataStore s = refStore != null ? refStore : new ReferenceDataStore();
        s.setHttpClient(httpClient);
        return s;
    }

    private void setMutationInFlight(boolean inFlight) {
        this.mutationInFlight = inFlight;
        updateButtonState();
    }

    private void updateButtonState() {
        boolean hasAsset = assetTable.getSelectionModel().getSelectedItem() != null;
        boolean hasBucket = bucketTable.getSelectionModel().getSelectedItem() != null;
        moveLocationButton.setDisable(!assetMoveEnabled || mutationInFlight || !hasAsset);
        assignCustodianButton.setDisable(!custodyManageEnabled || mutationInFlight || !hasAsset);
        stockMoveBtn.setDisable(!stockMovementEnabled || mutationInFlight || !hasBucket);
        stockTransferBtn.setDisable(!stockMovementEnabled || mutationInFlight || !hasBucket);
        stockReturnBtn.setDisable(!stockMovementEnabled || mutationInFlight || !hasBucket);
    }

    // Accessors for headless tests
    public ObservableList<IndividualAssetDto> getAssetRows() { return assetRows; }
    public ObservableList<MovementHistoryDto> getMovementRows() { return movementRows; }
    public ObservableList<QuantityStockBucketDto> getBucketRows() { return bucketRows; }
    public String getSelectedAssetSummaryText() { return selectedAssetSummaryLabel.getText(); }
    public String getStockResultText() { return stockResultLabel.getText(); }
    public String getFeedbackText() { return feedbackLabel.getText(); }
    public boolean isConflictRefreshVisible() { return conflictRefreshButton.isVisible(); }

    @SuppressWarnings("unchecked")
    private static TableView<IndividualAssetDto> buildAssetTable() {
        TableView<IndividualAssetDto> table = new TableView<>();
        TableColumn<IndividualAssetDto, String> tagCol = new TableColumn<>("Asset Tag");
        tagCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTag()));
        TableColumn<IndividualAssetDto, String> typeCol = new TableColumn<>("Asset Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTypeName()));
        TableColumn<IndividualAssetDto, String> deptCol = new TableColumn<>("Department / Pool");
        deptCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().responsibleDepartmentName() != null ? c.getValue().responsibleDepartmentName() : "Central Pool"));
        TableColumn<IndividualAssetDto, String> locCol = new TableColumn<>("Location");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().locationName()));
        TableColumn<IndividualAssetDto, String> custCol = new TableColumn<>("Custodian");
        custCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().individualCustodianName() != null ? c.getValue().individualCustodianName() : "-"));
        TableColumn<IndividualAssetDto, UiSupport.StatusBadge> holdCol = new TableColumn<>("Hold");
        UiSupport.installBadgeColumn(holdCol, a -> a.reviewerHoldActive()
                ? new UiSupport.StatusBadge(
                        "On Hold",
                        UiSupport.Tone.DANGER,
                        (a.reviewerHoldReason() != null && !a.reviewerHoldReason().isBlank())
                                ? a.reviewerHoldReason()
                                : "Active reviewer hold (no reason recorded).")
                : new UiSupport.StatusBadge("Clear", UiSupport.Tone.SUCCESS));
        table.getColumns().addAll(tagCol, typeCol, deptCol, locCol, custCol, holdCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    @SuppressWarnings("unchecked")
    private static TableView<MovementHistoryDto> buildMovementHistoryTable() {
        TableView<MovementHistoryDto> table = new TableView<>();
        TableColumn<MovementHistoryDto, String> typeCol = new TableColumn<>("Event");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(UiSupport.humanize(c.getValue().eventType())));
        TableColumn<MovementHistoryDto, String> tagCol = new TableColumn<>("Asset Tag");
        tagCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTag()));
        TableColumn<MovementHistoryDto, String> locCol = new TableColumn<>("Location Change");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().fromLocationName() + " -> " + c.getValue().toLocationName()));
        TableColumn<MovementHistoryDto, String> custCol = new TableColumn<>("Custodian Change");
        custCol.setCellValueFactory(c -> new SimpleStringProperty(
                (c.getValue().fromCustodianName() != null ? c.getValue().fromCustodianName() : "None")
                        + " -> " + (c.getValue().toCustodianName() != null ? c.getValue().toCustodianName() : "None")));
        TableColumn<MovementHistoryDto, String> actorCol = new TableColumn<>("By");
        actorCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().actedByPersonId()));
        TableColumn<MovementHistoryDto, String> timeCol = new TableColumn<>("When");
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue().occurredAtUtc())));
        table.getColumns().addAll(typeCol, tagCol, locCol, custCol, actorCol, timeCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    @SuppressWarnings("unchecked")
    private static TableView<QuantityStockBucketDto> buildBucketTable() {
        TableView<QuantityStockBucketDto> table = new TableView<>();
        TableColumn<QuantityStockBucketDto, String> typeCol = new TableColumn<>("Asset Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTypeName()));
        TableColumn<QuantityStockBucketDto, String> deptCol = new TableColumn<>("Department / Pool");
        deptCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().responsibleDepartmentName() != null
                        ? c.getValue().responsibleDepartmentName() : "Central Pool"));
        TableColumn<QuantityStockBucketDto, String> locCol = new TableColumn<>("Location");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().locationName()));
        TableColumn<QuantityStockBucketDto, Integer> onHandCol = new TableColumn<>("On Hand");
        onHandCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().onHandQuantity()));
        TableColumn<QuantityStockBucketDto, Integer> resCol = new TableColumn<>("Reserved");
        resCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().reservedQuantity()));
        TableColumn<QuantityStockBucketDto, Integer> availCol = new TableColumn<>("Available");
        availCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().availableQuantity()));
        table.getColumns().addAll(typeCol, deptCol, locCol, onHandCol, resCol, availCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }
}
