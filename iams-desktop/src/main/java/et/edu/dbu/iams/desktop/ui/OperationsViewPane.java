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
 */
public class OperationsViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final VBox root = new VBox(10);
    private final Label feedbackLabel = new Label();
    private final ObservableList<OperationsContracts.IncidentDto> incRows = FXCollections.observableArrayList();
    private final TableView<OperationsContracts.IncidentDto> incTable = new TableView<>(incRows);
    private final ObservableList<OperationsContracts.MaintenanceTaskDto> mntRows = FXCollections.observableArrayList();
    private final TableView<OperationsContracts.MaintenanceTaskDto> mntTable = new TableView<>(mntRows);
    private final ObservableList<OperationsContracts.DisposalRecordDto> dspRows = FXCollections.observableArrayList();
    private final TableView<OperationsContracts.DisposalRecordDto> dspTable = new TableView<>(dspRows);
    private IamsHttpClient httpClient;

    public OperationsViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(18));
        root.getStyleClass().add("content-card");
        Label heading = new Label("Incidents, Maintenance & Controlled Disposal");
        heading.getStyleClass().add("section-heading");
        feedbackLabel.setWrapText(true);

        TabPane tabs = new TabPane(buildIncidentsTab(), buildMaintenanceTab(), buildDisposalTab());
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        root.getChildren().addAll(heading, feedbackLabel, tabs);
    }

    public Node getView() { return root; }
    public void setHttpClient(IamsHttpClient c) { this.httpClient = c; }
    public void clearFeedback() { DesktopErrorSupport.clearFeedback(feedbackLabel); }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        DesktopErrorSupport.clearFeedback(feedbackLabel);
        loadingStart.accept("Loading operations...");
        httpClient.listIncidents(null).handle((r, e) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (e != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, e);
                else incRows.setAll(r.items());
            });
            return null;
        });
        httpClient.listMaintenanceTasks(null).handle((r, e) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (e != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, e);
                else mntRows.setAll(r.items());
            });
            return null;
        });
        httpClient.listDisposals(null).handle((r, e) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (e != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, e);
                else dspRows.setAll(r.items());
                loadingEnd.accept("Operations loaded.");
            });
            return null;
        });
    }

    private Tab buildIncidentsTab() {
        VBox box = new VBox(8);
        box.setPadding(new Insets(10));
        incTable.setPrefHeight(220);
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
        Button reportBtn = new Button("Report Incident"); reportBtn.getStyleClass().add("action-button");
        reportBtn.setOnAction(e -> {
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
        Button holdBtn = new Button("Place Hold");
        holdBtn.setOnAction(e -> actInc("PLACE_HOLD", descF.getText()));
        Button relBtn = new Button("Release Hold");
        relBtn.setOnAction(e -> actInc("RELEASE_HOLD", descF.getText()));
        Button closeBtn = new Button("Close");
        closeBtn.setOnAction(e -> actInc("CLOSE", descF.getText()));
        box.getChildren().addAll(incTable, new HBox(8, assetIdF, typeB, descF), new HBox(8, reportBtn, holdBtn, relBtn, closeBtn));
        return new Tab("Incidents & Holds", box);
    }

    private Tab buildMaintenanceTab() {
        VBox box = new VBox(8);
        box.setPadding(new Insets(10));
        mntTable.setPrefHeight(220);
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
        Button createBtn = new Button("Create Task"); createBtn.getStyleClass().add("action-button");
        createBtn.setOnAction(e -> {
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
        Button startBtn = new Button("Start (Tech)"); startBtn.setOnAction(e -> actMnt("START", null, titleF.getText(), null, null));
        Button compBtn = new Button("Complete (Repaired)"); compBtn.getStyleClass().add("action-button");
        compBtn.setOnAction(e -> actMnt("COMPLETE", null, titleF.getText(), "REPAIRED", AssetCondition.GOOD));
        Button brBtn = new Button("Beyond Repair");
        brBtn.setOnAction(e -> actMnt("COMPLETE", null, titleF.getText(), "BEYOND_REPAIR", AssetCondition.UNUSABLE));
        box.getChildren().addAll(mntTable, new HBox(8, assetIdF, incIdF, techIdF, titleF), new HBox(8, createBtn, startBtn, compBtn, brBtn));
        return new Tab("Maintenance (5-State)", box);
    }

    private Tab buildDisposalTab() {
        VBox box = new VBox(8);
        box.setPadding(new Insets(10));
        dspTable.setPrefHeight(220);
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
        Button propBtn = new Button("Propose Asset Disposal"); propBtn.getStyleClass().add("action-button");
        propBtn.setOnAction(e -> {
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
        Button appBtn = new Button("Approve (Admin != Proposer)"); appBtn.setOnAction(e -> actDsp("APPROVE", notesF.getText()));
        Button compBtn = new Button("Complete Physical Disposal"); compBtn.getStyleClass().add("action-button");
        compBtn.setOnAction(e -> actDsp("COMPLETE", notesF.getText()));
        box.getChildren().addAll(dspTable, new HBox(8, targetIdF, reasonB, notesF), new HBox(8, propBtn, appBtn, compBtn));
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
