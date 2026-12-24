package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.IndividualAssetListResponse;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.QuantityStockBucketListResponse;
import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetItemRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.contracts.StockLedgerEntryDto;
import et.edu.dbu.iams.contracts.StockLedgerListResponse;
import et.edu.dbu.iams.desktop.http.ApiClientException;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.application.Platform;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Inventory & Stock browser with clean searchable tables, plain-language availability pills,
 * and a zero-ID-typing 'Register Delivered Assets...' modal backed by Acquisition Lines.
 */
public final class InventoryViewPane {

    private static final String ALL_OPTION = "ALL";

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private ReferenceDataStore refStore;
    private boolean registerEnabled;

    private final ScrollPane rootScroll;

    // Header registration CTA (visibility controlled by setRegisterEnabled)
    private final HBox registrationSection;

    // Individual Asset Register
    private final TextField assetTagSearchField;
    private final ComboBox<String> operationalStateFilterBox;
    private final ComboBox<String> conditionFilterBox;
    private final CheckBox centralPoolAssetsCheck;
    private final ObservableList<IndividualAssetDto> assetItems = FXCollections.observableArrayList();
    private final TableView<IndividualAssetDto> assetTable;
    private final Label assetDetailLabel;

    // Quantity Stock Buckets & Ledger
    private final CheckBox centralPoolBucketsCheck;
    private final CheckBox nonZeroBucketsCheck;
    private final ObservableList<QuantityStockBucketDto> bucketItems = FXCollections.observableArrayList();
    private final TableView<QuantityStockBucketDto> bucketTable;
    private final ObservableList<StockLedgerEntryDto> ledgerItems = FXCollections.observableArrayList();
    private final TableView<StockLedgerEntryDto> ledgerTable;

    private final Label feedbackLabel;

    public InventoryViewPane(Consumer<String> beginLoading, Consumer<String> endLoading) {
        this.beginLoading = Objects.requireNonNull(beginLoading, "beginLoading must not be null");
        this.endLoading = Objects.requireNonNull(endLoading, "endLoading must not be null");

        VBox container = new VBox(14);
        container.setPadding(new Insets(20));
        container.getStyleClass().add("content-card");

        Label heading = new Label("Inventory & Stock");
        heading.getStyleClass().add("section-heading");
        Label subtitle = new Label("Browse all tracked individual assets and bulk quantity stock across departments and the Central Pool.");
        subtitle.getStyleClass().add("muted-text");
        subtitle.setWrapText(true);

        Button registerDeliveredBtn = new Button("+ Register Delivered Assets...");
        registerDeliveredBtn.getStyleClass().add("action-button");
        registerDeliveredBtn.setMinWidth(Region.USE_PREF_SIZE);
        registerDeliveredBtn.setOnAction(e -> openRegistrationPicker());

        registrationSection = new HBox(8, registerDeliveredBtn);
        registrationSection.setAlignment(Pos.CENTER_RIGHT);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox headerRow = new HBox(12, new VBox(2, heading, subtitle), spacer, registrationSection);
        headerRow.setAlignment(Pos.CENTER_LEFT);

        // --- Tab 1: Individual Assets ---
        VBox assetCard = new VBox(10);
        assetCard.setPadding(new Insets(12, 0, 0, 0));

        assetTagSearchField = new TextField();
        assetTagSearchField.setPromptText("Search by asset tag...");
        operationalStateFilterBox = new ComboBox<>(FXCollections.observableArrayList(
                ALL_OPTION, OperationalState.IN_SERVICE.name(),
                OperationalState.UNDER_MAINTENANCE.name(), OperationalState.RETIRED.name()
        ));
        operationalStateFilterBox.setValue(ALL_OPTION);
        operationalStateFilterBox.setOnAction(e -> refreshAssetsAsync());

        conditionFilterBox = new ComboBox<>(FXCollections.observableArrayList(
                ALL_OPTION, AssetCondition.NEW.name(), AssetCondition.GOOD.name(),
                AssetCondition.FAIR.name(), AssetCondition.DAMAGED.name(), AssetCondition.UNUSABLE.name()
        ));
        conditionFilterBox.setValue(ALL_OPTION);
        conditionFilterBox.setOnAction(e -> refreshAssetsAsync());

        centralPoolAssetsCheck = new CheckBox("Central Pool only");
        centralPoolAssetsCheck.setOnAction(e -> refreshAssetsAsync());
        Button refreshAssetsBtn = new Button("Search");
        refreshAssetsBtn.getStyleClass().add("action-button");
        refreshAssetsBtn.setOnAction(e -> refreshAssetsAsync());
        DesktopErrorSupport.bindEnter(this::refreshAssetsAsync, assetTagSearchField);

        HBox assetFilterRow = new HBox(10, assetTagSearchField, operationalStateFilterBox,
                conditionFilterBox, centralPoolAssetsCheck, refreshAssetsBtn);
        assetFilterRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(assetTagSearchField, Priority.ALWAYS);

        assetTable = buildAssetTable();
        assetTable.setItems(assetItems);
        assetTable.setPrefHeight(280);
        assetTable.setPlaceholder(new Label("No assets match the current filters."));

        assetDetailLabel = new Label("Select an asset above to inspect its full status, custody, and allocation eligibility.");
        assetDetailLabel.setWrapText(true);
        assetDetailLabel.getStyleClass().add("form-panel");
        assetDetailLabel.setPadding(new Insets(10, 12, 10, 12));
        assetTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) ->
                updateAssetDetail(selected));

        assetCard.getChildren().addAll(assetFilterRow, assetTable, assetDetailLabel);

        // --- Tab 2: Quantity Stock & History ---
        VBox stockCard = new VBox(10);
        stockCard.setPadding(new Insets(12, 0, 0, 0));

        centralPoolBucketsCheck = new CheckBox("Central Pool only");
        centralPoolBucketsCheck.setOnAction(e -> refreshBucketsAsync());
        nonZeroBucketsCheck = new CheckBox("Hide empty buckets");
        nonZeroBucketsCheck.setOnAction(e -> refreshBucketsAsync());
        Button refreshBucketsBtn = new Button("Refresh Stock");
        refreshBucketsBtn.getStyleClass().add("action-button");
        refreshBucketsBtn.setOnAction(e -> refreshBucketsAsync());
        HBox bucketFilterRow = new HBox(12, centralPoolBucketsCheck, nonZeroBucketsCheck, refreshBucketsBtn);
        bucketFilterRow.setAlignment(Pos.CENTER_LEFT);

        bucketTable = buildBucketTable();
        bucketTable.setItems(bucketItems);
        bucketTable.setPrefHeight(195);
        bucketTable.setPlaceholder(new Label("No stock buckets found."));
        bucketTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) -> {
            if (selected != null) {
                loadLedgerAsync(selected.bucketId());
            } else {
                ledgerItems.clear();
            }
        });

        Label ledgerLabel = new Label("Stock Movement History (Selected Bucket)");
        ledgerLabel.getStyleClass().add("form-heading");
        ledgerTable = buildLedgerTable();
        ledgerTable.setItems(ledgerItems);
        ledgerTable.setPrefHeight(195);
        ledgerTable.setPlaceholder(new Label("Select a stock bucket above to view receipts, reservations, and transfers."));

        stockCard.getChildren().addAll(bucketFilterRow, bucketTable, ledgerLabel, ledgerTable);

        TabPane tabs = new TabPane(
                new Tab("Individual Assets", assetCard),
                new Tab("Quantity Stock & History", stockCard)
        );
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);
        feedbackLabel.getStyleClass().add("muted-text");

        container.getChildren().addAll(headerRow, tabs, feedbackLabel);
        rootScroll = new ScrollPane(container);
        rootScroll.setFitToWidth(true);
        setRegisterEnabled(false);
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

    public void setRegisterEnabled(boolean enabled) {
        this.registerEnabled = enabled;
        registrationSection.setVisible(enabled);
        registrationSection.setManaged(enabled);
    }

    public ObservableList<IndividualAssetDto> getAssetItems() {
        return assetItems;
    }

    public ObservableList<QuantityStockBucketDto> getBucketItems() {
        return bucketItems;
    }

    public ObservableList<StockLedgerEntryDto> getLedgerItems() {
        return ledgerItems;
    }

    public String getFeedbackText() {
        return feedbackLabel.getText();
    }

    public String getAssetDetailText() {
        return assetDetailLabel.getText();
    }

    public boolean isRegistrationSectionVisible() {
        return registrationSection.isVisible();
    }

    public void clearState() {
        assetItems.clear();
        bucketItems.clear();
        ledgerItems.clear();
        assetDetailLabel.setText("Select an asset above to inspect its full status, custody, and allocation eligibility.");
        DesktopErrorSupport.clearFeedback(feedbackLabel);
    }

    private void openRegistrationPicker() {
        if (!registerEnabled || httpClient == null) {
            return;
        }
        ReferenceDataStore store = refStore != null ? refStore : new ReferenceDataStore();
        store.setHttpClient(httpClient);
        Runnable open = () -> AssetRegistrationDialog.showPicker(
                rootScroll,
                httpClient,
                store,
                msg -> {
                    feedbackLabel.setText(msg);
                    refreshAllAsync();
                    if (refStore != null) {
                        refStore.refreshAssetsAsync();
                        refStore.refreshStockBucketsAsync();
                    }
                },
                msg -> feedbackLabel.setText(msg)
        );
        if (store.activeLocations().isEmpty()) {
            store.refreshLocationsAsync().thenRun(() -> Platform.runLater(open));
        } else {
            open.run();
        }
    }

    public CompletableFuture<Void> refreshAllAsync() {
        return CompletableFuture.allOf(refreshAssetsAsync(), refreshBucketsAsync());
    }

    public CompletableFuture<IndividualAssetListResponse> refreshAssetsAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        String rawTag = assetTagSearchField.getText();
        String opFilter = operationalStateFilterBox.getValue();
        OperationalState opState = opFilter != null && !ALL_OPTION.equals(opFilter)
                ? OperationalState.valueOf(opFilter)
                : null;
        String condFilter = conditionFilterBox.getValue();
        AssetCondition cond = condFilter != null && !ALL_OPTION.equals(condFilter)
                ? AssetCondition.valueOf(condFilter)
                : null;
        boolean centralOnly = centralPoolAssetsCheck.isSelected();

        runOnFxThread(() -> beginLoading.accept("Loading individual assets..."));
        return httpClient.listIndividualAssets(
                        null, null, null, null, centralOnly, opState, cond, null, null, rawTag, null, 0, 50)
                .handle((res, err) -> {
                    runOnFxThread(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else if (res != null) {
                            assetItems.setAll(res.assets());
                            feedbackLabel.setText("Showing " + res.assets().size()
                                    + " of " + res.totalElements() + " asset(s).");
                        }
                        endLoading.accept("Individual assets loaded.");
                    });
                    return res;
                });
    }

    public CompletableFuture<QuantityStockBucketListResponse> refreshBucketsAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        boolean centralOnly = centralPoolBucketsCheck.isSelected();
        boolean nonZeroOnly = nonZeroBucketsCheck.isSelected();

        runOnFxThread(() -> beginLoading.accept("Loading quantity stock..."));
        return httpClient.listStockBuckets(null, null, null, null, centralOnly, null, nonZeroOnly, 0, 50)
                .handle((res, err) -> {
                    runOnFxThread(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else if (res != null) {
                            bucketItems.setAll(res.buckets());
                        }
                        endLoading.accept("Quantity stock loaded.");
                    });
                    return res;
                });
    }

    public CompletableFuture<StockLedgerListResponse> loadLedgerAsync(long bucketId) {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        runOnFxThread(() -> beginLoading.accept("Loading stock movement history..."));
        return httpClient.getBucketLedger(bucketId, null, "DESC", 0, 50)
                .handle((res, err) -> {
                    runOnFxThread(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else if (res != null) {
                            ledgerItems.setAll(res.entries());
                        }
                        endLoading.accept("Stock ledger loaded.");
                    });
                    return res;
                });
    }

    public CompletableFuture<Void> registerIndividualAssetsAsync(
            long acquisitionId,
            long acquisitionLineId,
            long assetTypeId,
            List<RegisterIndividualAssetItemRequest> items
    ) {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        runOnFxThread(() -> beginLoading.accept("Registering individual assets..."));
        return httpClient.registerIndividualAssets(
                        new RegisterIndividualAssetsRequest(acquisitionId, acquisitionLineId, assetTypeId, items))
                .handle((res, err) -> {
                    if (err != null) {
                        runOnFxThread(() -> {
                            feedbackLabel.setText(formatError(unwrap(err)));
                            endLoading.accept("Individual asset registration complete.");
                        });
                        return CompletableFuture.<Void>completedFuture(null);
                    }
                    runOnFxThread(() -> {
                        if (res != null) {
                            feedbackLabel.setText("Registered " + res.assets().size()
                                    + " asset(s). Remaining on line #" + res.acquisitionLineId()
                                    + ": " + res.remainingRegistrableQuantity());
                        }
                        endLoading.accept("Individual asset registration complete.");
                    });
                    return res != null ? refreshAssetsAsync().thenApply(ignored -> (Void) null)
                            : CompletableFuture.<Void>completedFuture(null);
                })
                .thenCompose(f -> f);
    }

    public CompletableFuture<Void> recordStockReceiptAsync(
            long acquisitionId,
            long acquisitionLineId,
            long assetTypeId,
            long locationId,
            int quantityDelta
    ) {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        runOnFxThread(() -> beginLoading.accept("Recording stock receipt..."));
        return httpClient.recordStockReceipt(new RecordStockReceiptRequest(
                        acquisitionId, acquisitionLineId, assetTypeId, locationId, quantityDelta))
                .handle((res, err) -> {
                    if (err != null) {
                        runOnFxThread(() -> {
                            feedbackLabel.setText(formatError(unwrap(err)));
                            endLoading.accept("Stock receipt complete.");
                        });
                        return CompletableFuture.<Void>completedFuture(null);
                    }
                    runOnFxThread(() -> {
                        if (res != null) {
                            feedbackLabel.setText("Recorded receipt of +" + quantityDelta
                                    + " into " + res.bucket().assetTypeName()
                                    + " @ " + res.bucket().locationName()
                                    + " (on hand: " + res.bucket().onHandQuantity() + ").");
                        }
                        endLoading.accept("Stock receipt complete.");
                    });
                    if (res == null) {
                        return CompletableFuture.<Void>completedFuture(null);
                    }
                    return CompletableFuture.allOf(
                            refreshBucketsAsync(),
                            loadLedgerAsync(res.bucket().bucketId())
                    );
                })
                .thenCompose(f -> f);
    }

    private void updateAssetDetail(IndividualAssetDto selected) {
        if (selected == null) {
            assetDetailLabel.setText("Select an asset above to inspect its full status, custody, and allocation eligibility.");
            return;
        }
        String pool = selected.responsibleDepartmentName() != null
                ? selected.responsibleDepartmentName()
                : "Central Institutional Pool";
        String cust = selected.individualCustodianName() != null ? selected.individualCustodianName() : "Unassigned";
        assetDetailLabel.setText(String.format(
                "%s (%s)  |  Status: %s  |  Condition: %s  |  Owner: %s  |  Custodian: %s  |  Location: %s%n"
                        + "Reviewer Hold: %s  |  Can Allocate? %s (%s)",
                selected.assetTag(),
                selected.assetTypeName(),
                UiSupport.humanize(selected.operationalState()),
                UiSupport.humanize(selected.condition()),
                pool,
                cust,
                selected.locationName(),
                selected.reviewerHoldActive() ? "Active - " + selected.reviewerHoldReason() : "None",
                UiSupport.humanize(selected.derivedAvailability().allocationEligibility()),
                selected.derivedAvailability().allocationDetail()
        ));
    }

    @SuppressWarnings("unchecked")
    private static TableView<IndividualAssetDto> buildAssetTable() {
        TableView<IndividualAssetDto> table = new TableView<>();
        TableColumn<IndividualAssetDto, String> tagCol = new TableColumn<>("Asset Tag");
        tagCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTag()));
        TableColumn<IndividualAssetDto, String> typeCol = new TableColumn<>("Asset Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTypeName()));
        TableColumn<IndividualAssetDto, String> ownerCol = new TableColumn<>("Department / Pool");
        ownerCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().responsibleDepartmentName() != null
                        ? c.getValue().responsibleDepartmentName()
                        : "Central Pool"));
        TableColumn<IndividualAssetDto, String> locCol = new TableColumn<>("Location");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().locationName()));
        TableColumn<IndividualAssetDto, UiSupport.StatusBadge> opCol = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(opCol, a -> new UiSupport.StatusBadge(
                UiSupport.humanize(a.operationalState()),
                UiSupport.toneForStatusName(a.operationalState().name())));
        TableColumn<IndividualAssetDto, UiSupport.StatusBadge> condCol = new TableColumn<>("Condition");
        UiSupport.installBadgeColumn(condCol, a -> new UiSupport.StatusBadge(
                UiSupport.humanize(a.condition()),
                a.condition() == AssetCondition.NEW || a.condition() == AssetCondition.GOOD
                        ? UiSupport.Tone.SUCCESS
                        : (a.condition() == AssetCondition.FAIR ? UiSupport.Tone.WARNING : UiSupport.Tone.DANGER)));
        TableColumn<IndividualAssetDto, UiSupport.StatusBadge> allocCol = new TableColumn<>("Can Allocate?");
        UiSupport.installBadgeColumn(allocCol, a -> {
            String elig = a.derivedAvailability().allocationEligibility().name();
            boolean yes = elig.contains("AVAILABLE");
            return new UiSupport.StatusBadge(
                    yes ? "Yes" : "No",
                    yes ? UiSupport.Tone.SUCCESS : UiSupport.Tone.NEUTRAL,
                    a.derivedAvailability().allocationDetail()
            );
        });
        table.getColumns().addAll(tagCol, typeCol, ownerCol, locCol, opCol, condCol, allocCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    @SuppressWarnings("unchecked")
    private static TableView<QuantityStockBucketDto> buildBucketTable() {
        TableView<QuantityStockBucketDto> table = new TableView<>();
        TableColumn<QuantityStockBucketDto, String> typeCol = new TableColumn<>("Asset Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTypeName()));
        TableColumn<QuantityStockBucketDto, String> locCol = new TableColumn<>("Location");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().locationName()));
        TableColumn<QuantityStockBucketDto, String> deptCol = new TableColumn<>("Department / Pool");
        deptCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().responsibleDepartmentName() != null
                        ? c.getValue().responsibleDepartmentName()
                        : "Central Pool"));
        TableColumn<QuantityStockBucketDto, Integer> onHandCol = new TableColumn<>("On Hand");
        onHandCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().onHandQuantity()));
        TableColumn<QuantityStockBucketDto, Integer> resCol = new TableColumn<>("Reserved");
        resCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().reservedQuantity()));
        TableColumn<QuantityStockBucketDto, Integer> availCol = new TableColumn<>("Available");
        availCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().availableQuantity()));
        availCol.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(Integer item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().removeAll("ready-highlight", "muted-zero");
                if (empty || item == null) {
                    setText(null);
                    setTooltip(null);
                } else {
                    setText(String.valueOf(item));
                    getStyleClass().add(item > 0 ? "ready-highlight" : "muted-zero");
                    setTooltip(new Tooltip("On Hand minus Reserved"));
                }
            }
        });
        table.getColumns().addAll(typeCol, locCol, deptCol, onHandCol, resCol, availCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    @SuppressWarnings("unchecked")
    private static TableView<StockLedgerEntryDto> buildLedgerTable() {
        TableView<StockLedgerEntryDto> table = new TableView<>();
        TableColumn<StockLedgerEntryDto, String> typeCol = new TableColumn<>("Movement");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(UiSupport.humanize(c.getValue().movementType())));
        TableColumn<StockLedgerEntryDto, String> qtyCol = new TableColumn<>("Stock Change");
        qtyCol.setCellValueFactory(c -> {
            int d = c.getValue().quantityDelta();
            return new SimpleStringProperty((d > 0 ? "+" : "") + d);
        });
        TableColumn<StockLedgerEntryDto, String> resCol = new TableColumn<>("Reserved Change");
        resCol.setCellValueFactory(c -> {
            int d = c.getValue().reservedDelta();
            return new SimpleStringProperty((d > 0 ? "+" : "") + d);
        });
        TableColumn<StockLedgerEntryDto, String> refCol = new TableColumn<>("Reason / Source");
        refCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().referenceEntityType() != null
                        ? UiSupport.humanize(c.getValue().referenceEntityType())
                        + (c.getValue().referenceEntityId() != null ? " #" + c.getValue().referenceEntityId() : "")
                        : "-"));
        TableColumn<StockLedgerEntryDto, String> actorCol = new TableColumn<>("By");
        actorCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().actedByPersonId()));
        TableColumn<StockLedgerEntryDto, String> timeCol = new TableColumn<>("When");
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue().occurredAtUtc())));
        table.getColumns().addAll(typeCol, qtyCol, resCol, refCol, actorCol, timeCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    private static String formatError(Throwable error) {
        if (error instanceof ApiClientException apiEx) {
            String req = apiEx.getRequestId() != null ? " [Request ID: " + apiEx.getRequestId() + "]" : "";
            return apiEx.getMessage() + req;
        }
        return error != null && error.getMessage() != null ? error.getMessage() : "Request failed.";
    }

    private static Throwable unwrap(Throwable err) {
        return err.getCause() != null ? err.getCause() : err;
    }

    private static void runOnFxThread(Runnable runnable) {
        if (Platform.isFxApplicationThread()) {
            runnable.run();
        } else {
            try {
                Platform.runLater(runnable);
            } catch (IllegalStateException ignored) {
            }
        }
    }
}
