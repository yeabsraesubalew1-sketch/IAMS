package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.CreateDepartmentRequest;
import et.edu.dbu.iams.contracts.DepartmentDto;
import et.edu.dbu.iams.contracts.DepartmentListResponse;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateDepartmentRequest;
import et.edu.dbu.iams.desktop.http.ApiClientException;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.application.Platform;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Organization -> Departments view supporting listing, search, status filtering,
 * creation, editing, and confirmation-gated archival over HTTP/JSON.
 */
public final class DepartmentsViewPane {

    private static final String ALL_STATUSES = "ALL";
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private boolean canManage;
    private Long editingDepartmentId;

    private final ScrollPane rootScroll;
    private final TextField searchField;
    private final ComboBox<String> statusFilterBox;
    private final ObservableList<DepartmentDto> tableItems = FXCollections.observableArrayList();
    private final TableView<DepartmentDto> departmentTable;
    private final VBox editorPanel;
    private final Label editorHeadingLabel;
    private final TextField codeField;
    private final TextField nameField;
    private final TextField archiveReasonField;
    private final Button saveButton;
    private final Button clearButton;
    private final Button archiveButton;
    private final Label feedbackLabel;

    public DepartmentsViewPane(Consumer<String> beginLoading, Consumer<String> endLoading) {
        this.beginLoading = beginLoading;
        this.endLoading = endLoading;

        VBox container = new VBox(14);
        container.setPadding(new Insets(20));
        container.getStyleClass().add("content-card");

        Label heading = new Label("Departments");
        heading.getStyleClass().add("section-heading");

        Label intro = new Label("Manage flat institutional departments. Archived departments cannot be used for new assignments.");
        intro.setWrapText(true);
        intro.getStyleClass().add("muted-text");

        searchField = new TextField();
        searchField.setPromptText("Search by department code or name");

        statusFilterBox = new ComboBox<>(FXCollections.observableArrayList(
                ALL_STATUSES, OrganizationStatus.ACTIVE.name(), OrganizationStatus.ARCHIVED.name()));
        statusFilterBox.setValue(ALL_STATUSES);

        Button searchButton = new Button("Search / Refresh");
        searchButton.getStyleClass().add("action-button");
        searchButton.setOnAction(e -> refreshDepartmentsAsync());
        DesktopErrorSupport.bindEnter(this::refreshDepartmentsAsync, searchField);

        HBox filterBar = new HBox(10, searchField, statusFilterBox, searchButton);
        HBox.setHgrow(searchField, Priority.ALWAYS);

        departmentTable = buildTable();
        departmentTable.setPrefHeight(230);
        departmentTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) -> {
            if (selected != null) {
                populateEditorFor(selected);
            }
        });

        editorPanel = new VBox(10);
        editorPanel.setPadding(new Insets(14));
        editorPanel.getStyleClass().add("form-panel");

        editorHeadingLabel = new Label("Create Department");
        editorHeadingLabel.getStyleClass().add("form-heading");

        codeField = new TextField();
        codeField.setPromptText("Department code (e.g., CS, ENG-01)");
        nameField = new TextField();
        nameField.setPromptText("Department name (e.g., Computer Science)");

        HBox fieldsRow = new HBox(10, codeField, nameField);
        codeField.setPrefWidth(220);
        HBox.setHgrow(nameField, Priority.ALWAYS);

        saveButton = new Button("Create Department");
        saveButton.getStyleClass().add("action-button");
        saveButton.setOnAction(e -> saveFromForm());
        DesktopErrorSupport.bindEnter(this::saveFromForm, codeField, nameField);

        clearButton = new Button("New / Clear");
        clearButton.getStyleClass().add("secondary-button");
        clearButton.setOnAction(e -> resetForm());

        archiveReasonField = new TextField();
        archiveReasonField.setPromptText("Optional archive reason");
        HBox.setHgrow(archiveReasonField, Priority.ALWAYS);

        archiveButton = new Button("Archive Selected");
        archiveButton.getStyleClass().add("secondary-button");
        archiveButton.setOnAction(e -> confirmAndArchiveSelected());

        HBox actionRow = new HBox(10, saveButton, clearButton);
        HBox archiveRow = new HBox(10, archiveReasonField, archiveButton);

        editorPanel.getChildren().addAll(
                editorHeadingLabel,
                fieldsRow,
                actionRow,
                archiveRow
        );

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);
        feedbackLabel.getStyleClass().add("muted-text");

        container.getChildren().addAll(heading, intro, filterBar, departmentTable, editorPanel, feedbackLabel);
        rootScroll = new ScrollPane(container);
        rootScroll.setFitToWidth(true);
        setManageEnabled(false);
    }

    public Node getView() {
        return rootScroll;
    }

    public void setHttpClient(IamsHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public void setManageEnabled(boolean canManage) {
        this.canManage = canManage;
        saveButton.setDisable(!canManage);
        clearButton.setDisable(!canManage);
        archiveButton.setDisable(!canManage);
        codeField.setEditable(canManage);
        nameField.setEditable(canManage);
        archiveReasonField.setEditable(canManage);
    }

    public boolean isManageEnabled() {
        return canManage && !saveButton.isDisabled();
    }

    public TableView<DepartmentDto> getDepartmentTable() {
        return departmentTable;
    }

    public String getFeedbackText() {
        return feedbackLabel.getText();
    }

    public CompletableFuture<DepartmentListResponse> refreshDepartmentsAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(new DepartmentListResponse(java.util.List.of()));
        }
        String query = searchField.getText();
        OrganizationStatus statusFilter = parseSelectedStatus();
        runOnFx(() -> beginLoading.accept("Loading departments..."));

        return httpClient.listDepartments(query, statusFilter)
                .handle((response, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            tableItems.setAll(response.departments());
                            feedbackLabel.setText("Loaded " + response.departments().size() + " department(s).");
                        }
                        endLoading.accept("Departments lookup complete.");
                    });
                    if (err != null) {
                        rethrowUnwrapped(err);
                    }
                    return response;
                });
    }

    public CompletableFuture<DepartmentDto> createDepartmentAsync(String code, String name) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept("Creating department..."));
        return httpClient.createDepartment(new CreateDepartmentRequest(code, name))
                .handle((created, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                            endLoading.accept("Department creation failed.");
                        } else {
                            resetForm();
                            feedbackLabel.setText("Created department #" + created.departmentId()
                                    + " (" + created.code() + " - " + created.name() + ").");
                            endLoading.accept("Department created.");
                            refreshDepartmentsAsync();
                        }
                    });
                    if (err != null) {
                        rethrowUnwrapped(err);
                    }
                    return created;
                });
    }

    public CompletableFuture<DepartmentDto> updateDepartmentAsync(long departmentId, String code, String name) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept("Updating department..."));
        return httpClient.updateDepartment(departmentId, new UpdateDepartmentRequest(code, name))
                .handle((updated, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                            endLoading.accept("Department update failed.");
                        } else {
                            populateEditorFor(updated);
                            feedbackLabel.setText("Updated department #" + updated.departmentId()
                                    + " (" + updated.code() + " - " + updated.name() + ").");
                            endLoading.accept("Department updated.");
                            refreshDepartmentsAsync();
                        }
                    });
                    if (err != null) {
                        rethrowUnwrapped(err);
                    }
                    return updated;
                });
    }

    public CompletableFuture<DepartmentDto> archiveDepartmentAsync(long departmentId, String reason) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept("Archiving department..."));
        return httpClient.archiveDepartment(departmentId, reason)
                .handle((archived, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                            endLoading.accept("Department archive failed.");
                        } else {
                            populateEditorFor(archived);
                            archiveReasonField.clear();
                            feedbackLabel.setText("Archived department #" + archived.departmentId()
                                    + " (" + archived.code() + "). Historical references remain intact.");
                            endLoading.accept("Department archived.");
                            refreshDepartmentsAsync();
                        }
                    });
                    if (err != null) {
                        rethrowUnwrapped(err);
                    }
                    return archived;
                });
    }

    private void saveFromForm() {
        if (!canManage) {
            feedbackLabel.setText("You have read-only access to departments.");
            return;
        }
        if (editingDepartmentId == null) {
            createDepartmentAsync(codeField.getText(), nameField.getText());
        } else {
            updateDepartmentAsync(editingDepartmentId, codeField.getText(), nameField.getText());
        }
    }

    private void confirmAndArchiveSelected() {
        DepartmentDto selected = departmentTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            feedbackLabel.setText("Select a department in the table to archive.");
            return;
        }
        if (selected.status() == OrganizationStatus.ARCHIVED) {
            feedbackLabel.setText("Department '" + selected.name() + "' is already archived.");
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("Archive Department");
        confirm.setHeaderText("Archive department '" + selected.code() + " - " + selected.name() + "'?");
        confirm.setContentText("Archived departments retain historical identity but cannot be used for new assignments.");
        Optional<ButtonType> choice = confirm.showAndWait();
        if (choice.isPresent() && choice.get() == ButtonType.OK) {
            archiveDepartmentAsync(selected.departmentId(), archiveReasonField.getText());
        }
    }

    private void populateEditorFor(DepartmentDto dto) {
        editingDepartmentId = dto.departmentId();
        editorHeadingLabel.setText("Edit Department #" + dto.departmentId() + " [" + dto.status().name() + "]");
        codeField.setText(dto.code());
        nameField.setText(dto.name());
        saveButton.setText("Save Changes");
    }

    private void resetForm() {
        editingDepartmentId = null;
        departmentTable.getSelectionModel().clearSelection();
        editorHeadingLabel.setText("Create Department");
        codeField.clear();
        nameField.clear();
        archiveReasonField.clear();
        saveButton.setText("Create Department");
    }

    private OrganizationStatus parseSelectedStatus() {
        String selected = statusFilterBox.getValue();
        if (selected == null || ALL_STATUSES.equals(selected)) {
            return null;
        }
        return OrganizationStatus.valueOf(selected);
    }

    @SuppressWarnings("unchecked")
    private TableView<DepartmentDto> buildTable() {
        TableView<DepartmentDto> table = new TableView<>(tableItems);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<DepartmentDto, Long> idCol = new TableColumn<>("ID");
        idCol.setCellValueFactory(data -> new SimpleObjectProperty<>(data.getValue().departmentId()));
        idCol.setMaxWidth(80);

        TableColumn<DepartmentDto, String> codeCol = new TableColumn<>("Code");
        codeCol.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().code()));
        codeCol.setPrefWidth(130);

        TableColumn<DepartmentDto, String> nameCol = new TableColumn<>("Department Name");
        nameCol.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().name()));
        nameCol.setPrefWidth(260);

        TableColumn<DepartmentDto, String> statusCol = new TableColumn<>("Status");
        statusCol.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().status().name()));
        statusCol.setPrefWidth(110);

        TableColumn<DepartmentDto, String> updatedCol = new TableColumn<>("Updated");
        updatedCol.setCellValueFactory(data -> new SimpleStringProperty(
                data.getValue().updatedAtUtc() != null ? TIME_FMT.format(data.getValue().updatedAtUtc()) : "-"));
        updatedCol.setPrefWidth(150);

        table.getColumns().addAll(idCol, codeCol, nameCol, statusCol, updatedCol);
        table.setPlaceholder(new Label("No departments found."));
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

    private static RuntimeException rethrowUnwrapped(Throwable err) {
        Throwable cause = unwrap(err);
        if (cause instanceof RuntimeException runtime) {
            throw runtime;
        }
        throw new RuntimeException(cause);
    }

    private static void runOnFx(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            try {
                Platform.runLater(action);
            } catch (IllegalStateException ignored) {
            }
        }
    }
}
