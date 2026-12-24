package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AccountStatus;
import et.edu.dbu.iams.contracts.AffiliationCode;
import et.edu.dbu.iams.contracts.AuthPolicyUpdateRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.InventoryScopeDto;
import et.edu.dbu.iams.contracts.InventoryScopeMode;
import et.edu.dbu.iams.contracts.OperationalRoleCode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateDepartmentsRequest;
import et.edu.dbu.iams.contracts.UpdateInventoryScopeRequest;
import et.edu.dbu.iams.contracts.UpdateRolesRequest;
import et.edu.dbu.iams.contracts.UserSummaryDto;
import et.edu.dbu.iams.contracts.CreateUserRequest;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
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
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Full User Governance workspace: structured directory table, Create User with role presets,
 * Update Roles / Departments / Scope, account lifecycle, and session inactivity policy.
 */
public class UsersGovernanceViewPane {

    private record RolePreset(
            String label,
            Set<OperationalRoleCode> roles,
            boolean institutionWideScope,
            boolean custom,
            boolean unsavedMarker
    ) {
        @Override
        public String toString() {
            if (custom) {
                return label + " (Custom)";
            }
            return label;
        }
    }

    private static final RolePreset UNSAVED_CUSTOM = new RolePreset(
            "Custom (unsaved)", Set.of(), false, false, true);

    private static final List<RolePreset> BUILTIN_PRESETS = List.of(
            new RolePreset("Requester (Department)", Set.of(OperationalRoleCode.REQUESTER), false, false, false),
            new RolePreset("Department Supervisor", Set.of(OperationalRoleCode.DEPARTMENT_SUPERVISOR), false, false, false),
            new RolePreset("Asset Custodian", Set.of(OperationalRoleCode.ASSET_CUSTODIAN), false, false, false),
            new RolePreset("Asset Manager (Institution-Wide)", Set.of(OperationalRoleCode.ASSET_MANAGER), true, false, false),
            new RolePreset("Technician", Set.of(OperationalRoleCode.TECHNICIAN), false, false, false),
            new RolePreset("Inspector", Set.of(OperationalRoleCode.INSPECTOR), false, false, false),
            new RolePreset("Institutional Administrator", Set.of(OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR), false, false, false),
            new RolePreset("Dept Lead (Requester + Supervisor)",
                    Set.of(OperationalRoleCode.REQUESTER, OperationalRoleCode.DEPARTMENT_SUPERVISOR), false, false, false),
            new RolePreset("Multi-Role Tester (Req + Sup + Asset Mgr)",
                    Set.of(OperationalRoleCode.REQUESTER, OperationalRoleCode.DEPARTMENT_SUPERVISOR,
                            OperationalRoleCode.ASSET_MANAGER), true, false, false)
    );

    private final CustomRolePresetStore customPresetStore = new CustomRolePresetStore();
    private boolean applyingPresetProgrammatically;

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final ScrollPane rootScroll;
    private final Label readOnlyNoticeLabel = new Label("Read-only directory: Institutional Administrator role is required to create or modify accounts.");
    private final Label feedbackLabel = new Label();
    private final TabPane tabs = new TabPane();
    private final Tab directoryTab;
    private final Tab createUserTab;
    private final Tab updateRolesTab;
    private final Tab policyTab;
    private HBox lifeRow;
    private final TextField searchField = new TextField();
    private final ObservableList<UserSummaryDto> userRows = FXCollections.observableArrayList();
    private final TableView<UserSummaryDto> userTable = new TableView<>(userRows);
    private final TextField lifecycleReasonField = new TextField();
    private final TextField policyTimeoutField = new TextField();

    // Create User controls
    private final TextField newPersonIdField = new TextField();
    private final TextField newUsernameField = new TextField();
    private final TextField newEmailField = new TextField();
    private final TextField newDisplayNameField = new TextField();
    private final PasswordField newPasswordField = new PasswordField();
    private final ComboBox<RolePreset> createPresetCombo = new ComboBox<>();
    private final Map<OperationalRoleCode, CheckBox> createRoleBoxes = new EnumMap<>(OperationalRoleCode.class);
    private final Map<AffiliationCode, CheckBox> createAffilBoxes = new EnumMap<>(AffiliationCode.class);
    private final FlowPane createDeptPane = new FlowPane(10, 6);
    private final Map<Long, CheckBox> createDeptBoxes = new LinkedHashMap<>();
    private final ComboBox<InventoryScopeMode> createScopeMode = new ComboBox<>();

    // Update Roles & Access controls
    private final Label editTargetLabel = new Label("Select a user from the Directory tab first.");
    private final ComboBox<RolePreset> editPresetCombo = new ComboBox<>();
    private final Map<OperationalRoleCode, CheckBox> editRoleBoxes = new EnumMap<>(OperationalRoleCode.class);
    private final FlowPane editDeptPane = new FlowPane(10, 6);
    private final Map<Long, CheckBox> editDeptBoxes = new LinkedHashMap<>();
    private final ComboBox<InventoryScopeMode> editScopeMode = new ComboBox<>();
    private final TextField editReasonField = new TextField();
    private UserSummaryDto selectedUser;

    private IamsHttpClient httpClient;
    private boolean canManage;

    public UsersGovernanceViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;

        VBox root = new VBox(12);
        root.setPadding(new Insets(20));
        root.getStyleClass().add("content-card");

        Label heading = new Label("Users & Governance");
        heading.getStyleClass().add("section-heading");
        Label sub = new Label("Manage accounts, combine roles using presets, configure department scopes, and set session policy.");
        sub.getStyleClass().add("muted-text");
        readOnlyNoticeLabel.setWrapText(true);
        readOnlyNoticeLabel.getStyleClass().addAll("pill-badge", "pill-system");
        readOnlyNoticeLabel.setVisible(false);
        readOnlyNoticeLabel.setManaged(false);
        feedbackLabel.setWrapText(true);
        feedbackLabel.visibleProperty().bind(feedbackLabel.textProperty().isNotEmpty());
        feedbackLabel.managedProperty().bind(feedbackLabel.textProperty().isNotEmpty());

        directoryTab = buildDirectoryTab();
        createUserTab = buildCreateUserTab();
        updateRolesTab = buildUpdateRolesTab();
        policyTab = buildPolicyTab();
        tabs.getTabs().setAll(directoryTab, createUserTab, updateRolesTab, policyTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);

        root.getChildren().addAll(heading, sub, readOnlyNoticeLabel, feedbackLabel, tabs);
        rootScroll = new ScrollPane(root);
        rootScroll.setFitToWidth(true);
    }

    public Node getView() {
        return rootScroll;
    }

    public void setHttpClient(IamsHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public void setCanManage(boolean canManage) {
        this.canManage = canManage;
        readOnlyNoticeLabel.setVisible(!canManage);
        readOnlyNoticeLabel.setManaged(!canManage);
        if (lifeRow != null) {
            lifeRow.setVisible(canManage);
            lifeRow.setManaged(canManage);
        }
        tabs.getTabs().clear();
        tabs.getTabs().add(directoryTab);
        if (canManage) {
            tabs.getTabs().addAll(createUserTab, updateRolesTab, policyTab);
        }
        tabs.getSelectionModel().selectFirst();
    }

    public void clearState() {
        userRows.clear();
        selectedUser = null;
        searchField.clear();
        lifecycleReasonField.clear();
        editReasonField.clear();
        editTargetLabel.setText("Select a user from the Directory tab first.");
        DesktopErrorSupport.clearFeedback(feedbackLabel);
    }

    public void clearFeedback() {
        DesktopErrorSupport.clearFeedback(feedbackLabel);
    }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        refreshUsersAsync();
        httpClient.listDepartments(null, OrganizationStatus.ACTIVE).handle((resp, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err == null && resp != null) {
                    rebuildDepartmentCheckboxes(resp.departments());
                }
            });
            return null;
        });
    }

    private void refreshUsersAsync() {
        if (httpClient == null) return;
        loadingStart.accept("Loading user accounts...");
        httpClient.listUsers(searchField.getText()).handle((resp, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                } else {
                    DesktopErrorSupport.clearFeedback(feedbackLabel);
                    userRows.setAll(resp.users());
                    if (selectedUser != null) {
                        resp.users().stream()
                                .filter(u -> u.userId() == selectedUser.userId())
                                .findFirst()
                                .ifPresent(this::populateEditForm);
                    }
                }
                loadingEnd.accept("Users loaded.");
            });
            return null;
        });
    }

    private Tab buildDirectoryTab() {
        VBox box = new VBox(10);
        box.setPadding(new Insets(12));

        searchField.setPromptText("Search by username, email, or person ID...");
        searchField.setOnAction(e -> refreshUsersAsync());
        Button searchBtn = new Button("Search");
        searchBtn.getStyleClass().add("action-button");
        searchBtn.setOnAction(e -> refreshUsersAsync());
        HBox searchRow = new HBox(8, searchField, searchBtn);
        HBox.setHgrow(searchField, Priority.ALWAYS);

        userTable.setPrefHeight(290);
        userTable.setPlaceholder(new Label("No user accounts found."));
        userTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<UserSummaryDto, String> idCol = col("ID", u -> String.valueOf(u.userId()));
        idCol.setMaxWidth(65);
        TableColumn<UserSummaryDto, String> statusCol = new TableColumn<>("Status");
        statusCol.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().accountStatus().name()));
        statusCol.setCellFactory(tc -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    Label pill = new Label(item);
                    pill.getStyleClass().addAll("pill-badge",
                            AccountStatus.ACTIVE.name().equals(item) ? "pill-active" : "pill-deactivated");
                    setGraphic(pill);
                    setText(null);
                    setAlignment(Pos.CENTER_LEFT);
                }
            }
        });
        statusCol.setMaxWidth(120);

        userTable.getColumns().addAll(List.of(
                idCol,
                col("Person ID", UserSummaryDto::institutionalPersonId),
                col("Username", UserSummaryDto::username),
                col("Display Name", UserSummaryDto::displayName),
                statusCol,
                col("Roles", u -> u.roles().stream().map(OperationalRoleCode::displayName).collect(Collectors.joining(", "))),
                col("Depts", u -> u.departmentIds().isEmpty() ? "-" : u.departmentIds().toString())
        ));
        userTable.getSelectionModel().selectedItemProperty().addListener((obs, old, sel) -> {
            if (sel != null) {
                populateEditForm(sel);
            }
        });

        lifecycleReasonField.setPromptText("Audit reason for activation or deactivation...");
        Button activateBtn = new Button("Activate Selected");
        activateBtn.getStyleClass().add("action-button");
        activateBtn.setOnAction(e -> runLifecycle(true));
        Button deactivateBtn = new Button("Deactivate Selected");
        deactivateBtn.getStyleClass().add("danger-button");
        deactivateBtn.setOnAction(e -> runLifecycle(false));
        lifeRow = new HBox(8, lifecycleReasonField, activateBtn, deactivateBtn);
        HBox.setHgrow(lifecycleReasonField, Priority.ALWAYS);

        box.getChildren().addAll(searchRow, userTable, lifeRow);
        return new Tab("Directory & Lifecycle", box);
    }

    private Tab buildCreateUserTab() {
        VBox box = new VBox(12);
        box.setPadding(new Insets(14));

        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(10);

        newPersonIdField.setPromptText("e.g. DBU-REQ-101");
        newUsernameField.setPromptText("3-64 chars, e.g. abel_cs");
        newEmailField.setPromptText("abel@dbu.edu.et");
        newDisplayNameField.setPromptText("Abel Tadesse");
        newPasswordField.setPromptText("Minimum 12 characters");

        grid.add(new Label("Person ID"), 0, 0);
        grid.add(newPersonIdField, 1, 0);
        grid.add(new Label("Username"), 2, 0);
        grid.add(newUsernameField, 3, 0);
        grid.add(new Label("Email"), 0, 1);
        grid.add(newEmailField, 1, 1);
        grid.add(new Label("Display Name"), 2, 1);
        grid.add(newDisplayNameField, 3, 1);
        grid.add(new Label("Initial Password"), 0, 2);
        grid.add(newPasswordField, 1, 2);

        createPresetCombo.setPrefWidth(260);
        createPresetCombo.setPromptText("Pick a role preset to auto-select...");
        createPresetCombo.setOnAction(e -> {
            if (!applyingPresetProgrammatically) {
                applyPreset(createPresetCombo.getValue(), createRoleBoxes, createScopeMode);
            }
        });
        Button saveCreatePresetBtn = new Button("Save as Preset...");
        saveCreatePresetBtn.getStyleClass().add("secondary-button");
        saveCreatePresetBtn.setOnAction(e -> openSavePresetDialog(createRoleBoxes, createScopeMode, createPresetCombo));
        Button manageCreatePresetBtn = new Button("Manage Presets...");
        manageCreatePresetBtn.getStyleClass().add("secondary-button");
        manageCreatePresetBtn.setOnAction(e -> openManagePresetsDialog());
        grid.add(new Label("Role Preset"), 2, 2);
        grid.add(new HBox(6, createPresetCombo, saveCreatePresetBtn, manageCreatePresetBtn), 3, 2);

        FlowPane affilPane = new FlowPane(12, 6);
        FlowPane academicAffilPane = new FlowPane(12, 6);
        academicAffilPane.setVisible(false);
        academicAffilPane.setManaged(false);
        for (AffiliationCode aff : AffiliationCode.values()) {
            CheckBox cb = new CheckBox(UiSupport.humanize(aff));
            if (aff == AffiliationCode.EMPLOYEE) cb.setSelected(true);
            createAffilBoxes.put(aff, cb);
            if (aff == AffiliationCode.STUDENT || aff == AffiliationCode.INSTRUCTOR) {
                academicAffilPane.getChildren().add(cb);
            } else {
                affilPane.getChildren().add(cb);
            }
        }
        CheckBox showAcademicCheck = new CheckBox("Academic options");
        showAcademicCheck.setOnAction(e -> {
            boolean show = showAcademicCheck.isSelected();
            academicAffilPane.setVisible(show);
            academicAffilPane.setManaged(show);
            if (!show) {
                CheckBox st = createAffilBoxes.get(AffiliationCode.STUDENT);
                CheckBox ins = createAffilBoxes.get(AffiliationCode.INSTRUCTOR);
                if (st != null) st.setSelected(false);
                if (ins != null) ins.setSelected(false);
            }
        });
        affilPane.getChildren().addAll(showAcademicCheck, academicAffilPane);

        FlowPane rolePane = new FlowPane(12, 8);
        for (OperationalRoleCode role : OperationalRoleCode.values()) {
            CheckBox cb = new CheckBox(role.displayName());
            cb.selectedProperty().addListener((o, ov, nv) -> markUnsavedIfManual(createPresetCombo));
            createRoleBoxes.put(role, cb);
            rolePane.getChildren().add(cb);
        }

        createScopeMode.setItems(FXCollections.observableArrayList(InventoryScopeMode.values()));
        createScopeMode.setValue(InventoryScopeMode.INSTITUTION_WIDE);
        createScopeMode.valueProperty().addListener((o, ov, nv) -> markUnsavedIfManual(createPresetCombo));

        Button createBtn = new Button("Create User Account");
        createBtn.getStyleClass().add("action-button");
        createBtn.setOnAction(e -> submitCreateUser());
        DesktopErrorSupport.bindEnter(this::submitCreateUser,
                newPersonIdField, newUsernameField, newEmailField, newDisplayNameField, newPasswordField);

        refreshPresetDropdowns(null);
        applyingPresetProgrammatically = true;
        try {
            createPresetCombo.getSelectionModel().selectFirst();
            applyPreset(createPresetCombo.getValue(), createRoleBoxes, createScopeMode);
        } finally {
            applyingPresetProgrammatically = false;
        }

        VBox roleBox = new VBox(8,
                new Label("Roles (auto-selected from preset, freely adjustable):"),
                rolePane,
                new HBox(10, new Label("Inventory Scope (used for Asset Manager):"), createScopeMode)
        );
        roleBox.setPadding(new Insets(12));
        roleBox.getStyleClass().add("form-panel");

        VBox deptBox = new VBox(6, new Label("Department Memberships:"), createDeptPane);
        deptBox.setPadding(new Insets(12));
        deptBox.getStyleClass().add("form-panel");

        box.getChildren().addAll(grid, new HBox(10, new Label("Affiliations:"), affilPane), roleBox, deptBox, createBtn);
        return new Tab("Create User", box);
    }

    private Tab buildUpdateRolesTab() {
        VBox box = new VBox(12);
        box.setPadding(new Insets(14));

        editTargetLabel.getStyleClass().add("form-heading");

        editPresetCombo.setPrefWidth(260);
        editPresetCombo.setPromptText("Apply role preset...");
        editPresetCombo.setOnAction(e -> {
            if (!applyingPresetProgrammatically) {
                applyPreset(editPresetCombo.getValue(), editRoleBoxes, editScopeMode);
            }
        });
        Button saveEditPresetBtn = new Button("Save as Preset...");
        saveEditPresetBtn.getStyleClass().add("secondary-button");
        saveEditPresetBtn.setOnAction(e -> openSavePresetDialog(editRoleBoxes, editScopeMode, editPresetCombo));
        Button manageEditPresetBtn = new Button("Manage Presets...");
        manageEditPresetBtn.getStyleClass().add("secondary-button");
        manageEditPresetBtn.setOnAction(e -> openManagePresetsDialog());

        FlowPane rolePane = new FlowPane(12, 8);
        for (OperationalRoleCode role : OperationalRoleCode.values()) {
            CheckBox cb = new CheckBox(role.displayName());
            cb.selectedProperty().addListener((o, ov, nv) -> markUnsavedIfManual(editPresetCombo));
            editRoleBoxes.put(role, cb);
            rolePane.getChildren().add(cb);
        }

        editScopeMode.setItems(FXCollections.observableArrayList(InventoryScopeMode.values()));
        editScopeMode.setValue(InventoryScopeMode.INSTITUTION_WIDE);
        editScopeMode.valueProperty().addListener((o, ov, nv) -> markUnsavedIfManual(editPresetCombo));

        editReasonField.setPromptText("Audit reason for role or scope update...");
        Button saveRolesBtn = new Button("Update Roles");
        saveRolesBtn.getStyleClass().add("action-button");
        saveRolesBtn.setOnAction(e -> submitUpdateRoles());
        Button saveDeptsBtn = new Button("Update Departments");
        saveDeptsBtn.getStyleClass().add("secondary-button");
        saveDeptsBtn.setOnAction(e -> submitUpdateDepartments());
        Button saveScopeBtn = new Button("Update Asset Manager Scope");
        saveScopeBtn.getStyleClass().add("secondary-button");
        saveScopeBtn.setOnAction(e -> submitUpdateScope());

        VBox roleCard = new VBox(10,
                new HBox(10, new Label("Preset:"), editPresetCombo, saveEditPresetBtn, manageEditPresetBtn),
                rolePane,
                new HBox(10, new Label("Inventory Scope Mode:"), editScopeMode)
        );
        roleCard.setPadding(new Insets(12));
        roleCard.getStyleClass().add("form-panel");

        VBox deptCard = new VBox(6, new Label("Departments:"), editDeptPane);
        deptCard.setPadding(new Insets(12));
        deptCard.getStyleClass().add("form-panel");

        HBox btnRow = new HBox(8, saveRolesBtn, saveDeptsBtn, saveScopeBtn);
        box.getChildren().addAll(editTargetLabel, roleCard, deptCard, editReasonField, btnRow);
        return new Tab("Update Roles & Access", box);
    }

    private Tab buildPolicyTab() {
        VBox box = new VBox(10);
        box.setPadding(new Insets(14));
        Label info = new Label("Configure the server-enforced idle session timeout (5 to 120 minutes).");
        info.getStyleClass().add("muted-text");
        policyTimeoutField.setPromptText("e.g. 30");
        policyTimeoutField.setMaxWidth(160);
        Button saveBtn = new Button("Save Session Timeout");
        saveBtn.getStyleClass().add("action-button");
        saveBtn.setOnAction(e -> submitSessionPolicy());
        DesktopErrorSupport.bindEnter(this::submitSessionPolicy, policyTimeoutField);
        box.getChildren().addAll(info, new HBox(10, new Label("Inactivity Timeout (minutes):"), policyTimeoutField, saveBtn));
        return new Tab("Session Policy", box);
    }

    private void applyPreset(
            RolePreset preset,
            Map<OperationalRoleCode, CheckBox> roleBoxes,
            ComboBox<InventoryScopeMode> scopeCombo
    ) {
        if (preset == null || preset.unsavedMarker()) {
            return;
        }
        applyingPresetProgrammatically = true;
        try {
            for (Map.Entry<OperationalRoleCode, CheckBox> entry : roleBoxes.entrySet()) {
                entry.getValue().setSelected(preset.roles().contains(entry.getKey()));
            }
            if (preset.institutionWideScope()) {
                scopeCombo.setValue(InventoryScopeMode.INSTITUTION_WIDE);
            }
        } finally {
            applyingPresetProgrammatically = false;
        }
    }

    private void markUnsavedIfManual(ComboBox<RolePreset> combo) {
        if (applyingPresetProgrammatically) return;
        RolePreset cur = combo.getValue();
        if (cur == null || !cur.unsavedMarker()) {
            applyingPresetProgrammatically = true;
            try {
                combo.setValue(UNSAVED_CUSTOM);
            } finally {
                applyingPresetProgrammatically = false;
            }
        }
    }

    private void refreshPresetDropdowns(String selectNameOnCreateOrEdit) {
        List<RolePreset> all = new java.util.ArrayList<>(BUILTIN_PRESETS);
        for (CustomRolePresetStore.CustomPreset cp : customPresetStore.loadAll()) {
            all.add(new RolePreset(cp.name(), cp.roles(), cp.institutionWideScope(), true, false));
        }
        all.add(UNSAVED_CUSTOM);

        applyingPresetProgrammatically = true;
        try {
            RolePreset prevCreate = createPresetCombo.getValue();
            RolePreset prevEdit = editPresetCombo.getValue();
            createPresetCombo.setItems(FXCollections.observableArrayList(all));
            editPresetCombo.setItems(FXCollections.observableArrayList(all));
            if (selectNameOnCreateOrEdit != null) {
                all.stream().filter(p -> p.custom() && p.label().equalsIgnoreCase(selectNameOnCreateOrEdit))
                        .findFirst()
                        .ifPresent(p -> {
                            createPresetCombo.setValue(p);
                            editPresetCombo.setValue(p);
                        });
            } else {
                if (prevCreate != null) {
                    all.stream().filter(p -> p.label().equalsIgnoreCase(prevCreate.label()))
                            .findFirst().ifPresent(createPresetCombo::setValue);
                }
                if (prevEdit != null) {
                    all.stream().filter(p -> p.label().equalsIgnoreCase(prevEdit.label()))
                            .findFirst().ifPresent(editPresetCombo::setValue);
                }
            }
        } finally {
            applyingPresetProgrammatically = false;
        }
    }

    private void openSavePresetDialog(
            Map<OperationalRoleCode, CheckBox> roleBoxes,
            ComboBox<InventoryScopeMode> scopeCombo,
            ComboBox<RolePreset> targetCombo
    ) {
        Set<OperationalRoleCode> selectedRoles = roleBoxes.entrySet().stream()
                .filter(e -> e.getValue().isSelected())
                .map(Map.Entry::getKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (selectedRoles.isEmpty()) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null,
                    new IllegalArgumentException("Select at least one role before saving a preset."));
            return;
        }
        TextField nameField = new TextField();
        nameField.setPromptText("e.g., Lab Coordinator (Req + Custodian)");
        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Preset Name *", nameField,
                "Saved locally on this desktop for quick reuse in Create User and Update Roles.");
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dlg = UiSupport.createTaskDialog(
                rootScroll, "Save Custom Role Preset",
                "Includes " + selectedRoles.size() + " role(s) and current scope mode.",
                grid, "Save Preset", false);
        java.util.Optional<javafx.scene.control.ButtonType> res = dlg.showAndWait();
        if (res.isEmpty() || res.get().getButtonData() != javafx.scene.control.ButtonBar.ButtonData.OK_DONE) return;

        String name = nameField.getText() != null ? nameField.getText().trim() : "";
        if (name.isEmpty()) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null,
                    new IllegalArgumentException("Preset name cannot be empty."));
            return;
        }
        boolean collidesBuiltin = BUILTIN_PRESETS.stream().anyMatch(p -> p.label().equalsIgnoreCase(name))
                || UNSAVED_CUSTOM.label().equalsIgnoreCase(name);
        if (collidesBuiltin) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null,
                    new IllegalArgumentException("Choose a unique name that does not match a built-in preset."));
            return;
        }
        try {
            boolean instWide = scopeCombo.getValue() == InventoryScopeMode.INSTITUTION_WIDE;
            customPresetStore.save(new CustomRolePresetStore.CustomPreset(name, selectedRoles, instWide));
            refreshPresetDropdowns(null);
            applyingPresetProgrammatically = true;
            try {
                targetCombo.getItems().stream()
                        .filter(p -> p.custom() && p.label().equalsIgnoreCase(name))
                        .findFirst().ifPresent(targetCombo::setValue);
            } finally {
                applyingPresetProgrammatically = false;
            }
            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Saved custom role preset '" + name + "'.");
        } catch (Exception ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, ex);
        }
    }

    private void openManagePresetsDialog() {
        ObservableList<CustomRolePresetStore.CustomPreset> listItems =
                FXCollections.observableArrayList(customPresetStore.loadAll());
        javafx.scene.control.ListView<CustomRolePresetStore.CustomPreset> lv = new javafx.scene.control.ListView<>(listItems);
        lv.setPrefHeight(180);
        lv.setPlaceholder(new Label("No custom presets saved yet. Select roles and click 'Save as Preset...'."));
        lv.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(CustomRolePresetStore.CustomPreset item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String roles = item.roles().stream().map(OperationalRoleCode::displayName).collect(Collectors.joining(", "));
                    setText(item.name() + "  [" + roles + (item.institutionWideScope() ? " | Institution-Wide" : "") + "]");
                }
            }
        });

        Button renameBtn = new Button("Rename...");
        renameBtn.getStyleClass().add("secondary-button");
        renameBtn.setOnAction(e -> {
            var sel = lv.getSelectionModel().getSelectedItem();
            if (sel == null) return;
            javafx.scene.control.TextInputDialog tid = new javafx.scene.control.TextInputDialog(sel.name());
            tid.setTitle("Rename Preset");
            tid.setHeaderText("Rename '" + sel.name() + "'");
            tid.showAndWait().ifPresent(newName -> {
                String trimmed = newName.trim();
                boolean collides = BUILTIN_PRESETS.stream().anyMatch(p -> p.label().equalsIgnoreCase(trimmed));
                if (collides) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null,
                            new IllegalArgumentException("Cannot rename to a built-in preset name."));
                    return;
                }
                try {
                    customPresetStore.rename(sel.name(), trimmed);
                    listItems.setAll(customPresetStore.loadAll());
                    refreshPresetDropdowns(null);
                } catch (Exception ex) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, ex);
                }
            });
        });

        Button deleteBtn = new Button("Delete");
        deleteBtn.getStyleClass().add("danger-button");
        deleteBtn.setOnAction(e -> {
            var sel = lv.getSelectionModel().getSelectedItem();
            if (sel == null) return;
            try {
                customPresetStore.delete(sel.name());
                listItems.setAll(customPresetStore.loadAll());
                refreshPresetDropdowns(null);
            } catch (Exception ex) {
                DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, ex);
            }
        });

        VBox content = new VBox(10,
                UiSupport.createHintLabel("Built-in presets are locked. Manage your saved custom role presets below."),
                lv,
                new HBox(8, renameBtn, deleteBtn));
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dlg = UiSupport.createTaskDialog(
                rootScroll, "Manage Custom Role Presets", null, content, "Done", false);
        dlg.showAndWait();
    }

    private void rebuildDepartmentCheckboxes(List<DepartmentDto> departments) {
        Set<Long> selectedCreate = collectSelectedIds(createDeptBoxes);
        Set<Long> selectedEdit = selectedUser != null ? selectedUser.departmentIds() : collectSelectedIds(editDeptBoxes);

        createDeptPane.getChildren().clear();
        createDeptBoxes.clear();
        editDeptPane.getChildren().clear();
        editDeptBoxes.clear();

        for (DepartmentDto d : departments) {
            CheckBox cb1 = new CheckBox(d.code() + " - " + d.name());
            cb1.setSelected(selectedCreate.contains(d.departmentId()));
            createDeptBoxes.put(d.departmentId(), cb1);
            createDeptPane.getChildren().add(cb1);

            CheckBox cb2 = new CheckBox(d.code() + " - " + d.name());
            cb2.setSelected(selectedEdit.contains(d.departmentId()));
            editDeptBoxes.put(d.departmentId(), cb2);
            editDeptPane.getChildren().add(cb2);
        }
    }

    private void populateEditForm(UserSummaryDto user) {
        this.selectedUser = user;
        editTargetLabel.setText("Editing #" + user.userId() + " " + user.displayName() + " (" + user.username() + ")");
        for (Map.Entry<OperationalRoleCode, CheckBox> entry : editRoleBoxes.entrySet()) {
            entry.getValue().setSelected(user.roles().contains(entry.getKey()));
        }
        for (Map.Entry<Long, CheckBox> entry : editDeptBoxes.entrySet()) {
            entry.getValue().setSelected(user.departmentIds().contains(entry.getKey()));
        }
        if (user.inventoryScope() != null) {
            editScopeMode.setValue(user.inventoryScope().mode());
        }
        editPresetCombo.getSelectionModel().clearSelection();
    }

    private void submitCreateUser() {
        if (!canManage || httpClient == null) return;
        Set<AffiliationCode> affils = collectSelectedEnum(createAffilBoxes, AffiliationCode.class);
        Set<OperationalRoleCode> roles = collectSelectedEnum(createRoleBoxes, OperationalRoleCode.class);
        Set<Long> depts = collectSelectedIds(createDeptBoxes);
        if (roles.isEmpty()) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, new IllegalArgumentException("Select at least one role."));
            return;
        }
        InventoryScopeDto scope = roles.contains(OperationalRoleCode.ASSET_MANAGER)
                ? new InventoryScopeDto(createScopeMode.getValue(),
                        createScopeMode.getValue() == InventoryScopeMode.INSTITUTION_WIDE ? Set.of() : depts,
                        Set.of())
                : null;
        CreateUserRequest req = new CreateUserRequest(
                newPersonIdField.getText(), newUsernameField.getText(), newEmailField.getText(),
                newDisplayNameField.getText(), newPasswordField.getText(),
                affils, roles, depts, scope);

        loadingStart.accept("Creating user account...");
        httpClient.createUser(req).handle((created, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                } else {
                    newPersonIdField.clear();
                    newUsernameField.clear();
                    newEmailField.clear();
                    newDisplayNameField.clear();
                    newPasswordField.clear();
                    DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null,
                            "Created user #" + created.userId() + " (" + created.username() + ").");
                    refreshUsersAsync();
                }
                loadingEnd.accept("Ready.");
            });
            return null;
        });
    }

    private void submitUpdateRoles() {
        if (selectedUser == null || httpClient == null) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, new IllegalArgumentException("Select a user first."));
            return;
        }
        Set<OperationalRoleCode> roles = collectSelectedEnum(editRoleBoxes, OperationalRoleCode.class);
        String reason = editReasonField.getText().isBlank() ? "Updated roles via desktop console" : editReasonField.getText().trim();
        loadingStart.accept("Updating roles...");
        httpClient.updateUserRoles(selectedUser.userId(), new UpdateRolesRequest(roles, reason)).handle((u, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                } else {
                    DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Updated roles for " + u.username() + ".");
                    refreshUsersAsync();
                }
                loadingEnd.accept("Ready.");
            });
            return null;
        });
    }

    private void submitUpdateDepartments() {
        if (selectedUser == null || httpClient == null) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, new IllegalArgumentException("Select a user first."));
            return;
        }
        Set<Long> depts = collectSelectedIds(editDeptBoxes);
        String reason = editReasonField.getText().isBlank() ? "Updated departments via desktop console" : editReasonField.getText().trim();
        loadingStart.accept("Updating departments...");
        httpClient.updateUserDepartments(selectedUser.userId(), new UpdateDepartmentsRequest(depts, reason)).handle((u, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                } else {
                    DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Updated departments for " + u.username() + ".");
                    refreshUsersAsync();
                }
                loadingEnd.accept("Ready.");
            });
            return null;
        });
    }

    private void submitUpdateScope() {
        if (selectedUser == null || httpClient == null) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, new IllegalArgumentException("Select a user first."));
            return;
        }
        Set<Long> depts = collectSelectedIds(editDeptBoxes);
        InventoryScopeMode mode = editScopeMode.getValue();
        InventoryScopeDto scope = new InventoryScopeDto(mode,
                mode == InventoryScopeMode.INSTITUTION_WIDE ? Set.of() : depts, Set.of());
        String reason = editReasonField.getText().isBlank() ? "Updated inventory scope via desktop console" : editReasonField.getText().trim();
        loadingStart.accept("Updating inventory scope...");
        httpClient.updateUserInventoryScope(selectedUser.userId(), new UpdateInventoryScopeRequest(scope, reason)).handle((u, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                } else {
                    DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Updated scope for " + u.username() + ".");
                    refreshUsersAsync();
                }
                loadingEnd.accept("Ready.");
            });
            return null;
        });
    }

    private void runLifecycle(boolean activate) {
        UserSummaryDto sel = userTable.getSelectionModel().getSelectedItem();
        if (sel == null || httpClient == null) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, new IllegalArgumentException("Select a user from the table first."));
            return;
        }
        String reason = lifecycleReasonField.getText().isBlank() ? "Updated from desktop console" : lifecycleReasonField.getText().trim();
        loadingStart.accept(activate ? "Activating user..." : "Deactivating user...");
        if (activate) {
            httpClient.activateUser(sel.userId(), reason).handle((u, err) -> {
                DesktopErrorSupport.runOnFxThread(() -> {
                    if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                    else {
                        DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Activated " + u.username() + ".");
                        refreshUsersAsync();
                    }
                    loadingEnd.accept("Ready.");
                });
                return null;
            });
        } else {
            httpClient.deactivateUser(sel.userId(), reason).handle((r, err) -> {
                DesktopErrorSupport.runOnFxThread(() -> {
                    if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                    else {
                        DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null,
                                "Deactivated " + r.user().username() + ".");
                        refreshUsersAsync();
                    }
                    loadingEnd.accept("Ready.");
                });
                return null;
            });
        }
    }

    private void submitSessionPolicy() {
        if (httpClient == null) return;
        try {
            int minutes = Integer.parseInt(policyTimeoutField.getText().trim());
            loadingStart.accept("Updating session policy...");
            httpClient.updateAuthPolicy(new AuthPolicyUpdateRequest(minutes)).handle((res, err) -> {
                DesktopErrorSupport.runOnFxThread(() -> {
                    if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                    else DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null,
                            "Session timeout updated to " + res.sessionInactivityTimeoutMinutes() + " minutes.");
                    loadingEnd.accept("Ready.");
                });
                return null;
            });
        } catch (NumberFormatException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, new IllegalArgumentException("Enter a whole number between 5 and 120."));
        }
    }

    private static <E extends Enum<E>> Set<E> collectSelectedEnum(Map<E, CheckBox> boxes, Class<E> cls) {
        Set<E> out = EnumSet.noneOf(cls);
        for (Map.Entry<E, CheckBox> e : boxes.entrySet()) {
            if (e.getValue().isSelected()) out.add(e.getKey());
        }
        return out;
    }

    private static Set<Long> collectSelectedIds(Map<Long, CheckBox> boxes) {
        Set<Long> out = new LinkedHashSet<>();
        for (Map.Entry<Long, CheckBox> e : boxes.entrySet()) {
            if (e.getValue().isSelected()) out.add(e.getKey());
        }
        return out;
    }

    private static TableColumn<UserSummaryDto, String> col(
            String title, java.util.function.Function<UserSummaryDto, String> fn) {
        TableColumn<UserSummaryDto, String> c = new TableColumn<>(title);
        c.setCellValueFactory(d -> new SimpleStringProperty(fn.apply(d.getValue())));
        return c;
    }
}
