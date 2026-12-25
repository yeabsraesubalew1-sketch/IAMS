package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.CancelProvisionRequest;
import et.edu.dbu.iams.contracts.CancelUnfulfilledRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateProvisionFulfillmentRequest;
import et.edu.dbu.iams.contracts.CreateProvisionRequest;
import et.edu.dbu.iams.contracts.CreateProvisionReservationRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.ProposedTypeResolutionAction;
import et.edu.dbu.iams.contracts.ProposedTypeStatus;
import et.edu.dbu.iams.contracts.ProvisionApprovalState;
import et.edu.dbu.iams.contracts.ProvisionDecision;
import et.edu.dbu.iams.contracts.ProvisionLineKind;
import et.edu.dbu.iams.contracts.ProvisionRequestDetailDto;
import et.edu.dbu.iams.contracts.ProvisionRequestLineDto;
import et.edu.dbu.iams.contracts.ProvisionRequestLineInput;
import et.edu.dbu.iams.contracts.ProvisionRequestSummaryDto;
import et.edu.dbu.iams.contracts.ProvisionReservationKind;
import et.edu.dbu.iams.contracts.ProvisionReservationState;
import et.edu.dbu.iams.contracts.ProvisionReservationSummaryDto;
import et.edu.dbu.iams.contracts.QuantityStockBucketDto;
import et.edu.dbu.iams.contracts.ResolveProposedTypeRequest;
import et.edu.dbu.iams.contracts.SetProvisionPriorityRequest;
import et.edu.dbu.iams.contracts.Stage1DecisionRequest;
import et.edu.dbu.iams.contracts.Stage2DecisionRequest;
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
import javafx.scene.control.ListView;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Provision Requests workspace using clean modals, entity pickers, plain-language
 * Supervisor / Asset Manager terminology, and a visual workflow stepper.
 */
public class ProvisionRequestsViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final ScrollPane rootScroll;
    private final Label feedbackLabel = new Label();
    private final Button conflictRefreshBtn = new Button("Refresh Latest");

    private final ObservableList<ProvisionRequestSummaryDto> requestRows = FXCollections.observableArrayList();
    private final TableView<ProvisionRequestSummaryDto> requestTable = new TableView<>(requestRows);
    private final ObservableList<ProvisionRequestLineDto> lineRows = FXCollections.observableArrayList();
    private final TableView<ProvisionRequestLineDto> lineTable = new TableView<>(lineRows);

    private final ComboBox<ProvisionApprovalState> stateFilter = new ComboBox<>();
    private final TextField searchField = new TextField();
    private final CheckBox pendingPropCheck = new CheckBox("Proposed types pending");
    private final CheckBox mineOnlyCheck = new CheckBox("My requests only");

    private final Button newRequestBtn = new Button("+ New Request...");
    private final VBox stepperHost = new VBox();
    private final Label detailHeaderLabel = new Label("Select a request above to view its lines, progress, and available actions.");
    private final FlowPane actionButtonsBar = new FlowPane(8, 8);
    private final TextArea historyArea = new TextArea();

    private IamsHttpClient httpClient;
    private ReferenceDataStore refStore;
    private ProvisionRequestDetailDto selectedDetail;
    private final AtomicBoolean mutationInFlight = new AtomicBoolean(false);
    private final AtomicLong detailGen = new AtomicLong(0);

    private boolean canCreate;
    private boolean canStage1;
    private boolean canStage2;
    private boolean canFulfill;

    public ProvisionRequestsViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;

        VBox container = new VBox(14);
        container.setPadding(new Insets(20));
        container.getStyleClass().add("content-card");

        Label heading = new Label("Provision Requests");
        heading.getStyleClass().add("section-heading");
        Label subtitle = new Label("Request equipment or supplies, complete Supervisor and Asset Manager reviews, then reserve or fulfill from stock.");
        subtitle.getStyleClass().add("muted-text");
        subtitle.setWrapText(true);

        newRequestBtn.getStyleClass().add("action-button");
        newRequestBtn.setMinWidth(Region.USE_PREF_SIZE);
        newRequestBtn.setOnAction(e -> openNewRequestDialog());

        Region hdrSpacer = new Region();
        HBox.setHgrow(hdrSpacer, Priority.ALWAYS);
        HBox headerRow = new HBox(12, new VBox(2, heading, subtitle), hdrSpacer, newRequestBtn);
        headerRow.setAlignment(Pos.CENTER_LEFT);

        conflictRefreshBtn.setVisible(false);
        conflictRefreshBtn.setManaged(false);
        conflictRefreshBtn.getStyleClass().add("secondary-button");
        conflictRefreshBtn.setOnAction(e -> refreshAllAsync());

        HBox feedbackBar = new HBox(10, feedbackLabel, conflictRefreshBtn);
        HBox.setHgrow(feedbackLabel, Priority.ALWAYS);
        feedbackLabel.setWrapText(true);

        // Filter bar
        stateFilter.getItems().add(null);
        stateFilter.getItems().addAll(ProvisionApprovalState.values());
        stateFilter.setPromptText("All Approval States");
        stateFilter.setOnAction(e -> refreshAllAsync());
        searchField.setPromptText("Search by request code or title...");
        HBox.setHgrow(searchField, Priority.ALWAYS);
        pendingPropCheck.setOnAction(e -> refreshAllAsync());
        mineOnlyCheck.setOnAction(e -> refreshAllAsync());
        Button refreshBtn = new Button("Search");
        refreshBtn.getStyleClass().add("action-button");
        refreshBtn.setOnAction(e -> refreshAllAsync());
        DesktopErrorSupport.bindEnter(this::refreshAllAsync, searchField);
        HBox filterBar = new HBox(10, searchField, stateFilter, pendingPropCheck, mineOnlyCheck, refreshBtn);
        filterBar.setAlignment(Pos.CENTER_LEFT);

        buildRequestTable();
        buildLineTable();

        VBox detailCard = new VBox(10);
        detailCard.getStyleClass().add("form-panel");
        detailCard.setPadding(new Insets(14));

        detailHeaderLabel.getStyleClass().add("form-heading");
        detailHeaderLabel.setWrapText(true);

        historyArea.setEditable(false);
        historyArea.setPrefRowCount(4);
        historyArea.setPromptText("Review decisions and fulfillments for the selected request appear here.");

        detailCard.getChildren().addAll(
                detailHeaderLabel,
                stepperHost,
                lineTable,
                actionButtonsBar,
                UiSupport.createHintLabel("Activity History"),
                historyArea
        );

        container.getChildren().addAll(headerRow, filterBar, requestTable, detailCard, feedbackBar);
        rootScroll = new ScrollPane(container);
        rootScroll.setFitToWidth(true);
        setCapabilities(false, false, false, false);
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

    public void setCapabilities(boolean canCreate, boolean canStage1, boolean canStage2, boolean canFulfill) {
        this.canCreate = canCreate;
        this.canStage1 = canStage1;
        this.canStage2 = canStage2;
        this.canFulfill = canFulfill;
        newRequestBtn.setVisible(canCreate);
        newRequestBtn.setManaged(canCreate);
        rebuildActionButtons();
    }

    public void clearState() {
        selectedDetail = null;
        requestRows.clear();
        lineRows.clear();
        stepperHost.getChildren().clear();
        actionButtonsBar.getChildren().clear();
        historyArea.clear();
        detailHeaderLabel.setText("Select a request above to view its lines, progress, and available actions.");
        DesktopErrorSupport.clearFeedback(feedbackLabel);
        conflictRefreshBtn.setVisible(false);
        conflictRefreshBtn.setManaged(false);
    }

    private void buildRequestTable() {
        requestTable.setPrefHeight(200);
        requestTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        requestTable.setPlaceholder(new Label("No provision requests found."));

        TableColumn<ProvisionRequestSummaryDto, String> cCode = col("Code", ProvisionRequestSummaryDto::requestCode);
        TableColumn<ProvisionRequestSummaryDto, String> cDept = col("Department", ProvisionRequestSummaryDto::primaryDepartmentName);
        TableColumn<ProvisionRequestSummaryDto, String> cTitle = col("Title", ProvisionRequestSummaryDto::title);

        TableColumn<ProvisionRequestSummaryDto, UiSupport.StatusBadge> cApp = new TableColumn<>("Approval");
        UiSupport.installBadgeColumn(cApp, r -> new UiSupport.StatusBadge(
                UiSupport.humanize(r.approvalState()),
                UiSupport.toneForStatusName(r.approvalState().name())));

        TableColumn<ProvisionRequestSummaryDto, UiSupport.StatusBadge> cFul = new TableColumn<>("Fulfillment");
        UiSupport.installBadgeColumn(cFul, r -> new UiSupport.StatusBadge(
                UiSupport.humanize(r.fulfillmentState()),
                UiSupport.toneForStatusName(r.fulfillmentState().name())));

        TableColumn<ProvisionRequestSummaryDto, String> cProg = col("Progress",
                r -> r.totalApprovedQuantity() > 0
                        ? r.totalFulfilledQuantity() + " of " + r.totalApprovedQuantity() + " fulfilled"
                        + (r.totalReservedQuantity() > 0 ? " (" + r.totalReservedQuantity() + " reserved)" : "")
                        : "Pending approval");
        TableColumn<ProvisionRequestSummaryDto, String> cPrio = col("Priority",
                r -> r.priorityRank() != null ? "#" + r.priorityRank() : "-");

        requestTable.getColumns().addAll(List.of(cCode, cDept, cTitle, cApp, cFul, cProg, cPrio));
        requestTable.getSelectionModel().selectedItemProperty().addListener((obs, old, item) -> {
            if (item != null) {
                loadDetailAsync(item.requestId());
            }
        });
    }

    private void buildLineTable() {
        lineTable.setPrefHeight(155);
        lineTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        lineTable.setPlaceholder(new Label("Select a request to see its requested items."));

        TableColumn<ProvisionRequestLineDto, Integer> cNum = new TableColumn<>("Line");
        cNum.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().lineNumber()));
        cNum.setMaxWidth(55);

        TableColumn<ProvisionRequestLineDto, String> cType = col("Item / Proposed Type", l ->
                l.assetTypeName() != null
                        ? l.assetTypeName()
                        : (l.proposedTypeName() != null ? l.proposedTypeName() + " (Proposed New)" : "-"));

        TableColumn<ProvisionRequestLineDto, Integer> cReq = new TableColumn<>("Requested");
        cReq.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().requestedQuantity()));
        cReq.setMaxWidth(85);
        TableColumn<ProvisionRequestLineDto, Integer> cApp = new TableColumn<>("Approved");
        cApp.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().approvedQuantity()));
        cApp.setMaxWidth(85);
        TableColumn<ProvisionRequestLineDto, Integer> cRes = new TableColumn<>("Reserved");
        cRes.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().reservedQuantity()));
        cRes.setMaxWidth(85);
        TableColumn<ProvisionRequestLineDto, Integer> cFul = new TableColumn<>("Fulfilled");
        cFul.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().fulfilledQuantity()));
        cFul.setMaxWidth(80);
        TableColumn<ProvisionRequestLineDto, Integer> cRem = new TableColumn<>("Remaining");
        cRem.setCellValueFactory(d -> new SimpleObjectProperty<>(d.getValue().remainingQuantity()));
        cRem.setMaxWidth(85);

        TableColumn<ProvisionRequestLineDto, UiSupport.StatusBadge> cState = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(cState, l -> {
            if (l.proposedTypeStatus() == ProposedTypeStatus.PENDING_REVIEW) {
                return new UiSupport.StatusBadge("Proposal Pending", UiSupport.Tone.WARNING,
                        "An Asset Manager must map or create this asset type before approving.");
            }
            return new UiSupport.StatusBadge(
                    UiSupport.humanize(l.lineFulfillmentState()),
                    UiSupport.toneForStatusName(l.lineFulfillmentState().name()));
        });

        TableColumn<ProvisionRequestLineDto, String> cEst = col("Est. Cost (Ref)", l ->
                l.historicalCostEstimate() != null
                        ? UiSupport.formatMoney(l.historicalCostEstimate().unitCost(), l.historicalCostEstimate().currency())
                        : "-");

        lineTable.getColumns().addAll(List.of(cNum, cType, cReq, cApp, cRes, cFul, cRem, cState, cEst));
        lineTable.getSelectionModel().selectedItemProperty().addListener((obs, o, n) -> rebuildActionButtons());
    }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        loadingStart.accept("Loading provision requests...");
        httpClient.listProvisionRequests(null, stateFilter.getValue(), null,
                        pendingPropCheck.isSelected(), mineOnlyCheck.isSelected(), searchField.getText(), 0, 50)
                .handle((resp, err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                        } else {
                            requestRows.setAll(resp.items());
                            if (selectedDetail != null) {
                                loadDetailAsync(selectedDetail.summary().requestId());
                            }
                        }
                        loadingEnd.accept("Provision requests loaded.");
                    });
                    return null;
                });
    }

    private void loadDetailAsync(long reqId) {
        if (httpClient == null) return;
        long gen = detailGen.incrementAndGet();
        httpClient.getProvisionRequestDetail(reqId).handle((detail, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (gen != detailGen.get()) return;
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                } else {
                    applyDetail(detail);
                }
            });
            return null;
        });
    }

    private void applyDetail(ProvisionRequestDetailDto detail) {
        this.selectedDetail = detail;
        ProvisionRequestSummaryDto s = detail.summary();
        detailHeaderLabel.setText(s.requestCode() + " - " + s.title()
                + "  (" + s.primaryDepartmentName()
                + (s.priorityRank() != null ? "  |  Priority #" + s.priorityRank() : "") + ")");
        lineRows.setAll(detail.lines());
        if (!detail.lines().isEmpty() && lineTable.getSelectionModel().getSelectedItem() == null) {
            lineTable.getSelectionModel().select(0);
        }

        // Visual stepper
        stepperHost.getChildren().clear();
        List<String> steps = List.of("Draft", "Supervisor Review", "Asset Manager Review", "Reserve / Fulfill", "Done");
        int idx;
        boolean failed = false;
        switch (s.approvalState()) {
            case DRAFT -> idx = 0;
            case SUBMITTED, DEPARTMENT_REVIEW -> idx = 1;
            case ASSET_REVIEW, NEEDS_CLARIFICATION -> idx = 2;
            case REJECTED -> { idx = 1; failed = true; }
            case CANCELLED -> { idx = 0; failed = true; }
            case APPROVED, PARTIALLY_APPROVED -> idx = s.fulfillmentState().name().contains("FULFILLED") && !s.fulfillmentState().name().contains("PARTIAL")
                    ? 4 : 3;
            default -> idx = 0;
        }
        stepperHost.getChildren().add(UiSupport.createStepperBar(steps, idx, failed));

        StringBuilder sb = new StringBuilder();
        detail.approvalHistory().forEach(h -> sb.append(UiSupport.humanize(h.actionSlot()))
                .append(": ").append(UiSupport.humanize(h.decision()))
                .append(" by ").append(h.actorDisplayName())
                .append(h.reason() != null ? " - " + h.reason() : "").append("\n"));
        detail.fulfillments().forEach(f -> sb.append("Fulfilled ")
                .append(f.quantityFulfilled()).append(" unit(s) (")
                .append(f.fulfillmentCode()).append(" / Batch ").append(f.bulkAllocationBatchCode()).append(")\n"));
        historyArea.setText(sb.toString().trim());
        rebuildActionButtons();
    }

    private void rebuildActionButtons() {
        actionButtonsBar.getChildren().clear();
        ProvisionRequestDetailDto d = selectedDetail;
        if (d == null) return;
        ProvisionRequestSummaryDto s = d.summary();
        ProvisionApprovalState st = s.approvalState();
        ProvisionRequestLineDto selLine = lineTable.getSelectionModel().getSelectedItem();

        if (canCreate) {
            if (st == ProvisionApprovalState.DRAFT) {
                actionButtonsBar.getChildren().add(mkBtn("Submit for Review", "action-button", () -> openSimpleReasonDialog(
                        "Submit Request", "Send " + s.requestCode() + " to the Department Supervisor.", "Note (optional)", false,
                        reason -> runMutation("Submitting...", () -> httpClient.submitProvisionRequest(s.requestId(), s.version(), optional(reason)),
                                res -> "Submitted " + res.summary().requestCode()))));
            }
            if (st == ProvisionApprovalState.NEEDS_CLARIFICATION) {
                actionButtonsBar.getChildren().add(mkBtn("Resubmit", "action-button", () -> openSimpleReasonDialog(
                        "Resubmit Request", "Reply to the clarification note on " + s.requestCode() + ".", "Response / clarification", true,
                        reason -> runMutation("Resubmitting...", () -> httpClient.resubmitProvisionRequest(s.requestId(), s.version(), reason),
                                res -> "Resubmitted " + res.summary().requestCode()))));
            }
            if (st == ProvisionApprovalState.REJECTED) {
                actionButtonsBar.getChildren().add(mkBtn("Copy as New Draft", "secondary-button", () ->
                        runMutation("Copying request...", () -> httpClient.copyRejectedProvisionRequest(s.requestId()),
                                res -> "Created draft copy " + res.summary().requestCode())));
            }
            if (st == ProvisionApprovalState.DRAFT || st == ProvisionApprovalState.SUBMITTED
                    || st == ProvisionApprovalState.DEPARTMENT_REVIEW
                    || st == ProvisionApprovalState.ASSET_REVIEW
                    || st == ProvisionApprovalState.NEEDS_CLARIFICATION) {
                actionButtonsBar.getChildren().add(mkBtn("Cancel Request...", "danger-button", () -> openSimpleReasonDialog(
                        "Cancel Request", "Cancel " + s.requestCode() + " before final approval.", "Reason *", true,
                        reason -> runMutation("Cancelling...", () -> httpClient.cancelProvisionRequest(s.requestId(),
                                new CancelProvisionRequest(s.version(), reason)), res -> "Cancelled " + res.summary().requestCode()))));
            }
            if ((st == ProvisionApprovalState.APPROVED || st == ProvisionApprovalState.PARTIALLY_APPROVED)
                    && selLine != null && selLine.remainingQuantity() > 0) {
                actionButtonsBar.getChildren().add(mkBtn("Cancel Remaining Qty...", "secondary-button", () -> openCancelUnfulfilledDialog(d, selLine)));
            }
        }

        if (canStage1 && (st == ProvisionApprovalState.SUBMITTED || st == ProvisionApprovalState.DEPARTMENT_REVIEW)) {
            actionButtonsBar.getChildren().addAll(
                    mkBtn("Supervisor Approve", "action-button", () -> decideStage1(d, ProvisionDecision.APPROVE, false)),
                    mkBtn("Request Clarification...", "secondary-button", () -> decideStage1(d, ProvisionDecision.NEEDS_CLARIFICATION, true)),
                    mkBtn("Supervisor Reject...", "danger-button", () -> decideStage1(d, ProvisionDecision.REJECT, true))
            );
        }

        if (canStage2) {
            if (selLine != null && selLine.proposedTypeStatus() == ProposedTypeStatus.PENDING_REVIEW) {
                actionButtonsBar.getChildren().add(mkBtn("Resolve Proposed Type...", "action-button",
                        () -> openResolveProposalDialog(d, selLine)));
            }
            if (st == ProvisionApprovalState.ASSET_REVIEW) {
                actionButtonsBar.getChildren().addAll(
                        mkBtn("Manager Full Approve", "action-button", () -> decideStage2(d, ProvisionDecision.APPROVE, false)),
                        mkBtn("Partial Approve Line...", "secondary-button", () -> openPartialApproveDialog(d)),
                        mkBtn("Request Clarification...", "secondary-button", () -> decideStage2(d, ProvisionDecision.NEEDS_CLARIFICATION, true)),
                        mkBtn("Manager Reject...", "danger-button", () -> decideStage2(d, ProvisionDecision.REJECT, true))
                );
            }
            actionButtonsBar.getChildren().add(mkBtn("Set Priority...", "secondary-button", () -> openPriorityDialog(d)));
        }

        if (canFulfill && (st == ProvisionApprovalState.APPROVED || st == ProvisionApprovalState.PARTIALLY_APPROVED)
                && selLine != null && selLine.remainingQuantity() > 0) {
            actionButtonsBar.getChildren().addAll(
                    mkBtn("Reserve Assets...", "secondary-button", () -> openReserveDialog(d, selLine)),
                    mkBtn("Fulfill Line...", "action-button", () -> openFulfillDialog(d, selLine))
            );
        }
    }

    // ================= MODALS =================

    private void openNewRequestDialog() {
        ReferenceDataStore store = ensureRefStore();
        store.refreshCoreAsync();

        ComboBox<UiSupport.EntityOption<DepartmentDto>> deptPicker = UiSupport.createEntityPicker("Select department...", 320);
        UiSupport.populatePicker(deptPicker, store.activeDepartments(),
                DepartmentDto::departmentId, d -> d.name() + " (" + d.code() + ")", false);
        if (!deptPicker.getItems().isEmpty()) deptPicker.getSelectionModel().selectFirst();

        TextField titleField = new TextField();
        titleField.setPromptText("Short summary, e.g., Laptops for CS Lab 2");
        TextArea justField = new TextArea();
        justField.setPromptText("Why are these items needed?");
        justField.setPrefRowCount(2);

        RadioButton existingRadio = new RadioButton("Existing catalogue type");
        RadioButton proposeRadio = new RadioButton("Propose a new asset type");
        ToggleGroup tg = new ToggleGroup();
        existingRadio.setToggleGroup(tg);
        proposeRadio.setToggleGroup(tg);
        existingRadio.setSelected(true);

        ComboBox<UiSupport.EntityOption<AssetTypeDto>> typePicker = UiSupport.createEntityPicker("Select asset type...", 320);
        UiSupport.populatePicker(typePicker, store.activeAssetTypes(),
                AssetTypeDto::assetTypeId, t -> t.name() + " (" + t.categoryName() + ")", false);
        if (!typePicker.getItems().isEmpty()) typePicker.getSelectionModel().selectFirst();

        TextField propNameField = new TextField();
        propNameField.setPromptText("e.g., Oscilloscope Model XYZ");
        ComboBox<InventoryMode> propModeBox = new ComboBox<>(FXCollections.observableArrayList(InventoryMode.values()));
        propModeBox.setValue(InventoryMode.INDIVIDUALLY_TRACKED);
        VBox proposeBox = new VBox(6, propNameField, new HBox(8, new Label("Tracking:"), propModeBox));
        proposeBox.setVisible(false);
        proposeBox.setManaged(false);

        existingRadio.selectedProperty().addListener((o, oldV, isEx) -> {
            typePicker.setVisible(isEx);
            typePicker.setManaged(isEx);
            proposeBox.setVisible(!isEx);
            proposeBox.setManaged(!isEx);
        });

        Spinner<Integer> qtySpinner = new Spinner<>(1, 1000, 1);
        qtySpinner.setEditable(true);

        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Department *", deptPicker, null);
        UiSupport.addFormRow(grid, 1, "Request Title *", titleField, null);
        UiSupport.addFormRow(grid, 2, "Justification *", justField, null);
        UiSupport.addFormRow(grid, 3, "Item Source", new HBox(12, existingRadio, proposeRadio), null);
        UiSupport.addFormRow(grid, 4, "Asset Type", new VBox(6, typePicker, proposeBox), null);
        UiSupport.addFormRow(grid, 5, "Quantity *", qtySpinner, null);

        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, "New Provision Request",
                "Create a draft request for your department. Submit when ready for Supervisor review.",
                grid, "Create Draft", false);
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;

        Long deptId = UiSupport.selectedIdOrNull(deptPicker);
        if (deptId == null) {
            showLocalError("Select a department first.");
            return;
        }
        ProvisionRequestLineInput line;
        if (existingRadio.isSelected()) {
            Long typeId = UiSupport.selectedIdOrNull(typePicker);
            if (typeId == null) { showLocalError("Select an asset type."); return; }
            line = new ProvisionRequestLineInput(null, ProvisionLineKind.CATALOGUE_TYPE, typeId,
                    null, null, null, null, null, null, qtySpinner.getValue(), null);
        } else {
            line = new ProvisionRequestLineInput(null, ProvisionLineKind.PROPOSED_TYPE, null,
                    null, propNameField.getText(), null, null, propModeBox.getValue(), null, qtySpinner.getValue(), null);
        }
        CreateProvisionRequest req = new CreateProvisionRequest(
                deptId, titleField.getText(), justField.getText(), null, List.of(line));
        runMutation("Creating draft...", () -> httpClient.createProvisionRequest(req),
                d -> "Created draft " + d.summary().requestCode() + ". Click 'Submit for Review' when ready.");
    }

    private void openResolveProposalDialog(ProvisionRequestDetailDto d, ProvisionRequestLineDto l) {
        ReferenceDataStore store = ensureRefStore();
        RadioButton mapRadio = new RadioButton("Map to existing asset type");
        RadioButton createRadio = new RadioButton("Create new asset type in catalogue");
        RadioButton rejectRadio = new RadioButton("Reject this proposed item");
        ToggleGroup tg = new ToggleGroup();
        mapRadio.setToggleGroup(tg); createRadio.setToggleGroup(tg); rejectRadio.setToggleGroup(tg);
        mapRadio.setSelected(true);

        ComboBox<UiSupport.EntityOption<AssetTypeDto>> typePicker = UiSupport.createEntityPicker("Existing asset type...", 300);
        UiSupport.populatePicker(typePicker, store.activeAssetTypes(),
                AssetTypeDto::assetTypeId, t -> t.name() + " (" + t.categoryName() + ")", false);
        ComboBox<UiSupport.EntityOption<AssetCategoryDto>> catPicker = UiSupport.createEntityPicker("Category for new type...", 300);
        UiSupport.populatePicker(catPicker, store.activeCategories(),
                AssetCategoryDto::categoryId, c -> c.name() + " (" + c.code() + ")", false);
        TextField reason = new TextField();
        reason.setPromptText("Optional note (required for rejection)");

        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Action", new VBox(6, mapRadio, createRadio, rejectRadio), null);
        UiSupport.addFormRow(grid, 1, "Existing Type", typePicker, null);
        UiSupport.addFormRow(grid, 2, "Category (if creating)", catPicker, null);
        UiSupport.addFormRow(grid, 3, "Note / Reason", reason, null);

        typePicker.disableProperty().bind(mapRadio.selectedProperty().not());
        catPicker.disableProperty().bind(createRadio.selectedProperty().not());

        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, "Resolve Proposed Asset Type",
                "Proposed: " + l.proposedTypeName(), grid, "Apply Resolution", false);
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;

        ProposedTypeResolutionAction action = mapRadio.isSelected()
                ? ProposedTypeResolutionAction.MAP_TO_EXISTING_TYPE
                : (createRadio.isSelected() ? ProposedTypeResolutionAction.CREATE_NEW_TYPE : ProposedTypeResolutionAction.REJECT);
        Long existingId = action == ProposedTypeResolutionAction.MAP_TO_EXISTING_TYPE ? UiSupport.selectedIdOrNull(typePicker) : null;
        CreateAssetTypeRequest newType = null;
        if (action == ProposedTypeResolutionAction.CREATE_NEW_TYPE) {
            Long catId = UiSupport.selectedIdOrNull(catPicker);
            if (catId == null) { showLocalError("Pick a category for the new asset type."); return; }
            newType = new CreateAssetTypeRequest(catId, null, l.proposedTypeName(), l.proposedManufacturer(),
                    l.proposedModel(), l.proposedSpecifications(),
                    l.proposedInventoryMode() != null ? l.proposedInventoryMode() : InventoryMode.INDIVIDUALLY_TRACKED,
                    false, false);
        }
        ResolveProposedTypeRequest req = new ResolveProposedTypeRequest(
                d.summary().version(), action, optional(reason.getText()), existingId, newType);
        runMutation("Resolving proposal...",
                () -> httpClient.resolveProvisionProposal(d.summary().requestId(), l.provisionRequestLineId(), req),
                updated -> "Proposal resolved.");
    }

    private void openPartialApproveDialog(ProvisionRequestDetailDto d) {
        ProvisionRequestLineDto l = lineTable.getSelectionModel().getSelectedItem();
        if (l == null) { showLocalError("Select a line first."); return; }
        Spinner<Integer> qty = new Spinner<>(0, l.requestedQuantity(), l.requestedQuantity());
        qty.setEditable(true);
        TextField reason = new TextField();
        reason.setPromptText("Reason for partial approval");
        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Approved Quantity", qty, "Requested: " + l.requestedQuantity());
        UiSupport.addFormRow(grid, 1, "Reason *", reason, null);
        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, "Partial Approval",
                d.summary().requestCode() + " - Line " + l.lineNumber(), grid, "Approve Quantity", false);
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isPresent() && res.get().getButtonData() == ButtonBar.ButtonData.OK_DONE) {
            Stage2DecisionRequest req = new Stage2DecisionRequest(
                    d.summary().version(), ProvisionDecision.PARTIAL_APPROVE, optional(reason.getText()),
                    List.of(new Stage2DecisionRequest.Stage2LineDecision(l.provisionRequestLineId(), qty.getValue())));
            runMutation("Saving partial approval...",
                    () -> httpClient.decideProvisionStage2(d.summary().requestId(), req),
                    u -> "Partial approval saved.");
        }
    }

    private void openPriorityDialog(ProvisionRequestDetailDto d) {
        Spinner<Integer> rank = new Spinner<>(1, 999, d.summary().priorityRank() != null ? d.summary().priorityRank() : 1);
        rank.setEditable(true);
        TextField reason = new TextField();
        reason.setPromptText("Why this priority rank?");
        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Priority Rank (1 = highest)", rank, null);
        UiSupport.addFormRow(grid, 1, "Reason *", reason, null);
        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, "Set Priority Rank",
                d.summary().requestCode(), grid, "Update Priority", false);
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isPresent() && res.get().getButtonData() == ButtonBar.ButtonData.OK_DONE) {
            runMutation("Updating priority...",
                    () -> httpClient.setProvisionPriority(d.summary().requestId(),
                            new SetProvisionPriorityRequest(d.summary().version(), rank.getValue(), reason.getText())),
                    u -> "Priority updated to #" + u.summary().priorityRank());
        }
    }

    private void openCancelUnfulfilledDialog(ProvisionRequestDetailDto d, ProvisionRequestLineDto l) {
        Spinner<Integer> qty = new Spinner<>(1, Math.max(1, l.remainingQuantity()), 1);
        qty.setEditable(true);
        TextField reason = new TextField();
        reason.setPromptText("Mandatory reason");
        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Quantity to Cancel", qty, "Remaining unfulfilled: " + l.remainingQuantity());
        UiSupport.addFormRow(grid, 1, "Reason *", reason, null);
        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, "Cancel Unfulfilled Quantity",
                d.summary().requestCode() + " - Line " + l.lineNumber(), grid, "Cancel Quantity", true);
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isPresent() && res.get().getButtonData() == ButtonBar.ButtonData.OK_DONE) {
            runMutation("Cancelling quantity...",
                    () -> httpClient.cancelUnfulfilledProvision(d.summary().requestId(),
                            new CancelUnfulfilledRequest(d.summary().version(), reason.getText(),
                                    List.of(new CancelUnfulfilledRequest.LineCancellationInput(l.provisionRequestLineId(), qty.getValue())))),
                    u -> "Cancelled " + qty.getValue() + " unfulfilled unit(s).");
        }
    }

    private void openReserveDialog(ProvisionRequestDetailDto d, ProvisionRequestLineDto l) {
        ReferenceDataStore store = ensureRefStore();
        boolean isInd = l.inventoryMode() == InventoryMode.INDIVIDUALLY_TRACKED;
        GridPane grid = UiSupport.createFormGrid();

        ListView<IndividualAssetDto> assetList = new ListView<>();
        assetList.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        assetList.setPrefHeight(160);
        ComboBox<UiSupport.EntityOption<QuantityStockBucketDto>> bucketPicker =
                UiSupport.createEntityPicker("Select Central Pool stock bucket...", 360);
        Spinner<Integer> qtySpinner = new Spinner<>(1, Math.max(1, l.remainingQuantity()), 1);
        qtySpinner.setEditable(true);

        if (isInd) {
            List<IndividualAssetDto> candidates = store.getAssets().stream()
                    .filter(a -> a.responsibleDepartmentId() == null)
                    .filter(a -> l.assetTypeId() == null || a.assetTypeId() == l.assetTypeId())
                    .filter(a -> a.derivedAvailability().allocationEligibility() == et.edu.dbu.iams.contracts.AllocationEligibility.AVAILABLE)
                    .toList();
            assetList.setItems(FXCollections.observableArrayList(candidates));
            assetList.setCellFactory(lv -> new javafx.scene.control.ListCell<>() {
                @Override
                protected void updateItem(IndividualAssetDto item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null : ReferenceDataStore.formatAssetOption(item));
                }
            });
            UiSupport.addFormRow(grid, 0, "Available Assets", assetList, "Hold Ctrl to select multiple items (up to " + l.remainingQuantity() + ").");
        } else {
            List<QuantityStockBucketDto> buckets = store.getStockBuckets().stream()
                    .filter(b -> b.responsibleDepartmentId() == null && b.availableQuantity() > 0)
                    .filter(b -> l.assetTypeId() == null || b.assetTypeId() == l.assetTypeId())
                    .toList();
            UiSupport.populatePicker(bucketPicker, buckets, QuantityStockBucketDto::bucketId,
                    ReferenceDataStore::formatBucketOption, false);
            if (!buckets.isEmpty()) bucketPicker.getSelectionModel().selectFirst();
            UiSupport.addFormRow(grid, 0, "Source Stock", bucketPicker, null);
            UiSupport.addFormRow(grid, 1, "Quantity to Hold", qtySpinner, "Remaining approved: " + l.remainingQuantity());
        }

        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, "Reserve Central Pool Assets",
                d.summary().requestCode() + " - Line " + l.lineNumber() + ": " + l.assetTypeName(),
                grid, "Create Reservation", false);
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;

        CreateProvisionReservationRequest req;
        if (isInd) {
            List<Long> ids = assetList.getSelectionModel().getSelectedItems().stream()
                    .map(IndividualAssetDto::assetId).toList();
            if (ids.isEmpty()) { showLocalError("Select at least one asset to reserve."); return; }
            req = new CreateProvisionReservationRequest(d.summary().version(),
                    ProvisionReservationKind.INDIVIDUAL_ASSETS, ids, null, null, null);
        } else {
            Long bId = UiSupport.selectedIdOrNull(bucketPicker);
            if (bId == null) { showLocalError("Select a stock bucket."); return; }
            req = new CreateProvisionReservationRequest(d.summary().version(),
                    ProvisionReservationKind.QUANTITY_STOCK, List.of(), bId, qtySpinner.getValue(), null);
        }
        loadingStart.accept("Creating reservation...");
        httpClient.createProvisionReservation(d.summary().requestId(), l.provisionRequestLineId(), req)
                .handle((created, err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                        else {
                            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn,
                                    "Reserved via " + created.summary().reservationCode());
                            refreshAllAsync();
                        }
                        loadingEnd.accept("Done.");
                    });
                    return null;
                });
    }

    private void openFulfillDialog(ProvisionRequestDetailDto d, ProvisionRequestLineDto l) {
        ReferenceDataStore store = ensureRefStore();
        boolean isInd = l.inventoryMode() == InventoryMode.INDIVIDUALLY_TRACKED;
        GridPane grid = UiSupport.createFormGrid();

        ComboBox<UiSupport.EntityOption<LocationDto>> locPicker = UiSupport.createEntityPicker("Target location...", 340);
        UiSupport.populatePicker(locPicker, store.activeLocations(), LocationDto::locationId,
                loc -> loc.name() + " (" + loc.code() + ")", false);
        if (!locPicker.getItems().isEmpty()) locPicker.getSelectionModel().selectFirst();

        ComboBox<UiSupport.EntityOption<UserSummaryDto>> custPicker = UiSupport.createEntityPicker("Custodian (optional)...", 340);
        UiSupport.populatePickerWithNone(custPicker, "None (department pool)",
                store.activeCustodiansForDepartment(d.summary().primaryDepartmentId()),
                UserSummaryDto::userId, ReferenceDataStore::formatUserOption, false);

        List<ProvisionReservationSummaryDto> openRes = d.reservations().stream()
                .filter(r -> r.provisionRequestLineId() == l.provisionRequestLineId())
                .filter(r -> r.state() == ProvisionReservationState.ACTIVE
                        || r.state() == ProvisionReservationState.EXTENDED
                        || r.state() == ProvisionReservationState.PARTIALLY_FULFILLED)
                .toList();
        ComboBox<UiSupport.EntityOption<ProvisionReservationSummaryDto>> resPicker =
                UiSupport.createEntityPicker("Direct fulfillment (no reservation)", 340);
        UiSupport.populatePickerWithNone(resPicker, "Direct from unreserved pool",
                openRes, ProvisionReservationSummaryDto::reservationId,
                r -> r.reservationCode() + " (" + r.unfulfilledReservedQuantity() + " open)", false);

        ListView<IndividualAssetDto> assetList = new ListView<>();
        assetList.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        assetList.setPrefHeight(130);
        ComboBox<UiSupport.EntityOption<QuantityStockBucketDto>> bucketPicker =
                UiSupport.createEntityPicker("Source stock bucket...", 340);
        Spinner<Integer> qtySpinner = new Spinner<>(1, Math.max(1, l.remainingQuantity()), 1);
        qtySpinner.setEditable(true);
        TextField noteField = new TextField();
        noteField.setPromptText("Optional delivery note");

        int row = 0;
        UiSupport.addFormRow(grid, row++, "From Reservation", resPicker, null);
        UiSupport.addFormRow(grid, row++, "Destination Location *", locPicker, null);
        if (isInd) {
            UiSupport.addFormRow(grid, row++, "Custodian", custPicker, null);
            List<IndividualAssetDto> candidates = store.getAssets().stream()
                    .filter(a -> a.responsibleDepartmentId() == null)
                    .filter(a -> a.operationalState() == et.edu.dbu.iams.contracts.OperationalState.IN_SERVICE)
                    .filter(a -> !a.reviewerHoldActive())
                    .filter(a -> l.assetTypeId() == null || a.assetTypeId() == l.assetTypeId())
                    .toList();
            assetList.setItems(FXCollections.observableArrayList(candidates));
            assetList.setCellFactory(lv -> new javafx.scene.control.ListCell<>() {
                @Override
                protected void updateItem(IndividualAssetDto item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null : ReferenceDataStore.formatAssetOption(item));
                }
            });
            UiSupport.addFormRow(grid, row++, "Assets to Deliver", assetList, "Select asset(s) to allocate to " + d.summary().primaryDepartmentName() + ".");
        } else {
            List<QuantityStockBucketDto> buckets = store.getStockBuckets().stream()
                    .filter(b -> b.responsibleDepartmentId() == null && b.onHandQuantity() > 0)
                    .filter(b -> l.assetTypeId() == null || b.assetTypeId() == l.assetTypeId())
                    .toList();
            UiSupport.populatePicker(bucketPicker, buckets, QuantityStockBucketDto::bucketId,
                    ReferenceDataStore::formatBucketOption, false);
            if (!buckets.isEmpty()) bucketPicker.getSelectionModel().selectFirst();
            UiSupport.addFormRow(grid, row++, "Source Stock Bucket", bucketPicker, null);
            UiSupport.addFormRow(grid, row++, "Quantity to Deliver", qtySpinner, "Remaining approved: " + l.remainingQuantity());
        }
        UiSupport.addFormRow(grid, row, "Note", noteField, null);

        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, "Fulfill Request Line",
                d.summary().requestCode() + " - Line " + l.lineNumber() + ": " + l.assetTypeName(),
                grid, "Confirm Fulfillment", false);
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;

        Long locId = UiSupport.selectedIdOrNull(locPicker);
        if (locId == null) { showLocalError("Select a destination location."); return; }
        ProvisionReservationSummaryDto chosenRes = resPicker.getValue() != null ? resPicker.getValue().value() : null;
        Long resId = chosenRes != null ? chosenRes.reservationId() : null;
        Long resVer = chosenRes != null ? chosenRes.version() : null;

        CreateProvisionFulfillmentRequest req;
        if (isInd) {
            List<Long> ids = assetList.getSelectionModel().getSelectedItems().stream()
                    .map(IndividualAssetDto::assetId).toList();
            if (ids.isEmpty()) { showLocalError("Select at least one asset."); return; }
            req = new CreateProvisionFulfillmentRequest(d.summary().version(), resId, resVer,
                    ProvisionReservationKind.INDIVIDUAL_ASSETS, locId, UiSupport.selectedIdOrNull(custPicker),
                    ids, null, null, null, optional(noteField.getText()));
        } else {
            Long bId = UiSupport.selectedIdOrNull(bucketPicker);
            if (bId == null) { showLocalError("Select a source stock bucket."); return; }
            req = new CreateProvisionFulfillmentRequest(d.summary().version(), resId, resVer,
                    ProvisionReservationKind.QUANTITY_STOCK, locId, null, List.of(),
                    bId, qtySpinner.getValue(), null, optional(noteField.getText()));
        }
        loadingStart.accept("Fulfilling line...");
        httpClient.fulfillProvisionLine(d.summary().requestId(), l.provisionRequestLineId(), req)
                .handle((result, err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                        else {
                            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn,
                                    "Fulfilled " + result.fulfillment().fulfillmentCode()
                                            + " (Batch " + result.bulkAllocationBatch().batchCode() + ")");
                            refreshAllAsync();
                        }
                        loadingEnd.accept("Done.");
                    });
                    return null;
                });
    }

    private void decideStage1(ProvisionRequestDetailDto d, ProvisionDecision dec, boolean requiredReason) {
        openSimpleReasonDialog("Supervisor: " + UiSupport.humanize(dec),
                d.summary().requestCode() + " - " + d.summary().title(),
                requiredReason ? "Reason *" : "Comment (optional)", requiredReason,
                reason -> runMutation("Saving decision...",
                        () -> httpClient.decideProvisionStage1(d.summary().requestId(),
                                new Stage1DecisionRequest(d.summary().version(), dec, requiredReason ? reason : optional(reason))),
                        res -> "Supervisor decision saved: " + UiSupport.humanize(res.summary().approvalState())));
    }

    private void decideStage2(ProvisionRequestDetailDto d, ProvisionDecision dec, boolean requiredReason) {
        openSimpleReasonDialog("Asset Manager: " + UiSupport.humanize(dec),
                d.summary().requestCode() + " - " + d.summary().title(),
                requiredReason ? "Reason *" : "Comment (optional)", requiredReason,
                reason -> runMutation("Saving decision...",
                        () -> httpClient.decideProvisionStage2(d.summary().requestId(),
                                new Stage2DecisionRequest(d.summary().version(), dec, requiredReason ? reason : optional(reason), List.of())),
                        res -> "Asset Manager decision saved: " + UiSupport.humanize(res.summary().approvalState())));
    }

    private void openSimpleReasonDialog(
            String title, String subtitle, String fieldLabel, boolean required, Consumer<String> onConfirm
    ) {
        TextArea reason = new TextArea();
        reason.setPrefRowCount(3);
        reason.setPromptText(required ? "Enter reason..." : "Optional note...");
        GridPane g = UiSupport.createFormGrid();
        UiSupport.addFormRow(g, 0, fieldLabel, reason, null);
        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(rootScroll, title, subtitle, g, "Confirm",
                title.toLowerCase().contains("reject") || title.toLowerCase().contains("cancel"));
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isPresent() && res.get().getButtonData() == ButtonBar.ButtonData.OK_DONE) {
            if (required && (reason.getText() == null || reason.getText().isBlank())) {
                showLocalError("A reason is required for this action.");
                return;
            }
            onConfirm.accept(reason.getText().trim());
        }
    }

    private ReferenceDataStore ensureRefStore() {
        ReferenceDataStore s = refStore != null ? refStore : new ReferenceDataStore();
        s.setHttpClient(httpClient);
        return s;
    }

    private Button mkBtn(String text, String styleClass, Runnable action) {
        Button b = new Button(text);
        b.getStyleClass().add(styleClass);
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setOnAction(e -> action.run());
        return b;
    }

    private void showLocalError(String msg) {
        DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, new IllegalArgumentException(msg));
    }

    private void runMutation(
            String msg,
            java.util.function.Supplier<java.util.concurrent.CompletableFuture<ProvisionRequestDetailDto>> action,
            java.util.function.Function<ProvisionRequestDetailDto, String> successMsg
    ) {
        if (httpClient == null || !mutationInFlight.compareAndSet(false, true)) return;
        loadingStart.accept(msg);
        action.get().handle((detail, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                mutationInFlight.set(false);
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                } else {
                    applyDetail(detail);
                    DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn, successMsg.apply(detail));
                    refreshAllAsync();
                }
                loadingEnd.accept("Done.");
            });
            return null;
        });
    }

    private static String optional(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static <T> TableColumn<T, String> col(String title, java.util.function.Function<T, String> extractor) {
        TableColumn<T, String> c = new TableColumn<>(title);
        c.setCellValueFactory(d -> new SimpleStringProperty(extractor.apply(d.getValue())));
        return c;
    }
}
