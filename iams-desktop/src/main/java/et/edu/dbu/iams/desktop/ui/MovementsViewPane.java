package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AssetMovementResultDto;
import et.edu.dbu.iams.contracts.AssignAssetCustodianRequest;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.IndividualAssetListResponse;
import et.edu.dbu.iams.contracts.InventoryMovementEventType;
import et.edu.dbu.iams.contracts.MoveAssetLocationRequest;
import et.edu.dbu.iams.contracts.MoveStockLocationRequest;
import et.edu.dbu.iams.contracts.MovementHistoryDto;
import et.edu.dbu.iams.contracts.MovementHistoryListResponse;
import et.edu.dbu.iams.contracts.PairedStockMovementResponse;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.QuantityStockBucketListResponse;
import et.edu.dbu.iams.contracts.StockReturnRequest;
import et.edu.dbu.iams.contracts.StockTransferRequest;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * M05 Asset & Quantity-Stock Movements desktop pane:
 * Section 1 handles Individual Asset direct location moves, custodian assignments, and
 * append-only movement history.
 * Section 2 handles Quantity-Stock location moves, interdepartmental stock transfers, and
 * Central Pool stock returns (explicitly separated from individual-asset transfers, with
 * server-returned resulting balances and no general stock adjustment).
 */
public final class MovementsViewPane {

    private static final String ALL_OPTION = "ALL";

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private boolean assetMoveEnabled;
    private boolean custodyManageEnabled;
    private boolean stockMovementEnabled;
    private boolean mutationInFlight;

    private final ScrollPane rootScroll;

    // --- Section 1: Individual Asset Movements & History ---
    private final TextField assetTagFilterField;
    private final ObservableList<IndividualAssetDto> assetRows = FXCollections.observableArrayList();
    private final TableView<IndividualAssetDto> assetTable;
    private final Label selectedAssetSummaryLabel;

    private final VBox assetLocationMoveBox;
    private final TextField moveAssetIdField;
    private final TextField moveTargetLocIdField;
    private final TextField moveReasonField;
    private final Button moveLocationButton;

    private final VBox custodianAssignBox;
    private final TextField custAssetIdField;
    private final TextField custUserIdField;
    private final CheckBox clearCustodianCheck;
    private final TextField custReasonField;
    private final Button assignCustodianButton;

    private final TextField historyAssetFilterField;
    private final ComboBox<String> historyEventTypeBox;
    private final TextField historyCustodianFilterField;
    private final ObservableList<MovementHistoryDto> movementRows = FXCollections.observableArrayList();
    private final TableView<MovementHistoryDto> movementHistoryTable;

    // --- Section 2: Quantity-Stock Movements & Balances ---
    private final ObservableList<QuantityStockBucketDto> bucketRows = FXCollections.observableArrayList();
    private final TableView<QuantityStockBucketDto> bucketTable;
    private final Label stockResultLabel;

    private final VBox stockMovementBox;
    private final ComboBox<String> stockOperationBox;
    private final TextField stockSourceBucketField;
    private final TextField stockDestDeptField;
    private final TextField stockDestLocField;
    private final TextField stockQtyField;
    private final TextField stockReasonField;
    private final Button submitStockMovementButton;

    // Feedback & 409 refresh
    private final Label feedbackLabel;
    private final Button conflictRefreshButton;

    public MovementsViewPane(Consumer<String> beginLoading, Consumer<String> endLoading) {
        this.beginLoading = Objects.requireNonNull(beginLoading, "beginLoading must not be null");
        this.endLoading = Objects.requireNonNull(endLoading, "endLoading must not be null");

        VBox container = new VBox(14);
        container.setPadding(new Insets(16));

        Label heading = new Label("Individual Asset & Quantity-Stock Movements");
        heading.getStyleClass().add("section-heading");

        // --- Individual Assets Table & Detail ---
        VBox assetCard = new VBox(10);
        assetCard.getStyleClass().add("content-card");
        assetCard.setPadding(new Insets(14));
        Label assetTitle = new Label("Individual Asset Current State (Department, Location, Custodian, Hold)");
        assetTitle.getStyleClass().add("form-heading");

        assetTagFilterField = new TextField();
        assetTagFilterField.setPromptText("Filter assets by tag (optional)");
        Button refreshAssetsBtn = new Button("Load Assets");
        refreshAssetsBtn.getStyleClass().add("action-button");
        refreshAssetsBtn.setOnAction(e -> refreshAssetsAsync());
        DesktopErrorSupport.bindEnter(this::refreshAssetsAsync, assetTagFilterField);
        HBox assetFilterRow = new HBox(8, assetTagFilterField, refreshAssetsBtn);
        HBox.setHgrow(assetTagFilterField, Priority.ALWAYS);

        assetTable = buildAssetTable();
        assetTable.setItems(assetRows);
        assetTable.setPlaceholder(new Label("No individual assets loaded."));
        assetTable.setPrefHeight(165);

        selectedAssetSummaryLabel = new Label("Select an individual asset to populate IDs and view its movement history.");
        selectedAssetSummaryLabel.setWrapText(true);
        selectedAssetSummaryLabel.getStyleClass().add("muted-text");

        assetTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) -> {
            if (selected != null) {
                onAssetSelected(selected);
            }
        });

        assetLocationMoveBox = new VBox(6);
        assetLocationMoveBox.getStyleClass().add("form-panel");
        assetLocationMoveBox.setPadding(new Insets(10));
        Label locMoveTitle = new Label("Direct Location-Only Move (Preserves Department & Custodian)");
        locMoveTitle.getStyleClass().add("status-key");
        moveAssetIdField = new TextField();
        moveAssetIdField.setPromptText("Asset ID *");
        moveTargetLocIdField = new TextField();
        moveTargetLocIdField.setPromptText("Target Location ID *");
        moveReasonField = new TextField();
        moveReasonField.setPromptText("Move reason *");
        moveLocationButton = new Button("Move Asset Location");
        moveLocationButton.getStyleClass().add("action-button");
        moveLocationButton.setOnAction(e -> submitAssetLocationMoveFromUi());
        assetLocationMoveBox.getChildren().addAll(
                locMoveTitle,
                new HBox(8, moveAssetIdField, moveTargetLocIdField, moveReasonField, moveLocationButton));

        custodianAssignBox = new VBox(6);
        custodianAssignBox.getStyleClass().add("form-panel");
        custodianAssignBox.setPadding(new Insets(10));
        Label custTitle = new Label("Custodian Assignment / Change / Clear");
        custTitle.getStyleClass().add("status-key");
        custAssetIdField = new TextField();
        custAssetIdField.setPromptText("Asset ID *");
        custUserIdField = new TextField();
        custUserIdField.setPromptText("Custodian User ID");
        clearCustodianCheck = new CheckBox("Clear Custodian (NULL)");
        clearCustodianCheck.selectedProperty().addListener((obs, o, clear) -> custUserIdField.setDisable(clear));
        custReasonField = new TextField();
        custReasonField.setPromptText("Custody update reason *");
        assignCustodianButton = new Button("Update Custodian");
        assignCustodianButton.getStyleClass().add("action-button");
        assignCustodianButton.setOnAction(e -> submitCustodianUpdateFromUi());
        custodianAssignBox.getChildren().addAll(
                custTitle,
                new HBox(8, custAssetIdField, custUserIdField, clearCustodianCheck, custReasonField, assignCustodianButton));

        assetCard.getChildren().addAll(
                assetTitle, assetFilterRow, assetTable, selectedAssetSummaryLabel,
                assetLocationMoveBox, custodianAssignBox);

        // --- Movement History Card ---
        VBox historyCard = new VBox(10);
        historyCard.getStyleClass().add("content-card");
        historyCard.setPadding(new Insets(14));
        Label historyTitle = new Label("Individual Asset Movement & Custody History (Backend Timeline)");
        historyTitle.getStyleClass().add("form-heading");

        historyAssetFilterField = new TextField();
        historyAssetFilterField.setPromptText("Asset ID (optional)");
        ObservableList<String> eventOptions = FXCollections.observableArrayList(ALL_OPTION);
        for (InventoryMovementEventType et : InventoryMovementEventType.values()) {
            eventOptions.add(et.name());
        }
        historyEventTypeBox = new ComboBox<>(eventOptions);
        historyEventTypeBox.setValue(ALL_OPTION);
        historyCustodianFilterField = new TextField();
        historyCustodianFilterField.setPromptText("Custodian User ID (optional)");
        Button searchHistoryBtn = new Button("Search Movements");
        searchHistoryBtn.getStyleClass().add("action-button");
        searchHistoryBtn.setOnAction(e -> searchMovementsAsync());
        DesktopErrorSupport.bindEnter(this::searchMovementsAsync, historyAssetFilterField, historyCustodianFilterField);

        HBox historyFilterRow = new HBox(8, historyAssetFilterField, historyEventTypeBox,
                historyCustodianFilterField, searchHistoryBtn);
        movementHistoryTable = buildMovementHistoryTable();
        movementHistoryTable.setItems(movementRows);
        movementHistoryTable.setPlaceholder(new Label("No movement history entries loaded."));
        movementHistoryTable.setPrefHeight(165);
        historyCard.getChildren().addAll(historyTitle, historyFilterRow, movementHistoryTable);

        // --- Quantity-Stock Movements Card ---
        VBox stockCard = new VBox(10);
        stockCard.getStyleClass().add("content-card");
        stockCard.setPadding(new Insets(14));
        Label stockTitle = new Label("Quantity-Stock Movements & Resulting Server Balances (Distinct from Asset Transfers)");
        stockTitle.getStyleClass().add("form-heading");

        Button refreshBucketsBtn = new Button("Refresh Stock Buckets");
        refreshBucketsBtn.getStyleClass().add("action-button");
        refreshBucketsBtn.setOnAction(e -> refreshBucketsAsync());
        bucketTable = buildBucketTable();
        bucketTable.setItems(bucketRows);
        bucketTable.setPlaceholder(new Label("No quantity stock buckets loaded."));
        bucketTable.setPrefHeight(150);

        stockResultLabel = new Label("Select a bucket and execute a stock location move, stock transfer, or Central Pool return.");
        stockResultLabel.setWrapText(true);
        stockResultLabel.getStyleClass().add("muted-text");

        stockMovementBox = new VBox(8);
        stockMovementBox.getStyleClass().add("form-panel");
        stockMovementBox.setPadding(new Insets(10));
        stockOperationBox = new ComboBox<>(FXCollections.observableArrayList(
                "STOCK_LOCATION_MOVE", "STOCK_TRANSFER", "STOCK_RETURN_TO_POOL"));
        stockOperationBox.setValue("STOCK_LOCATION_MOVE");
        stockSourceBucketField = new TextField();
        stockSourceBucketField.setPromptText("Source Bucket ID *");
        stockDestDeptField = new TextField();
        stockDestDeptField.setPromptText("Dest Dept ID (Transfer)");
        stockDestDeptField.setDisable(true);
        bucketTable.getSelectionModel().selectedItemProperty().addListener((obs, o, selected) -> {
            if (selected != null) {
                stockSourceBucketField.setText(String.valueOf(selected.bucketId()));
            }
        });
        stockOperationBox.valueProperty().addListener((obs, o, op) -> {
            boolean needsDept = "STOCK_TRANSFER".equals(op);
            stockDestDeptField.setDisable(!needsDept);
            if (!needsDept) {
                stockDestDeptField.clear();
            }
        });
        stockDestLocField = new TextField();
        stockDestLocField.setPromptText("Target / Pool Location ID *");
        stockQtyField = new TextField();
        stockQtyField.setPromptText("Quantity *");
        stockReasonField = new TextField();
        stockReasonField.setPromptText("Stock movement reason *");
        submitStockMovementButton = new Button("Execute Stock Movement");
        submitStockMovementButton.getStyleClass().add("action-button");
        submitStockMovementButton.setOnAction(e -> submitStockMovementFromUi());

        stockMovementBox.getChildren().addAll(
                new HBox(8, stockOperationBox, stockSourceBucketField, stockDestDeptField, stockDestLocField, stockQtyField),
                new HBox(8, stockReasonField, submitStockMovementButton));
        HBox.setHgrow(stockReasonField, Priority.ALWAYS);

        stockCard.getChildren().addAll(stockTitle, refreshBucketsBtn, bucketTable, stockMovementBox, stockResultLabel);

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);
        conflictRefreshButton = new Button("Refresh Latest Data");
        conflictRefreshButton.getStyleClass().add("secondary-button");
        conflictRefreshButton.setVisible(false);
        conflictRefreshButton.setManaged(false);
        conflictRefreshButton.setOnAction(e -> refreshAllAsync());

        HBox feedbackBar = new HBox(10, feedbackLabel, conflictRefreshButton);
        HBox.setHgrow(feedbackLabel, Priority.ALWAYS);

        container.getChildren().addAll(heading, assetCard, historyCard, stockCard, feedbackBar);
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

    public void setCapabilities(boolean assetMoveEnabled, boolean custodyManageEnabled, boolean stockMovementEnabled) {
        this.assetMoveEnabled = assetMoveEnabled;
        this.custodyManageEnabled = custodyManageEnabled;
        this.stockMovementEnabled = stockMovementEnabled;

        assetLocationMoveBox.setVisible(assetMoveEnabled);
        assetLocationMoveBox.setManaged(assetMoveEnabled);
        custodianAssignBox.setVisible(custodyManageEnabled);
        custodianAssignBox.setManaged(custodyManageEnabled);
        stockMovementBox.setVisible(stockMovementEnabled);
        stockMovementBox.setManaged(stockMovementEnabled);
        updateButtonState();
    }

    public CompletableFuture<Void> refreshAllAsync() {
        return CompletableFuture.allOf(
                refreshAssetsAsync(),
                refreshBucketsAsync(),
                searchMovementsAsync()
        );
    }

    public CompletableFuture<Void> refreshAssetsAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        String tag = DesktopErrorSupport.optionalText(assetTagFilterField.getText());
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading assets..."));
        return httpClient.listIndividualAssets(
                        null, null, null, null, false, null, null, null, null, tag, null, 0, 50)
                .handle((IndividualAssetListResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            assetRows.setAll(res.assets());
                            DesktopErrorSupport.applySuccessFeedback(
                                    feedbackLabel, conflictRefreshButton,
                                    "Loaded " + res.assets().size() + " individual asset(s).");
                        }
                        endLoading.accept("Assets loaded.");
                    });
                    return null;
                });
    }

    public CompletableFuture<Void> loadAssetMovementsAsync(long assetId) {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading movements for asset #" + assetId + "..."));
        return httpClient.listAssetMovements(assetId, 0, 50)
                .handle((MovementHistoryListResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            movementRows.setAll(res.movements());
                        }
                        endLoading.accept("Asset movements loaded.");
                    });
                    return null;
                });
    }

    public CompletableFuture<Void> searchMovementsAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        Long assetId;
        Long custodianId;
        try {
            assetId = DesktopErrorSupport.parseOptionalPositiveLong(historyAssetFilterField.getText(), "Asset ID");
            custodianId = DesktopErrorSupport.parseOptionalPositiveLong(
                    historyCustodianFilterField.getText(), "Custodian User ID");
        } catch (IllegalArgumentException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, ex);
            return CompletableFuture.completedFuture(null);
        }
        String rawType = historyEventTypeBox.getValue();
        InventoryMovementEventType eventType = (rawType != null && !ALL_OPTION.equals(rawType))
                ? InventoryMovementEventType.valueOf(rawType)
                : null;

        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Searching movement history..."));
        return httpClient.searchMovements(assetId, eventType, custodianId, 0, 50)
                .handle((MovementHistoryListResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            movementRows.setAll(res.movements());
                        }
                        endLoading.accept("Movement search complete.");
                    });
                    return null;
                });
    }

    public CompletableFuture<Void> refreshBucketsAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading stock buckets..."));
        return httpClient.listStockBuckets(null, null, null, null, false, null, false, 0, 50)
                .handle((QuantityStockBucketListResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            bucketRows.setAll(res.buckets());
                        }
                        endLoading.accept("Stock buckets loaded.");
                    });
                    return null;
                });
    }

    CompletableFuture<AssetMovementResultDto> submitAssetLocationMoveFromUi() {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        long assetId;
        MoveAssetLocationRequest request;
        try {
            assetId = DesktopErrorSupport.parsePositiveLong(moveAssetIdField.getText(), "Asset ID");
            long targetLocId = DesktopErrorSupport.parsePositiveLong(moveTargetLocIdField.getText(), "Target Location ID");
            String reason = DesktopErrorSupport.optionalText(moveReasonField.getText());
            if (reason == null) {
                throw new IllegalArgumentException("Move reason is required.");
            }
            request = new MoveAssetLocationRequest(targetLocId, reason);
        } catch (IllegalArgumentException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, ex);
            return CompletableFuture.completedFuture(null);
        }
        return submitMoveAssetLocation(assetId, request);
    }

    public CompletableFuture<AssetMovementResultDto> submitMoveAssetLocation(long assetId, MoveAssetLocationRequest request) {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        setMutationInFlight(true);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Moving asset location..."));
        return httpClient.moveAssetLocation(assetId, request)
                .handle((AssetMovementResultDto res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        setMutationInFlight(false);
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            renderAssetSummary(res.asset());
                            DesktopErrorSupport.applySuccessFeedback(
                                    feedbackLabel, conflictRefreshButton,
                                    "Moved asset " + res.asset().assetTag() + " to location " + res.asset().locationName() + ".");
                            refreshAssetsAsync();
                            loadAssetMovementsAsync(assetId);
                        }
                        endLoading.accept("Location move finished.");
                    });
                    return err == null ? res : null;
                });
    }

    CompletableFuture<AssetMovementResultDto> submitCustodianUpdateFromUi() {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        long assetId;
        AssignAssetCustodianRequest request;
        try {
            assetId = DesktopErrorSupport.parsePositiveLong(custAssetIdField.getText(), "Asset ID");
            Long custodianId = clearCustodianCheck.isSelected()
                    ? null
                    : DesktopErrorSupport.parseOptionalPositiveLong(custUserIdField.getText(), "Custodian User ID");
            String reason = DesktopErrorSupport.optionalText(custReasonField.getText());
            if (reason == null) {
                throw new IllegalArgumentException("Custody update reason is required.");
            }
            request = new AssignAssetCustodianRequest(custodianId, reason);
        } catch (IllegalArgumentException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, ex);
            return CompletableFuture.completedFuture(null);
        }
        return submitUpdateCustodian(assetId, request);
    }

    public CompletableFuture<AssetMovementResultDto> submitUpdateCustodian(
            long assetId,
            AssignAssetCustodianRequest request
    ) {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        setMutationInFlight(true);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Updating custodian..."));
        return httpClient.assignOrUpdateCustodian(assetId, request)
                .handle((AssetMovementResultDto res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        setMutationInFlight(false);
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            renderAssetSummary(res.asset());
                            String custDesc = res.asset().individualCustodianName() != null
                                    ? res.asset().individualCustodianName()
                                    : "None";
                            DesktopErrorSupport.applySuccessFeedback(
                                    feedbackLabel, conflictRefreshButton,
                                    "Updated custodian for asset " + res.asset().assetTag() + " -> " + custDesc + ".");
                            refreshAssetsAsync();
                            loadAssetMovementsAsync(assetId);
                        }
                        endLoading.accept("Custodian update finished.");
                    });
                    return err == null ? res : null;
                });
    }

    CompletableFuture<PairedStockMovementResponse> submitStockMovementFromUi() {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        String op = stockOperationBox.getValue();
        try {
            long sourceBucketId = DesktopErrorSupport.parsePositiveLong(stockSourceBucketField.getText(), "Source Bucket ID");
            long targetLocId = DesktopErrorSupport.parsePositiveLong(stockDestLocField.getText(), "Target Location ID");
            int qty = DesktopErrorSupport.parsePositiveInt(stockQtyField.getText(), "Quantity");
            String reason = DesktopErrorSupport.optionalText(stockReasonField.getText());
            if (reason == null) {
                throw new IllegalArgumentException("Stock movement reason is required.");
            }
            if ("STOCK_TRANSFER".equals(op)) {
                long destDeptId = DesktopErrorSupport.parsePositiveLong(stockDestDeptField.getText(), "Destination Dept ID");
                return submitStockTransfer(new StockTransferRequest(sourceBucketId, destDeptId, targetLocId, qty, reason));
            }
            if ("STOCK_RETURN_TO_POOL".equals(op)) {
                return submitStockReturn(new StockReturnRequest(sourceBucketId, targetLocId, qty, reason));
            }
            return submitStockLocationMove(sourceBucketId, new MoveStockLocationRequest(targetLocId, qty, reason));
        } catch (IllegalArgumentException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, ex);
            return CompletableFuture.completedFuture(null);
        }
    }

    public CompletableFuture<PairedStockMovementResponse> submitStockLocationMove(
            long bucketId,
            MoveStockLocationRequest request
    ) {
        return handleStockMovementFuture(
                "Moving quantity stock location...",
                httpClient.moveStockLocation(bucketId, request));
    }

    public CompletableFuture<PairedStockMovementResponse> submitStockTransfer(StockTransferRequest request) {
        return handleStockMovementFuture(
                "Transferring quantity stock between departments...",
                httpClient.transferStock(request));
    }

    public CompletableFuture<PairedStockMovementResponse> submitStockReturn(StockReturnRequest request) {
        return handleStockMovementFuture(
                "Returning quantity stock to Central Pool...",
                httpClient.returnStockToCentralPool(request));
    }

    private CompletableFuture<PairedStockMovementResponse> handleStockMovementFuture(
            String loadingMessage,
            CompletableFuture<PairedStockMovementResponse> future
    ) {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        setMutationInFlight(true);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept(loadingMessage));
        return future.handle((PairedStockMovementResponse res, Throwable err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                setMutationInFlight(false);
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                } else {
                    QuantityStockBucketDto src = res.sourceBucket();
                    QuantityStockBucketDto dst = res.destinationBucket();
                    String summary = String.format(
                            "Paired movement complete (newDest=%s) | Source Bucket #%d (%s): onHand=%d, avail=%d | Dest Bucket #%d (%s): onHand=%d, avail=%d",
                            res.destinationBucketCreated(),
                            src.bucketId(),
                            src.responsibleDepartmentName() != null ? src.responsibleDepartmentName() : "Central Pool",
                            src.onHandQuantity(), src.availableQuantity(),
                            dst.bucketId(),
                            dst.responsibleDepartmentName() != null ? dst.responsibleDepartmentName() : "Central Pool",
                            dst.onHandQuantity(), dst.availableQuantity()
                    );
                    stockResultLabel.setText(summary);
                    DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshButton, summary);
                    refreshBucketsAsync();
                }
                endLoading.accept("Stock movement finished.");
            });
            return err == null ? res : null;
        });
    }

    private void onAssetSelected(IndividualAssetDto selected) {
        moveAssetIdField.setText(String.valueOf(selected.assetId()));
        custAssetIdField.setText(String.valueOf(selected.assetId()));
        historyAssetFilterField.setText(String.valueOf(selected.assetId()));
        renderAssetSummary(selected);
        loadAssetMovementsAsync(selected.assetId());
    }

    private void renderAssetSummary(IndividualAssetDto asset) {
        selectedAssetSummaryLabel.setText(String.format(
                "Asset #%d (%s) | Dept: %s | Location: %s | Custodian: %s | Allocation: %s | Op: %s | Hold: %s",
                asset.assetId(),
                asset.assetTag(),
                asset.responsibleDepartmentName() != null ? asset.responsibleDepartmentName() : "Central Pool",
                asset.locationName(),
                asset.individualCustodianName() != null ? asset.individualCustodianName() : "None",
                asset.allocationState(),
                asset.operationalState(),
                asset.reviewerHoldActive() ? "ACTIVE (" + asset.reviewerHoldReason() + ")" : "None"
        ));
    }

    private void setMutationInFlight(boolean inFlight) {
        this.mutationInFlight = inFlight;
        updateButtonState();
    }

    private void updateButtonState() {
        moveLocationButton.setDisable(!assetMoveEnabled || mutationInFlight);
        assignCustodianButton.setDisable(!custodyManageEnabled || mutationInFlight);
        submitStockMovementButton.setDisable(!stockMovementEnabled || mutationInFlight);
    }

    // Accessors for headless tests
    public ObservableList<IndividualAssetDto> getAssetRows() {
        return assetRows;
    }

    public ObservableList<MovementHistoryDto> getMovementRows() {
        return movementRows;
    }

    public ObservableList<QuantityStockBucketDto> getBucketRows() {
        return bucketRows;
    }

    public String getSelectedAssetSummaryText() {
        return selectedAssetSummaryLabel.getText();
    }

    public String getStockResultText() {
        return stockResultLabel.getText();
    }

    public String getFeedbackText() {
        return feedbackLabel.getText();
    }

    public boolean isConflictRefreshVisible() {
        return conflictRefreshButton.isVisible();
    }

    @SuppressWarnings("unchecked")
    private static TableView<IndividualAssetDto> buildAssetTable() {
        TableView<IndividualAssetDto> table = new TableView<>();
        TableColumn<IndividualAssetDto, Long> idCol = new TableColumn<>("ID");
        idCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().assetId()));
        TableColumn<IndividualAssetDto, String> tagCol = new TableColumn<>("Tag");
        tagCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTag()));
        TableColumn<IndividualAssetDto, String> deptCol = new TableColumn<>("Department");
        deptCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().responsibleDepartmentName() != null ? c.getValue().responsibleDepartmentName() : "Central Pool"));
        TableColumn<IndividualAssetDto, String> locCol = new TableColumn<>("Location");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().locationName()));
        TableColumn<IndividualAssetDto, String> custCol = new TableColumn<>("Custodian");
        custCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().individualCustodianName() != null ? c.getValue().individualCustodianName() : "-"));
        TableColumn<IndividualAssetDto, String> allocCol = new TableColumn<>("Alloc State");
        allocCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().allocationState().name()));
        TableColumn<IndividualAssetDto, String> holdCol = new TableColumn<>("Reviewer Hold");
        holdCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().reviewerHoldActive() ? "HOLD" : "No"));
        table.getColumns().addAll(idCol, tagCol, deptCol, locCol, custCol, allocCol, holdCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    @SuppressWarnings("unchecked")
    private static TableView<MovementHistoryDto> buildMovementHistoryTable() {
        TableView<MovementHistoryDto> table = new TableView<>();
        TableColumn<MovementHistoryDto, Long> idCol = new TableColumn<>("Hist ID");
        idCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().historyId()));
        TableColumn<MovementHistoryDto, String> typeCol = new TableColumn<>("Event Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().eventType().name()));
        TableColumn<MovementHistoryDto, String> tagCol = new TableColumn<>("Asset Tag");
        tagCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTag()));
        TableColumn<MovementHistoryDto, String> locCol = new TableColumn<>("Location Move");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().fromLocationName() + " -> " + c.getValue().toLocationName()));
        TableColumn<MovementHistoryDto, String> custCol = new TableColumn<>("Custodian Change");
        custCol.setCellValueFactory(c -> new SimpleStringProperty(
                (c.getValue().fromCustodianName() != null ? c.getValue().fromCustodianName() : "-")
                        + " -> " + (c.getValue().toCustodianName() != null ? c.getValue().toCustodianName() : "-")));
        TableColumn<MovementHistoryDto, String> actorCol = new TableColumn<>("Actor");
        actorCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().actedByPersonId()));
        TableColumn<MovementHistoryDto, String> timeCol = new TableColumn<>("Occurred At UTC");
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue().occurredAtUtc())));
        table.getColumns().addAll(idCol, typeCol, tagCol, locCol, custCol, actorCol, timeCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    @SuppressWarnings("unchecked")
    private static TableView<QuantityStockBucketDto> buildBucketTable() {
        TableView<QuantityStockBucketDto> table = new TableView<>();
        TableColumn<QuantityStockBucketDto, Long> idCol = new TableColumn<>("Bucket ID");
        idCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().bucketId()));
        TableColumn<QuantityStockBucketDto, String> typeCol = new TableColumn<>("Asset Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTypeName()));
        TableColumn<QuantityStockBucketDto, String> deptCol = new TableColumn<>("Pool / Dept");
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
        table.getColumns().addAll(idCol, typeCol, deptCol, locCol, onHandCol, resCol, availCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }
}
