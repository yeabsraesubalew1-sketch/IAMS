package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AllocationState;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.IndividualAssetDto;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OperationalState;
import et.edu.dbu.iams.contracts.OperationsContracts;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Unified workspace for Incidents / Reviewer Holds, Maintenance Tasks, and Controlled Disposal.
 * Uses entity pickers, plain-language labels, status badges, and role-scoped tabs (zero raw ID typing).
 */
public class OperationsViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final VBox root = new VBox(12);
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
    private ReferenceDataStore refStore;
    private boolean canViewIncidents;
    private boolean canViewMaintenance;
    private boolean canViewDisposal;

    public OperationsViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(20));
        root.getStyleClass().add("content-card");
        Label heading = new Label("Incidents, Maintenance & Disposal");
        heading.getStyleClass().add("section-heading");
        scopeNoticeLabel.setWrapText(true);
        scopeNoticeLabel.getStyleClass().add("read-only-pill");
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
        root.getChildren().addAll(heading, scopeNoticeLabel, tabs, feedbackLabel);
    }

    public Node getView() { return root; }
    public void setHttpClient(IamsHttpClient c) { this.httpClient = c; }
    public void setReferenceDataStore(ReferenceDataStore s) { this.refStore = s; }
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
        this.canViewIncidents = canReportIncident || canReviewHold || canReleaseHold;
        this.canViewMaintenance = canReadMaintenance || canManageMaintenance || canExecuteMaintenance;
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
            scopeNoticeLabel.setText("Showing Incidents only - Maintenance and Disposal are outside your role scope.");
            scopeNoticeLabel.setVisible(true);
            scopeNoticeLabel.setManaged(true);
        } else if (!canViewDisposal) {
            scopeNoticeLabel.setText("Disposal is hidden because it is outside your role scope.");
            scopeNoticeLabel.setVisible(true);
            scopeNoticeLabel.setManaged(true);
        } else if (!canViewMaintenance) {
            scopeNoticeLabel.setText("Maintenance is hidden because it is outside your role scope.");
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
        if (pending == 0) return;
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
        } else incRows.clear();

        if (canViewMaintenance) {
            httpClient.listMaintenanceTasks(null).handle((r, e) -> {
                DesktopErrorSupport.runOnFxThread(() -> {
                    if (e != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, e);
                    else mntRows.setAll(r.items());
                    finishOne.run();
                });
                return null;
            });
        } else mntRows.clear();

        if (canViewDisposal) {
            httpClient.listDisposals(null).handle((r, e) -> {
                DesktopErrorSupport.runOnFxThread(() -> {
                    if (e != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, e);
                    else dspRows.setAll(r.items());
                    finishOne.run();
                });
                return null;
            });
        } else dspRows.clear();
    }

    private Tab buildIncidentsTab() {
        VBox box = new VBox(10);
        box.setPadding(new Insets(12));
        incTable.setPrefHeight(260);
        incTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        incTable.setPlaceholder(new Label("No incident reports found."));

        TableColumn<OperationsContracts.IncidentDto, UiSupport.StatusBadge> stCol = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(stCol, i -> new UiSupport.StatusBadge(
                UiSupport.humanize(i.status()), UiSupport.toneForStatusName(i.status())));
        TableColumn<OperationsContracts.IncidentDto, UiSupport.StatusBadge> holdCol = new TableColumn<>("Reviewer Hold");
        UiSupport.installBadgeColumn(holdCol, i -> i.reviewerHoldPlaced()
                ? new UiSupport.StatusBadge("On Hold", UiSupport.Tone.DANGER, "Blocks disposal until released.")
                : new UiSupport.StatusBadge("None", UiSupport.Tone.NEUTRAL));

        incTable.getColumns().addAll(List.of(
                col("Code", OperationsContracts.IncidentDto::incidentCode),
                col("Asset", OperationsContracts.IncidentDto::assetTag),
                col("Type", i -> UiSupport.humanize(i.incidentType())),
                stCol,
                holdCol,
                col("Description", OperationsContracts.IncidentDto::description)
        ));

        incReportBtn = mkBtn("+ Report Incident...", "action-button", this::openReportIncidentDialog);
        incHoldBtn = mkBtn("Place Hold...", "secondary-button", () -> openIncReasonDialog("PLACE_HOLD", "Place Reviewer Hold", "Prevents disposal while under review."));
        incReleaseBtn = mkBtn("Release Hold...", "secondary-button", () -> openIncReasonDialog("RELEASE_HOLD", "Release Reviewer Hold", "Clears the hold on the selected asset."));
        incCloseBtn = mkBtn("Close Incident...", "secondary-button", () -> openIncReasonDialog("CLOSE", "Close Incident", "Mark this incident resolved."));
        box.getChildren().addAll(incTable, new HBox(8, incReportBtn, incHoldBtn, incReleaseBtn, incCloseBtn));
        return new Tab("Incidents & Holds", box);
    }

    private Tab buildMaintenanceTab() {
        VBox box = new VBox(10);
        box.setPadding(new Insets(12));
        mntTable.setPrefHeight(260);
        mntTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        mntTable.setPlaceholder(new Label("No maintenance tasks found."));

        TableColumn<OperationsContracts.MaintenanceTaskDto, UiSupport.StatusBadge> stCol = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(stCol, m -> new UiSupport.StatusBadge(
                UiSupport.humanize(m.status()), UiSupport.toneForStatusName(m.status())));

        mntTable.getColumns().addAll(List.of(
                col("Code", OperationsContracts.MaintenanceTaskDto::taskCode),
                col("Asset", OperationsContracts.MaintenanceTaskDto::assetTag),
                stCol,
                col("Title", OperationsContracts.MaintenanceTaskDto::title),
                col("Technician", m -> m.assignedTechName() != null ? m.assignedTechName() : "Unassigned"),
                col("Outcome", m -> m.outcome() != null ? UiSupport.humanize(m.outcome()) : "-")
        ));

        mntCreateBtn = mkBtn("+ Create Task...", "action-button", this::openCreateMaintenanceDialog);
        mntStartBtn = mkBtn("Start Work...", "secondary-button", () -> openMntNoteDialog("START", "Start Maintenance", null, null));
        mntCompleteBtn = mkBtn("Mark Repaired...", "action-button", () -> openMntNoteDialog("COMPLETE", "Complete - Repaired", "REPAIRED", AssetCondition.GOOD));
        mntBeyondRepairBtn = mkBtn("Mark Beyond Repair...", "danger-button", () -> openMntNoteDialog("COMPLETE", "Complete - Beyond Repair", "BEYOND_REPAIR", AssetCondition.UNUSABLE));
        box.getChildren().addAll(mntTable, new HBox(8, mntCreateBtn, mntStartBtn, mntCompleteBtn, mntBeyondRepairBtn));
        return new Tab("Maintenance", box);
    }

    private Tab buildDisposalTab() {
        VBox box = new VBox(10);
        box.setPadding(new Insets(12));
        dspTable.setPrefHeight(260);
        dspTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        dspTable.setPlaceholder(new Label("No disposal records found."));

        TableColumn<OperationsContracts.DisposalRecordDto, UiSupport.StatusBadge> stCol = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(stCol, d -> new UiSupport.StatusBadge(
                UiSupport.humanize(d.status()), UiSupport.toneForStatusName(d.status())));

        dspTable.getColumns().addAll(List.of(
                col("Code", OperationsContracts.DisposalRecordDto::disposalCode),
                col("Type", d -> UiSupport.humanize(d.targetKind())),
                col("Item", d -> d.assetTag() != null ? d.assetTag() : ("Bulk x" + d.disposalQuantity())),
                col("Reason", d -> UiSupport.humanize(d.disposalReason())),
                stCol,
                col("Proposed By", OperationsContracts.DisposalRecordDto::proposedByName),
                col("Approved By", d -> d.approvedByName() != null ? d.approvedByName() : "-")
        ));

        dspProposeBtn = mkBtn("+ Propose Disposal...", "action-button", this::openProposeDisposalDialog);
        dspApproveBtn = mkBtn("Approve Disposal...", "secondary-button", () -> openDspNoteDialog("APPROVE", "Approve Disposal",
                "Approval requires a different administrator than the proposer."));
        dspCompleteBtn = mkBtn("Complete Physical Disposal...", "danger-button", () -> openDspNoteDialog("COMPLETE", "Complete Disposal",
                "Permanently retires this asset and records completion."));
        box.getChildren().addAll(dspTable, new HBox(8, dspProposeBtn, dspApproveBtn, dspCompleteBtn));
        return new Tab("Disposal", box);
    }

    private void openReportIncidentDialog() {
        ReferenceDataStore store = ensureRefStore();
        store.refreshAssetsAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(() -> {
            ComboBox<UiSupport.EntityOption<IndividualAssetDto>> assetPicker =
                    UiSupport.createEntityPicker("Select asset...", 340);
            List<IndividualAssetDto> reportable = store.getAssets().stream()
                    .filter(a -> a.operationalState() != OperationalState.RETIRED)
                    .toList();
            UiSupport.populatePicker(assetPicker, reportable,
                    IndividualAssetDto::assetId, ReferenceDataStore::formatAssetOption, false);
            if (!assetPicker.getItems().isEmpty()) assetPicker.getSelectionModel().selectFirst();
            ComboBox<String> typeBox = new ComboBox<>(FXCollections.observableArrayList(
                    "MALFUNCTION", "DAMAGED_ASSET", "MISSING_ASSET", "INCORRECT_LOCATION", "SUSPECTED_LOSS_MISUSE"));
            typeBox.setValue("MALFUNCTION");
            TextArea desc = new TextArea();
            desc.setPrefRowCount(3);
            desc.setPromptText("Describe what happened...");

            GridPane grid = UiSupport.createFormGrid();
            UiSupport.addFormRow(grid, 0, "Asset *", assetPicker,
                    reportable.isEmpty() ? "No non-retired assets available." : "Retired assets are excluded.");
            UiSupport.addFormRow(grid, 1, "Incident Type *", typeBox, null);
            UiSupport.addFormRow(grid, 2, "Description *", desc, null);
            Dialog<ButtonType> dlg = UiSupport.createTaskDialog(root, "Report Incident",
                    "Flag a malfunction, damage, loss, or location mismatch.", grid, "Submit Report", false);
            Optional<ButtonType> res = dlg.showAndWait();
            if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
            Long assetId = UiSupport.selectedIdOrNull(assetPicker);
            if (assetId == null || desc.getText().isBlank()) {
                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null,
                        new IllegalArgumentException("Select an asset and describe the incident."));
                return;
            }
            httpClient.createIncident(new OperationsContracts.CreateIncidentRequest(
                    assetId, typeBox.getValue(), LocalDate.now(), null, desc.getText().trim(), null))
                    .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                        else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Reported " + r.incidentCode()); refreshAllAsync(); }
                    }); return null; });
        }));
    }

    private void openCreateMaintenanceDialog() {
        ReferenceDataStore store = ensureRefStore();
        store.refreshAllAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(() -> {
            ComboBox<UiSupport.EntityOption<IndividualAssetDto>> assetPicker =
                    UiSupport.createEntityPicker("Select asset...", 340);
            List<IndividualAssetDto> maintainable = store.getAssets().stream()
                    .filter(a -> a.operationalState() == OperationalState.IN_SERVICE)
                    .toList();
            UiSupport.populatePicker(assetPicker, maintainable,
                    IndividualAssetDto::assetId, ReferenceDataStore::formatAssetOption, false);
            if (!assetPicker.getItems().isEmpty()) assetPicker.getSelectionModel().selectFirst();
            ComboBox<UiSupport.EntityOption<OperationsContracts.IncidentDto>> incPicker =
                    UiSupport.createEntityPicker("Optional incident...", 340);
            UiSupport.populatePickerWithNone(incPicker, "None (routine maintenance)",
                    incRows.stream().filter(i -> !"CLOSED".equalsIgnoreCase(i.status())).toList(),
                    OperationsContracts.IncidentDto::incidentId,
                    i -> i.incidentCode() + " - " + i.assetTag() + " (" + UiSupport.humanize(i.incidentType()) + ")", false);
            ComboBox<UiSupport.EntityOption<UserSummaryDto>> techPicker =
                    UiSupport.createEntityPicker("Assign technician (optional)...", 340);
            UiSupport.populatePickerWithNone(techPicker, "Leave unassigned",
                    store.activeUsersWithRole(OperationalRoleCode.TECHNICIAN),
                    UserSummaryDto::userId, ReferenceDataStore::formatUserOption, false);
            TextField title = new TextField();
            title.setPromptText("e.g., Replace laptop battery");

            GridPane grid = UiSupport.createFormGrid();
            UiSupport.addFormRow(grid, 0, "Asset *", assetPicker,
                    maintainable.isEmpty()
                            ? "No In Service assets found (retired or already under-maintenance assets are excluded)."
                            : "Only In Service assets are shown.");
            UiSupport.addFormRow(grid, 1, "Related Incident", incPicker, null);
            UiSupport.addFormRow(grid, 2, "Technician", techPicker, "Filtered to active users with the Technician role.");
            UiSupport.addFormRow(grid, 3, "Task Title *", title, null);

            Dialog<ButtonType> dlg = UiSupport.createTaskDialog(root, "Create Maintenance Task",
                    "Schedule repair or inspection work for an individual asset.", grid, "Create Task", false);
            Optional<ButtonType> res = dlg.showAndWait();
            if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
            Long assetId = UiSupport.selectedIdOrNull(assetPicker);
            if (assetId == null || title.getText().isBlank()) {
                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null,
                        new IllegalArgumentException("Select an asset and enter a task title."));
                return;
            }
            httpClient.createMaintenanceTask(new OperationsContracts.CreateMaintenanceTaskRequest(
                    assetId, UiSupport.selectedIdOrNull(incPicker),
                    title.getText().trim(), title.getText().trim(),
                    UiSupport.selectedIdOrNull(techPicker), LocalDate.now().plusDays(1)))
                    .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                        else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Created " + r.taskCode()); refreshAllAsync(); }
                    }); return null; });
        }));
    }

    private void openProposeDisposalDialog() {
        ReferenceDataStore store = ensureRefStore();
        store.refreshAssetsAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(() -> {
            ComboBox<UiSupport.EntityOption<IndividualAssetDto>> assetPicker =
                    UiSupport.createEntityPicker("Select asset to retire...", 340);
            List<IndividualAssetDto> disposable = store.getAssets().stream()
                    .filter(a -> a.operationalState() == OperationalState.IN_SERVICE)
                    .filter(a -> !a.reviewerHoldActive())
                    .filter(a -> a.responsibleDepartmentId() == null)
                    .filter(a -> a.individualCustodianUserId() == null)
                    .filter(a -> a.allocationState() == AllocationState.UNALLOCATED)
                    .toList();
            UiSupport.populatePicker(assetPicker, disposable,
                    IndividualAssetDto::assetId, ReferenceDataStore::formatAssetOption, false);
            if (!assetPicker.getItems().isEmpty()) assetPicker.getSelectionModel().selectFirst();
            ComboBox<String> reasonB = new ComboBox<>(FXCollections.observableArrayList(
                    "BEYOND_REPAIR", "OBSOLETE", "LOST_IRRECOVERABLE", "SOLD", "DONATED_TRANSFERRED_OUT", "OTHER"));
            reasonB.setValue("BEYOND_REPAIR");
            TextArea notes = new TextArea();
            notes.setPrefRowCount(2);
            notes.setPromptText("Justification and method notes...");

            GridPane grid = UiSupport.createFormGrid();
            UiSupport.addFormRow(grid, 0, "Asset *", assetPicker,
                    disposable.isEmpty()
                            ? "No eligible unallocated Central Pool assets found (holds, maintenance, custody, or reservations block disposal)."
                            : "Only unallocated, In Service Central Pool assets without holds, custody, or reservations are shown.");
            UiSupport.addFormRow(grid, 1, "Reason *", reasonB, null);
            UiSupport.addFormRow(grid, 2, "Notes", notes, null);
            Dialog<ButtonType> dlg = UiSupport.createTaskDialog(root, "Propose Asset Disposal",
                    "Submit a disposal request for independent administrator review.", grid, "Submit Proposal", true);
            Optional<ButtonType> res = dlg.showAndWait();
            if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
            Long assetId = UiSupport.selectedIdOrNull(assetPicker);
            if (assetId == null) {
                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null,
                        new IllegalArgumentException("Select an asset first."));
                return;
            }
            httpClient.proposeDisposal(new OperationsContracts.CreateDisposalRequest(
                    "INDIVIDUAL_ASSET", assetId, null, 1, reasonB.getValue(),
                    "Certified Write-off", null, "ETB", notes.getText()))
                    .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                        else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Proposed " + r.disposalCode()); refreshAllAsync(); }
                    }); return null; });
        }));
    }

    private void openIncReasonDialog(String action, String title, String hint) {
        var sel = incTable.getSelectionModel().getSelectedItem();
        if (sel == null || httpClient == null) return;
        promptNote(title, sel.incidentCode() + " - " + sel.assetTag(), hint, note ->
                httpClient.actOnIncident(sel.incidentId(), new OperationsContracts.IncidentActionRequest(sel.version(), action, note))
                        .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                            if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                            else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Incident updated: " + UiSupport.humanize(r.status())); refreshAllAsync(); }
                        }); return null; }));
    }

    private void openMntNoteDialog(String action, String title, String outcome, AssetCondition cond) {
        var sel = mntTable.getSelectionModel().getSelectedItem();
        if (sel == null || httpClient == null) return;
        promptNote(title, sel.taskCode() + " - " + sel.assetTag(), "Enter work notes or findings.", note ->
                httpClient.actOnMaintenanceTask(sel.taskId(),
                        new OperationsContracts.MaintenanceActionRequest(sel.version(), action, null, null, note, null, outcome, cond, note))
                        .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                            if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                            else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Maintenance updated: " + UiSupport.humanize(r.status())); refreshAllAsync(); }
                        }); return null; }));
    }

    private void openDspNoteDialog(String action, String title, String hint) {
        var sel = dspTable.getSelectionModel().getSelectedItem();
        if (sel == null || httpClient == null) return;
        promptNote(title, sel.disposalCode(), hint, note ->
                httpClient.actOnDisposal(sel.disposalId(), new OperationsContracts.DisposalActionRequest(sel.version(), action, note))
                        .handle((r, err) -> { DesktopErrorSupport.runOnFxThread(() -> {
                            if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                            else { DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Disposal updated: " + UiSupport.humanize(r.status())); refreshAllAsync(); }
                        }); return null; }));
    }

    private void promptNote(String title, String subtitle, String hint, Consumer<String> onOk) {
        TextArea note = new TextArea();
        note.setPrefRowCount(3);
        note.setPromptText("Enter reason / notes...");
        GridPane g = UiSupport.createFormGrid();
        UiSupport.addFormRow(g, 0, "Notes", note, hint);
        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(root, title, subtitle, g, "Confirm",
                title.toLowerCase().contains("disposal") || title.toLowerCase().contains("beyond"));
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isPresent() && res.get().getButtonData() == ButtonBar.ButtonData.OK_DONE) {
            onOk.accept(note.getText().trim());
        }
    }

    private ReferenceDataStore ensureRefStore() {
        ReferenceDataStore s = refStore != null ? refStore : new ReferenceDataStore();
        s.setHttpClient(httpClient);
        return s;
    }

    private static Button mkBtn(String text, String cls, Runnable action) {
        Button b = new Button(text);
        b.getStyleClass().add(cls);
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setOnAction(e -> action.run());
        return b;
    }

    private static <T> TableColumn<T, String> col(String t, java.util.function.Function<T, String> fn) {
        TableColumn<T, String> c = new TableColumn<>(t);
        c.setCellValueFactory(d -> new SimpleStringProperty(fn.apply(d.getValue())));
        return c;
    }
}
