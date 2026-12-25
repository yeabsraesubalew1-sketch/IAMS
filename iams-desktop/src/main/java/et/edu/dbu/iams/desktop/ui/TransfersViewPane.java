package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AcceptTransferRequest;
import et.edu.dbu.iams.contracts.ApprovalDecision;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.AssetTransferApprovalDto;
import et.edu.dbu.iams.contracts.AssetTransferDetailDto;
import et.edu.dbu.iams.contracts.AssetTransferDto;
import et.edu.dbu.iams.contracts.AssetTransferListResponse;
import et.edu.dbu.iams.contracts.CancelTransferRequest;
import et.edu.dbu.iams.contracts.CloseTransferReturnRequest;
import et.edu.dbu.iams.contracts.ConvertTransferRequest;
import et.edu.dbu.iams.contracts.CreateAssetTransferRequest;
import et.edu.dbu.iams.contracts.DispatchTransferRequest;
import et.edu.dbu.iams.contracts.MovementHistoryDto;
import et.edu.dbu.iams.contracts.ReturnTransferRequest;
import et.edu.dbu.iams.contracts.TransferApprovalParty;
import et.edu.dbu.iams.contracts.TransferDecisionRequest;
import et.edu.dbu.iams.contracts.TransferMode;
import et.edu.dbu.iams.contracts.TransferStatus;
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

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * M05 Interdepartmental Asset Transfers desktop pane:
 * supports creating Permanent and Temporary transfers, scoped queue filtering,
 * server-authoritative {@code isOverdue} display (never computed client-side),
 * 3-party initial & conversion approvals, pre-dispatch cancellation, dispatch/acceptance,
 * two-step temporary return/closure, and {@code expectedVersion} propagation.
 */
public final class TransfersViewPane {

    private static final String ALL_OPTION = "ALL";

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private ReferenceDataStore refStore;
    private boolean createTransferEnabled;
    private boolean approveTransferEnabled;
    private boolean handoverEnabled;
    private boolean mutationInFlight;
    private boolean suppressSelectionEvents;
    private AssetTransferDetailDto selectedTransferDetail;
    private final AtomicLong detailRequestGeneration = new AtomicLong(0L);
    private final AtomicReference<Long> activeSelectionTransferId = new AtomicReference<>();

    private final ScrollPane rootScroll;

    // Filter & List
    private final TextField filterAssetIdField;
    private final ComboBox<String> filterStatusBox;
    private final ComboBox<String> filterModeBox;
    private final CheckBox filterOverdueOnlyCheck;
    private final TextField filterSourceDeptField;
    private final TextField filterDestDeptField;
    private final Button refreshTransfersButton;
    private final ObservableList<AssetTransferDto> transferRows = FXCollections.observableArrayList();
    private final TableView<AssetTransferDto> transferTable;

    // Create Transfer Card
    private final VBox createCard;
    private final TextField createAssetIdField;
    private final ComboBox<TransferMode> createModeBox;
    private final TextField createDestDeptField;
    private final TextField createDestLocField;
    private final TextField createDestCustodianField;
    private final TextField createExpectedReturnField;
    private final TextField createReasonField;
    private final Button createTransferButton;

    // Detail & Approval / Lifecycle Actions
    private final Label detailSummaryLabel;
    private final Label approvalsProgressLabel;
    private final ObservableList<AssetTransferApprovalDto> initialApprovalRows = FXCollections.observableArrayList();
    private final TableView<AssetTransferApprovalDto> initialApprovalsTable;
    private final ObservableList<AssetTransferApprovalDto> conversionApprovalRows = FXCollections.observableArrayList();
    private final TableView<AssetTransferApprovalDto> conversionApprovalsTable;
    private final ObservableList<MovementHistoryDto> movementRows = FXCollections.observableArrayList();
    private final TableView<MovementHistoryDto> movementsTable;

    private final ComboBox<TransferApprovalParty> actionPartyBox;
    private final TextField actionNotesField;
    private final TextField returnLocationIdField;
    private final ComboBox<AssetCondition> returnConditionBox;

    private final Button approveButton;
    private final Button rejectButton;
    private final Button cancelButton;
    private final Button dispatchButton;
    private final Button acceptButton;
    private final Button returnButton;
    private final Button closeReturnButton;
    private final Button requestConversionButton;
    private final Button approveConversionButton;
    private final Button rejectConversionButton;

    private final Label feedbackLabel;
    private final Button conflictRefreshButton;

    public TransfersViewPane(Consumer<String> beginLoading, Consumer<String> endLoading) {
        this.beginLoading = Objects.requireNonNull(beginLoading, "beginLoading must not be null");
        this.endLoading = Objects.requireNonNull(endLoading, "endLoading must not be null");

        VBox container = new VBox(14);
        container.setPadding(new Insets(16));

        Label heading = new Label("Asset Transfers");
        heading.getStyleClass().add("section-heading");

        // --- Queue & Filters ---
        VBox queueCard = new VBox(10);
        queueCard.getStyleClass().add("content-card");
        queueCard.setPadding(new Insets(14));
        Label queueTitle = new Label("Transfer Queue (Permanent & Temporary)");
        queueTitle.getStyleClass().add("form-heading");

        filterAssetIdField = new TextField();
        filterAssetIdField.setPromptText("Asset ID");
        ObservableList<String> statusOpts = FXCollections.observableArrayList(ALL_OPTION);
        for (TransferStatus st : TransferStatus.values()) {
            statusOpts.add(st.name());
        }
        filterStatusBox = new ComboBox<>(statusOpts);
        filterStatusBox.setValue(ALL_OPTION);
        filterModeBox = new ComboBox<>(FXCollections.observableArrayList(
                ALL_OPTION, TransferMode.PERMANENT.name(), TransferMode.TEMPORARY.name()));
        filterModeBox.setValue(ALL_OPTION);
        filterOverdueOnlyCheck = new CheckBox("Overdue Only (Server)");
        filterSourceDeptField = new TextField();
        filterSourceDeptField.setPromptText("Source Dept ID");
        filterDestDeptField = new TextField();
        filterDestDeptField.setPromptText("Dest Dept ID");
        refreshTransfersButton = new Button("Refresh Transfers");
        refreshTransfersButton.getStyleClass().add("action-button");
        refreshTransfersButton.setOnAction(e -> refreshTransfersAsync());
        DesktopErrorSupport.bindEnter(this::refreshTransfersAsync,
                filterAssetIdField, filterSourceDeptField, filterDestDeptField);
        HBox filterRow = new HBox(8, filterAssetIdField, filterStatusBox, filterModeBox, filterOverdueOnlyCheck,
                filterSourceDeptField, filterDestDeptField, refreshTransfersButton);

        transferTable = buildTransferTable();
        transferTable.setItems(transferRows);
        transferTable.setPlaceholder(new Label("No transfers loaded."));
        transferTable.setPrefHeight(175);
        transferTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) -> {
            if (suppressSelectionEvents) {
                return;
            }
            if (selected != null) {
                loadTransferDetailAsync(selected.transferId());
            } else {
                detailRequestGeneration.incrementAndGet();
                activeSelectionTransferId.set(null);
                clearSelectedDetail();
            }
        });
        queueCard.getChildren().addAll(queueTitle, filterRow, transferTable);

        // --- New Transfer Wizard Launcher ---
        createCard = new VBox(8);
        createCard.getStyleClass().add("content-card");
        createCard.setPadding(new Insets(12));
        createAssetIdField = new TextField();
        createModeBox = new ComboBox<>(FXCollections.observableArrayList(TransferMode.PERMANENT, TransferMode.TEMPORARY));
        createModeBox.setValue(TransferMode.PERMANENT);
        createDestDeptField = new TextField();
        createDestLocField = new TextField();
        createDestCustodianField = new TextField();
        createExpectedReturnField = new TextField();
        createReasonField = new TextField();
        createTransferButton = new Button("+ New Asset Transfer...");
        createTransferButton.getStyleClass().add("action-button");
        createTransferButton.setOnAction(e -> openNewTransferDialog());
        createCard.getChildren().add(new HBox(10,
                new Label("Start a permanent or temporary transfer between departments using searchable pickers."),
                createTransferButton));

        // --- Selected Transfer Detail & Actions ---
        VBox detailCard = new VBox(10);
        detailCard.getStyleClass().add("content-card");
        detailCard.setPadding(new Insets(14));
        Label detailTitle = new Label("Selected Transfer Detail, Approvals, Overdue & Lifecycle Actions");
        detailTitle.getStyleClass().add("form-heading");

        detailSummaryLabel = new Label("Select a transfer row to view source state, approvals, conversion status, and actions.");
        detailSummaryLabel.setWrapText(true);
        detailSummaryLabel.getStyleClass().add("muted-text");

        approvalsProgressLabel = new Label("Approval progress: -");
        approvalsProgressLabel.setWrapText(true);

        initialApprovalsTable = buildApprovalsTable();
        initialApprovalsTable.setItems(initialApprovalRows);
        initialApprovalsTable.setPlaceholder(new Label("No initial approvals recorded yet."));
        initialApprovalsTable.setPrefHeight(110);

        conversionApprovalsTable = buildApprovalsTable();
        conversionApprovalsTable.setItems(conversionApprovalRows);
        conversionApprovalsTable.setPlaceholder(new Label("No permanent-conversion approvals recorded."));
        conversionApprovalsTable.setPrefHeight(100);

        movementsTable = buildMovementHistoryTable();
        movementsTable.setItems(movementRows);
        movementsTable.setPlaceholder(new Label("No transfer movement history events yet."));
        movementsTable.setPrefHeight(110);

        VBox actionBox = new VBox(8);
        actionBox.getStyleClass().add("form-panel");
        actionBox.setPadding(new Insets(10));
        Label actionHeading = new Label("Lifecycle Operations (Uses Selected Transfer expectedVersion)");
        actionHeading.getStyleClass().add("status-key");

        actionPartyBox = new ComboBox<>(FXCollections.observableArrayList(TransferApprovalParty.values()));
        actionPartyBox.setValue(TransferApprovalParty.SENDING_DEPARTMENT);
        actionNotesField = new TextField();
        actionNotesField.setPromptText("Notes / Reason (optional for approve/dispatch/accept, required for reject/cancel/return/convert)");
        returnLocationIdField = new TextField();
        returnLocationIdField.setPromptText("Return Location ID (Return step)");
        returnConditionBox = new ComboBox<>(FXCollections.observableArrayList(AssetCondition.values()));
        returnConditionBox.setValue(AssetCondition.GOOD);
        HBox actionInputsRow = new HBox(8, actionPartyBox, actionNotesField, returnLocationIdField, returnConditionBox);
        HBox.setHgrow(actionNotesField, Priority.ALWAYS);

        approveButton = createActionButton("Approve Party", e -> submitApproveSelected());
        rejectButton = createActionButton("Reject Party", e -> submitRejectSelected());
        cancelButton = createActionButton("Cancel (Pre-Dispatch)", e -> submitCancelSelected());
        dispatchButton = createActionButton("Dispatch", e -> submitDispatchSelected());
        acceptButton = createActionButton("Accept", e -> submitAcceptSelected());
        returnButton = createActionButton("Return Asset", e -> submitReturnSelected());
        closeReturnButton = createActionButton("Close Return", e -> submitCloseReturnSelected());
        requestConversionButton = createActionButton("Request Permanent Conv", e -> submitRequestConversionSelected());
        approveConversionButton = createActionButton("Approve Conversion", e -> submitConversionDecisionSelected(ApprovalDecision.APPROVE));
        rejectConversionButton = createActionButton("Reject Conversion", e -> submitConversionDecisionSelected(ApprovalDecision.REJECT));

        HBox rowDecisions = new HBox(8, approveButton, rejectButton, cancelButton, dispatchButton, acceptButton);
        HBox rowTempConv = new HBox(8, returnButton, closeReturnButton, requestConversionButton,
                approveConversionButton, rejectConversionButton);

        actionBox.getChildren().addAll(actionHeading, actionInputsRow, rowDecisions, rowTempConv);

        detailCard.getChildren().addAll(
                detailTitle,
                detailSummaryLabel,
                approvalsProgressLabel,
                new Label("Initial Transfer Approvals:"),
                initialApprovalsTable,
                new Label("Permanent Conversion Approvals:"),
                conversionApprovalsTable,
                new Label("Transfer Movement History:"),
                movementsTable,
                actionBox
        );

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);
        conflictRefreshButton = new Button("Refresh Latest Data");
        conflictRefreshButton.getStyleClass().add("secondary-button");
        conflictRefreshButton.setVisible(false);
        conflictRefreshButton.setManaged(false);
        conflictRefreshButton.setOnAction(e -> refreshAllAsync());

        HBox feedbackBar = new HBox(10, feedbackLabel, conflictRefreshButton);
        HBox.setHgrow(feedbackLabel, Priority.ALWAYS);

        container.getChildren().addAll(heading, queueCard, createCard, detailCard, feedbackBar);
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
        transferRows.clear();
        clearSelectedDetail();
        DesktopErrorSupport.clearFeedback(feedbackLabel);
        conflictRefreshButton.setVisible(false);
        conflictRefreshButton.setManaged(false);
    }

    private void openNewTransferDialog() {
        if (httpClient == null || mutationInFlight) return;
        ReferenceDataStore store = refStore != null ? refStore : new ReferenceDataStore();
        store.setHttpClient(httpClient);
        store.refreshAllAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(() -> {
            ComboBox<UiSupport.EntityOption<et.edu.dbu.iams.contracts.IndividualAssetDto>> assetPicker =
                    UiSupport.createEntityPicker("Select asset to transfer...", 340);
            List<et.edu.dbu.iams.contracts.IndividualAssetDto> transferable = store.getAssets().stream()
                    .filter(a -> a.responsibleDepartmentId() != null)
                    .filter(a -> a.operationalState() == et.edu.dbu.iams.contracts.OperationalState.IN_SERVICE)
                    .filter(a -> !a.reviewerHoldActive())
                    .filter(a -> a.allocationState() == et.edu.dbu.iams.contracts.AllocationState.ALLOCATED)
                    .toList();
            UiSupport.populatePicker(assetPicker, transferable,
                    et.edu.dbu.iams.contracts.IndividualAssetDto::assetId,
                    ReferenceDataStore::formatAssetOption, false);
            if (!assetPicker.getItems().isEmpty()) assetPicker.getSelectionModel().selectFirst();

            ComboBox<TransferMode> modeBox = new ComboBox<>(
                    FXCollections.observableArrayList(TransferMode.PERMANENT, TransferMode.TEMPORARY));
            modeBox.setValue(TransferMode.PERMANENT);
            javafx.scene.control.DatePicker returnDate = new javafx.scene.control.DatePicker(LocalDate.now().plusDays(14));
            returnDate.disableProperty().bind(modeBox.valueProperty().isNotEqualTo(TransferMode.TEMPORARY));

            ComboBox<UiSupport.EntityOption<et.edu.dbu.iams.contracts.DepartmentDto>> deptPicker =
                    UiSupport.createEntityPicker("Destination department...", 320);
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
                    UiSupport.createEntityPicker("Destination custodian (optional)...", 320);
            Runnable syncCust = () -> UiSupport.populatePickerWithNone(custPicker, "None (department pool)",
                    store.activeCustodiansForDepartment(UiSupport.selectedIdOrNull(deptPicker)),
                    et.edu.dbu.iams.contracts.UserSummaryDto::userId,
                    ReferenceDataStore::formatUserOption, false);
            deptPicker.setOnAction(e -> syncCust.run());
            syncCust.run();

            TextField reasonField = new TextField();
            reasonField.setPromptText("Reason for transfer *");

            javafx.scene.layout.GridPane grid = UiSupport.createFormGrid();
            UiSupport.addFormRow(grid, 0, "Asset *", assetPicker,
                    transferable.isEmpty()
                            ? "No transferable department-assigned assets (must be In Service, Allocated, and not on hold)."
                            : "Only In Service, Allocated department assets without active holds or transfers.");
            UiSupport.addFormRow(grid, 1, "Transfer Type *", modeBox, null);
            UiSupport.addFormRow(grid, 2, "Expected Return", returnDate, "Only used for Temporary transfers.");
            UiSupport.addFormRow(grid, 3, "Receiving Dept *", deptPicker, null);
            UiSupport.addFormRow(grid, 4, "Destination Location *", locPicker, null);
            UiSupport.addFormRow(grid, 5, "Receiving Custodian", custPicker, "Filtered to active Asset Custodians in the receiving department.");
            UiSupport.addFormRow(grid, 6, "Reason *", reasonField, null);

            javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dlg = UiSupport.createTaskDialog(
                    rootScroll, "New Asset Transfer",
                    "Request a permanent or temporary transfer between departments.",
                    grid, "Create Transfer", false);
            java.util.Optional<javafx.scene.control.ButtonType> res = dlg.showAndWait();
            if (res.isEmpty() || res.get().getButtonData() != javafx.scene.control.ButtonBar.ButtonData.OK_DONE) return;

            Long assetId = UiSupport.selectedIdOrNull(assetPicker);
            Long deptId = UiSupport.selectedIdOrNull(deptPicker);
            Long locId = UiSupport.selectedIdOrNull(locPicker);
            String reason = DesktopErrorSupport.optionalText(reasonField.getText());
            if (assetId == null || deptId == null || locId == null || reason == null) {
                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton,
                        new IllegalArgumentException("Select asset, destination department, location, and enter a reason."));
                return;
            }
            TransferMode mode = modeBox.getValue();
            LocalDate ret = mode == TransferMode.TEMPORARY ? returnDate.getValue() : null;
            submitCreateTransfer(new CreateAssetTransferRequest(
                    assetId, mode, deptId, locId, UiSupport.selectedIdOrNull(custPicker), ret, reason));
        }));
    }

    public void setCapabilities(boolean createEnabled, boolean approveEnabled, boolean handoverEnabled) {
        this.createTransferEnabled = createEnabled;
        this.approveTransferEnabled = approveEnabled;
        this.handoverEnabled = handoverEnabled;
        createCard.setVisible(createEnabled);
        createCard.setManaged(createEnabled);
        updateButtonStates();
    }

    public CompletableFuture<Void> refreshAllAsync() {
        Long reloadId = activeSelectionTransferId.get();
        if (reloadId == null && selectedTransferDetail != null) {
            reloadId = selectedTransferDetail.transfer().transferId();
        }
        final Long targetReloadId = reloadId;
        CompletableFuture<Void> listFuture = refreshTransfersAsync();
        if (targetReloadId != null) {
            return listFuture.thenCompose(ignored -> loadTransferDetailAsync(targetReloadId));
        }
        return listFuture;
    }

    public CompletableFuture<Void> refreshTransfersAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        TransferStatus status = ALL_OPTION.equals(filterStatusBox.getValue()) || filterStatusBox.getValue() == null
                ? null : TransferStatus.valueOf(filterStatusBox.getValue());
        TransferMode mode = ALL_OPTION.equals(filterModeBox.getValue()) || filterModeBox.getValue() == null
                ? null : TransferMode.valueOf(filterModeBox.getValue());
        boolean overdueOnly = filterOverdueOnlyCheck.isSelected();
        Long assetId;
        Long srcDept;
        Long dstDept;
        try {
            assetId = DesktopErrorSupport.parseOptionalPositiveLong(filterAssetIdField.getText(), "Asset ID");
            srcDept = DesktopErrorSupport.parseOptionalPositiveLong(filterSourceDeptField.getText(), "Source Dept ID");
            dstDept = DesktopErrorSupport.parseOptionalPositiveLong(filterDestDeptField.getText(), "Dest Dept ID");
        } catch (IllegalArgumentException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, ex);
            return CompletableFuture.completedFuture(null);
        }

        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading asset transfers..."));
        return httpClient.listTransfers(assetId, status, mode, overdueOnly, srcDept, dstDept, 0, 50)
                .handle((AssetTransferListResponse res, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            Long currentId = activeSelectionTransferId.get();
                            suppressSelectionEvents = true;
                            try {
                                transferRows.setAll(res.transfers());
                                if (currentId != null) {
                                    for (AssetTransferDto row : res.transfers()) {
                                        if (row.transferId() == currentId) {
                                            transferTable.getSelectionModel().select(row);
                                            break;
                                        }
                                    }
                                }
                            } finally {
                                suppressSelectionEvents = false;
                            }
                            DesktopErrorSupport.applySuccessFeedback(
                                    feedbackLabel, conflictRefreshButton,
                                    "Loaded " + res.transfers().size() + " transfer(s).");
                        }
                        endLoading.accept("Transfers loaded.");
                    });
                    return null;
                });
    }

    public CompletableFuture<Void> loadTransferDetailAsync(long transferId) {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        activeSelectionTransferId.set(transferId);
        final long expectedGeneration = detailRequestGeneration.incrementAndGet();
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Loading transfer #" + transferId + "..."));
        return httpClient.getTransferDetail(transferId)
                .handle((AssetTransferDetailDto detail, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        boolean stillCurrent = detailRequestGeneration.get() == expectedGeneration
                                && Objects.equals(activeSelectionTransferId.get(), transferId);
                        if (stillCurrent) {
                            if (err != null) {
                                clearSelectedDetail();
                                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                            } else {
                                applySelectedDetail(detail);
                            }
                        }
                        endLoading.accept("Transfer detail loaded.");
                    });
                    return null;
                });
    }

    CompletableFuture<AssetTransferDto> submitCreateTransferFromUi() {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        CreateAssetTransferRequest req;
        try {
            long assetId = DesktopErrorSupport.parsePositiveLong(createAssetIdField.getText(), "Asset ID");
            TransferMode mode = createModeBox.getValue();
            long destDept = DesktopErrorSupport.parsePositiveLong(createDestDeptField.getText(), "Destination Dept ID");
            long destLoc = DesktopErrorSupport.parsePositiveLong(createDestLocField.getText(), "Destination Location ID");
            Long destCustodian = DesktopErrorSupport.parseOptionalPositiveLong(
                    createDestCustodianField.getText(), "Destination Custodian User ID");
            LocalDate expectedReturn = mode == TransferMode.TEMPORARY
                    ? DesktopErrorSupport.parseOptionalLocalDate(createExpectedReturnField.getText(), "Expected Return Date")
                    : null;
            if (mode == TransferMode.TEMPORARY && expectedReturn == null) {
                throw new IllegalArgumentException("Expected Return Date (YYYY-MM-DD) is required for TEMPORARY transfers.");
            }
            String reason = DesktopErrorSupport.optionalText(createReasonField.getText());
            if (reason == null) {
                throw new IllegalArgumentException("Transfer request reason is required.");
            }
            req = new CreateAssetTransferRequest(assetId, mode, destDept, destLoc, destCustodian, expectedReturn, reason);
        } catch (IllegalArgumentException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, ex);
            return CompletableFuture.completedFuture(null);
        }
        return submitCreateTransfer(req);
    }

    public CompletableFuture<AssetTransferDto> submitCreateTransfer(CreateAssetTransferRequest request) {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        setMutationInFlight(true);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept("Creating transfer..."));
        return httpClient.createTransfer(request)
                .handle((AssetTransferDto created, Throwable err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        setMutationInFlight(false);
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                        } else {
                            DesktopErrorSupport.applySuccessFeedback(
                                    feedbackLabel, conflictRefreshButton,
                                    "Created " + created.transferMode() + " transfer #" + created.transferId()
                                            + " (" + created.transferCode() + ", status=" + created.status() + ").");
                            refreshTransfersAsync();
                            loadTransferDetailAsync(created.transferId());
                        }
                        endLoading.accept("Create transfer finished.");
                    });
                    return err == null ? created : null;
                });
    }

    public CompletableFuture<AssetTransferDetailDto> submitApproveSelected() {
        AssetTransferDto t = requireSelectedTransfer();
        if (t == null) {
            return CompletableFuture.completedFuture(null);
        }
        TransferDecisionRequest req = new TransferDecisionRequest(
                actionPartyBox.getValue(), ApprovalDecision.APPROVE,
                DesktopErrorSupport.optionalText(actionNotesField.getText()), t.version());
        return executeTransferAction(
                t.transferId(),
                "Submitting transfer approval...",
                () -> httpClient.approveTransfer(t.transferId(), req),
                "Approved party " + req.requiredParty());
    }

    public CompletableFuture<AssetTransferDetailDto> submitRejectSelected() {
        AssetTransferDto t = requireSelectedTransfer();
        if (t == null) {
            return CompletableFuture.completedFuture(null);
        }
        String notes = DesktopErrorSupport.optionalText(actionNotesField.getText());
        if (notes == null) {
            DesktopErrorSupport.applyErrorFeedback(
                    feedbackLabel, conflictRefreshButton, new IllegalArgumentException("Rejection notes are required."));
            return CompletableFuture.completedFuture(null);
        }
        TransferDecisionRequest req = new TransferDecisionRequest(
                actionPartyBox.getValue(), ApprovalDecision.REJECT, notes, t.version());
        return executeTransferAction(
                t.transferId(),
                "Submitting transfer rejection...",
                () -> httpClient.rejectTransfer(t.transferId(), req),
                "Rejected transfer by party " + req.requiredParty());
    }

    public CompletableFuture<AssetTransferDetailDto> submitCancelSelected() {
        AssetTransferDto t = requireSelectedTransfer();
        if (t == null) {
            return CompletableFuture.completedFuture(null);
        }
        String reason = DesktopErrorSupport.optionalText(actionNotesField.getText());
        if (reason == null) {
            DesktopErrorSupport.applyErrorFeedback(
                    feedbackLabel, conflictRefreshButton, new IllegalArgumentException("Cancellation reason is required."));
            return CompletableFuture.completedFuture(null);
        }
        CancelTransferRequest req = new CancelTransferRequest(reason, t.version());
        return executeTransferAction(
                t.transferId(),
                "Cancelling transfer...",
                () -> httpClient.cancelTransfer(t.transferId(), req),
                "Cancelled transfer");
    }

    public CompletableFuture<AssetTransferDetailDto> submitDispatchSelected() {
        AssetTransferDto t = requireSelectedTransfer();
        if (t == null) {
            return CompletableFuture.completedFuture(null);
        }
        DispatchTransferRequest req = new DispatchTransferRequest(
                DesktopErrorSupport.optionalText(actionNotesField.getText()), t.version());
        return executeTransferAction(
                t.transferId(),
                "Dispatching approved transfer...",
                () -> httpClient.dispatchTransfer(t.transferId(), req),
                "Dispatched transfer");
    }

    public CompletableFuture<AssetTransferDetailDto> submitAcceptSelected() {
        AssetTransferDto t = requireSelectedTransfer();
        if (t == null) {
            return CompletableFuture.completedFuture(null);
        }
        AcceptTransferRequest req = new AcceptTransferRequest(
                DesktopErrorSupport.optionalText(actionNotesField.getText()), t.version());
        return executeTransferAction(
                t.transferId(),
                "Accepting dispatched transfer...",
                () -> httpClient.acceptTransfer(t.transferId(), req),
                "Accepted transfer");
    }

    public CompletableFuture<AssetTransferDetailDto> submitReturnSelected() {
        AssetTransferDto t = requireSelectedTransfer();
        if (t == null) {
            return CompletableFuture.completedFuture(null);
        }
        ReturnTransferRequest req;
        try {
            long locId = DesktopErrorSupport.parsePositiveLong(returnLocationIdField.getText(), "Return Location ID");
            AssetCondition cond = returnConditionBox.getValue();
            if (cond == null) {
                throw new IllegalArgumentException("Return Condition is required.");
            }
            String notes = DesktopErrorSupport.optionalText(actionNotesField.getText());
            if (notes == null) {
                throw new IllegalArgumentException("Return notes are required.");
            }
            req = new ReturnTransferRequest(locId, cond, notes, t.version());
        } catch (IllegalArgumentException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, ex);
            return CompletableFuture.completedFuture(null);
        }
        return executeTransferAction(
                t.transferId(),
                "Recording physical temporary return...",
                () -> httpClient.returnTransfer(t.transferId(), req),
                "Recorded temporary return");
    }

    public CompletableFuture<AssetTransferDetailDto> submitCloseReturnSelected() {
        AssetTransferDto t = requireSelectedTransfer();
        if (t == null) {
            return CompletableFuture.completedFuture(null);
        }
        CloseTransferReturnRequest req = new CloseTransferReturnRequest(
                DesktopErrorSupport.optionalText(actionNotesField.getText()), t.version());
        return executeTransferAction(
                t.transferId(),
                "Closing temporary return...",
                () -> httpClient.closeTransferReturn(t.transferId(), req),
                "Closed temporary return");
    }

    public CompletableFuture<AssetTransferDetailDto> submitRequestConversionSelected() {
        AssetTransferDto t = requireSelectedTransfer();
        if (t == null) {
            return CompletableFuture.completedFuture(null);
        }
        String reason = DesktopErrorSupport.optionalText(actionNotesField.getText());
        if (reason == null) {
            DesktopErrorSupport.applyErrorFeedback(
                    feedbackLabel, conflictRefreshButton, new IllegalArgumentException("Conversion reason is required."));
            return CompletableFuture.completedFuture(null);
        }
        ConvertTransferRequest req = new ConvertTransferRequest(reason, t.version());
        return executeTransferAction(
                t.transferId(),
                "Requesting permanent conversion...",
                () -> httpClient.requestTransferConversion(t.transferId(), req),
                "Requested permanent conversion");
    }

    public CompletableFuture<AssetTransferDetailDto> submitConversionDecisionSelected(ApprovalDecision decision) {
        AssetTransferDto t = requireSelectedTransfer();
        if (t == null) {
            return CompletableFuture.completedFuture(null);
        }
        String notes = DesktopErrorSupport.optionalText(actionNotesField.getText());
        if (decision == ApprovalDecision.REJECT && notes == null) {
            DesktopErrorSupport.applyErrorFeedback(
                    feedbackLabel, conflictRefreshButton, new IllegalArgumentException("Conversion rejection notes are required."));
            return CompletableFuture.completedFuture(null);
        }
        TransferDecisionRequest req = new TransferDecisionRequest(
                actionPartyBox.getValue(), decision, notes, t.version());
        return executeTransferAction(
                t.transferId(),
                "Submitting conversion decision...",
                () -> httpClient.decideTransferConversion(t.transferId(), req),
                "Submitted conversion " + decision.name() + " for " + req.requiredParty());
    }

    private CompletableFuture<AssetTransferDetailDto> executeTransferAction(
            long actionTransferId,
            String loadingMessage,
            Supplier<CompletableFuture<AssetTransferDetailDto>> call,
            String successPrefix
    ) {
        if (httpClient == null || mutationInFlight) {
            return CompletableFuture.completedFuture(null);
        }
        final long startGeneration = detailRequestGeneration.get();
        setMutationInFlight(true);
        DesktopErrorSupport.runOnFxThread(() -> beginLoading.accept(loadingMessage));
        return call.get().handle((AssetTransferDetailDto updated, Throwable err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                setMutationInFlight(false);
                boolean stillSelected = Objects.equals(activeSelectionTransferId.get(), actionTransferId)
                        && detailRequestGeneration.get() == startGeneration;
                if (err != null) {
                    if (stillSelected) {
                        DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshButton, err);
                    }
                } else {
                    if (stillSelected) {
                        applySelectedDetail(updated);
                        DesktopErrorSupport.applySuccessFeedback(
                                feedbackLabel, conflictRefreshButton,
                                successPrefix + ": transfer #" + updated.transfer().transferId()
                                        + " now status=" + updated.transfer().status()
                                        + ", conversion=" + updated.transfer().conversionStatus()
                                        + ", version=" + updated.transfer().version() + ".");
                    }
                    refreshTransfersAsync();
                }
                endLoading.accept("Transfer action finished.");
            });
            return err == null ? updated : null;
        });
    }

    private AssetTransferDto requireSelectedTransfer() {
        if (selectedTransferDetail == null) {
            DesktopErrorSupport.applyErrorFeedback(
                    feedbackLabel, conflictRefreshButton, new IllegalArgumentException("Select a transfer first."));
            return null;
        }
        return selectedTransferDetail.transfer();
    }

    private void applySelectedDetail(AssetTransferDetailDto detail) {
        this.selectedTransferDetail = detail;
        AssetTransferDto t = detail.transfer();
        String overdueDisplay = t.isOverdue() ? "OVERDUE (server)" : "No";
        detailSummaryLabel.setText(String.format(
                "Transfer #%d (%s) | Mode: %s (orig: %s) | Status: %s | Version: %d | Overdue: %s%n"
                        + "Asset: #%d (%s) | From: %s / Loc: %s / Source Custodian: %s -> To: %s / Loc: %s / Dest Custodian: %s%n"
                        + "Expected Return: %s | Conversion: %s | Reason: %s%s",
                t.transferId(), t.transferCode(), t.transferMode(), t.originalTransferMode(), t.status(),
                t.version(), overdueDisplay,
                t.assetId(), t.assetTag(),
                t.sourceDepartmentName(), t.sourceLocationName(),
                t.sourceCustodianName() != null ? t.sourceCustodianName() : "None",
                t.destinationDepartmentName(), t.destinationLocationName(),
                t.destinationCustodianName() != null ? t.destinationCustodianName() : "None",
                t.expectedReturnDate() != null ? t.expectedReturnDate() : "-",
                t.conversionStatus(),
                t.requestReason() != null ? t.requestReason() : "-",
                detail.returnCondition() != null
                        ? " | Return Condition: " + detail.returnCondition() + " (" + detail.returnNotes() + ")"
                        : ""
        ));
        approvalsProgressLabel.setText(String.format(
                "Initial approvals recorded: %d / 3 | Conversion status: %s (decisions recorded: %d / 3)",
                detail.initialApprovals().size(),
                t.conversionStatus(),
                detail.conversionApprovals().size()
        ));
        initialApprovalRows.setAll(detail.initialApprovals());
        conversionApprovalRows.setAll(detail.conversionApprovals());
        movementRows.setAll(detail.movements());
        updateButtonStates();
    }

    private void clearSelectedDetail() {
        this.selectedTransferDetail = null;
        detailSummaryLabel.setText("Select a transfer row to view source state, approvals, conversion status, and actions.");
        approvalsProgressLabel.setText("Approval progress: -");
        initialApprovalRows.clear();
        conversionApprovalRows.clear();
        movementRows.clear();
        updateButtonStates();
    }

    private void setMutationInFlight(boolean inFlight) {
        this.mutationInFlight = inFlight;
        updateButtonStates();
    }

    private void updateButtonStates() {
        createTransferButton.setDisable(!createTransferEnabled || mutationInFlight);
        boolean hasSelection = selectedTransferDetail != null;
        TransferStatus status = hasSelection ? selectedTransferDetail.transfer().status() : null;
        boolean converting = hasSelection
                && selectedTransferDetail.transfer().transferMode() == TransferMode.TEMPORARY
                && status == TransferStatus.ACTIVE;

        approveButton.setDisable(mutationInFlight || !approveTransferEnabled || status != TransferStatus.REQUESTED);
        rejectButton.setDisable(mutationInFlight || !approveTransferEnabled || status != TransferStatus.REQUESTED);
        cancelButton.setDisable(mutationInFlight || !hasSelection
                || (status != TransferStatus.REQUESTED && status != TransferStatus.APPROVED));
        dispatchButton.setDisable(mutationInFlight || !handoverEnabled || status != TransferStatus.APPROVED);
        acceptButton.setDisable(mutationInFlight || !handoverEnabled || status != TransferStatus.DISPATCHED);
        returnButton.setDisable(mutationInFlight || !handoverEnabled || status != TransferStatus.ACTIVE);
        closeReturnButton.setDisable(mutationInFlight || !(approveTransferEnabled || handoverEnabled)
                || status != TransferStatus.RETURNED);
        requestConversionButton.setDisable(mutationInFlight || !converting
                || (!createTransferEnabled && !approveTransferEnabled));
        approveConversionButton.setDisable(mutationInFlight || !approveTransferEnabled || !converting);
        rejectConversionButton.setDisable(mutationInFlight || !approveTransferEnabled || !converting);
    }

    private Button createActionButton(String text, javafx.event.EventHandler<javafx.event.ActionEvent> handler) {
        Button b = new Button(text);
        b.getStyleClass().add("secondary-button");
        b.setOnAction(handler);
        return b;
    }

    // Accessors for headless tests
    public TextField getFilterAssetIdField() {
        return filterAssetIdField;
    }

    public ObservableList<AssetTransferDto> getTransferRows() {
        return transferRows;
    }

    public ObservableList<AssetTransferApprovalDto> getInitialApprovalRows() {
        return initialApprovalRows;
    }

    public ObservableList<AssetTransferApprovalDto> getConversionApprovalRows() {
        return conversionApprovalRows;
    }

    public AssetTransferDetailDto getSelectedTransferDetail() {
        return selectedTransferDetail;
    }

    public TableView<AssetTransferDto> getTransferTable() {
        return transferTable;
    }

    public ComboBox<TransferApprovalParty> getActionPartyBox() {
        return actionPartyBox;
    }

    public TextField getActionNotesField() {
        return actionNotesField;
    }

    public TextField getReturnLocationIdField() {
        return returnLocationIdField;
    }

    public ComboBox<AssetCondition> getReturnConditionBox() {
        return returnConditionBox;
    }

    public String getDetailSummaryText() {
        return detailSummaryLabel.getText();
    }

    public String getApprovalsProgressText() {
        return approvalsProgressLabel.getText();
    }

    public String getFeedbackText() {
        return feedbackLabel.getText();
    }

    public boolean isConflictRefreshVisible() {
        return conflictRefreshButton.isVisible();
    }

    public boolean isCreateSectionVisible() {
        return createCard.isVisible();
    }

    public boolean isCreateButtonDisabled() {
        return createTransferButton.isDisabled();
    }

    @SuppressWarnings("unchecked")
    private static TableView<AssetTransferDto> buildTransferTable() {
        TableView<AssetTransferDto> table = new TableView<>();
        TableColumn<AssetTransferDto, String> codeCol = new TableColumn<>("Code");
        codeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().transferCode()));
        TableColumn<AssetTransferDto, String> modeCol = new TableColumn<>("Mode");
        modeCol.setCellValueFactory(c -> new SimpleStringProperty(UiSupport.humanize(c.getValue().transferMode())));
        TableColumn<AssetTransferDto, String> assetCol = new TableColumn<>("Asset Tag");
        assetCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().assetTag()));
        TableColumn<AssetTransferDto, UiSupport.StatusBadge> statusCol = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(statusCol, t -> new UiSupport.StatusBadge(
                UiSupport.humanize(t.status()), UiSupport.toneForStatusName(t.status().name())));
        TableColumn<AssetTransferDto, String> routeCol = new TableColumn<>("From -> To");
        routeCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().sourceDepartmentName() + " -> " + c.getValue().destinationDepartmentName()));
        TableColumn<AssetTransferDto, String> custCol = new TableColumn<>("Receiving Custodian");
        custCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().destinationCustodianName() != null ? c.getValue().destinationCustodianName() : "-"));
        TableColumn<AssetTransferDto, UiSupport.StatusBadge> overdueCol = new TableColumn<>("Overdue");
        UiSupport.installBadgeColumn(overdueCol, t -> t.isOverdue()
                ? new UiSupport.StatusBadge("Overdue", UiSupport.Tone.DANGER)
                : new UiSupport.StatusBadge("No", UiSupport.Tone.NEUTRAL));
        table.getColumns().addAll(codeCol, modeCol, assetCol, statusCol, routeCol, custCol, overdueCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    @SuppressWarnings("unchecked")
    private static TableView<AssetTransferApprovalDto> buildApprovalsTable() {
        TableView<AssetTransferApprovalDto> table = new TableView<>();
        TableColumn<AssetTransferApprovalDto, String> phaseCol = new TableColumn<>("Phase");
        phaseCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().approvalPhase().name()));
        TableColumn<AssetTransferApprovalDto, String> partyCol = new TableColumn<>("Party");
        partyCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().requiredParty().name()));
        TableColumn<AssetTransferApprovalDto, String> decCol = new TableColumn<>("Decision");
        decCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().decision().name()));
        TableColumn<AssetTransferApprovalDto, String> actorCol = new TableColumn<>("Decided By");
        actorCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().decidedByPersonId()));
        TableColumn<AssetTransferApprovalDto, String> notesCol = new TableColumn<>("Notes");
        notesCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().decisionNotes() != null ? c.getValue().decisionNotes() : "-"));
        table.getColumns().addAll(phaseCol, partyCol, decCol, actorCol, notesCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }

    @SuppressWarnings("unchecked")
    private static TableView<MovementHistoryDto> buildMovementHistoryTable() {
        TableView<MovementHistoryDto> table = new TableView<>();
        TableColumn<MovementHistoryDto, Long> idCol = new TableColumn<>("Hist ID");
        idCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().historyId()));
        TableColumn<MovementHistoryDto, String> typeCol = new TableColumn<>("Event");
        typeCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().eventType().name()));
        TableColumn<MovementHistoryDto, String> locCol = new TableColumn<>("Location Move");
        locCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().fromLocationName() + " -> " + c.getValue().toLocationName()));
        TableColumn<MovementHistoryDto, String> actorCol = new TableColumn<>("Actor");
        actorCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().actedByPersonId()));
        TableColumn<MovementHistoryDto, String> timeCol = new TableColumn<>("Occurred At UTC");
        timeCol.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue().occurredAtUtc())));
        table.getColumns().addAll(idCol, typeCol, locCol, actorCol, timeCol);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        return table;
    }
}
