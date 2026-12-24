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
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * M04 Inventory State & Stock Ledger desktop view:
 * searchable Individual Asset Register (with computed Derived Availability),
 * Quantity Stock Buckets & append-only Ledger viewer, and Central Pool registration/receipt panels.
 */
public final class InventoryViewPane {

    private static final String ALL_OPTION = "ALL";

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private boolean registerEnabled;

    private final ScrollPane rootScroll;

    // Individual Asset Register
    private final TextField assetTagSearchField;
    private final ComboBox<String> operationalStateFilterBox;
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

    // Registration & Receipt forms (ASSET_CATALOGUE_MANAGE)
    private final VBox registrationSection;
    private final TextField indAcquisitionIdField;
    private final TextField indLineIdField;
    private final TextField indAssetTypeIdField;
    private final TextField indLocationIdField;
    private final TextField indAutoCountField;
    private final ComboBox<AssetCondition> indConditionBox;
    private final TextArea indTagsArea;
    private final Button registerAssetsButton;

    private final TextField recAcquisitionIdField;
    private final TextField recLineIdField;
    private final TextField recAssetTypeIdField;
    private final TextField recLocationIdField;
    private final TextField recQuantityDeltaField;
    private final Button recordReceiptButton;

    private final Label feedbackLabel;

    public InventoryViewPane(Consumer<String> beginLoading, Consumer<String> endLoading) {
        this.beginLoading = Objects.requireNonNull(beginLoading, "beginLoading must not be null");
        this.endLoading = Objects.requireNonNull(endLoading, "endLoading must not be null");

        VBox container = new VBox(14);
        container.setPadding(new Insets(16));

        Label heading = new Label("Inventory State & Stock Ledger");
        heading.getStyleClass().add("view-heading");

        // --- Individual Asset Register ---
        VBox assetCard = new VBox(10);
        assetCard.getStyleClass().add("card-box");
        Label assetHeading = new Label("Individual Asset Register");
        assetHeading.getStyleClass().add("card-title");

        assetTagSearchField = new TextField();
        assetTagSearchField.setPromptText("Filter by Asset Tag (e.g., AST-0001)");
        operationalStateFilterBox = new ComboBox<>(FXCollections.observableArrayList(
                ALL_OPTION, OperationalState.IN_SERVICE.name(),
                OperationalState.UNDER_MAINTENANCE.name(), OperationalState.RETIRED.name()
        ));
        operationalStateFilterBox.setValue(ALL_OPTION);
        centralPoolAssetsCheck = new CheckBox("Central Pool Only");
        Button refreshAssetsBtn = new Button("Search Assets");
        refreshAssetsBtn.getStyleClass().add("action-button");
        refreshAssetsBtn.setOnAction(e -> refreshAssetsAsync());
        DesktopErrorSupport.bindEnter(this::refreshAssetsAsync, assetTagSearchField);

        HBox assetFilterRow = new HBox(10, assetTagSearchField, operationalStateFilterBox,
                centralPoolAssetsCheck, refreshAssetsBtn);
        HBox.setHgrow(assetTagSearchField, Priority.ALWAYS);

        assetTable = buildAssetTable();
        assetTable.setItems(assetItems);
        assetTable.setPrefHeight(210);

        assetDetailLabel = new Label("Select an individual asset to inspect all 7 orthogonal dimensions and Derived Availability.");
        assetDetailLabel.setWrapText(true);
        assetTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) ->
                updateAssetDetail(selected));

        assetCard.getChildren().addAll(assetHeading, assetFilterRow, assetTable, assetDetailLabel);

        // --- Quantity Stock Buckets & Ledger ---
        VBox stockCard = new VBox(10);
        stockCard.getStyleClass().add("card-box");
        Label stockHeading = new Label("Quantity Stock Buckets & Append-Only Ledger");
        stockHeading.getStyleClass().add("card-title");

        centralPoolBucketsCheck = new CheckBox("Central Pool Only");
        nonZeroBucketsCheck = new CheckBox("Non-Zero On Hand Only");
        Button refreshBucketsBtn = new Button("Refresh Stock Buckets");
        refreshBucketsBtn.getStyleClass().add("action-button");
        refreshBucketsBtn.setOnAction(e -> refreshBucketsAsync());
        HBox bucketFilterRow = new HBox(10, centralPoolBucketsCheck, nonZeroBucketsCheck, refreshBucketsBtn);

        bucketTable = buildBucketTable();
        bucketTable.setItems(bucketItems);
        bucketTable.setPrefHeight(160);
        bucketTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) -> {
            if (selected != null) {
                loadLedgerAsync(selected.bucketId());
            } else {
                ledgerItems.clear();
            }
        });

        Label ledgerLabel = new Label("Selected Bucket Movement History (Ordered by Occurred At, Ledger Entry ID)");
        ledgerTable = buildLedgerTable();
        ledgerTable.setItems(ledgerItems);
        ledgerTable.setPrefHeight(160);

        stockCard.getChildren().addAll(stockHeading, bucketFilterRow, bucketTable, ledgerLabel, ledgerTable);

        // --- Registration & Stock Receipt Forms ---
        registrationSection = new VBox(12);
        registrationSection.getStyleClass().add("card-box");
        Label regHeading = new Label("Central Institutional Pool Registration (From Acquisition Line)");
        regHeading.getStyleClass().add("card-title");

        indAcquisitionIdField = new TextField();
        indAcquisitionIdField.setPromptText("Acquisition ID");
        indLineIdField = new TextField();
        indLineIdField.setPromptText("Acquisition Line ID");
        indAssetTypeIdField = new TextField();
        indAssetTypeIdField.setPromptText("Asset Type ID");
        indLocationIdField = new TextField();
        indLocationIdField.setPromptText("Location ID (ACTIVE)");
        indAutoCountField = new TextField();
        indAutoCountField.setPromptText("Auto-tag Qty (opt)");
        indAutoCountField.setPrefWidth(130);
        indConditionBox = new ComboBox<>(FXCollections.observableArrayList(AssetCondition.values()));
        indConditionBox.setValue(AssetCondition.NEW);

        HBox indMetaRow = new HBox(8, indAcquisitionIdField, indLineIdField,
                indAssetTypeIdField, indLocationIdField, indConditionBox, indAutoCountField);
        indTagsArea = new TextArea();
        indTagsArea.setPromptText("Optional - one item per line: ASSET_TAG or ASSET_TAG,SERIAL_NUMBER or ,SERIAL_NUMBER (blank tag auto-generates DBU-<TYPE>-0001). Or fill Auto-tag Qty above.");
        indTagsArea.setPrefRowCount(3);
        registerAssetsButton = new Button("Register Individual Assets");
        registerAssetsButton.getStyleClass().add("action-button");
        registerAssetsButton.setOnAction(e -> registerIndividualAssetsFromUi());

        Label receiptSubHeading = new Label("Record Quantity Stock RECEIPT");
        recAcquisitionIdField = new TextField();
        recAcquisitionIdField.setPromptText("Acquisition ID");
        recLineIdField = new TextField();
        recLineIdField.setPromptText("Acquisition Line ID");
        recAssetTypeIdField = new TextField();
        recAssetTypeIdField.setPromptText("Asset Type ID");
        recLocationIdField = new TextField();
        recLocationIdField.setPromptText("Location ID (ACTIVE)");
        recQuantityDeltaField = new TextField();
        recQuantityDeltaField.setPromptText("Quantity Delta");
        recordReceiptButton = new Button("Record Stock Receipt");
        recordReceiptButton.getStyleClass().add("action-button");
        recordReceiptButton.setOnAction(e -> recordStockReceiptFromUi());

        HBox receiptRow = new HBox(8, recAcquisitionIdField, recLineIdField,
                recAssetTypeIdField, recLocationIdField, recQuantityDeltaField, recordReceiptButton);

        registrationSection.getChildren().addAll(
                regHeading, indMetaRow, indTagsArea, registerAssetsButton,
                receiptSubHeading, receiptRow
        );

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);

        container.getChildren().addAll(heading, assetCard, stockCard, registrationSection, feedbackLabel);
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
        boolean centralOnly = centralPoolAssetsCheck.isSelected();

        runOnFxThread(() -> beginLoading.accept("Loading individual assets..."));
        return httpClient.listIndividualAssets(
                        null, null, null, null, centralOnly, opState, null, null, null, rawTag, null, 0, 25)
                .handle((res, err) -> {
                    runOnFxThread(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else if (res != null) {
                            assetItems.setAll(res.assets());
                            feedbackLabel.setText("Loaded " + res.assets().size()
                                    + " of " + res.totalElements() + " individual asset(s).");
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

        runOnFxThread(() -> beginLoading.accept("Loading quantity stock buckets..."));
        return httpClient.listStockBuckets(null, null, null, null, centralOnly, null, nonZeroOnly, 0, 25)
                .handle((res, err) -> {
                    runOnFxThread(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else if (res != null) {
                            bucketItems.setAll(res.buckets());
                        }
                        endLoading.accept("Quantity stock buckets loaded.");
                    });
                    return res;
                });
    }

    public CompletableFuture<StockLedgerListResponse> loadLedgerAsync(long bucketId) {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        runOnFxThread(() -> beginLoading.accept("Loading stock ledger for bucket #" + bucketId + "..."));
        return httpClient.getBucketLedger(bucketId, null, "DESC", 0, 25)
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
                            feedbackLabel.setText("Recorded RECEIPT of +" + quantityDelta
                                    + " into bucket #" + res.bucket().bucketId()
                                    + " (onHand=" + res.bucket().onHandQuantity() + ").");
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

    private void registerIndividualAssetsFromUi() {
        if (!registerEnabled) {
            return;
        }
        long acqId;
        long lineId;
        long typeId;
        long locId;
        try {
            acqId = Long.parseLong(indAcquisitionIdField.getText().trim());
            lineId = Long.parseLong(indLineIdField.getText().trim());
            typeId = Long.parseLong(indAssetTypeIdField.getText().trim());
            locId = Long.parseLong(indLocationIdField.getText().trim());
        } catch (NumberFormatException ex) {
            feedbackLabel.setText("Acquisition ID, Line ID, Asset Type ID, and Location ID must be valid numbers.");
            return;
        }

        List<RegisterIndividualAssetItemRequest> items = new ArrayList<>();
        String rawLines = indTagsArea.getText();
        if (rawLines != null && !rawLines.isBlank()) {
            for (String line : rawLines.split("\\R")) {
                if (line.isBlank()) {
                    continue;
                }
                String[] parts = line.split(",", 2);
                String tag = parts[0].trim();
                String serial = parts.length > 1 && !parts[1].isBlank() ? parts[1].trim() : null;
                items.add(new RegisterIndividualAssetItemRequest(tag.isEmpty() ? null : tag, serial, locId, indConditionBox.getValue()));
            }
        }
        String autoQtyRaw = indAutoCountField.getText();
        if (items.isEmpty() && autoQtyRaw != null && !autoQtyRaw.isBlank()) {
            int autoQty;
            try {
                autoQty = Integer.parseInt(autoQtyRaw.trim());
                if (autoQty < 1 || autoQty > 500) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException ex) {
                feedbackLabel.setText("Auto-tag Qty must be a whole number between 1 and 500.");
                return;
            }
            for (int i = 0; i < autoQty; i++) {
                items.add(new RegisterIndividualAssetItemRequest(null, null, locId, indConditionBox.getValue()));
            }
        }
        if (items.isEmpty()) {
            feedbackLabel.setText("Enter at least one asset line (or fill Auto-tag Qty to auto-generate tags).");
            return;
        }
        registerIndividualAssetsAsync(acqId, lineId, typeId, items);
    }

    private void recordStockReceiptFromUi() {
        if (!registerEnabled) {
            return;
        }
        long acqId;
        long lineId;
        long typeId;
        long locId;
        int qty;
        try {
            acqId = Long.parseLong(recAcquisitionIdField.getText().trim());
            lineId = Long.parseLong(recLineIdField.getText().trim());
            typeId = Long.parseLong(recAssetTypeIdField.getText().trim());
            locId = Long.parseLong(recLocationIdField.getText().trim());
            qty = Integer.parseInt(recQuantityDeltaField.getText().trim());
        } catch (NumberFormatException ex) {
            feedbackLabel.setText("Acquisition ID, Line ID, Asset Type ID, Location ID, and Quantity Delta must be valid integers.");
            return;
        }
        recordStockReceiptAsync(acqId, lineId, typeId, locId, qty);
    }

    private void updateAssetDetail(IndividualAssetDto selected) {
        if (selected == null) {
            assetDetailLabel.setText("Select an individual asset to inspect all 7 orthogonal dimensions and Derived Availability.");
            return;
        }
        String pool = selected.responsibleDepartmentName() != null
                ? selected.responsibleDepartmentName()
                : "Central Institutional Pool";
        assetDetailLabel.setText(String.format(
                "Tag: %s | OpState: %s | Condition: %s | Allocation: %s | ReviewerHold: %s | Custody: %s | Location: %s | Verification: %s%n"
                        + "Derived Availability -> Allocation: %s (%s) | Borrowing: %s (%s)",
                selected.assetTag(),
                selected.operationalState(),
                selected.condition(),
                selected.allocationState(),
                selected.reviewerHoldActive() ? "ACTIVE (" + selected.reviewerHoldReason() + ")" : "None",
                pool,
                selected.locationName(),
                selected.verificationState(),
                selected.derivedAvailability().allocationEligibility(),
                selected.derivedAvailability().allocationDetail(),
                selected.derivedAvailability().borrowingEligibility(),
                selected.derivedAvailability().borrowingDetail()
        ));
    }

    @SuppressWarnings("unchecked")
    private static TableView<IndividualAssetDto> buildAssetTable() {
        TableView<IndividualAssetDto> table = new TableView<>();
        TableColumn<IndividualAssetDto, Long> idCol = new TableColumn<>("ID");
        idCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().assetId()));
        TableColumn<IndividualAssetDto, String> tagCol = new TableColumn<>("Asset Tag");
        tagCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTag()));
        TableColumn<IndividualAssetDto, String> typeCol = new TableColumn<>("Asset Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTypeName()));
        TableColumn<IndividualAssetDto, String> locCol = new TableColumn<>("Location");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().locationName()));
        TableColumn<IndividualAssetDto, String> opCol = new TableColumn<>("Op State");
        opCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().operationalState().name()));
        TableColumn<IndividualAssetDto, String> condCol = new TableColumn<>("Condition");
        condCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().condition().name()));
        TableColumn<IndividualAssetDto, String> allocCol = new TableColumn<>("Alloc Elig");
        allocCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().derivedAvailability().allocationEligibility().name()));
        TableColumn<IndividualAssetDto, String> brwCol = new TableColumn<>("Borrow Elig");
        brwCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().derivedAvailability().borrowingEligibility().name()));
        table.getColumns().addAll(idCol, tagCol, typeCol, locCol, opCol, condCol, allocCol, brwCol);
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
        TableColumn<QuantityStockBucketDto, String> locCol = new TableColumn<>("Location");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().locationName()));
        TableColumn<QuantityStockBucketDto, String> deptCol = new TableColumn<>("Pool / Dept");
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
        TableColumn<QuantityStockBucketDto, String> verifCol = new TableColumn<>("Verification");
        verifCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().verificationState().name()));
        table.getColumns().addAll(idCol, typeCol, locCol, deptCol, onHandCol, resCol, availCol, verifCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    @SuppressWarnings("unchecked")
    private static TableView<StockLedgerEntryDto> buildLedgerTable() {
        TableView<StockLedgerEntryDto> table = new TableView<>();
        TableColumn<StockLedgerEntryDto, Long> idCol = new TableColumn<>("Entry ID");
        idCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().ledgerEntryId()));
        TableColumn<StockLedgerEntryDto, String> typeCol = new TableColumn<>("Movement");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().movementType().name()));
        TableColumn<StockLedgerEntryDto, Integer> qtyCol = new TableColumn<>("Qty Delta");
        qtyCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().quantityDelta()));
        TableColumn<StockLedgerEntryDto, Integer> resCol = new TableColumn<>("Res Delta");
        resCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().reservedDelta()));
        TableColumn<StockLedgerEntryDto, String> refCol = new TableColumn<>("Ref Entity");
        refCol.setCellValueFactory(c -> new SimpleStringProperty(
                (c.getValue().referenceEntityType() != null ? c.getValue().referenceEntityType() : "-")
                        + ":" + (c.getValue().referenceEntityId() != null ? c.getValue().referenceEntityId() : "-")));
        TableColumn<StockLedgerEntryDto, String> actorCol = new TableColumn<>("Actor");
        actorCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().actedByPersonId()));
        TableColumn<StockLedgerEntryDto, String> timeCol = new TableColumn<>("Occurred At UTC");
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue().occurredAtUtc())));
        table.getColumns().addAll(idCol, typeCol, qtyCol, resCol, refCol, actorCol, timeCol);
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
