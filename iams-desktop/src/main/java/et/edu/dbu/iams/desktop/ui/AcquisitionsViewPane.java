package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AcquisitionDeliveryDto;
import et.edu.dbu.iams.contracts.AcquisitionDetailDto;
import et.edu.dbu.iams.contracts.AcquisitionLineDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryDto;
import et.edu.dbu.iams.contracts.AcquisitionSummaryListResponse;
import et.edu.dbu.iams.contracts.AcquisitionType;
import et.edu.dbu.iams.contracts.ApproveCorrectionRequest;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.CorrectionNoteDto;
import et.edu.dbu.iams.contracts.CorrectionNoteListResponse;
import et.edu.dbu.iams.contracts.CorrectionStatus;
import et.edu.dbu.iams.contracts.CorrectionType;
import et.edu.dbu.iams.contracts.CreateAcquisitionLineRequest;
import et.edu.dbu.iams.contracts.CreateAcquisitionRequest;
import et.edu.dbu.iams.contracts.CreateDateCorrectionRequest;
import et.edu.dbu.iams.contracts.CreateLineCorrectionRequest;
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
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Acquisitions & Corrections view supporting multi-line acquisition creation (including Opening Inventory),
 * immutable partial delivery recording, original vs. effective inspection, Asset Manager quantity/date
 * corrections, cost correction submission, and Institutional Administrator cost approval queue.
 */
public final class AcquisitionsViewPane {

    private static final String ALL_OPTION = "ALL";

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private boolean canManage;
    private boolean canApproveCostCorrections;
    private AcquisitionDetailDto selectedDetail;

    private final ScrollPane rootScroll;

    // Summary list & filters
    private final TextField searchField;
    private final ComboBox<String> typeFilterBox;
    private final CheckBox pendingRegFilterCheck;
    private final ObservableList<AcquisitionSummaryDto> acquisitionItems = FXCollections.observableArrayList();
    private final TableView<AcquisitionSummaryDto> acquisitionTable;

    // Detail view
    private final Label detailHeaderLabel;
    private final TextField editHeaderNotesField;
    private final Button saveHeaderNotesButton;
    private final ObservableList<AcquisitionLineDto> detailLineItems = FXCollections.observableArrayList();
    private final TableView<AcquisitionLineDto> detailLineTable;
    private final TextArea deliveriesTextArea;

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
    private final TextField lineProvReqIdField;
    private final TextField lineNotesField;
    private final ObservableList<CreateAcquisitionLineRequest> stagedLines = FXCollections.observableArrayList();
    private final TableView<CreateAcquisitionLineRequest> stagedLineTable;
    private final Button addLineButton;
    private final Button removeLineButton;
    private final Button createAcquisitionButton;

    // Partial Delivery panel
    private final DatePicker deliveryDatePicker;
    private final TextField deliveryQtyField;
    private final TextField deliveryRefField;
    private final TextField deliveryNotesField;
    private final Button recordDeliveryButton;

    // Corrections panel
    private final DatePicker newAcqDatePicker;
    private final TextField dateCorrReasonField;
    private final Button applyDateCorrButton;

    private final TextField newReceivedQtyField;
    private final TextField qtyCorrReasonField;
    private final Button applyQtyCorrButton;

    private final TextField newUnitCostField;
    private final TextField newCurrencyField;
    private final TextField costCorrReasonField;
    private final Button submitCostCorrButton;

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

        VBox container = new VBox(16);
        container.setPadding(new Insets(20));
        container.getStyleClass().add("content-card");

        Label heading = new Label("Acquisitions, Deliveries & Audited Corrections");
        heading.getStyleClass().add("section-heading");

        Label intro = new Label("Record multi-line acquisitions (including Opening Inventory), append-only partial deliveries, "
                + "audited quantity/date corrections, and Admin-approved cost corrections.");
        intro.setWrapText(true);
        intro.getStyleClass().add("muted-text");

        // --- Filter Bar & Summary Table ---
        searchField = new TextField();
        searchField.setPromptText("Search acquisition code, source, or notes");
        HBox.setHgrow(searchField, Priority.ALWAYS);

        List<String> typeOpts = new ArrayList<>();
        typeOpts.add(ALL_OPTION);
        for (AcquisitionType t : AcquisitionType.values()) {
            typeOpts.add(t.name());
        }
        typeFilterBox = new ComboBox<>(FXCollections.observableArrayList(typeOpts));
        typeFilterBox.setValue(ALL_OPTION);

        pendingRegFilterCheck = new CheckBox("Pending Registration Only");
        Button refreshButton = new Button("Refresh Acquisitions");
        refreshButton.getStyleClass().add("action-button");
        refreshButton.setOnAction(e -> refreshAllAsync());
        DesktopErrorSupport.bindEnter(this::refreshAllAsync, searchField);

        acquisitionTable = buildSummaryTable();
        acquisitionTable.setPrefHeight(180);
        acquisitionTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, sel) -> {
            if (sel != null) {
                loadAcquisitionDetailAsync(sel.acquisitionId());
            }
        });

        // --- Detail Panel ---
        VBox detailPanel = new VBox(8);
        detailPanel.setPadding(new Insets(12));
        detailPanel.getStyleClass().add("form-panel");

        detailHeaderLabel = new Label("Select an acquisition above to inspect Original vs. Effective values and deliveries.");
        detailHeaderLabel.setWrapText(true);

        editHeaderNotesField = new TextField();
        editHeaderNotesField.setPromptText("Mutable header notes (PATCH)");
        HBox.setHgrow(editHeaderNotesField, Priority.ALWAYS);

        saveHeaderNotesButton = new Button("Save Header Notes");
        saveHeaderNotesButton.getStyleClass().add("secondary-button");
        saveHeaderNotesButton.setOnAction(e -> saveHeaderNotesFromForm());

        detailLineTable = buildDetailLineTable();
        detailLineTable.setPrefHeight(140);
        detailLineTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, sel) ->
                updateDeliveriesDisplay(sel));

        deliveriesTextArea = new TextArea();
        deliveriesTextArea.setEditable(false);
        deliveriesTextArea.setPrefRowCount(3);
        deliveriesTextArea.setPromptText("Delivery receipts for selected line appear here.");

        detailPanel.getChildren().addAll(
                detailHeaderLabel,
                new HBox(10, editHeaderNotesField, saveHeaderNotesButton),
                detailLineTable,
                deliveriesTextArea
        );

        // --- Partial Delivery & Correction Actions ---
        VBox deliveryPanel = new VBox(8);
        deliveryPanel.setPadding(new Insets(12));
        deliveryPanel.getStyleClass().add("form-panel");

        Label delivHeading = new Label("Record Partial Delivery (Selected Line)");
        delivHeading.getStyleClass().add("form-heading");

        deliveryDatePicker = new DatePicker(LocalDate.now());
        deliveryQtyField = new TextField();
        deliveryQtyField.setPromptText("Qty received (>=1)");
        deliveryQtyField.setPrefWidth(130);
        deliveryRefField = new TextField();
        deliveryRefField.setPromptText("GRN / Reference (optional)");
        deliveryNotesField = new TextField();
        deliveryNotesField.setPromptText("Delivery notes (optional)");
        HBox.setHgrow(deliveryNotesField, Priority.ALWAYS);

        recordDeliveryButton = new Button("Record Delivery");
        recordDeliveryButton.getStyleClass().add("action-button");
        recordDeliveryButton.setOnAction(e -> recordDeliveryFromForm());

        deliveryPanel.getChildren().addAll(
                delivHeading,
                new HBox(10, deliveryDatePicker, deliveryQtyField, deliveryRefField, deliveryNotesField, recordDeliveryButton)
        );

        // --- Corrections Submission Panel ---
        VBox corrSubmitPanel = new VBox(8);
        corrSubmitPanel.setPadding(new Insets(12));
        corrSubmitPanel.getStyleClass().add("form-panel");

        Label corrHeading = new Label("Audited Corrections");
        corrHeading.getStyleClass().add("form-heading");

        newAcqDatePicker = new DatePicker(LocalDate.now());
        dateCorrReasonField = new TextField();
        dateCorrReasonField.setPromptText("Date correction reason (mandatory)");
        HBox.setHgrow(dateCorrReasonField, Priority.ALWAYS);
        applyDateCorrButton = new Button("Apply Date Correction (Header)");
        applyDateCorrButton.getStyleClass().add("secondary-button");
        applyDateCorrButton.setOnAction(e -> applyDateCorrectionFromForm());

        newReceivedQtyField = new TextField();
        newReceivedQtyField.setPromptText("New cumulative received");
        newReceivedQtyField.setPrefWidth(160);
        qtyCorrReasonField = new TextField();
        qtyCorrReasonField.setPromptText("Quantity correction reason (mandatory)");
        HBox.setHgrow(qtyCorrReasonField, Priority.ALWAYS);
        applyQtyCorrButton = new Button("Apply Qty Correction (Line)");
        applyQtyCorrButton.getStyleClass().add("secondary-button");
        applyQtyCorrButton.setOnAction(e -> applyQtyCorrectionFromForm());

        newUnitCostField = new TextField();
        newUnitCostField.setPromptText("Proposed unit cost");
        newUnitCostField.setPrefWidth(130);
        newCurrencyField = new TextField();
        newCurrencyField.setPromptText("Currency (e.g. ETB)");
        newCurrencyField.setPrefWidth(110);
        costCorrReasonField = new TextField();
        costCorrReasonField.setPromptText("Cost correction reason (mandatory)");
        HBox.setHgrow(costCorrReasonField, Priority.ALWAYS);
        submitCostCorrButton = new Button("Submit Cost Correction (Needs Admin)");
        submitCostCorrButton.getStyleClass().add("action-button");
        submitCostCorrButton.setOnAction(e -> submitCostCorrectionFromForm());

        corrSubmitPanel.getChildren().addAll(
                corrHeading,
                new HBox(10, newAcqDatePicker, dateCorrReasonField, applyDateCorrButton),
                new HBox(10, newReceivedQtyField, qtyCorrReasonField, applyQtyCorrButton),
                new HBox(10, newUnitCostField, newCurrencyField, costCorrReasonField, submitCostCorrButton)
        );

        // --- Multi-Line Acquisition Composer ---
        VBox composerPanel = new VBox(8);
        composerPanel.setPadding(new Insets(12));
        composerPanel.getStyleClass().add("form-panel");

        Label composerHeading = new Label("Create Multi-Line Acquisition / Opening Inventory");
        composerHeading.getStyleClass().add("form-heading");

        codeField = new TextField();
        codeField.setPromptText("Code (blank = auto ACQ-YYYY-NNNN)");
        codeField.setPrefWidth(220);

        acquisitionTypeBox = new ComboBox<>(FXCollections.observableArrayList(AcquisitionType.values()));
        acquisitionTypeBox.setValue(AcquisitionType.PURCHASE);

        acquisitionDatePicker = new DatePicker(LocalDate.now());

        sourceDetailsField = new TextField();
        sourceDetailsField.setPromptText("Source details / supplier / donor / count reference (required)");
        HBox.setHgrow(sourceDetailsField, Priority.ALWAYS);

        headerNotesField = new TextField();
        headerNotesField.setPromptText("Header notes (optional)");
        HBox.setHgrow(headerNotesField, Priority.ALWAYS);

        lineAssetTypeBox = new ComboBox<>();
        lineAssetTypeBox.setPrefWidth(220);
        configureAssetTypeCombo(lineAssetTypeBox);

        lineUnitCostField = new TextField();
        lineUnitCostField.setPromptText("Unit cost");
        lineUnitCostField.setPrefWidth(100);

        lineCurrencyField = new TextField("ETB");
        lineCurrencyField.setPromptText("Currency");
        lineCurrencyField.setPrefWidth(80);

        lineExpectedQtyField = new TextField();
        lineExpectedQtyField.setPromptText("Expected qty");
        lineExpectedQtyField.setPrefWidth(95);

        lineInitialReceivedField = new TextField();
        lineInitialReceivedField.setPromptText("Init received");
        lineInitialReceivedField.setPrefWidth(95);

        lineInitialDeliveryDatePicker = new DatePicker(LocalDate.now());
        lineDeliveryRefField = new TextField();
        lineDeliveryRefField.setPromptText("Init GRN ref");
        lineDeliveryRefField.setPrefWidth(110);

        lineProvReqIdField = new TextField();
        lineProvReqIdField.setPromptText("Provision line ID (opt)");
        lineProvReqIdField.setPrefWidth(130);

        lineNotesField = new TextField();
        lineNotesField.setPromptText("Line notes (opt)");
        HBox.setHgrow(lineNotesField, Priority.ALWAYS);

        addLineButton = new Button("Add Line");
        addLineButton.getStyleClass().add("secondary-button");
        addLineButton.setOnAction(e -> addStagedLineFromForm());

        removeLineButton = new Button("Remove Selected Line");
        removeLineButton.getStyleClass().add("secondary-button");
        removeLineButton.setOnAction(e -> removeSelectedStagedLine());

        createAcquisitionButton = new Button("Submit Acquisition");
        createAcquisitionButton.getStyleClass().add("action-button");
        createAcquisitionButton.setOnAction(e -> createAcquisitionFromForm());

        stagedLineTable = buildStagedLineTable();
        stagedLineTable.setPrefHeight(110);

        composerPanel.getChildren().addAll(
                composerHeading,
                new HBox(10, codeField, acquisitionTypeBox, acquisitionDatePicker, sourceDetailsField),
                headerNotesField,
                new HBox(10, lineAssetTypeBox, lineUnitCostField, lineCurrencyField,
                        lineExpectedQtyField, lineInitialReceivedField, lineInitialDeliveryDatePicker),
                new HBox(10, lineDeliveryRefField, lineProvReqIdField, lineNotesField, addLineButton, removeLineButton),
                stagedLineTable,
                createAcquisitionButton
        );

        // --- Corrections Queue & Admin Cost Approval ---
        VBox queuePanel = new VBox(8);
        queuePanel.setPadding(new Insets(12));
        queuePanel.getStyleClass().add("form-panel");

        Label queueHeading = new Label("Correction Notes & Admin Cost-Approval Queue");
        queueHeading.getStyleClass().add("form-heading");

        List<String> corrStatuses = new ArrayList<>();
        corrStatuses.add(ALL_OPTION);
        for (CorrectionStatus s : CorrectionStatus.values()) {
            corrStatuses.add(s.name());
        }
        corrStatusFilterBox = new ComboBox<>(FXCollections.observableArrayList(corrStatuses));
        corrStatusFilterBox.setValue(CorrectionStatus.PENDING_APPROVAL.name());

        Button refreshCorrButton = new Button("Refresh Corrections");
        refreshCorrButton.getStyleClass().add("secondary-button");
        refreshCorrButton.setOnAction(e -> refreshCorrectionsAsync());

        correctionTable = buildCorrectionTable();
        correctionTable.setPrefHeight(160);

        reviewNotesField = new TextField();
        reviewNotesField.setPromptText("Approval comment or mandatory rejection/cancellation reason");
        HBox.setHgrow(reviewNotesField, Priority.ALWAYS);

        approveCorrectionButton = new Button("Approve Cost Correction");
        approveCorrectionButton.getStyleClass().add("action-button");
        approveCorrectionButton.setOnAction(e -> approveSelectedCorrection());

        rejectCorrectionButton = new Button("Reject Cost Correction");
        rejectCorrectionButton.getStyleClass().add("secondary-button");
        rejectCorrectionButton.setOnAction(e -> rejectSelectedCorrection());

        cancelCorrectionButton = new Button("Cancel Pending");
        cancelCorrectionButton.getStyleClass().add("secondary-button");
        cancelCorrectionButton.setOnAction(e -> cancelSelectedCorrection());

        queuePanel.getChildren().addAll(
                queueHeading,
                new HBox(10, corrStatusFilterBox, refreshCorrButton),
                correctionTable,
                new HBox(10, reviewNotesField, approveCorrectionButton, rejectCorrectionButton, cancelCorrectionButton)
        );

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);
        feedbackLabel.getStyleClass().add("muted-text");

        container.getChildren().addAll(
                heading,
                intro,
                new HBox(10, searchField, typeFilterBox, pendingRegFilterCheck, refreshButton),
                acquisitionTable,
                detailPanel,
                deliveryPanel,
                corrSubmitPanel,
                composerPanel,
                queuePanel,
                feedbackLabel
        );

        rootScroll = new ScrollPane(container);
        rootScroll.setFitToWidth(true);
        setManageEnabled(false);
        setApproveCostCorrectionsEnabled(false);
    }

    public Node getView() {
        return rootScroll;
    }

    public void setHttpClient(IamsHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public void setManageEnabled(boolean canManage) {
        this.canManage = canManage;
        saveHeaderNotesButton.setDisable(!canManage);
        recordDeliveryButton.setDisable(!canManage);
        applyDateCorrButton.setDisable(!canManage);
        applyQtyCorrButton.setDisable(!canManage);
        submitCostCorrButton.setDisable(!canManage);
        addLineButton.setDisable(!canManage);
        removeLineButton.setDisable(!canManage);
        createAcquisitionButton.setDisable(!canManage);
        cancelCorrectionButton.setDisable(!canManage);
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
                        List<AssetTypeOption> opts = resp.assetTypes().stream()
                                .map(t -> new AssetTypeOption(t.assetTypeId(),
                                        t.name() + " [" + t.categoryName() + " • " + t.inventoryMode() + "]"))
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
        runOnFx(() -> beginLoading.accept("Loading acquisition #" + acquisitionId + "..."));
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
                            feedbackLabel.setText("Recorded delivery on line #" + updatedLine.lineNumber()
                                    + (updatedLine.overExpected() ? " [OVER-EXPECTED]" : "") + ".");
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
                                    + " status: " + note.correctionStatus() + ".");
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
            detailHeaderLabel.setText("No acquisition selected.");
            detailLineItems.clear();
            deliveriesTextArea.clear();
            return;
        }
        detailHeaderLabel.setText(
                detail.acquisitionCode() + " [" + detail.acquisitionType() + "] | "
                        + "Original Date: " + detail.originalAcquisitionDate()
                        + " | Effective Date: " + detail.effectiveAcquisitionDate()
                        + " | Source: " + detail.sourceDetails()
        );
        editHeaderNotesField.setText(detail.notes() != null ? detail.notes() : "");
        detailLineItems.setAll(detail.lines());
        if (!detail.lines().isEmpty()) {
            detailLineTable.getSelectionModel().select(0);
            updateDeliveriesDisplay(detail.lines().get(0));
        } else {
            deliveriesTextArea.clear();
        }
    }

    private void updateDeliveriesDisplay(AcquisitionLineDto line) {
        if (line == null) {
            deliveriesTextArea.clear();
            return;
        }
        if (line.deliveries().isEmpty()) {
            deliveriesTextArea.setText("No deliveries recorded yet for line #" + line.lineNumber() + ".");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (AcquisitionDeliveryDto d : line.deliveries()) {
            sb.append("#").append(d.deliverySequence())
                    .append(" | ").append(d.deliveryDate())
                    .append(" | Qty: ").append(d.quantityReceived());
            if (d.deliveryReference() != null) {
                sb.append(" | Ref: ").append(d.deliveryReference());
            }
            if (d.notes() != null) {
                sb.append(" | ").append(d.notes());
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
        runOnFx(() -> beginLoading.accept("Updating header notes..."));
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
                        endLoading.accept("Header notes updated.");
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
            Long provId = parseOptionalLong(lineProvReqIdField.getText());
            stagedLines.add(new CreateAcquisitionLineRequest(
                    typeOpt.assetTypeId(),
                    cost,
                    lineCurrencyField.getText().trim(),
                    expected,
                    initRecv,
                    initRecv != null && initRecv > 0 ? lineInitialDeliveryDatePicker.getValue() : null,
                    emptyToNull(lineDeliveryRefField.getText()),
                    null,
                    provId,
                    emptyToNull(lineNotesField.getText())
            ));
            lineUnitCostField.clear();
            lineExpectedQtyField.clear();
            lineInitialReceivedField.clear();
            lineDeliveryRefField.clear();
            lineProvReqIdField.clear();
            lineNotesField.clear();
        } catch (NumberFormatException ex) {
            feedbackLabel.setText("Invalid numeric input in acquisition line fields.");
        }
    }

    private void removeSelectedStagedLine() {
        CreateAcquisitionLineRequest sel = stagedLineTable.getSelectionModel().getSelectedItem();
        if (sel != null) {
            stagedLines.remove(sel);
        }
    }

    private void createAcquisitionFromForm() {
        createAcquisitionAsync(new CreateAcquisitionRequest(
                emptyToNull(codeField.getText()),
                acquisitionTypeBox.getValue(),
                acquisitionDatePicker.getValue(),
                sourceDetailsField.getText(),
                emptyToNull(headerNotesField.getText()),
                List.copyOf(stagedLines)
        ));
    }

    private void recordDeliveryFromForm() {
        AcquisitionLineDto line = detailLineTable.getSelectionModel().getSelectedItem();
        if (selectedDetail == null || line == null) {
            feedbackLabel.setText("Select an acquisition and line before recording delivery.");
            return;
        }
        try {
            int qty = Integer.parseInt(deliveryQtyField.getText().trim());
            recordDeliveryAsync(selectedDetail.acquisitionId(), line.acquisitionLineId(),
                    new RecordDeliveryRequest(
                            deliveryDatePicker.getValue(),
                            qty,
                            emptyToNull(deliveryRefField.getText()),
                            emptyToNull(deliveryNotesField.getText())
                    ));
        } catch (NumberFormatException ex) {
            feedbackLabel.setText("Delivery quantity must be a valid integer.");
        }
    }

    private void applyDateCorrectionFromForm() {
        if (selectedDetail == null) {
            feedbackLabel.setText("Select an acquisition first.");
            return;
        }
        applyDateCorrectionAsync(selectedDetail.acquisitionId(), newAcqDatePicker.getValue(), dateCorrReasonField.getText());
    }

    private void applyQtyCorrectionFromForm() {
        AcquisitionLineDto line = detailLineTable.getSelectionModel().getSelectedItem();
        if (selectedDetail == null || line == null) {
            feedbackLabel.setText("Select an acquisition line first.");
            return;
        }
        try {
            int newQty = Integer.parseInt(newReceivedQtyField.getText().trim());
            submitLineCorrectionAsync(selectedDetail.acquisitionId(), line.acquisitionLineId(),
                    new CreateLineCorrectionRequest(
                            CorrectionType.RECEIVED_QUANTITY_CORRECTION, null, null, newQty,
                            qtyCorrReasonField.getText()
                    ));
        } catch (NumberFormatException ex) {
            feedbackLabel.setText("New cumulative received quantity must be a valid integer.");
        }
    }

    private void submitCostCorrectionFromForm() {
        AcquisitionLineDto line = detailLineTable.getSelectionModel().getSelectedItem();
        if (selectedDetail == null || line == null) {
            feedbackLabel.setText("Select an acquisition line first.");
            return;
        }
        try {
            BigDecimal newCost = newUnitCostField.getText().isBlank()
                    ? null : new BigDecimal(newUnitCostField.getText().trim());
            submitLineCorrectionAsync(selectedDetail.acquisitionId(), line.acquisitionLineId(),
                    new CreateLineCorrectionRequest(
                            CorrectionType.COST_CORRECTION, newCost, emptyToNull(newCurrencyField.getText()), null,
                            costCorrReasonField.getText()
                    ));
        } catch (NumberFormatException ex) {
            feedbackLabel.setText("Proposed unit cost must be a valid decimal number.");
        }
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
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().acquisitionType().name()));

        TableColumn<AcquisitionSummaryDto, String> dateCol = new TableColumn<>("Effective Date");
        dateCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().effectiveAcquisitionDate().toString()));

        TableColumn<AcquisitionSummaryDto, String> srcCol = new TableColumn<>("Source");
        srcCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().sourceDetails()));

        TableColumn<AcquisitionSummaryDto, String> qtyCol = new TableColumn<>("Reg / Recv");
        qtyCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().totalRegisteredQuantity() + " / " + c.getValue().totalReceivedQuantity()));

        TableColumn<AcquisitionSummaryDto, Integer> pendCol = new TableColumn<>("Pending Cost Corr");
        pendCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().pendingCostCorrectionCount()));

        table.getColumns().addAll(List.of(codeCol, typeCol, dateCol, srcCol, qtyCol, pendCol));
        return table;
    }

    private TableView<AcquisitionLineDto> buildDetailLineTable() {
        TableView<AcquisitionLineDto> table = new TableView<>(detailLineItems);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<AcquisitionLineDto, Integer> numCol = new TableColumn<>("#");
        numCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().lineNumber()));
        numCol.setMaxWidth(45);

        TableColumn<AcquisitionLineDto, String> typeCol = new TableColumn<>("Asset Type");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTypeName()));

        TableColumn<AcquisitionLineDto, String> origCostCol = new TableColumn<>("Original Cost");
        origCostCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().originalUnitCost() + " " + c.getValue().originalCurrency()));

        TableColumn<AcquisitionLineDto, String> effCostCol = new TableColumn<>("Effective Cost");
        effCostCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().effectiveUnitCost() + " " + c.getValue().effectiveCurrency()));

        TableColumn<AcquisitionLineDto, String> countsCol = new TableColumn<>("Reg / Recv (Rem)");
        countsCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().cumulativeRegisteredQuantity() + " / "
                        + c.getValue().cumulativeReceivedQuantity()
                        + " (" + c.getValue().remainingRegistrableQuantity() + ")"
                        + (c.getValue().overExpected() ? " [OVER]" : "")));

        table.getColumns().addAll(List.of(numCol, typeCol, origCostCol, effCostCol, countsCol));
        return table;
    }

    private TableView<CreateAcquisitionLineRequest> buildStagedLineTable() {
        TableView<CreateAcquisitionLineRequest> table = new TableView<>(stagedLines);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<CreateAcquisitionLineRequest, Long> typeCol = new TableColumn<>("AssetType ID");
        typeCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().assetTypeId()));

        TableColumn<CreateAcquisitionLineRequest, String> costCol = new TableColumn<>("Cost");
        costCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().unitCost() + " " + c.getValue().currency()));

        TableColumn<CreateAcquisitionLineRequest, Integer> expCol = new TableColumn<>("Expected");
        expCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().expectedQuantity()));

        TableColumn<CreateAcquisitionLineRequest, Integer> initCol = new TableColumn<>("Init Received");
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
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().correctionType().name()));

        TableColumn<CorrectionNoteDto, String> statusCol = new TableColumn<>("Status");
        statusCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().correctionStatus().name()));

        TableColumn<CorrectionNoteDto, String> deltaCol = new TableColumn<>("Change");
        deltaCol.setCellValueFactory(c -> new SimpleStringProperty(switch (c.getValue().correctionType()) {
            case COST_CORRECTION -> c.getValue().beforeUnitCost() + " " + c.getValue().beforeCurrency()
                    + " -> " + c.getValue().afterUnitCost() + " " + c.getValue().afterCurrency();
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
                setText(empty || item == null ? null : item.label());
            }
        });
    }

    private static Integer parseOptionalInt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Integer.parseInt(raw.trim());
    }

    private static Long parseOptionalLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Long.parseLong(raw.trim());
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
