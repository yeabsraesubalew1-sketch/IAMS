package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AcquisitionDeliveryDto;
import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionLineDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryListResponse;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.ApproveCorrectionRequest;
import et.edu.dbu.iams.contracts.CorrectionNoteDto;
import et.edu.dbu.iams.contracts.CorrectionNoteListResponse;
import et.edu.dbu.iams.contracts.CorrectionStatus;
import et.edu.dbu.iams.contracts.CorrectionType;
import et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateDateCorrectionRequest;
import et.edu.dbu.iams.contracts.CreateLineCorrectionRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.PatchAcquisitionRequest;
import et.edu.dbu.iams.contracts.RecordDeliveryRequest;
import et.edu.dbu.iams.contracts.RejectCorrectionRequest;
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
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Acquisitions & Deliveries workspace designed around clear tabs and inline task dialogs:
 * browse acquisitions, inspect explicit Ordered / Delivered / Registered / Ready columns,
 * record deliveries and register items directly from any line without leaving the page,
 * create multi-line acquisitions with Asset Type dropdowns, and review cost corrections.
 */
public final class AcquisitionsViewPane {

    private static final String ALL_OPTION = "ALL";

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private ReferenceDataStore refStore;
    private boolean canManage;
    private boolean canApproveCostCorrections;
    private AcquisitionDetailDto selectedDetail;
    private final Map<Long, String> assetTypeNameCache = new HashMap<>();

    private final ScrollPane rootScroll;
    private final TabPane tabPane;

    // Summary list & filters
    private final TextField searchField;
    private final ComboBox<String> typeFilterBox;
    private final CheckBox pendingRegFilterCheck;
    private final ObservableList<AcquisitionSummaryDto> acquisitionItems = FXCollections.observableArrayList();
    private final TableView<AcquisitionSummaryDto> acquisitionTable;

    // Detail view
    private final Label detailTitleLabel;
    private final Label detailMetaLabel;
    private final Label detailIdBadge;
    private final TextField editHeaderNotesField;
    private final Button saveHeaderNotesButton;
    private final Button correctDateBtn;
    private final ObservableList<AcquisitionLineDto> detailLineItems = FXCollections.observableArrayList();
    private final TableView<AcquisitionLineDto> detailLineTable;
    private final TextArea deliveriesTextArea;

    // Selected-line contextual actions
    private final Button recordDeliveryButton;
    private final Button registerLineAssetsButton;
    private final Button correctQtyButton;
    private final Button proposeCostButton;

    // Multi-line composer
    private final TextField codeField;
    private final ComboBox<AcquisitionType> acquisitionTypeBox;
    private final DatePicker acquisitionDatePicker;
    private final TextField sourceDetailsField;
    private final TextField headerNotesField;
    private final ComboBox<AssetTypeOption> lineAssetTypeBox;
    private final TextField lineUnitCostField;
    private final TextField lineCurrencyField;
    private final TextField lineExpectedQtyField;
    private final TextField lineInitialReceivedField;
    private final DatePicker lineInitialDeliveryDatePicker;
    private final TextField lineDeliveryRefField;
    private final TextField lineNotesField;
    private final ObservableList<CreateAcquisitionLineRequest> stagedLines = FXCollections.observableArrayList();
    private final TableView<CreateAcquisitionLineRequest> stagedLineTable;
    private final Button addLineButton;
    private final Button removeLineButton;
    private final Button createAcquisitionButton;

    // Corrections Queue
    private final ComboBox<String> corrStatusFilterBox;
    private final ObservableList<CorrectionNoteDto> correctionItems = FXCollections.observableArrayList();
    private final TableView<CorrectionNoteDto> correctionTable;
    private final TextField reviewNotesField;
    private final Button approveCorrectionButton;
    private final Button rejectCorrectionButton;
    private final Button cancelCorrectionButton;

    private final Label feedbackLabel;

    public AcquisitionsViewPane(Consumer<String> beginLoading, Consumer<String> endLoading) {
        this.beginLoading = beginLoading;
        this.endLoading = endLoading;

        VBox container = new VBox(14);
        container.setPadding(new Insets(20));
        container.getStyleClass().add("content-card");

        Label heading = new Label("Acquisitions & Deliveries");
        heading.getStyleClass().add("section-heading");

        Label intro = new Label("Track purchase orders, donations, and opening inventory from delivery to registration. "
                + "Record deliveries and register assets directly from any line below.");
        intro.setWrapText(true);
        intro.getStyleClass().add("muted-text");

        // ================= TAB 1: ACQUISITIONS & LINES =================
        searchField = new TextField();
        searchField.setPromptText("Search by code, supplier, or notes...");
        HBox.setHgrow(searchField, Priority.ALWAYS);

        List<String> typeOpts = new ArrayList<>();
        typeOpts.add(ALL_OPTION);
        for (AcquisitionType t : AcquisitionType.values()) {
            typeOpts.add(t.name());
        }
        typeFilterBox = new ComboBox<>(FXCollections.observableArrayList(typeOpts));
        typeFilterBox.setValue(ALL_OPTION);
        typeFilterBox.setOnAction(e -> refreshAcquisitionsAsync());

        pendingRegFilterCheck = new CheckBox("Ready to register only");
        pendingRegFilterCheck.setOnAction(e -> refreshAcquisitionsAsync());

        Button refreshButton = new Button("Refresh");
        refreshButton.getStyleClass().add("action-button");
        refreshButton.setOnAction(e -> refreshAllAsync());
        DesktopErrorSupport.bindEnter(this::refreshAllAsync, searchField);

        acquisitionTable = buildSummaryTable();
        acquisitionTable.setPrefHeight(190);
        acquisitionTable.setPlaceholder(new Label("No acquisitions found. Switch to 'New Acquisition' to record one."));
        acquisitionTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, sel) -> {
            if (sel != null) {
                loadAcquisitionDetailAsync(sel.acquisitionId());
            }
        });

        // Detail Panel
        VBox detailPanel = new VBox(10);
        detailPanel.setPadding(new Insets(14));
        detailPanel.getStyleClass().add("form-panel");

        detailTitleLabel = new Label("Select an acquisition above to inspect its lines and deliveries.");
        detailTitleLabel.getStyleClass().add("form-heading");
        detailIdBadge = new Label();
        detailIdBadge.getStyleClass().add("copyable-id-badge");
        detailIdBadge.setVisible(false);
        detailIdBadge.setManaged(false);
        Region hdrSpacer = new Region();
        HBox.setHgrow(hdrSpacer, Priority.ALWAYS);

        correctDateBtn = new Button("Correct Date...");
        correctDateBtn.getStyleClass().add("secondary-button");
        correctDateBtn.setMinWidth(Region.USE_PREF_SIZE);
        correctDateBtn.setOnAction(e -> openDateCorrectionDialog());

        HBox detailHeaderRow = new HBox(10, detailTitleLabel, detailIdBadge, hdrSpacer, correctDateBtn);
        detailHeaderRow.setAlignment(Pos.CENTER_LEFT);

        detailMetaLabel = new Label();
        detailMetaLabel.setWrapText(true);
        detailMetaLabel.getStyleClass().add("muted-text");

        editHeaderNotesField = new TextField();
        editHeaderNotesField.setPromptText("Notes for this acquisition (e.g., PO reference, vendor contact)...");
        HBox.setHgrow(editHeaderNotesField, Priority.ALWAYS);

        saveHeaderNotesButton = new Button("Save Notes");
        saveHeaderNotesButton.getStyleClass().add("secondary-button");
        saveHeaderNotesButton.setMinWidth(Region.USE_PREF_SIZE);
        saveHeaderNotesButton.setOnAction(e -> saveHeaderNotesFromForm());

        detailLineTable = buildDetailLineTable();
        detailLineTable.setPrefHeight(175);
        detailLineTable.setPlaceholder(new Label("Select an acquisition to view its lines."));
        detailLineTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, sel) -> {
            updateDeliveriesDisplay(sel);
            updateLineActionButtons(sel);
        });

        // Contextual line action bar
        recordDeliveryButton = new Button("Record Delivery...");
        recordDeliveryButton.getStyleClass().add("action-button");
        recordDeliveryButton.setMinWidth(Region.USE_PREF_SIZE);
        recordDeliveryButton.setOnAction(e -> openRecordDeliveryDialog());

        registerLineAssetsButton = new Button("Register Assets...");
        registerLineAssetsButton.getStyleClass().add("action-button");
        registerLineAssetsButton.setMinWidth(Region.USE_PREF_SIZE);
        registerLineAssetsButton.setOnAction(e -> openRegisterAssetsDialog());

        correctQtyButton = new Button("Correct Delivered Qty...");
        correctQtyButton.getStyleClass().add("secondary-button");
        correctQtyButton.setMinWidth(Region.USE_PREF_SIZE);
        correctQtyButton.setOnAction(e -> openQtyCorrectionDialog());

        proposeCostButton = new Button("Propose Cost Change...");
        proposeCostButton.getStyleClass().add("secondary-button");
        proposeCostButton.setMinWidth(Region.USE_PREF_SIZE);
        proposeCostButton.setOnAction(e -> openCostCorrectionDialog());

        HBox lineActionRow = new HBox(8,
                recordDeliveryButton, registerLineAssetsButton, correctQtyButton, proposeCostButton);
        lineActionRow.setAlignment(Pos.CENTER_LEFT);

        deliveriesTextArea = new TextArea();
        deliveriesTextArea.setEditable(false);
        deliveriesTextArea.setPrefRowCount(3);
        deliveriesTextArea.setPromptText("Delivery receipts for the selected line appear here.");

        detailPanel.getChildren().addAll(
                detailHeaderRow,
                detailMetaLabel,
                new HBox(10, editHeaderNotesField, saveHeaderNotesButton),
                detailLineTable,
                lineActionRow,
                UiSupport.createHintLabel("Delivery History (Selected Line)"),
                deliveriesTextArea
        );

        VBox listTabBody = new VBox(12,
                new HBox(10, searchField, typeFilterBox, pendingRegFilterCheck, refreshButton),
                acquisitionTable,
                detailPanel
        );
        listTabBody.setPadding(new Insets(12, 0, 0, 0));

        // ================= TAB 2: NEW ACQUISITION =================
        VBox composerPanel = new VBox(12);
        composerPanel.setPadding(new Insets(14));
        composerPanel.getStyleClass().add("form-panel");

        Label step1 = new Label("1. Acquisition Details");
        step1.getStyleClass().add("form-heading");

        codeField = new TextField();
        codeField.setPromptText("Auto-generated if blank");
        acquisitionTypeBox = new ComboBox<>(FXCollections.observableArrayList(AcquisitionType.values()));
        acquisitionTypeBox.setValue(AcquisitionType.PURCHASE);
        acquisitionDatePicker = new DatePicker(LocalDate.now());
        sourceDetailsField = new TextField();
        sourceDetailsField.setPromptText("Supplier, donor, or opening count reference (required)");
        headerNotesField = new TextField();
        headerNotesField.setPromptText("Optional notes");

        GridPane headerGrid = UiSupport.createFormGrid();
        UiSupport.addFormRow(headerGrid, 0, "Acquisition Type", acquisitionTypeBox, null);
        UiSupport.addFormRow(headerGrid, 1, "Acquisition Date", acquisitionDatePicker, null);
        UiSupport.addFormRow(headerGrid, 2, "Supplier / Source *", sourceDetailsField, null);
        UiSupport.addFormRow(headerGrid, 3, "Code (optional)", codeField, "Leave blank to auto-generate (e.g. ACQ-2026-0001).");
        UiSupport.addFormRow(headerGrid, 4, "Notes (optional)", headerNotesField, null);

        Label step2 = new Label("2. Add Item Lines");
        step2.getStyleClass().add("form-heading");

        lineAssetTypeBox = new ComboBox<>();
        lineAssetTypeBox.setPrefWidth(320);
        lineAssetTypeBox.setPromptText("Select asset type...");
        configureAssetTypeCombo(lineAssetTypeBox);

        lineUnitCostField = new TextField();
        lineUnitCostField.setPromptText("e.g. 1200.00");
        lineUnitCostField.setPrefWidth(120);
        lineCurrencyField = new TextField("ETB");
        lineCurrencyField.setPrefWidth(75);

        lineExpectedQtyField = new TextField();
        lineExpectedQtyField.setPromptText("Ordered qty");
        lineExpectedQtyField.setPrefWidth(100);
        lineInitialReceivedField = new TextField("0");
        lineInitialReceivedField.setPromptText("Received now");
        lineInitialReceivedField.setPrefWidth(100);
        lineInitialDeliveryDatePicker = new DatePicker(LocalDate.now());
        lineDeliveryRefField = new TextField();
        lineDeliveryRefField.setPromptText("GRN reference (optional)");
        lineNotesField = new TextField();
        lineNotesField.setPromptText("Line notes (optional)");
        HBox.setHgrow(lineNotesField, Priority.ALWAYS);

        addLineButton = new Button("+ Add Line");
        addLineButton.getStyleClass().add("secondary-button");
        addLineButton.setMinWidth(Region.USE_PREF_SIZE);
        addLineButton.setOnAction(e -> addStagedLineFromForm());

        removeLineButton = new Button("Remove Selected");
        removeLineButton.getStyleClass().add("secondary-button");
        removeLineButton.setMinWidth(Region.USE_PREF_SIZE);
        removeLineButton.setOnAction(e -> removeSelectedStagedLine());

        createAcquisitionButton = new Button("Submit Acquisition");
        createAcquisitionButton.getStyleClass().add("action-button");
        createAcquisitionButton.setMinWidth(Region.USE_PREF_SIZE);
        createAcquisitionButton.setOnAction(e -> createAcquisitionFromForm());

        stagedLineTable = buildStagedLineTable();
        stagedLineTable.setPrefHeight(130);
        stagedLineTable.setPlaceholder(new Label("No lines added yet. Pick an asset type above and click '+ Add Line'."));

        composerPanel.getChildren().addAll(
                step1,
                headerGrid,
                step2,
                UiSupport.createHintLabel("Enter 'Received Now' as 0 if items have not arrived yet; otherwise an initial delivery receipt is created automatically."),
                new HBox(10, lineAssetTypeBox, lineUnitCostField, lineCurrencyField,
                        lineExpectedQtyField, lineInitialReceivedField, lineInitialDeliveryDatePicker),
                new HBox(10, lineDeliveryRefField, lineNotesField, addLineButton, removeLineButton),
                stagedLineTable,
                createAcquisitionButton
        );

        VBox createTabBody = new VBox(12, composerPanel);
        createTabBody.setPadding(new Insets(12, 0, 0, 0));

        // ================= TAB 3: COST APPROVALS =================
        VBox queuePanel = new VBox(10);
        queuePanel.setPadding(new Insets(14));
        queuePanel.getStyleClass().add("form-panel");

        Label queueHeading = new Label("Cost & Quantity Correction Notes");
        queueHeading.getStyleClass().add("form-heading");

        List<String> corrStatuses = new ArrayList<>();
        corrStatuses.add(ALL_OPTION);
        for (CorrectionStatus s : CorrectionStatus.values()) {
            corrStatuses.add(s.name());
        }
        corrStatusFilterBox = new ComboBox<>(FXCollections.observableArrayList(corrStatuses));
        corrStatusFilterBox.setValue(CorrectionStatus.PENDING_APPROVAL.name());
        corrStatusFilterBox.setOnAction(e -> refreshCorrectionsAsync());

        Button refreshCorrButton = new Button("Refresh Queue");
        refreshCorrButton.getStyleClass().add("secondary-button");
        refreshCorrButton.setOnAction(e -> refreshCorrectionsAsync());

        correctionTable = buildCorrectionTable();
        correctionTable.setPrefHeight(260);
        correctionTable.setPlaceholder(new Label("No correction notes match this filter."));

        reviewNotesField = new TextField();
        reviewNotesField.setPromptText("Comment (required when rejecting or cancelling)");
        HBox.setHgrow(reviewNotesField, Priority.ALWAYS);

        approveCorrectionButton = new Button("Approve Cost Change");
        approveCorrectionButton.getStyleClass().add("action-button");
        approveCorrectionButton.setMinWidth(Region.USE_PREF_SIZE);
        approveCorrectionButton.setOnAction(e -> approveSelectedCorrection());

        rejectCorrectionButton = new Button("Reject");
        rejectCorrectionButton.getStyleClass().add("danger-button");
        rejectCorrectionButton.setMinWidth(Region.USE_PREF_SIZE);
        rejectCorrectionButton.setOnAction(e -> rejectSelectedCorrection());

        cancelCorrectionButton = new Button("Cancel Pending");
        cancelCorrectionButton.getStyleClass().add("secondary-button");
        cancelCorrectionButton.setMinWidth(Region.USE_PREF_SIZE);
        cancelCorrectionButton.setOnAction(e -> cancelSelectedCorrection());

        queuePanel.getChildren().addAll(
                queueHeading,
                UiSupport.createHintLabel("Cost corrections require Institutional Administrator approval before taking effect."),
                new HBox(10, corrStatusFilterBox, refreshCorrButton),
                correctionTable,
                new HBox(10, reviewNotesField, approveCorrectionButton, rejectCorrectionButton, cancelCorrectionButton)
        );
        VBox queueTabBody = new VBox(12, queuePanel);
        queueTabBody.setPadding(new Insets(12, 0, 0, 0));

        tabPane = new TabPane();
        tabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabPane.getTabs().addAll(
                new Tab("Acquisitions & Lines", listTabBody),
                new Tab("New Acquisition", createTabBody),
                new Tab("Cost Approvals", queueTabBody)
        );

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);
        feedbackLabel.getStyleClass().add("muted-text");

        container.getChildren().addAll(heading, intro, tabPane, feedbackLabel);

        rootScroll = new ScrollPane(container);
        rootScroll.setFitToWidth(true);
        setManageEnabled(false);
        setApproveCostCorrectionsEnabled(false);
        updateLineActionButtons(null);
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

    public void setManageEnabled(boolean canManage) {
        this.canManage = canManage;
        saveHeaderNotesButton.setDisable(!canManage);
        correctDateBtn.setDisable(!canManage || selectedDetail == null);
        addLineButton.setDisable(!canManage);
        removeLineButton.setDisable(!canManage);
        createAcquisitionButton.setDisable(!canManage);
        cancelCorrectionButton.setDisable(!canManage);
        updateLineActionButtons(detailLineTable.getSelectionModel().getSelectedItem());
    }

    public void setApproveCostCorrectionsEnabled(boolean canApprove) {
        this.canApproveCostCorrections = canApprove;
        approveCorrectionButton.setDisable(!canApprove);
        rejectCorrectionButton.setDisable(!canApprove);
    }

    public boolean isManageEnabled() {
        return canManage && !createAcquisitionButton.isDisabled();
    }

    public boolean isApproveCostCorrectionsEnabled() {
        return canApproveCostCorrections && !approveCorrectionButton.isDisabled();
    }

    public TableView<AcquisitionSummaryDto> getAcquisitionTable() {
        return acquisitionTable;
    }

    public TableView<AcquisitionLineDto> getDetailLineTable() {
        return detailLineTable;
    }

    public TableView<CorrectionNoteDto> getCorrectionTable() {
        return correctionTable;
    }

    public AcquisitionDetailDto getSelectedDetail() {
        return selectedDetail;
    }

    public String getFeedbackText() {
        return feedbackLabel.getText();
    }

    public void clearState() {
        selectedDetail = null;
        acquisitionItems.clear();
        detailLineItems.clear();
        correctionItems.clear();
        stagedLines.clear();
        deliveriesTextArea.clear();
        detailTitleLabel.setText("Select an acquisition above to inspect its lines and deliveries.");
        detailMetaLabel.setText("");
        detailIdBadge.setVisible(false);
        detailIdBadge.setManaged(false);
        DesktopErrorSupport.clearFeedback(feedbackLabel);
    }

    public CompletableFuture<Void> refreshAllAsync() {
        return CompletableFuture.allOf(
                refreshAcquisitionsAsync(),
                refreshAssetTypeOptionsAsync(),
                refreshCorrectionsAsync()
        );
    }

    public CompletableFuture<AcquisitionSummaryListResponse> refreshAcquisitionsAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(new AcquisitionSummaryListResponse(List.of()));
        }
        String q = searchField.getText();
        AcquisitionType type = ALL_OPTION.equals(typeFilterBox.getValue())
                ? null : AcquisitionType.valueOf(typeFilterBox.getValue());
        boolean pendingOnly = pendingRegFilterCheck.isSelected();
        runOnFx(() -> beginLoading.accept("Loading acquisitions..."));
        return httpClient.listAcquisitions(q, type, null, null, null, null, pendingOnly)
                .handle((resp, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            acquisitionItems.setAll(resp.acquisitions());
                            feedbackLabel.setText("Loaded " + resp.acquisitions().size() + " acquisition(s).");
                        }
                        endLoading.accept("Acquisitions loaded.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return resp;
                });
    }

    public CompletableFuture<Void> refreshAssetTypeOptionsAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        return httpClient.listAssetTypes(null, null, null, null, OrganizationStatus.ACTIVE)
                .handle((resp, err) -> {
                    if (err == null && resp != null) {
                        resp.assetTypes().forEach(t -> assetTypeNameCache.put(t.assetTypeId(), t.name()));
                        List<AssetTypeOption> opts = resp.assetTypes().stream()
                                .map(t -> new AssetTypeOption(t.assetTypeId(),
                                        t.name() + " (" + t.categoryName() + " - "
                                                + (t.inventoryMode() == InventoryMode.INDIVIDUALLY_TRACKED ? "Tagged" : "Bulk") + ")"))
                                .toList();
                        runOnFx(() -> {
                            AssetTypeOption prev = lineAssetTypeBox.getValue();
                            lineAssetTypeBox.setItems(FXCollections.observableArrayList(opts));
                            if (prev != null && opts.contains(prev)) {
                                lineAssetTypeBox.setValue(prev);
                            } else if (!opts.isEmpty()) {
                                lineAssetTypeBox.setValue(opts.get(0));
                            }
                        });
                    }
                    return null;
                });
    }

    public CompletableFuture<AcquisitionDetailDto> loadAcquisitionDetailAsync(long acquisitionId) {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        runOnFx(() -> beginLoading.accept("Loading acquisition details..."));
        return httpClient.getAcquisition(acquisitionId)
                .handle((detail, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            applyDetail(detail);
                        }
                        endLoading.accept("Acquisition detail loaded.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return detail;
                });
    }

    public CompletableFuture<AcquisitionDetailDto> createAcquisitionAsync(CreateAcquisitionRequest request) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept("Creating acquisition..."));
        return httpClient.createAcquisition(request)
                .handle((created, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            applyDetail(created);
                            stagedLines.clear();
                            codeField.clear();
                            sourceDetailsField.clear();
                            headerNotesField.clear();
                            feedbackLabel.setText("Created acquisition " + created.acquisitionCode() + ".");
                            tabPane.getSelectionModel().select(0);
                        }
                        endLoading.accept("Create acquisition complete.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return created;
                })
                .thenCompose(created -> refreshAcquisitionsAsync().thenApply(ignored -> created));
    }

    public CompletableFuture<AcquisitionLineDto> recordDeliveryAsync(
            long acquisitionId,
            long lineId,
            RecordDeliveryRequest request
    ) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept("Recording delivery..."));
        return httpClient.recordDelivery(acquisitionId, lineId, request)
                .handle((updatedLine, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            feedbackLabel.setText("Recorded delivery on line " + updatedLine.lineNumber()
                                    + (updatedLine.overExpected() ? " (delivered exceeds ordered quantity)." : "."));
                        }
                        endLoading.accept("Delivery recorded.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return updatedLine;
                })
                .thenCompose(updated -> CompletableFuture.allOf(
                        refreshAcquisitionsAsync(),
                        loadAcquisitionDetailAsync(acquisitionId)
                ).thenApply(ignored -> updated));
    }

    public CompletableFuture<CorrectionNoteListResponse> refreshCorrectionsAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(new CorrectionNoteListResponse(List.of()));
        }
        CorrectionStatus status = ALL_OPTION.equals(corrStatusFilterBox.getValue())
                ? null : CorrectionStatus.valueOf(corrStatusFilterBox.getValue());
        runOnFx(() -> beginLoading.accept("Loading correction notes..."));
        return httpClient.listCorrections(status, null, null)
                .handle((resp, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            correctionItems.setAll(resp.corrections());
                        }
                        endLoading.accept("Corrections loaded.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return resp;
                });
    }

    public CompletableFuture<CorrectionNoteDto> applyDateCorrectionAsync(
            long acquisitionId,
            LocalDate newDate,
            String reason
    ) {
        runOnFx(() -> beginLoading.accept("Applying date correction..."));
        return httpClient.applyDateCorrection(acquisitionId, new CreateDateCorrectionRequest(newDate, reason))
                .handle((note, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            feedbackLabel.setText("Applied date correction " + note.noteCode() + ".");
                        }
                        endLoading.accept("Date correction complete.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return note;
                })
                .thenCompose(note -> refreshAfterCorrection(acquisitionId).thenApply(ignored -> note));
    }

    public CompletableFuture<CorrectionNoteDto> submitLineCorrectionAsync(
            long acquisitionId,
            long lineId,
            CreateLineCorrectionRequest request
    ) {
        runOnFx(() -> beginLoading.accept("Submitting line correction..."));
        return httpClient.submitLineCorrection(acquisitionId, lineId, request)
                .handle((note, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            feedbackLabel.setText("Correction " + note.noteCode()
                                    + " submitted (" + UiSupport.humanize(note.correctionStatus()) + ").");
                        }
                        endLoading.accept("Line correction complete.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return note;
                })
                .thenCompose(note -> refreshAfterCorrection(acquisitionId).thenApply(ignored -> note));
    }

    public CompletableFuture<CorrectionNoteDto> approveCostCorrectionAsync(long noteId, String reviewNotes) {
        runOnFx(() -> beginLoading.accept("Approving cost correction..."));
        return httpClient.approveCostCorrection(noteId, new ApproveCorrectionRequest(emptyToNull(reviewNotes)))
                .handle((note, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            feedbackLabel.setText("Approved cost correction " + note.noteCode() + ".");
                        }
                        endLoading.accept("Approval complete.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return note;
                })
                .thenCompose(note -> refreshAfterCorrection(note.acquisitionId()).thenApply(ignored -> note));
    }

    public CompletableFuture<CorrectionNoteDto> rejectCostCorrectionAsync(long noteId, String reason) {
        runOnFx(() -> beginLoading.accept("Rejecting cost correction..."));
        return httpClient.rejectCostCorrection(noteId, new RejectCorrectionRequest(reason))
                .handle((note, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            feedbackLabel.setText("Rejected cost correction " + note.noteCode() + ".");
                        }
                        endLoading.accept("Rejection complete.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return note;
                })
                .thenCompose(note -> refreshAfterCorrection(note.acquisitionId()).thenApply(ignored -> note));
    }

    public CompletableFuture<CorrectionNoteDto> cancelCostCorrectionAsync(long noteId, String reason) {
        runOnFx(() -> beginLoading.accept("Cancelling cost correction..."));
        return httpClient.cancelCostCorrection(noteId, emptyToNull(reason))
                .handle((note, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            feedbackLabel.setText("Cancelled cost correction " + note.noteCode() + ".");
                        }
                        endLoading.accept("Cancellation complete.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return note;
                })
                .thenCompose(note -> refreshAfterCorrection(note.acquisitionId()).thenApply(ignored -> note));
    }

    // ================= MODAL DIALOGS =================

    private void openRecordDeliveryDialog() {
        AcquisitionLineDto line = detailLineTable.getSelectionModel().getSelectedItem();
        if (selectedDetail == null || line == null) {
            feedbackLabel.setText("Select an acquisition line first.");
            return;
        }
        DatePicker datePicker = new DatePicker(LocalDate.now());
        Spinner<Integer> qtySpinner = new Spinner<>(1, 100000, 1);
        qtySpinner.setEditable(true);
        TextField refField = new TextField();
        refField.setPromptText("e.g. GRN-2026-041");
        TextField notesField = new TextField();
        notesField.setPromptText("Optional delivery note");

        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Delivery Date", datePicker, null);
        UiSupport.addFormRow(grid, 1, "Quantity Received *", qtySpinner,
                "Ordered: " + (line.expectedQuantity() != null ? line.expectedQuantity() : "-")
                        + " | Already delivered: " + line.cumulativeReceivedQuantity());
        UiSupport.addFormRow(grid, 2, "GRN / Reference", refField, null);
        UiSupport.addFormRow(grid, 3, "Notes", notesField, null);

        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(
                rootScroll,
                "Record Delivery",
                selectedDetail.acquisitionCode() + " - Line " + line.lineNumber() + ": " + line.assetTypeName(),
                grid,
                "Save Delivery",
                false
        );
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isPresent() && res.get().getButtonData() == ButtonBar.ButtonData.OK_DONE) {
            recordDeliveryAsync(selectedDetail.acquisitionId(), line.acquisitionLineId(),
                    new RecordDeliveryRequest(
                            datePicker.getValue(),
                            qtySpinner.getValue(),
                            emptyToNull(refField.getText()),
                            emptyToNull(notesField.getText())
                    ));
        }
    }

    private void openRegisterAssetsDialog() {
        AcquisitionLineDto line = detailLineTable.getSelectionModel().getSelectedItem();
        if (selectedDetail == null || line == null || httpClient == null) {
            feedbackLabel.setText("Select an acquisition line first.");
            return;
        }
        if (line.remainingRegistrableQuantity() <= 0) {
            feedbackLabel.setText("Nothing ready to register on this line yet. Record a delivery first.");
            return;
        }
        ReferenceDataStore store = refStore != null ? refStore : new ReferenceDataStore();
        store.setHttpClient(httpClient);
        Runnable launch = () -> AssetRegistrationDialog.showForLine(
                rootScroll,
                httpClient,
                store,
                selectedDetail.acquisitionId(),
                selectedDetail.acquisitionCode(),
                line,
                msg -> {
                    feedbackLabel.setText(msg);
                    refreshAcquisitionsAsync();
                    loadAcquisitionDetailAsync(selectedDetail.acquisitionId());
                    if (refStore != null) {
                        refStore.refreshAssetsAsync();
                        refStore.refreshStockBucketsAsync();
                    }
                },
                msg -> feedbackLabel.setText("Error: " + msg)
        );
        if (store.activeLocations().isEmpty()) {
            store.refreshLocationsAsync().thenRun(() -> Platform.runLater(launch));
        } else {
            launch.run();
        }
    }

    private void openDateCorrectionDialog() {
        if (selectedDetail == null) return;
        DatePicker newDate = new DatePicker(selectedDetail.effectiveAcquisitionDate());
        TextField reason = new TextField();
        reason.setPromptText("Mandatory reason for correcting the acquisition date");
        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Effective Date", newDate,
                "Original recorded date was " + selectedDetail.originalAcquisitionDate() + ".");
        UiSupport.addFormRow(grid, 1, "Reason *", reason, null);
        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(
                rootScroll,
                "Correct Acquisition Date",
                selectedDetail.acquisitionCode(),
                grid,
                "Apply Correction",
                false
        );
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isPresent() && res.get().getButtonData() == ButtonBar.ButtonData.OK_DONE) {
            applyDateCorrectionAsync(selectedDetail.acquisitionId(), newDate.getValue(), reason.getText());
        }
    }

    private void openQtyCorrectionDialog() {
        AcquisitionLineDto line = detailLineTable.getSelectionModel().getSelectedItem();
        if (selectedDetail == null || line == null) return;
        Spinner<Integer> newQty = new Spinner<>(
                Math.max(0, line.cumulativeRegisteredQuantity()), 100000, line.cumulativeReceivedQuantity());
        newQty.setEditable(true);
        TextField reason = new TextField();
        reason.setPromptText("Mandatory reason for adjusting delivered quantity");
        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "New Delivered Total *", newQty,
                "Current: " + line.cumulativeReceivedQuantity() + " (cannot go below registered: "
                        + line.cumulativeRegisteredQuantity() + ").");
        UiSupport.addFormRow(grid, 1, "Reason *", reason, null);
        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(
                rootScroll,
                "Correct Delivered Quantity",
                selectedDetail.acquisitionCode() + " - Line " + line.lineNumber() + ": " + line.assetTypeName(),
                grid,
                "Apply Correction",
                false
        );
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isPresent() && res.get().getButtonData() == ButtonBar.ButtonData.OK_DONE) {
            submitLineCorrectionAsync(selectedDetail.acquisitionId(), line.acquisitionLineId(),
                    new CreateLineCorrectionRequest(
                            CorrectionType.RECEIVED_QUANTITY_CORRECTION, null, null, newQty.getValue(),
                            reason.getText()));
        }
    }

    private void openCostCorrectionDialog() {
        AcquisitionLineDto line = detailLineTable.getSelectionModel().getSelectedItem();
        if (selectedDetail == null || line == null) return;
        TextField costField = new TextField(line.effectiveUnitCost().toPlainString());
        TextField currField = new TextField(line.effectiveCurrency());
        TextField reason = new TextField();
        reason.setPromptText("Mandatory reason for proposed cost change");
        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Proposed Unit Cost *", costField,
                "Current effective cost: " + UiSupport.formatMoney(line.effectiveUnitCost(), line.effectiveCurrency()));
        UiSupport.addFormRow(grid, 1, "Currency", currField, null);
        UiSupport.addFormRow(grid, 2, "Reason *", reason,
                "Sent to the Cost Approvals queue for an Institutional Administrator to review.");
        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(
                rootScroll,
                "Propose Cost Change",
                selectedDetail.acquisitionCode() + " - Line " + line.lineNumber() + ": " + line.assetTypeName(),
                grid,
                "Submit for Approval",
                false
        );
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isPresent() && res.get().getButtonData() == ButtonBar.ButtonData.OK_DONE) {
            try {
                BigDecimal newCost = new BigDecimal(costField.getText().trim());
                submitLineCorrectionAsync(selectedDetail.acquisitionId(), line.acquisitionLineId(),
                        new CreateLineCorrectionRequest(
                                CorrectionType.COST_CORRECTION, newCost, emptyToNull(currField.getText()), null,
                                reason.getText()));
            } catch (NumberFormatException ex) {
                feedbackLabel.setText("Proposed unit cost must be a valid number.");
            }
        }
    }

    private CompletableFuture<Void> refreshAfterCorrection(long acquisitionId) {
        return CompletableFuture.allOf(
                refreshAcquisitionsAsync(),
                refreshCorrectionsAsync(),
                loadAcquisitionDetailAsync(acquisitionId)
        );
    }

    private void applyDetail(AcquisitionDetailDto detail) {
        this.selectedDetail = detail;
        if (detail == null) {
            detailTitleLabel.setText("Select an acquisition above to inspect its lines and deliveries.");
            detailMetaLabel.setText("");
            detailIdBadge.setVisible(false);
            detailIdBadge.setManaged(false);
            detailLineItems.clear();
            deliveriesTextArea.clear();
            correctDateBtn.setDisable(true);
            updateLineActionButtons(null);
            return;
        }
        detailTitleLabel.setText(detail.acquisitionCode() + " - " + UiSupport.humanize(detail.acquisitionType()));
        detailIdBadge.setText("Ref #" + detail.acquisitionId());
        detailIdBadge.setVisible(true);
        detailIdBadge.setManaged(true);
        String dateText = detail.originalAcquisitionDate().equals(detail.effectiveAcquisitionDate())
                ? "Date: " + detail.effectiveAcquisitionDate()
                : "Date: " + detail.effectiveAcquisitionDate() + " (originally " + detail.originalAcquisitionDate() + ")";
        detailMetaLabel.setText(dateText + "  |  Source: " + detail.sourceDetails());
        editHeaderNotesField.setText(detail.notes() != null ? detail.notes() : "");
        correctDateBtn.setDisable(!canManage);
        detailLineItems.setAll(detail.lines());
        if (!detail.lines().isEmpty()) {
            detailLineTable.getSelectionModel().select(0);
            AcquisitionLineDto first = detail.lines().get(0);
            updateDeliveriesDisplay(first);
            updateLineActionButtons(first);
        } else {
            deliveriesTextArea.clear();
            updateLineActionButtons(null);
        }
    }

    private void updateLineActionButtons(AcquisitionLineDto line) {
        boolean hasLine = line != null;
        recordDeliveryButton.setDisable(!canManage || !hasLine);
        registerLineAssetsButton.setDisable(!canManage || !hasLine || line.remainingRegistrableQuantity() <= 0);
        correctQtyButton.setDisable(!canManage || !hasLine);
        proposeCostButton.setDisable(!canManage || !hasLine);
    }

    private void updateDeliveriesDisplay(AcquisitionLineDto line) {
        if (line == null) {
            deliveriesTextArea.clear();
            return;
        }
        if (line.deliveries().isEmpty()) {
            deliveriesTextArea.setText("No deliveries recorded yet for line " + line.lineNumber()
                    + " (" + line.assetTypeName() + "). Click 'Record Delivery...' when items arrive.");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (AcquisitionDeliveryDto d : line.deliveries()) {
            sb.append("Receipt #").append(d.deliverySequence())
                    .append("  |  ").append(d.deliveryDate())
                    .append("  |  Delivered: ").append(d.quantityReceived());
            if (d.deliveryReference() != null) {
                sb.append("  |  Ref: ").append(d.deliveryReference());
            }
            if (d.notes() != null) {
                sb.append("  |  ").append(d.notes());
            }
            sb.append("\n");
        }
        deliveriesTextArea.setText(sb.toString().trim());
    }

    private void saveHeaderNotesFromForm() {
        if (selectedDetail == null || httpClient == null) {
            feedbackLabel.setText("Select an acquisition first.");
            return;
        }
        runOnFx(() -> beginLoading.accept("Updating notes..."));
        httpClient.patchAcquisition(selectedDetail.acquisitionId(),
                        new PatchAcquisitionRequest(emptyToNull(editHeaderNotesField.getText())))
                .handle((updated, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            applyDetail(updated);
                            feedbackLabel.setText("Updated notes on " + updated.acquisitionCode() + ".");
                        }
                        endLoading.accept("Notes updated.");
                    });
                    return null;
                });
    }

    private void addStagedLineFromForm() {
        AssetTypeOption typeOpt = lineAssetTypeBox.getValue();
        if (typeOpt == null) {
            feedbackLabel.setText("Select an active Asset Type first.");
            return;
        }
        try {
            BigDecimal cost = new BigDecimal(lineUnitCostField.getText().trim());
            Integer expected = parseOptionalInt(lineExpectedQtyField.getText());
            Integer initRecv = parseOptionalInt(lineInitialReceivedField.getText());
            stagedLines.add(new CreateAcquisitionLineRequest(
                    typeOpt.assetTypeId(),
                    cost,
                    lineCurrencyField.getText().trim(),
                    expected,
                    initRecv != null ? initRecv : 0,
                    initRecv != null && initRecv > 0 ? lineInitialDeliveryDatePicker.getValue() : null,
                    emptyToNull(lineDeliveryRefField.getText()),
                    null,
                    null,
                    emptyToNull(lineNotesField.getText())
            ));
            lineUnitCostField.clear();
            lineExpectedQtyField.clear();
            lineInitialReceivedField.setText("0");
            lineDeliveryRefField.clear();
            lineNotesField.clear();
            feedbackLabel.setText("Added line to draft acquisition.");
        } catch (NumberFormatException ex) {
            feedbackLabel.setText("Enter a valid unit cost and whole-number quantities.");
        }
    }

    private void removeSelectedStagedLine() {
        CreateAcquisitionLineRequest sel = stagedLineTable.getSelectionModel().getSelectedItem();
        if (sel != null) {
            stagedLines.remove(sel);
        }
    }

    private void createAcquisitionFromForm() {
        if (stagedLines.isEmpty()) {
            feedbackLabel.setText("Add at least one item line before submitting.");
            return;
        }
        createAcquisitionAsync(new CreateAcquisitionRequest(
                emptyToNull(codeField.getText()),
                acquisitionTypeBox.getValue(),
                acquisitionDatePicker.getValue(),
                sourceDetailsField.getText(),
                emptyToNull(headerNotesField.getText()),
                List.copyOf(stagedLines)
        ));
    }

    private void approveSelectedCorrection() {
        CorrectionNoteDto note = correctionTable.getSelectionModel().getSelectedItem();
        if (note == null) {
            feedbackLabel.setText("Select a correction note first.");
            return;
        }
        approveCostCorrectionAsync(note.correctionNoteId(), reviewNotesField.getText());
    }

    private void rejectSelectedCorrection() {
        CorrectionNoteDto note = correctionTable.getSelectionModel().getSelectedItem();
        if (note == null) {
            feedbackLabel.setText("Select a correction note first.");
            return;
        }
        rejectCostCorrectionAsync(note.correctionNoteId(), reviewNotesField.getText());
    }

    private void cancelSelectedCorrection() {
        CorrectionNoteDto note = correctionTable.getSelectionModel().getSelectedItem();
        if (note == null) {
            feedbackLabel.setText("Select a correction note first.");
            return;
        }
        cancelCostCorrectionAsync(note.correctionNoteId(), reviewNotesField.getText());
    }

    private TableView<AcquisitionSummaryDto> buildSummaryTable() {
        TableView<AcquisitionSummaryDto> table = new TableView<>(acquisitionItems);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<AcquisitionSummaryDto, String> codeCol = new TableColumn<>("Code");
        codeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().acquisitionCode()));

        TableColumn<AcquisitionSummaryDto, String> typeCol = new TableColumn<>("Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(UiSupport.humanize(c.getValue().acquisitionType())));

        TableColumn<AcquisitionSummaryDto, String> dateCol = new TableColumn<>("Date");
        dateCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().effectiveAcquisitionDate().toString()));

        TableColumn<AcquisitionSummaryDto, String> srcCol = new TableColumn<>("Supplier / Source");
        srcCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().sourceDetails()));

        TableColumn<AcquisitionSummaryDto, String> progCol = new TableColumn<>("Progress");
        progCol.setCellValueFactory(c -> {
            AcquisitionSummaryDto s = c.getValue();
            int ready = Math.max(0, s.totalReceivedQuantity() - s.totalRegisteredQuantity());
            return new SimpleStringProperty(s.totalRegisteredQuantity() + " of " + s.totalReceivedQuantity()
                    + " registered" + (ready > 0 ? " (" + ready + " ready)" : ""));
        });

        TableColumn<AcquisitionSummaryDto, UiSupport.StatusBadge> statusCol = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(statusCol, s -> {
            if (s.pendingCostCorrectionCount() > 0) {
                return new UiSupport.StatusBadge(s.pendingCostCorrectionCount() + " Cost Review",
                        UiSupport.Tone.WARNING, "Pending administrator approval for a cost correction.");
            }
            int ready = s.totalReceivedQuantity() - s.totalRegisteredQuantity();
            if (ready > 0) {
                return new UiSupport.StatusBadge("Ready to Register",
                        UiSupport.Tone.INFO, ready + " delivered item(s) waiting to be registered.");
            }
            if (s.totalReceivedQuantity() == 0) {
                return new UiSupport.StatusBadge("Awaiting Delivery",
                        UiSupport.Tone.NEUTRAL, "No items delivered yet.");
            }
            if (s.totalExpectedQuantity() != null && s.totalRegisteredQuantity() < s.totalExpectedQuantity()) {
                return new UiSupport.StatusBadge("Partial Delivery",
                        UiSupport.Tone.WARNING, "Some ordered items have not arrived yet.");
            }
            return new UiSupport.StatusBadge("Complete", UiSupport.Tone.SUCCESS, "All delivered items are registered.");
        });

        table.getColumns().addAll(List.of(codeCol, typeCol, dateCol, srcCol, progCol, statusCol));
        return table;
    }

    private TableView<AcquisitionLineDto> buildDetailLineTable() {
        TableView<AcquisitionLineDto> table = new TableView<>(detailLineItems);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<AcquisitionLineDto, Integer> numCol = new TableColumn<>("Line");
        numCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().lineNumber()));
        numCol.setMaxWidth(55);

        TableColumn<AcquisitionLineDto, String> typeCol = new TableColumn<>("Asset Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().assetTypeName() + " ("
                        + (c.getValue().inventoryMode() == InventoryMode.INDIVIDUALLY_TRACKED ? "Tagged" : "Bulk") + ")"));

        TableColumn<AcquisitionLineDto, String> orderedCol = new TableColumn<>("Ordered");
        orderedCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().expectedQuantity() != null ? String.valueOf(c.getValue().expectedQuantity()) : "-"));
        orderedCol.setMaxWidth(80);

        TableColumn<AcquisitionLineDto, Integer> deliveredCol = new TableColumn<>("Delivered");
        deliveredCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().cumulativeReceivedQuantity()));
        deliveredCol.setMaxWidth(85);

        TableColumn<AcquisitionLineDto, Integer> registeredCol = new TableColumn<>("Registered");
        registeredCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().cumulativeRegisteredQuantity()));
        registeredCol.setMaxWidth(90);

        TableColumn<AcquisitionLineDto, Integer> readyCol = new TableColumn<>("Ready to Register");
        readyCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().remainingRegistrableQuantity()));
        readyCol.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(Integer item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().removeAll("ready-highlight", "muted-zero");
                if (empty || item == null) {
                    setText(null);
                    setTooltip(null);
                } else {
                    setText(String.valueOf(item));
                    if (item > 0) {
                        getStyleClass().add("ready-highlight");
                        setTooltip(new Tooltip("Delivered items waiting to be registered. Click 'Register Assets...' below."));
                    } else {
                        getStyleClass().add("muted-zero");
                        setTooltip(null);
                    }
                }
            }
        });

        TableColumn<AcquisitionLineDto, String> costCol = new TableColumn<>("Unit Cost");
        costCol.setCellValueFactory(c -> {
            AcquisitionLineDto l = c.getValue();
            String eff = UiSupport.formatMoney(l.effectiveUnitCost(), l.effectiveCurrency());
            if (l.effectiveUnitCost().compareTo(l.originalUnitCost()) != 0
                    || !Objects.equals(l.effectiveCurrency(), l.originalCurrency())) {
                return new SimpleStringProperty(eff + " (was "
                        + UiSupport.formatMoney(l.originalUnitCost(), l.originalCurrency()) + ")");
            }
            return new SimpleStringProperty(eff);
        });

        TableColumn<AcquisitionLineDto, UiSupport.StatusBadge> statusCol = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(statusCol, l -> {
            if (l.overExpected() && l.expectedQuantity() != null) {
                int extra = l.cumulativeReceivedQuantity() - l.expectedQuantity();
                return new UiSupport.StatusBadge("+" + extra + " Over Ordered",
                        UiSupport.Tone.WARNING,
                        "Delivered exceeds the originally ordered quantity. Verify the GRN or submit a quantity correction.");
            }
            if (l.remainingRegistrableQuantity() > 0) {
                return new UiSupport.StatusBadge("Ready",
                        UiSupport.Tone.INFO, l.remainingRegistrableQuantity() + " item(s) ready to register.");
            }
            if (l.cumulativeReceivedQuantity() == 0) {
                return new UiSupport.StatusBadge("Awaiting Delivery", UiSupport.Tone.NEUTRAL);
            }
            if (l.expectedQuantity() != null && l.cumulativeRegisteredQuantity() < l.expectedQuantity()) {
                return new UiSupport.StatusBadge("Partial", UiSupport.Tone.WARNING, "More items still expected.");
            }
            return new UiSupport.StatusBadge("Complete", UiSupport.Tone.SUCCESS);
        });

        table.getColumns().addAll(List.of(numCol, typeCol, orderedCol, deliveredCol, registeredCol, readyCol, costCol, statusCol));
        return table;
    }

    private TableView<CreateAcquisitionLineRequest> buildStagedLineTable() {
        TableView<CreateAcquisitionLineRequest> table = new TableView<>(stagedLines);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<CreateAcquisitionLineRequest, String> typeCol = new TableColumn<>("Asset Type");
        typeCol.setCellValueFactory(c -> {
            long id = c.getValue().assetTypeId();
            String name = assetTypeNameCache.get(id);
            if (name == null && refStore != null) {
                name = refStore.assetTypeLabel(id);
            }
            return new SimpleStringProperty(name != null ? name : "Type #" + id);
        });

        TableColumn<CreateAcquisitionLineRequest, String> costCol = new TableColumn<>("Unit Cost");
        costCol.setCellValueFactory(c -> new SimpleStringProperty(
                UiSupport.formatMoney(c.getValue().unitCost(), c.getValue().currency())));

        TableColumn<CreateAcquisitionLineRequest, String> expCol = new TableColumn<>("Ordered");
        expCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().expectedQuantity() != null ? String.valueOf(c.getValue().expectedQuantity()) : "-"));

        TableColumn<CreateAcquisitionLineRequest, Integer> initCol = new TableColumn<>("Received Now");
        initCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().initialReceivedQuantity()));

        table.getColumns().addAll(List.of(typeCol, costCol, expCol, initCol));
        return table;
    }

    private TableView<CorrectionNoteDto> buildCorrectionTable() {
        TableView<CorrectionNoteDto> table = new TableView<>(correctionItems);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<CorrectionNoteDto, String> codeCol = new TableColumn<>("Note");
        codeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().noteCode()));

        TableColumn<CorrectionNoteDto, String> acqCol = new TableColumn<>("Acquisition");
        acqCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().acquisitionCode()));

        TableColumn<CorrectionNoteDto, String> typeCol = new TableColumn<>("Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(UiSupport.humanize(c.getValue().correctionType())));

        TableColumn<CorrectionNoteDto, UiSupport.StatusBadge> statusCol = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(statusCol, n -> new UiSupport.StatusBadge(
                UiSupport.humanize(n.correctionStatus()),
                UiSupport.toneForStatusName(n.correctionStatus().name())));

        TableColumn<CorrectionNoteDto, String> deltaCol = new TableColumn<>("Before -> After");
        deltaCol.setCellValueFactory(c -> new SimpleStringProperty(switch (c.getValue().correctionType()) {
            case COST_CORRECTION -> UiSupport.formatMoney(c.getValue().beforeUnitCost(), c.getValue().beforeCurrency())
                    + " -> " + UiSupport.formatMoney(c.getValue().afterUnitCost(), c.getValue().afterCurrency());
            case RECEIVED_QUANTITY_CORRECTION -> c.getValue().beforeReceivedQuantity()
                    + " -> " + c.getValue().afterReceivedQuantity();
            case DATE_CORRECTION -> c.getValue().beforeAcquisitionDate()
                    + " -> " + c.getValue().afterAcquisitionDate();
        }));

        TableColumn<CorrectionNoteDto, String> reasonCol = new TableColumn<>("Reason");
        reasonCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().reason()));

        table.getColumns().addAll(List.of(codeCol, acqCol, typeCol, statusCol, deltaCol, reasonCol));
        return table;
    }

    private static void configureAssetTypeCombo(ComboBox<AssetTypeOption> box) {
        box.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(AssetTypeOption item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.label());
            }
        });
        box.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(AssetTypeOption item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? "Select asset type..." : item.label());
            }
        });
    }

    private static Integer parseOptionalInt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Integer.parseInt(raw.trim());
    }

    private static String emptyToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    private static Throwable unwrap(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && (cur instanceof java.util.concurrent.CompletionException
                || cur instanceof java.util.concurrent.ExecutionException)) {
            cur = cur.getCause();
        }
        return cur;
    }

    private static String formatError(Throwable t) {
        if (t instanceof ApiClientException apiEx) {
            String code = apiEx.getApiError() != null ? apiEx.getApiError().code() : String.valueOf(apiEx.getStatusCode());
            String req = apiEx.getRequestId() != null ? " [req:" + apiEx.getRequestId() + "]" : "";
            return "Error (" + code + "): " + apiEx.getMessage() + req;
        }
        return "Error: " + t.getMessage();
    }

    private static void runOnFx(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            Platform.runLater(action);
        }
    }

    public record AssetTypeOption(long assetTypeId, String label) {
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof AssetTypeOption that)) return false;
            return assetTypeId == that.assetTypeId;
        }

        @Override
        public int hashCode() {
            return Objects.hash(assetTypeId);
        }
    }
}
