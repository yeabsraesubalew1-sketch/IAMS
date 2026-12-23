package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.OperationsContracts;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;

/**
 * Unified workspace for M09 Incidents / Reviewer Holds, 5-State Maintenance Tasks, and M10 Controlled Disposal.
 * Tabs and backend fetches are strictly gated by the authenticated user's capabilities.
 */
public class OperationsViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final VBox root = new VBox(10);
    private final Label feedbackLabel = new Label();
    private final Label scopeNoticeLabel = new Label();
    private final TabPane tabs = new TabPane();

    private final Tab incidentsTab;
    private final Tab maintenanceTab;
    private final Tab disposalTab;

    private final ObservableList<OperationsContracts.IncidentDto> incRows = FXCollections.observableArrayList();
    private final TableView<OperationsContracts.IncidentDto> incTable = new TableView<>(incRows);
    private final ObservableList<OperationsContracts.MaintenanceTaskDto> mntRows = FXCollections.observableArrayList();
    private final TableView<OperationsContracts.MaintenanceTaskDto> mntTable = new TableView<>(mntRows);
    private final ObservableList<OperationsContracts.DisposalRecordDto> dspRows = FXCollections.observableArrayList();
    private final TableView<OperationsContracts.DisposalRecordDto> dspTable = new TableView<>(dspRows);

    // Action buttons gated by capability
    private Button incReportBtn;
    private Button incHoldBtn;
    private Button incReleaseBtn;
    private Button incCloseBtn;
    private Button mntCreateBtn;
    private Button mntStartBtn;
    private Button mntCompleteBtn;
    private Button mntBeyondRepairBtn;
    private Button dspProposeBtn;
    private Button dspApproveBtn;
    private Button dspCompleteBtn;

    private IamsHttpClient httpClient;
    private boolean canViewIncidents;
    private boolean canReportIncident;
    private boolean canReviewHold;
    private boolean canReleaseHold;
    private boolean canViewMaintenance;
    private boolean canManageMaintenance;
    private boolean canExecuteMaintenance;
    private boolean canViewDisposal;
    private boolean canProposeDisposal;
    private boolean canApproveDisposal;

    public OperationsViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(18));
        root.getStyleClass().add("content-card");
        Label heading = new Label("Incidents, Maintenance & Controlled Disposal");
        heading.getStyleClass().add("section-heading");
        scopeNoticeLabel.setWrapText(true);
        scopeNoticeLabel.getStyleClass().addAll("pill-badge", "pill-system");
        scopeNoticeLabel.setVisible(false);
        scopeNoticeLabel.setManaged(false);
        feedbackLabel.setWrapText(true);
        feedbackLabel.visibleProperty().bind(feedbackLabel.textProperty().isNotEmpty());
        feedbackLabel.managedProperty().bind(feedbackLabel.textProperty().isNotEmpty());

        incidentsTab = buildIncidentsTab();
        maintenanceTab = buildMaintenanceTab();
        disposalTab = buildDisposalTab();

        tabs.getTabs().setAll(incidentsTab, maintenanceTab, disposalTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        root.getChildren().addAll(heading, scopeNoticeLabel, feedbackLabel, tabs);
    }

    public Node getView() { return root; }
    public void setHttpClient(IamsHttpClient c) { this.httpClient = c; }
    public void clearFeedback() { DesktopErrorSupport.clearFeedback(feedbackLabel); }

    public void setCapabilities(
            boolean canReportIncident,
            boolean canReviewHold,
            boolean canReleaseHold,
            boolean canReadMaintenance,
            boolean canManageMaintenance,
            boolean canExecuteMaintenance,
            boolean canReadDisposal,
            boolean canProposeDisposal,
            boolean canApproveDisposal
    ) {
        this.canReportIncident = canReportIncident;
        this.canReviewHold = canReviewHold;
        this.canReleaseHold = canReleaseHold;
        this.canViewIncidents = canReportIncident || canReviewHold || canReleaseHold;
        this.canManageMaintenance = canManageMaintenance;
        this.canExecuteMaintenance = canExecuteMaintenance;
        this.canViewMaintenance = canReadMaintenance || canManageMaintenance || canExecuteMaintenance;
        this.canProposeDisposal = canProposeDisposal;
        this.canApproveDisposal = canApproveDisposal;
        this.canViewDisposal = canReadDisposal || canProposeDisposal || canApproveDisposal;

        tabs.getTabs().clear();
        if (canViewIncidents) tabs.getTabs().add(incidentsTab);
        if (canViewMaintenance) tabs.getTabs().add(maintenanceTab);
        if (canViewDisposal) tabs.getTabs().add(disposalTab);
        if (!tabs.getTabs().isEmpty()) {
            tabs.getSelectionModel().selectFirst();
        }

        incReportBtn.setDisable(!canReportIncident);
        incHoldBtn.setDisable(!canReviewHold);
        incReleaseBtn.setDisable(!canReleaseHold);
        incCloseBtn.setDisable(!canReviewHold);

        mntCreateBtn.setDisable(!canManageMaintenance);
        mntStartBtn.setDisable(!canExecuteMaintenance);
        mntCompleteBtn.setDisable(!canManageMaintenance);
        mntBeyondRepairBtn.setDisable(!canManageMaintenance);

        dspProposeBtn.setDisable(!canProposeDisposal);
        dspApproveBtn.setDisable(!canApproveDisposal);
        dspCompleteBtn.setDisable(!canProposeDisposal);

        if (!canViewMaintenance && !canViewDisposal) {
            scopeNoticeLabel.setText("Showing Incidents only (Maintenance and Disposal are outside your current role scope).");
            scopeNoticeLabel.setVisible(true);
            scopeNoticeLabel.setManaged(true);
        } else if (!canViewDisposal) {
            scopeNoticeLabel.setText("Controlled Disposal is hidden because it is outside your current role scope.");
            scopeNoticeLabel.setVisible(true);
            scopeNoticeLabel.setManaged(true);
        } else if (!canViewMaintenance) {
            scopeNoticeLabel.setText("Maintenance is hidden because it is outside your current role scope.");
            scopeNoticeLabel.setVisible(true);
            scopeNoticeLabel.setManaged(true);
        } else {
            scopeNoticeLabel.setText("");
            scopeNoticeLabel.setVisible(false);
            scopeNoticeLabel.setManaged(false);
        }
    }

    public void clearState() {
        incRows.clear();
        mntRows.clear();
        dspRows.clear();
        DesktopErrorSupport.clearFeedback(feedbackLabel);
    }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        DesktopErrorSupport.clearFeedback(feedbackLabel);
        int pending = (canViewIncidents ? 1 : 0) + (canViewMaintenance ? 1 : 0) + (canViewDisposal ? 1 : 0);
        if (pending == 0) {
            return;
        }
        loadingStart.accept("Loading operations...");
        java.util.concurrent.atomic.AtomicInteger remaining = new java.util.concurrent.atomic.AtomicInteger(pending);
        Runnable finishOne = () -> {
            if (remaining.decrementAndGet() == 0) {
                loadingEnd.accept("Operations loaded.");
            }
        };

        if (canViewIncidents) {
            httpClient.listIncidents(null).handle((r, e) -> {
                DesktopErrorSupport.runOnFxThread(() -> {
                    if (e != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, e);
                    else incRows.setAll(r.items());
                    finishOne.run();
                });
                return null;
            });
        } else {
            incRows.clear();
        }
        if (canViewMaintenance) {
            httpClient.listMaintenanceTasks(null).handle((r, e) -> {
                DesktopErrorSupport.runOnFxThread(() -> {
                    if (e != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, e);
                    else mntRows.setAll(r.items());
                    finishOne.run();
                });
                return null;
            });
        } else {
            mntRows.clear();
        }
        if (canViewDisposal) {
            httpClient.listDisposals(null).handle((r, e) -> {
                DesktopErrorSupport.runOnFxThread(() -> {
                    if (e != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, e);
                    else dspRows.setAll(r.items());
                    finishOne.run();
                });
                return null;
            });
        } else {
            dspRows.clear();
        }
    }

    private Tab buildIncidentsTab() {
        VBox box = new VBox(8);
        box.setPadding(new Insets(10));
        incTable.setPrefHeight(220);
        incTable.setPlaceholder(new Label("No incident reports found."));
        incTable.getColumns().addAll(List.of(
                col("Code", OperationsContracts.IncidentDto::incidentCode),
                col("Asset", OperationsContracts.IncidentDto::assetTag),
                col("Type", OperationsContracts.IncidentDto::incidentType),
                col("Status", OperationsContracts.IncidentDto::status),
                col("Hold?", i -> i.reviewerHoldPlaced() ? "ACTIVE HOLD" : "No"),
                col("Description", OperationsContracts.IncidentDto::description)
        ));
        TextField assetIdF = new TextField(); assetIdF.setPromptText("Asset ID");
        ComboBox<String> typeB = new ComboBox<>(FXCollections.observableArrayList(
                "MALFUNCTION", "DAMAGED_ASSET", "MISSING_ASSET", "INCORRECT_LOCATION", "SUSPECTED_LOSS_MISUSE"));
        typeB.setValue("MALFUNCTION");
        TextField descF = new TextField(); descF.setPromptText("Description / review reason");
        HBox.setHgrow(descF, Priority.ALWAYS);
        incReportBtn = new Button("Report Incident"); incReportBtn.getStyleClass().add("action-button");
        incReportBtn.setOnAction(e -> {
            try {
                httpClient.createIncident(new OperationsContracts.CreateIncidentRequest(
                        DesktopErrorSupport.parsePositiveLong(assetIdF.getText(), "Asset ID"),
                        typeB.getValue(), LocalDate.now(), null, descF.getText(), null))
                        .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                            if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                            else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Reported " + r.incidentCode()); refreshAllAsync(); }
                        }); return null; });
            } catch (IllegalArgumentException ex) { DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, ex); }
        });
        incHoldBtn = new Button("Place Hold");
        incHoldBtn.setOnAction(e -> actInc("PLACE_HOLD", descF.getText()));
        incReleaseBtn = new Button("Release Hold");
        incReleaseBtn.setOnAction(e -> actInc("RELEASE_HOLD", descF.getText()));
        incCloseBtn = new Button("Close");
        incCloseBtn.setOnAction(e -> actInc("CLOSE", descF.getText()));
        box.getChildren().addAll(incTable, new HBox(8, assetIdF, typeB, descF),
                new HBox(8, incReportBtn, incHoldBtn, incReleaseBtn, incCloseBtn));
        return new Tab("Incidents & Holds", box);
    }

    private Tab buildMaintenanceTab() {
        VBox box = new VBox(8);
        box.setPadding(new Insets(10));
        mntTable.setPrefHeight(220);
        mntTable.setPlaceholder(new Label("No maintenance tasks found."));
        mntTable.getColumns().addAll(List.of(
                col("Code", OperationsContracts.MaintenanceTaskDto::taskCode),
                col("Asset", OperationsContracts.MaintenanceTaskDto::assetTag),
                col("Status", OperationsContracts.MaintenanceTaskDto::status),
                col("Title", OperationsContracts.MaintenanceTaskDto::title),
                col("Tech", m -> m.assignedTechName() != null ? m.assignedTechName() : "Unassigned"),
                col("Outcome", m -> m.outcome() != null ? m.outcome() : "-")
        ));
        TextField assetIdF = new TextField(); assetIdF.setPromptText("Asset ID");
        TextField incIdF = new TextField(); incIdF.setPromptText("Incident ID (opt)");
        TextField techIdF = new TextField(); techIdF.setPromptText("Tech User ID (opt)");
        TextField titleF = new TextField(); titleF.setPromptText("Title / notes");
        HBox.setHgrow(titleF, Priority.ALWAYS);
        mntCreateBtn = new Button("Create Task"); mntCreateBtn.getStyleClass().add("action-button");
        mntCreateBtn.setOnAction(e -> {
            try {
                httpClient.createMaintenanceTask(new OperationsContracts.CreateMaintenanceTaskRequest(
                        DesktopErrorSupport.parsePositiveLong(assetIdF.getText(), "Asset ID"),
                        DesktopErrorSupport.parseOptionalPositiveLong(incIdF.getText(), "Incident ID"),
                        titleF.getText(), titleF.getText(),
                        DesktopErrorSupport.parseOptionalPositiveLong(techIdF.getText(), "Tech ID"),
                        LocalDate.now().plusDays(1)))
                        .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                            if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                            else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Created " + r.taskCode()); refreshAllAsync(); }
                        }); return null; });
            } catch (IllegalArgumentException ex) { DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, ex); }
        });
        mntStartBtn = new Button("Start (Tech)"); mntStartBtn.setOnAction(e -> actMnt("START", null, titleF.getText(), null, null));
        mntCompleteBtn = new Button("Complete (Repaired)"); mntCompleteBtn.getStyleClass().add("action-button");
        mntCompleteBtn.setOnAction(e -> actMnt("COMPLETE", null, titleF.getText(), "REPAIRED", AssetCondition.GOOD));
        mntBeyondRepairBtn = new Button("Beyond Repair");
        mntBeyondRepairBtn.setOnAction(e -> actMnt("COMPLETE", null, titleF.getText(), "BEYOND_REPAIR", AssetCondition.UNUSABLE));
        box.getChildren().addAll(mntTable, new HBox(8, assetIdF, incIdF, techIdF, titleF),
                new HBox(8, mntCreateBtn, mntStartBtn, mntCompleteBtn, mntBeyondRepairBtn));
        return new Tab("Maintenance (5-State)", box);
    }

    private Tab buildDisposalTab() {
        VBox box = new VBox(8);
        box.setPadding(new Insets(10));
        dspTable.setPrefHeight(220);
        dspTable.setPlaceholder(new Label("No disposal records found."));
        dspTable.getColumns().addAll(List.of(
                col("Code", OperationsContracts.DisposalRecordDto::disposalCode),
                col("Kind", OperationsContracts.DisposalRecordDto::targetKind),
                col("Target", d -> d.assetTag() != null ? d.assetTag() : ("Bucket #" + d.stockBucketId() + " x" + d.disposalQuantity())),
                col("Reason", OperationsContracts.DisposalRecordDto::disposalReason),
                col("Status", OperationsContracts.DisposalRecordDto::status),
                col("Proposer", OperationsContracts.DisposalRecordDto::proposedByName),
                col("Approver", d -> d.approvedByName() != null ? d.approvedByName() : "-")
        ));
        TextField targetIdF = new TextField(); targetIdF.setPromptText("Asset ID");
        ComboBox<String> reasonB = new ComboBox<>(FXCollections.observableArrayList(
                "BEYOND_REPAIR", "OBSOLETE", "LOST_IRRECOVERABLE", "SOLD", "DONATED_TRANSFERRED_OUT", "OTHER"));
        reasonB.setValue("BEYOND_REPAIR");
        TextField notesF = new TextField(); notesF.setPromptText("Method / notes");
        HBox.setHgrow(notesF, Priority.ALWAYS);
        dspProposeBtn = new Button("Propose Asset Disposal"); dspProposeBtn.getStyleClass().add("action-button");
        dspProposeBtn.setOnAction(e -> {
            try {
                httpClient.proposeDisposal(new OperationsContracts.CreateDisposalRequest(
                        "INDIVIDUAL_ASSET", DesktopErrorSupport.parsePositiveLong(targetIdF.getText(), "Asset ID"),
                        null, 1, reasonB.getValue(), "Certified Write-off", null, "ETB", notesF.getText()))
                        .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                            if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                            else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Proposed " + r.disposalCode()); refreshAllAsync(); }
                        }); return null; });
            } catch (IllegalArgumentException ex) { DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, ex); }
        });
        dspApproveBtn = new Button("Approve (Admin != Proposer)"); dspApproveBtn.setOnAction(e -> actDsp("APPROVE", notesF.getText()));
        dspCompleteBtn = new Button("Complete Physical Disposal"); dspCompleteBtn.getStyleClass().add("action-button");
        dspCompleteBtn.setOnAction(e -> actDsp("COMPLETE", notesF.getText()));
        box.getChildren().addAll(dspTable, new HBox(8, targetIdF, reasonB, notesF),
                new HBox(8, dspProposeBtn, dspApproveBtn, dspCompleteBtn));
        return new Tab("Controlled Disposal", box);
    }

    private void actInc(String action, String reason) {
        var sel = incTable.getSelectionModel().getSelectedItem();
        if (sel == null || httpClient == null) return;
        httpClient.actOnIncident(sel.incidentId(), new OperationsContracts.IncidentActionRequest(sel.version(), action, reason))
                .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                    if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                    else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Incident updated: " + r.status()); refreshAllAsync(); }
                }); return null; });
    }

    private void actMnt(String action, Long techId, String notes, String outcome, AssetCondition cond) {
        var sel = mntTable.getSelectionModel().getSelectedItem();
        if (sel == null || httpClient == null) return;
        httpClient.actOnMaintenanceTask(sel.taskId(),
                new OperationsContracts.MaintenanceActionRequest(sel.version(), action, techId, null, notes, null, outcome, cond, notes))
                .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                    if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                    else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Maintenance updated: " + r.status()); refreshAllAsync(); }
                }); return null; });
    }

    private void actDsp(String action, String notes) {
        var sel = dspTable.getSelectionModel().getSelectedItem();
        if (sel == null || httpClient == null) return;
        httpClient.actOnDisposal(sel.disposalId(), new OperationsContracts.DisposalActionRequest(sel.version(), action, notes))
                .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                    if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                    else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Disposal updated: " + r.status()); refreshAllAsync(); }
                }); return null; });
    }

    private static <T> TableColumn<T, String> col(String t, java.util.function.Function<T, String> fn) {
        TableColumn<T, String> c = new TableColumn<>(t);
        c.setCellValueFactory(d -> new SimpleStringProperty(fn.apply(d.getValue())));
        return c;
    }
}
