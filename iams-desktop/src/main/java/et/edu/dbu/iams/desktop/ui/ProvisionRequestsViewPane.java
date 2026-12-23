package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.CancelProvisionRequest;
import et.edu.dbu.iams.contracts.CancelUnfulfilledRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.CreateProvisionFulfillmentRequest;
import et.edu.dbu.iams.contracts.CreateProvisionRequest;
import et.edu.dbu.iams.contracts.CreateProvisionReservationRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.ProposedTypeResolutionAction;
import et.edu.dbu.iams.contracts.ProvisionApprovalState;
import et.edu.dbu.iams.contracts.ProvisionDecision;
import et.edu.dbu.iams.contracts.ProvisionFulfillmentState;
import et.edu.dbu.iams.contracts.ProvisionLineKind;
import et.edu.dbu.iams.contracts.ProvisionRequestDetailDto;
import et.edu.dbu.iams.contracts.ProvisionRequestLineDto;
import et.edu.dbu.iams.contracts.ProvisionRequestLineInput;
import et.edu.dbu.iams.contracts.ProvisionRequestSummaryDto;
import et.edu.dbu.iams.contracts.ProvisionReservationKind;
import et.edu.dbu.iams.contracts.ResolveProposedTypeRequest;
import et.edu.dbu.iams.contracts.SetProvisionPriorityRequest;
import et.edu.dbu.iams.contracts.Stage1DecisionRequest;
import et.edu.dbu.iams.contracts.Stage2DecisionRequest;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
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
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * M06 Resource Provisioning & Fulfillment desktop workspace.
 * Supports creating/submitting requests, Stage 1/2 3-person SoD approvals,
 * proposed Asset Type resolution, priority ranking, reservations, fulfillment, and partial cancel.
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
    private final CheckBox pendingPropCheck = new CheckBox("Pending proposals only");
    private final CheckBox mineOnlyCheck = new CheckBox("Mine only");

    private final Label detailHeaderLabel = new Label("Select a provision request to inspect details and actions.");
    private final TextArea historyArea = new TextArea();

    // Draft composer
    private final TextField newDeptIdField = new TextField();
    private final TextField newTitleField = new TextField();
    private final TextField newJustField = new TextField();
    private final ComboBox<ProvisionLineKind> newLineKindBox = new ComboBox<>(FXCollections.observableArrayList(ProvisionLineKind.values()));
    private final TextField newTypeIdField = new TextField();
    private final TextField newPropNameField = new TextField();
    private final TextField newQtyField = new TextField("1");
    private final Button createDraftBtn = new Button("Create Draft");

    // Workflow action controls
    private final TextField reasonField = new TextField();
    private final TextField priorityRankField = new TextField();
    private final TextField resolveAssetTypeIdField = new TextField();
    private final TextField resolveNewCatIdField = new TextField();
    private final TextField approvedQtyField = new TextField();
    private final TextField targetLocIdField = new TextField();
    private final TextField targetCustIdField = new TextField();
    private final TextField assetIdsOrBucketField = new TextField();
    private final TextField actionQtyField = new TextField();
    private final TextField reservationIdField = new TextField();
    private final TextField reservationVersionField = new TextField();

    private final VBox createPanel = new VBox(8);
    private final VBox stage1Panel = new VBox(6);
    private final VBox stage2Panel = new VBox(6);

    private IamsHttpClient httpClient;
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
        container.setPadding(new Insets(18));
        container.getStyleClass().add("content-card");

        Label heading = new Label("Resource Provisioning & Fulfillment");
        heading.getStyleClass().add("section-heading");
        Label subtitle = new Label("Single-department multi-line requests, 3-person 2-stage SoD approvals, reservations, and staged fulfillment.");
        subtitle.getStyleClass().add("muted-text");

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
        stateFilter.setPromptText("All States");
        searchField.setPromptText("Search code or title...");
        Button refreshBtn = new Button("Search / Refresh");
        refreshBtn.getStyleClass().add("action-button");
        refreshBtn.setOnAction(e -> refreshAllAsync());
        DesktopErrorSupport.bindEnter(this::refreshAllAsync, searchField);
        HBox filterBar = new HBox(8, stateFilter, searchField, pendingPropCheck, mineOnlyCheck, refreshBtn);

        buildRequestTable();
        buildLineTable();
        buildCreatePanel();
        buildActionPanels();

        historyArea.setEditable(false);
        historyArea.setPrefRowCount(4);
        historyArea.setPromptText("Approval, proposal, cancellation, and fulfillment history...");

        container.getChildren().addAll(
                heading, subtitle, feedbackBar, filterBar, requestTable,
                detailHeaderLabel, lineTable,
                createPanel, stage1Panel, stage2Panel,
                new Label("Audit / Cycle History:"), historyArea
        );
        rootScroll = new ScrollPane(container);
        rootScroll.setFitToWidth(true);
    }

    public Node getView() {
        return rootScroll;
    }

    public void setHttpClient(IamsHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public void setCapabilities(boolean canCreate, boolean canStage1, boolean canStage2, boolean canFulfill) {
        this.canCreate = canCreate;
        this.canStage1 = canStage1;
        this.canStage2 = canStage2;
        this.canFulfill = canFulfill;
        createPanel.setVisible(canCreate);
        createPanel.setManaged(canCreate);
        stage1Panel.setVisible(canStage1);
        stage1Panel.setManaged(canStage1);
        stage2Panel.setVisible(canStage2 || canFulfill);
        stage2Panel.setManaged(canStage2 || canFulfill);
    }

    private void buildRequestTable() {
        requestTable.setPrefHeight(190);
        TableColumn<ProvisionRequestSummaryDto, String> cCode = col("Code", r -> r.requestCode());
        TableColumn<ProvisionRequestSummaryDto, String> cDept = col("Department", r -> r.primaryDepartmentName());
        TableColumn<ProvisionRequestSummaryDto, String> cTitle = col("Title", r -> r.title());
        TableColumn<ProvisionRequestSummaryDto, String> cApp = col("Approval State", r -> r.approvalState().name());
        TableColumn<ProvisionRequestSummaryDto, String> cFul = col("Fulfillment State", r -> r.fulfillmentState().name());
        TableColumn<ProvisionRequestSummaryDto, String> cPrio = col("Priority", r -> r.priorityRank() != null ? "#" + r.priorityRank() : "-");
        TableColumn<ProvisionRequestSummaryDto, String> cQty = col("App/Res/Ful/Can/Rem",
                r -> r.totalApprovedQuantity() + "/" + r.totalReservedQuantity() + "/"
                        + r.totalFulfilledQuantity() + "/" + r.totalCancelledQuantity() + "/" + r.totalRemainingQuantity());
        TableColumn<ProvisionRequestSummaryDto, String> cProp = col("Pending Prop", r -> r.hasPendingProposedTypes() ? "YES" : "No");
        requestTable.getColumns().addAll(List.of(cCode, cDept, cTitle, cApp, cFul, cPrio, cQty, cProp));
        requestTable.getSelectionModel().selectedItemProperty().addListener((obs, old, item) -> {
            if (item != null) {
                loadDetailAsync(item.requestId());
            }
        });
    }

    private void buildLineTable() {
        lineTable.setPrefHeight(140);
        TableColumn<ProvisionRequestLineDto, String> cNum = col("#", l -> String.valueOf(l.lineNumber()));
        TableColumn<ProvisionRequestLineDto, String> cKind = col("Kind", l -> l.lineKind().name());
        TableColumn<ProvisionRequestLineDto, String> cType = col("Type / Proposed",
                l -> l.assetTypeName() != null ? l.assetTypeName() + " (ID:" + l.assetTypeId() + ")"
                        : (l.proposedTypeName() != null ? "[PROP] " + l.proposedTypeName() : "-"));
        TableColumn<ProvisionRequestLineDto, String> cPropSt = col("Prop Status", l -> l.proposedTypeStatus().name());
        TableColumn<ProvisionRequestLineDto, String> cQty = col("Req/App/Res/Ful/Can/Rem",
                l -> l.requestedQuantity() + "/" + l.approvedQuantity() + "/" + l.reservedQuantity()
                        + "/" + l.fulfilledQuantity() + "/" + l.cancelledQuantity() + "/" + l.remainingQuantity());
        TableColumn<ProvisionRequestLineDto, String> cState = col("Line State", l -> l.lineFulfillmentState().name());
        TableColumn<ProvisionRequestLineDto, String> cEst = col("Historical Cost Est.",
                l -> l.historicalCostEstimate() != null
                        ? l.historicalCostEstimate().unitCost() + " " + l.historicalCostEstimate().currency()
                        + " (" + l.historicalCostEstimate().acquisitionCode() + ")"
                        : "None");
        lineTable.getColumns().addAll(List.of(cNum, cKind, cType, cPropSt, cQty, cState, cEst));
    }

    private void buildCreatePanel() {
        createPanel.getStyleClass().add("form-panel");
        createPanel.setPadding(new Insets(10));
        Label h = new Label("Create Draft / Requester Actions");
        h.getStyleClass().add("form-heading");

        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(6);
        newDeptIdField.setPromptText("Dept ID");
        newTitleField.setPromptText("Request title");
        newJustField.setPromptText("Justification");
        newLineKindBox.setValue(ProvisionLineKind.CATALOGUE_TYPE);
        newTypeIdField.setPromptText("Asset Type ID");
        newPropNameField.setPromptText("Proposed type name");
        newQtyField.setPromptText("Qty");

        g.add(new Label("Department ID:"), 0, 0); g.add(newDeptIdField, 1, 0);
        g.add(new Label("Title:"), 2, 0); g.add(newTitleField, 3, 0);
        g.add(new Label("Justification:"), 0, 1); g.add(newJustField, 1, 1, 3, 1);
        g.add(new Label("Line Kind:"), 0, 2); g.add(newLineKindBox, 1, 2);
        g.add(new Label("Asset Type ID:"), 2, 2); g.add(newTypeIdField, 3, 2);
        g.add(new Label("Proposed Name:"), 0, 3); g.add(newPropNameField, 1, 3);
        g.add(new Label("Quantity:"), 2, 3); g.add(newQtyField, 3, 3);

        createDraftBtn.getStyleClass().add("action-button");
        createDraftBtn.setOnAction(e -> handleCreateDraft());
        Button submitBtn = new Button("Submit Selected");
        submitBtn.setOnAction(e -> handleSubmitOrResubmit(false));
        Button resubmitBtn = new Button("Resubmit (After Clarify)");
        resubmitBtn.setOnAction(e -> handleSubmitOrResubmit(true));
        Button copyBtn = new Button("Copy Rejected -> Draft");
        copyBtn.setOnAction(e -> handleCopyRejected());
        Button cancelPreBtn = new Button("Cancel Pre-Approval");
        cancelPreBtn.setOnAction(e -> handleCancelPreApproval());
        Button cancelUnfulfBtn = new Button("Cancel Unfulfilled Line Qty");
        cancelUnfulfBtn.setOnAction(e -> handleCancelUnfulfilled());

        createPanel.getChildren().addAll(h, g,
                new HBox(8, createDraftBtn, submitBtn, resubmitBtn, copyBtn, cancelPreBtn, cancelUnfulfBtn));
    }

    private void buildActionPanels() {
        reasonField.setPromptText("Mandatory reason / note for decisions, clarifications, rejections, cancellations");

        stage1Panel.getStyleClass().add("form-panel");
        stage1Panel.setPadding(new Insets(10));
        Label h1 = new Label("Stage 1 - Department Supervisor Review");
        h1.getStyleClass().add("form-heading");
        Button s1Approve = noTruncate(new Button("S1 Approve"));
        s1Approve.getStyleClass().add("action-button");
        s1Approve.setOnAction(e -> handleStage1(ProvisionDecision.APPROVE));
        Button s1Clarify = noTruncate(new Button("S1 Needs Clarification"));
        s1Clarify.setOnAction(e -> handleStage1(ProvisionDecision.NEEDS_CLARIFICATION));
        Button s1Reject = noTruncate(new Button("S1 Reject"));
        s1Reject.setOnAction(e -> handleStage1(ProvisionDecision.REJECT));
        FlowPane s1Row = new FlowPane(8, 8, s1Approve, s1Clarify, s1Reject);
        stage1Panel.getChildren().addAll(h1, s1Row);

        stage2Panel.getStyleClass().add("form-panel");
        stage2Panel.setPadding(new Insets(12));
        stage2Panel.setSpacing(10);
        Label h2 = new Label("Stage 2 - Asset Manager Review, Proposals, Reservations & Fulfillment");
        h2.getStyleClass().add("form-heading");

        priorityRankField.setPromptText("Priority #");
        priorityRankField.setPrefWidth(100);
        resolveAssetTypeIdField.setPromptText("Map Asset Type ID");
        resolveAssetTypeIdField.setPrefWidth(160);
        resolveNewCatIdField.setPromptText("New Type Category ID");
        resolveNewCatIdField.setPrefWidth(170);
        approvedQtyField.setPromptText("Approved Qty (blank = full)");
        approvedQtyField.setPrefWidth(200);
        targetLocIdField.setPromptText("Target Location ID");
        targetLocIdField.setPrefWidth(150);
        targetCustIdField.setPromptText("Custodian User ID (opt)");
        targetCustIdField.setPrefWidth(180);
        assetIdsOrBucketField.setPromptText("Asset IDs (e.g. 1,2) OR Bucket ID");
        assetIdsOrBucketField.setPrefWidth(240);
        actionQtyField.setPromptText("Stock Qty");
        actionQtyField.setPrefWidth(105);
        reservationIdField.setPromptText("Reservation ID (opt)");
        reservationIdField.setPrefWidth(155);
        reservationVersionField.setPromptText("Reservation Ver");
        reservationVersionField.setPrefWidth(130);

        Button mapPropBtn = noTruncate(new Button("Map Proposal"));
        mapPropBtn.setOnAction(e -> handleResolveProposal(ProposedTypeResolutionAction.MAP_TO_EXISTING_TYPE));
        Button createPropBtn = noTruncate(new Button("Create New Type"));
        createPropBtn.setOnAction(e -> handleResolveProposal(ProposedTypeResolutionAction.CREATE_NEW_TYPE));
        Button rejectPropBtn = noTruncate(new Button("Reject Proposal Line"));
        rejectPropBtn.setOnAction(e -> handleResolveProposal(ProposedTypeResolutionAction.REJECT));

        Button s2Approve = noTruncate(new Button("S2 Full Approve"));
        s2Approve.getStyleClass().add("action-button");
        s2Approve.setOnAction(e -> handleStage2(ProvisionDecision.APPROVE));
        Button s2Partial = noTruncate(new Button("S2 Partial Approve (Line)"));
        s2Partial.setOnAction(e -> handleStage2(ProvisionDecision.PARTIAL_APPROVE));
        Button s2Clarify = noTruncate(new Button("S2 Clarify"));
        s2Clarify.setOnAction(e -> handleStage2(ProvisionDecision.NEEDS_CLARIFICATION));
        Button s2Reject = noTruncate(new Button("S2 Reject"));
        s2Reject.setOnAction(e -> handleStage2(ProvisionDecision.REJECT));
        Button prioBtn = noTruncate(new Button("Set Priority Rank"));
        prioBtn.setOnAction(e -> handleSetPriority());

        Button reserveIndBtn = noTruncate(new Button("Reserve Individual"));
        reserveIndBtn.setOnAction(e -> handleReserve(ProvisionReservationKind.INDIVIDUAL_ASSETS));
        Button reserveStkBtn = noTruncate(new Button("Reserve Stock"));
        reserveStkBtn.setOnAction(e -> handleReserve(ProvisionReservationKind.QUANTITY_STOCK));
        Button fulfillIndBtn = noTruncate(new Button("Fulfill Individual"));
        fulfillIndBtn.getStyleClass().add("action-button");
        fulfillIndBtn.setOnAction(e -> handleFulfill(ProvisionReservationKind.INDIVIDUAL_ASSETS));
        Button fulfillStkBtn = noTruncate(new Button("Fulfill Stock"));
        fulfillStkBtn.getStyleClass().add("action-button");
        fulfillStkBtn.setOnAction(e -> handleFulfill(ProvisionReservationKind.QUANTITY_STOCK));

        Label propLabel = new Label("1. Proposed Asset Type Resolution (only for pending proposal lines):");
        propLabel.getStyleClass().add("status-key");
        FlowPane propRow = new FlowPane(8, 8, resolveAssetTypeIdField, resolveNewCatIdField,
                mapPropBtn, createPropBtn, rejectPropBtn);

        Label s2Label = new Label("2. Stage 2 Decision & Priority:");
        s2Label.getStyleClass().add("status-key");
        FlowPane s2Row = new FlowPane(8, 8, approvedQtyField, s2Approve, s2Partial, s2Clarify, s2Reject,
                priorityRankField, prioBtn);

        Label fulfLabel = new Label("3. Reserve or Fulfill from Central Pool (after approval):");
        fulfLabel.getStyleClass().add("status-key");
        FlowPane fulfInputs = new FlowPane(8, 8, assetIdsOrBucketField, actionQtyField, targetLocIdField,
                targetCustIdField, reservationIdField, reservationVersionField);
        FlowPane fulfButtons = new FlowPane(8, 8, reserveIndBtn, reserveStkBtn, fulfillIndBtn, fulfillStkBtn);

        HBox reasonRow = new HBox(8, new Label("Reason / Note:"), reasonField);
        HBox.setHgrow(reasonField, Priority.ALWAYS);

        stage2Panel.getChildren().addAll(
                h2, reasonRow,
                propLabel, propRow,
                s2Label, s2Row,
                fulfLabel, fulfInputs, fulfButtons
        );
    }

    private static Button noTruncate(Button button) {
        button.setMinWidth(Region.USE_PREF_SIZE);
        return button;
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
        detailHeaderLabel.setText(s.requestCode() + " | Dept: " + s.primaryDepartmentName()
                + " | Approval: " + s.approvalState() + " (Cycle " + s.approvalCycle() + ")"
                + " | Fulfillment: " + s.fulfillmentState()
                + " | v" + s.version()
                + (s.priorityRank() != null ? " | Priority #" + s.priorityRank() : ""));
        lineRows.setAll(detail.lines());
        StringBuilder sb = new StringBuilder();
        detail.approvalHistory().forEach(h -> sb.append("[C").append(h.approvalCycle()).append("] ")
                .append(h.actionSlot()).append(": ").append(h.decision())
                .append(" (").append(h.fromState()).append(" -> ").append(h.toState()).append(") by ")
                .append(h.actorDisplayName())
                .append(h.reason() != null ? " - " + h.reason() : "").append("\n"));
        detail.fulfillments().forEach(f -> sb.append("[FULFILL] ").append(f.fulfillmentCode())
                .append(" batch=").append(f.bulkAllocationBatchCode())
                .append(" qty=").append(f.quantityFulfilled()).append("\n"));
        historyArea.setText(sb.toString());
    }

    private void handleCreateDraft() {
        if (httpClient == null || !mutationInFlight.compareAndSet(false, true)) return;
        try {
            long deptId = DesktopErrorSupport.parsePositiveLong(newDeptIdField.getText(), "Department ID");
            int qty = DesktopErrorSupport.parsePositiveInt(newQtyField.getText(), "Quantity");
            ProvisionLineKind kind = newLineKindBox.getValue();
            ProvisionRequestLineInput line = kind == ProvisionLineKind.CATALOGUE_TYPE
                    ? new ProvisionRequestLineInput(null, kind,
                    DesktopErrorSupport.parsePositiveLong(newTypeIdField.getText(), "Asset Type ID"),
                    null, null, null, null, null, null, qty, null)
                    : new ProvisionRequestLineInput(null, kind, null, null,
                    newPropNameField.getText(), null, null, InventoryMode.INDIVIDUALLY_TRACKED, null, qty, null);
            CreateProvisionRequest req = new CreateProvisionRequest(
                    deptId, newTitleField.getText(), newJustField.getText(), null, List.of(line));
            runMutation("Creating draft...", () -> httpClient.createProvisionRequest(req),
                    d -> "Draft created: " + d.summary().requestCode());
        } catch (IllegalArgumentException ex) {
            mutationInFlight.set(false);
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, ex);
        }
    }

    private void handleSubmitOrResubmit(boolean resubmit) {
        ProvisionRequestDetailDto d = requireSelected();
        if (d == null || !mutationInFlight.compareAndSet(false, true)) return;
        runMutation(resubmit ? "Resubmitting..." : "Submitting...",
                () -> resubmit
                        ? httpClient.resubmitProvisionRequest(d.summary().requestId(), d.summary().version(), DesktopErrorSupport.optionalText(reasonField.getText()))
                        : httpClient.submitProvisionRequest(d.summary().requestId(), d.summary().version(), DesktopErrorSupport.optionalText(reasonField.getText())),
                res -> (resubmit ? "Resubmitted " : "Submitted ") + res.summary().requestCode());
    }

    private void handleCopyRejected() {
        ProvisionRequestDetailDto d = requireSelected();
        if (d == null || !mutationInFlight.compareAndSet(false, true)) return;
        runMutation("Copying rejected request...",
                () -> httpClient.copyRejectedProvisionRequest(d.summary().requestId()),
                res -> "Copied into new draft: " + res.summary().requestCode());
    }

    private void handleCancelPreApproval() {
        ProvisionRequestDetailDto d = requireSelected();
        if (d == null || !mutationInFlight.compareAndSet(false, true)) return;
        runMutation("Cancelling request...",
                () -> httpClient.cancelProvisionRequest(d.summary().requestId(),
                        new CancelProvisionRequest(d.summary().version(), reasonField.getText())),
                res -> "Cancelled " + res.summary().requestCode());
    }

    private void handleCancelUnfulfilled() {
        ProvisionRequestDetailDto d = requireSelected();
        ProvisionRequestLineDto l = requireSelectedLine();
        if (d == null || l == null || !mutationInFlight.compareAndSet(false, true)) return;
        try {
            int qty = DesktopErrorSupport.parsePositiveInt(actionQtyField.getText(), "Cancel Qty");
            runMutation("Cancelling unfulfilled quantity...",
                    () -> httpClient.cancelUnfulfilledProvision(d.summary().requestId(),
                            new CancelUnfulfilledRequest(d.summary().version(), reasonField.getText(),
                                    List.of(new CancelUnfulfilledRequest.LineCancellationInput(l.provisionRequestLineId(), qty)))),
                    res -> "Cancelled " + qty + " unfulfilled unit(s) on " + res.summary().requestCode());
        } catch (IllegalArgumentException ex) {
            mutationInFlight.set(false);
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, ex);
        }
    }

    private void handleStage1(ProvisionDecision decision) {
        ProvisionRequestDetailDto d = requireSelected();
        if (d == null || !mutationInFlight.compareAndSet(false, true)) return;
        runMutation("Saving Stage 1 decision...",
                () -> httpClient.decideProvisionStage1(d.summary().requestId(),
                        new Stage1DecisionRequest(d.summary().version(), decision, DesktopErrorSupport.optionalText(reasonField.getText()))),
                res -> "Stage 1 saved: " + res.summary().approvalState());
    }

    private void handleResolveProposal(ProposedTypeResolutionAction action) {
        ProvisionRequestDetailDto d = requireSelected();
        ProvisionRequestLineDto l = requireSelectedLine();
        if (d == null || l == null || !mutationInFlight.compareAndSet(false, true)) return;
        try {
            Long existingId = action == ProposedTypeResolutionAction.MAP_TO_EXISTING_TYPE
                    ? DesktopErrorSupport.parsePositiveLong(resolveAssetTypeIdField.getText(), "Map Asset Type ID") : null;
            CreateAssetTypeRequest newType = null;
            if (action == ProposedTypeResolutionAction.CREATE_NEW_TYPE) {
                long catId = DesktopErrorSupport.parsePositiveLong(resolveNewCatIdField.getText(), "New Type Category ID");
                newType = new CreateAssetTypeRequest(catId, null, l.proposedTypeName(), l.proposedManufacturer(),
                        l.proposedModel(), l.proposedSpecifications(),
                        l.proposedInventoryMode() != null ? l.proposedInventoryMode() : InventoryMode.INDIVIDUALLY_TRACKED,
                        false, false);
            }
            ResolveProposedTypeRequest req = new ResolveProposedTypeRequest(
                    d.summary().version(), action, DesktopErrorSupport.optionalText(reasonField.getText()), existingId, newType);
            runMutation("Resolving proposed type...",
                    () -> httpClient.resolveProvisionProposal(d.summary().requestId(), l.provisionRequestLineId(), req),
                    res -> "Proposal resolved: " + action);
        } catch (IllegalArgumentException ex) {
            mutationInFlight.set(false);
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, ex);
        }
    }

    private void handleStage2(ProvisionDecision decision) {
        ProvisionRequestDetailDto d = requireSelected();
        if (d == null || !mutationInFlight.compareAndSet(false, true)) return;
        try {
            List<Stage2DecisionRequest.Stage2LineDecision> lineDecisions = List.of();
            if (decision == ProvisionDecision.PARTIAL_APPROVE) {
                ProvisionRequestLineDto l = requireSelectedLine();
                if (l == null) { mutationInFlight.set(false); return; }
                int appQty = Integer.parseInt(approvedQtyField.getText().trim());
                lineDecisions = List.of(new Stage2DecisionRequest.Stage2LineDecision(l.provisionRequestLineId(), appQty));
            }
            Stage2DecisionRequest req = new Stage2DecisionRequest(
                    d.summary().version(), decision, DesktopErrorSupport.optionalText(reasonField.getText()), lineDecisions);
            runMutation("Saving Stage 2 decision...",
                    () -> httpClient.decideProvisionStage2(d.summary().requestId(), req),
                    res -> "Stage 2 saved: " + res.summary().approvalState());
        } catch (IllegalArgumentException ex) {
            mutationInFlight.set(false);
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, ex);
        }
    }

    private void handleSetPriority() {
        ProvisionRequestDetailDto d = requireSelected();
        if (d == null || !mutationInFlight.compareAndSet(false, true)) return;
        try {
            int rank = DesktopErrorSupport.parsePositiveInt(priorityRankField.getText(), "Priority Rank");
            runMutation("Setting priority rank...",
                    () -> httpClient.setProvisionPriority(d.summary().requestId(),
                            new SetProvisionPriorityRequest(d.summary().version(), rank, reasonField.getText())),
                    res -> "Priority updated to #" + res.summary().priorityRank());
        } catch (IllegalArgumentException ex) {
            mutationInFlight.set(false);
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, ex);
        }
    }

    private void handleReserve(ProvisionReservationKind kind) {
        ProvisionRequestDetailDto d = requireSelected();
        ProvisionRequestLineDto l = requireSelectedLine();
        if (d == null || l == null || !mutationInFlight.compareAndSet(false, true)) return;
        try {
            CreateProvisionReservationRequest req = kind == ProvisionReservationKind.INDIVIDUAL_ASSETS
                    ? new CreateProvisionReservationRequest(d.summary().version(), kind,
                    DesktopErrorSupport.parsePositiveIdList(assetIdsOrBucketField.getText(), "Asset IDs"), null, null, null)
                    : new CreateProvisionReservationRequest(d.summary().version(), kind, List.of(),
                    DesktopErrorSupport.parsePositiveLong(assetIdsOrBucketField.getText(), "Source Bucket ID"),
                    DesktopErrorSupport.parsePositiveInt(actionQtyField.getText(), "Quantity"), null);
            loadingStart.accept("Creating reservation...");
            httpClient.createProvisionReservation(d.summary().requestId(), l.provisionRequestLineId(), req)
                    .handle((res, err) -> {
                        DesktopErrorSupport.runOnFxThread(() -> {
                            mutationInFlight.set(false);
                            if (err != null) {
                                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                            } else {
                                DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn,
                                        "Created reservation " + res.summary().reservationCode());
                                refreshAllAsync();
                            }
                            loadingEnd.accept("Reservation action complete.");
                        });
                        return null;
                    });
        } catch (IllegalArgumentException ex) {
            mutationInFlight.set(false);
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, ex);
        }
    }

    private void handleFulfill(ProvisionReservationKind kind) {
        ProvisionRequestDetailDto d = requireSelected();
        ProvisionRequestLineDto l = requireSelectedLine();
        if (d == null || l == null || !mutationInFlight.compareAndSet(false, true)) return;
        try {
            long locId = DesktopErrorSupport.parsePositiveLong(targetLocIdField.getText(), "Target Location ID");
            Long custId = DesktopErrorSupport.parseOptionalPositiveLong(targetCustIdField.getText(), "Custodian User ID");
            Long resId = DesktopErrorSupport.parseOptionalPositiveLong(reservationIdField.getText(), "Reservation ID");
            Long resVer = resId != null ? Long.parseLong(reservationVersionField.getText().trim()) : null;
            CreateProvisionFulfillmentRequest req = kind == ProvisionReservationKind.INDIVIDUAL_ASSETS
                    ? new CreateProvisionFulfillmentRequest(d.summary().version(), resId, resVer, kind, locId, custId,
                    DesktopErrorSupport.parsePositiveIdList(assetIdsOrBucketField.getText(), "Asset IDs"), null, null, null,
                    DesktopErrorSupport.optionalText(reasonField.getText()))
                    : new CreateProvisionFulfillmentRequest(d.summary().version(), resId, resVer, kind, locId, null, List.of(),
                    DesktopErrorSupport.parsePositiveLong(assetIdsOrBucketField.getText(), "Source Bucket ID"),
                    DesktopErrorSupport.parsePositiveInt(actionQtyField.getText(), "Quantity"), null,
                    DesktopErrorSupport.optionalText(reasonField.getText()));
            loadingStart.accept("Fulfilling provision line...");
            httpClient.fulfillProvisionLine(d.summary().requestId(), l.provisionRequestLineId(), req)
                    .handle((res, err) -> {
                        DesktopErrorSupport.runOnFxThread(() -> {
                            mutationInFlight.set(false);
                            if (err != null) {
                                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                            } else {
                                DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn,
                                        "Fulfilled " + res.fulfillment().fulfillmentCode() + " (Batch " + res.bulkAllocationBatch().batchCode() + ")");
                                refreshAllAsync();
                            }
                            loadingEnd.accept("Fulfillment complete.");
                        });
                        return null;
                    });
        } catch (IllegalArgumentException ex) {
            mutationInFlight.set(false);
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, ex);
        }
    }

    private void runMutation(
            String msg,
            java.util.function.Supplier<java.util.concurrent.CompletableFuture<ProvisionRequestDetailDto>> action,
            java.util.function.Function<ProvisionRequestDetailDto, String> successMsg
    ) {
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

    private ProvisionRequestDetailDto requireSelected() {
        if (selectedDetail == null) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn,
                    new IllegalArgumentException("Please select a provision request first."));
        }
        return selectedDetail;
    }

    private ProvisionRequestLineDto requireSelectedLine() {
        ProvisionRequestLineDto l = lineTable.getSelectionModel().getSelectedItem();
        if (l == null) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn,
                    new IllegalArgumentException("Please select a line in the line table first."));
        }
        return l;
    }

    private static <T> TableColumn<T, String> col(String title, java.util.function.Function<T, String> extractor) {
        TableColumn<T, String> c = new TableColumn<>(title);
        c.setCellValueFactory(d -> new SimpleStringProperty(extractor.apply(d.getValue())));
        return c;
    }
}
