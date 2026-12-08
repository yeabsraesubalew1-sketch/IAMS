package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.CreateLocationRequest;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.LocationListResponse;
import et.edu.dbu.iams.contracts.LocationType;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateLocationRequest;
import et.edu.dbu.iams.desktop.http.ApiClientException;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Organization -> Physical Locations view providing a hierarchy tree browser,
 * filtering, location details, creation, editing/reparenting, and confirmation-gated archival.
 */
public final class LocationsViewPane {

    private static final String ALL_OPTION = "ALL";
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private boolean canManage;
    private Long editingLocationId;
    private final List<LocationDto> loadedLocations = new ArrayList<>();

    private final ScrollPane rootScroll;
    private final TextField searchField;
    private final ComboBox<String> typeFilterBox;
    private final ComboBox<String> statusFilterBox;
    private final CheckBox rootOnlyCheck;
    private final TreeView<LocationDto> locationTreeView;
    private final Label detailsLabel;
    private final Label editorHeadingLabel;
    private final ComboBox<LocationType> typeInputBox;
    private final ComboBox<ParentOption> parentInputBox;
    private final TextField nameField;
    private final TextField codeField;
    private final TextArea descriptionArea;
    private final TextField archiveReasonField;
    private final Button saveButton;
    private final Button newLocationButton;
    private final Button archiveButton;
    private final Label feedbackLabel;

    public LocationsViewPane(Consumer<String> beginLoading, Consumer<String> endLoading) {
        this.beginLoading = beginLoading;
        this.endLoading = endLoading;

        VBox container = new VBox(14);
        container.setPadding(new Insets(20));
        container.getStyleClass().add("content-card");

        Label heading = new Label("Organization — Physical Locations");
        heading.getStyleClass().add("section-heading");

        Label intro = new Label("Browse institutional sites, buildings, floors, rooms, and storage areas. "
                + "Hierarchy compatibility and archival integrity are enforced server-side.");
        intro.setWrapText(true);
        intro.getStyleClass().add("muted-text");

        searchField = new TextField();
        searchField.setPromptText("Search name, code, description, or hierarchy path");
        HBox.setHgrow(searchField, Priority.ALWAYS);

        List<String> typeOptions = new ArrayList<>();
        typeOptions.add(ALL_OPTION);
        for (LocationType type : LocationType.values()) {
            typeOptions.add(type.name());
        }
        typeFilterBox = new ComboBox<>(FXCollections.observableArrayList(typeOptions));
        typeFilterBox.setValue(ALL_OPTION);

        statusFilterBox = new ComboBox<>(FXCollections.observableArrayList(
                ALL_OPTION, OrganizationStatus.ACTIVE.name(), OrganizationStatus.ARCHIVED.name()));
        statusFilterBox.setValue(ALL_OPTION);

        rootOnlyCheck = new CheckBox("Root Only");

        Button refreshButton = new Button("Filter / Refresh");
        refreshButton.getStyleClass().add("action-button");
        refreshButton.setOnAction(e -> refreshLocationsAsync());

        HBox filterBar = new HBox(10, searchField, typeFilterBox, statusFilterBox, rootOnlyCheck, refreshButton);

        locationTreeView = new TreeView<>();
        locationTreeView.setShowRoot(false);
        locationTreeView.setPrefWidth(360);
        locationTreeView.setPrefHeight(420);
        locationTreeView.setCellFactory(tv -> new TreeCell<>() {
            @Override
            protected void updateItem(LocationDto item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                } else {
                    String codePart = item.code() != null ? " (" + item.code() + ")" : "";
                    String statusTag = item.status() == OrganizationStatus.ARCHIVED ? " [ARCHIVED]" : "";
                    setText("[" + item.locationType().name() + "] " + item.name() + codePart + statusTag);
                }
            }
        });
        locationTreeView.getSelectionModel().selectedItemProperty().addListener((obs, oldItem, newItem) -> {
            if (newItem != null && newItem.getValue() != null) {
                showDetails(newItem.getValue());
                populateEditor(newItem.getValue());
            }
        });

        VBox detailsPanel = new VBox(8);
        detailsPanel.setPadding(new Insets(12));
        detailsPanel.getStyleClass().add("status-panel");
        Label detailsHeading = new Label("Selected Location Details");
        detailsHeading.getStyleClass().add("form-heading");
        detailsLabel = new Label("Select a location in the hierarchy tree to inspect details.");
        detailsLabel.setWrapText(true);
        detailsLabel.getStyleClass().add("status-value");
        detailsPanel.getChildren().addAll(detailsHeading, detailsLabel);

        VBox editorPanel = new VBox(8);
        editorPanel.setPadding(new Insets(12));
        editorPanel.getStyleClass().add("form-panel");

        editorHeadingLabel = new Label("Create Physical Location");
        editorHeadingLabel.getStyleClass().add("form-heading");

        typeInputBox = new ComboBox<>(FXCollections.observableArrayList(LocationType.values()));
        typeInputBox.setValue(LocationType.SITE);
        typeInputBox.setMaxWidth(Double.MAX_VALUE);

        parentInputBox = new ComboBox<>(FXCollections.observableArrayList(ParentOption.root()));
        parentInputBox.setValue(ParentOption.root());
        parentInputBox.setMaxWidth(Double.MAX_VALUE);

        nameField = new TextField();
        nameField.setPromptText("Location name (required, unique per parent)");

        codeField = new TextField();
        codeField.setPromptText("Optional location code");

        descriptionArea = new TextArea();
        descriptionArea.setPromptText("Optional description (e.g., laboratory purpose or room details)");
        descriptionArea.setPrefRowCount(3);
        descriptionArea.setWrapText(true);

        saveButton = new Button("Create Location");
        saveButton.getStyleClass().add("action-button");
        saveButton.setOnAction(e -> saveFromForm());

        newLocationButton = new Button("New Location");
        newLocationButton.getStyleClass().add("secondary-button");
        newLocationButton.setOnAction(e -> prepareNewLocation());

        archiveReasonField = new TextField();
        archiveReasonField.setPromptText("Optional archive reason");
        HBox.setHgrow(archiveReasonField, Priority.ALWAYS);

        archiveButton = new Button("Archive Selected");
        archiveButton.getStyleClass().add("secondary-button");
        archiveButton.setOnAction(e -> confirmAndArchiveSelected());

        editorPanel.getChildren().addAll(
                editorHeadingLabel,
                new Label("Location Type"),
                typeInputBox,
                new Label("Parent Location"),
                parentInputBox,
                new Label("Location Name"),
                nameField,
                new Label("Location Code (Optional)"),
                codeField,
                new Label("Description (Optional)"),
                descriptionArea,
                new HBox(10, saveButton, newLocationButton),
                new HBox(10, archiveReasonField, archiveButton)
        );

        VBox rightColumn = new VBox(12, detailsPanel, editorPanel);
        HBox.setHgrow(rightColumn, Priority.ALWAYS);
        HBox.setHgrow(locationTreeView, Priority.SOMETIMES);

        HBox workspaceRow = new HBox(16, locationTreeView, rightColumn);

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);
        feedbackLabel.getStyleClass().add("muted-text");

        container.getChildren().addAll(heading, intro, filterBar, workspaceRow, feedbackLabel);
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
        newLocationButton.setDisable(!canManage);
        archiveButton.setDisable(!canManage);
        nameField.setEditable(canManage);
        codeField.setEditable(canManage);
        descriptionArea.setEditable(canManage);
        archiveReasonField.setEditable(canManage);
    }

    public boolean isManageEnabled() {
        return canManage && !saveButton.isDisabled();
    }

    public TreeView<LocationDto> getLocationTreeView() {
        return locationTreeView;
    }

    public String getDetailsText() {
        return detailsLabel.getText();
    }

    public String getFeedbackText() {
        return feedbackLabel.getText();
    }

    public CompletableFuture<LocationListResponse> refreshLocationsAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(new LocationListResponse(List.of()));
        }
        String query = searchField.getText();
        LocationType typeFilter = parseSelectedType();
        OrganizationStatus statusFilter = parseSelectedStatus();
        boolean rootOnly = rootOnlyCheck.isSelected();

        runOnFx(() -> beginLoading.accept("Loading physical locations..."));
        return httpClient.listLocations(query, null, rootOnly, typeFilter, statusFilter)
                .handle((response, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            loadedLocations.clear();
                            loadedLocations.addAll(response.locations());
                            rebuildTree(response.locations());
                            rebuildParentOptions(response.locations());
                            feedbackLabel.setText("Loaded " + response.locations().size() + " physical location(s).");
                        }
                        endLoading.accept("Locations lookup complete.");
                    });
                    if (err != null) {
                        rethrowUnwrapped(err);
                    }
                    return response;
                });
    }

    public CompletableFuture<LocationDto> createLocationAsync(
            Long parentLocationId,
            LocationType locationType,
            String name,
            String code,
            String description
    ) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept("Creating physical location..."));
        return httpClient.createLocation(new CreateLocationRequest(parentLocationId, locationType, name, code, description))
                .handle((created, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                            endLoading.accept("Location creation failed.");
                        } else {
                            populateEditor(created);
                            showDetails(created);
                            feedbackLabel.setText("Created location #" + created.locationId()
                                    + " (" + created.hierarchyPath() + ").");
                            endLoading.accept("Location created.");
                            refreshLocationsAsync();
                        }
                    });
                    if (err != null) {
                        rethrowUnwrapped(err);
                    }
                    return created;
                });
    }

    public CompletableFuture<LocationDto> updateLocationAsync(
            long locationId,
            Long parentLocationId,
            LocationType locationType,
            String name,
            String code,
            String description
    ) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept("Updating physical location..."));
        return httpClient.updateLocation(locationId, new UpdateLocationRequest(parentLocationId, locationType, name, code, description))
                .handle((updated, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                            endLoading.accept("Location update failed.");
                        } else {
                            populateEditor(updated);
                            showDetails(updated);
                            feedbackLabel.setText("Updated location #" + updated.locationId()
                                    + " (" + updated.hierarchyPath() + ").");
                            endLoading.accept("Location updated.");
                            refreshLocationsAsync();
                        }
                    });
                    if (err != null) {
                        rethrowUnwrapped(err);
                    }
                    return updated;
                });
    }

    public CompletableFuture<LocationDto> archiveLocationAsync(long locationId, String reason) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept("Archiving physical location..."));
        return httpClient.archiveLocation(locationId, reason)
                .handle((archived, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                            endLoading.accept("Location archive failed.");
                        } else {
                            populateEditor(archived);
                            showDetails(archived);
                            archiveReasonField.clear();
                            feedbackLabel.setText("Archived location #" + archived.locationId()
                                    + " (" + archived.name() + ").");
                            endLoading.accept("Location archived.");
                            refreshLocationsAsync();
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
            feedbackLabel.setText("You have read-only access to physical locations.");
            return;
        }
        ParentOption selectedParent = parentInputBox.getValue();
        Long parentId = selectedParent != null ? selectedParent.locationId() : null;
        LocationType type = typeInputBox.getValue();
        if (editingLocationId == null) {
            createLocationAsync(parentId, type, nameField.getText(), codeField.getText(), descriptionArea.getText());
        } else {
            updateLocationAsync(editingLocationId, parentId, type, nameField.getText(), codeField.getText(), descriptionArea.getText());
        }
    }

    private void confirmAndArchiveSelected() {
        TreeItem<LocationDto> selectedItem = locationTreeView.getSelectionModel().getSelectedItem();
        if (selectedItem == null || selectedItem.getValue() == null) {
            feedbackLabel.setText("Select a location in the hierarchy browser to archive.");
            return;
        }
        LocationDto selected = selectedItem.getValue();
        if (selected.status() == OrganizationStatus.ARCHIVED) {
            feedbackLabel.setText("Location '" + selected.name() + "' is already archived.");
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("Archive Physical Location");
        confirm.setHeaderText("Archive [" + selected.locationType().name() + "] " + selected.name() + "?");
        String descendantHint = selected.activeChildCount() > 0
                ? "Warning: this location has " + selected.activeChildCount() + " active direct child(ren); archival will be blocked until descendants are archived first."
                : "Archiving retains historical references and does not delete the location.";
        confirm.setContentText(descendantHint);
        Optional<ButtonType> choice = confirm.showAndWait();
        if (choice.isPresent() && choice.get() == ButtonType.OK) {
            archiveLocationAsync(selected.locationId(), archiveReasonField.getText());
        }
    }

    private void prepareNewLocation() {
        TreeItem<LocationDto> currentSelection = locationTreeView.getSelectionModel().getSelectedItem();
        editingLocationId = null;
        editorHeadingLabel.setText("Create Physical Location");
        saveButton.setText("Create Location");
        nameField.clear();
        codeField.clear();
        descriptionArea.clear();
        archiveReasonField.clear();
        if (currentSelection != null && currentSelection.getValue() != null) {
            LocationDto parent = currentSelection.getValue();
            selectParentOption(parent.locationId());
        } else {
            parentInputBox.setValue(ParentOption.root());
        }
    }

    private void populateEditor(LocationDto dto) {
        editingLocationId = dto.locationId();
        editorHeadingLabel.setText("Edit Location #" + dto.locationId() + " [" + dto.status().name() + "]");
        typeInputBox.setValue(dto.locationType());
        selectParentOption(dto.parentLocationId());
        nameField.setText(dto.name());
        codeField.setText(dto.code() != null ? dto.code() : "");
        descriptionArea.setText(dto.description() != null ? dto.description() : "");
        saveButton.setText("Save Changes");
    }

    private void showDetails(LocationDto dto) {
        String parentDisplay = dto.parentLocationId() != null
                ? "#" + dto.parentLocationId() + " (" + dto.parentLocationName() + ")"
                : "None (Root)";
        detailsLabel.setText(
                "ID: " + dto.locationId()
                        + "\nType: " + dto.locationType().name()
                        + "\nStatus: " + dto.status().name()
                        + "\nHierarchy Path: " + dto.hierarchyPath()
                        + "\nParent: " + parentDisplay
                        + "\nCode: " + (dto.code() != null ? dto.code() : "-")
                        + "\nDescription: " + (dto.description() != null ? dto.description() : "-")
                        + "\nDirect Children: " + dto.activeChildCount() + " active / " + dto.childCount() + " total"
                        + "\nUpdated: " + (dto.updatedAtUtc() != null ? TIME_FMT.format(dto.updatedAtUtc()) : "-")
        );
    }

    private void rebuildTree(List<LocationDto> locations) {
        TreeItem<LocationDto> root = new TreeItem<>(null);
        root.setExpanded(true);

        Map<Long, TreeItem<LocationDto>> itemById = new LinkedHashMap<>();
        for (LocationDto dto : locations) {
            TreeItem<LocationDto> node = new TreeItem<>(dto);
            node.setExpanded(true);
            itemById.put(dto.locationId(), node);
        }

        for (LocationDto dto : locations) {
            TreeItem<LocationDto> node = itemById.get(dto.locationId());
            TreeItem<LocationDto> parentNode = dto.parentLocationId() != null
                    ? itemById.get(dto.parentLocationId())
                    : null;
            if (parentNode != null) {
                parentNode.getChildren().add(node);
            } else {
                root.getChildren().add(node);
            }
        }
        locationTreeView.setRoot(root);
    }

    private void rebuildParentOptions(List<LocationDto> locations) {
        ParentOption previous = parentInputBox.getValue();
        Long previousId = previous != null ? previous.locationId() : null;

        List<ParentOption> options = new ArrayList<>();
        options.add(ParentOption.root());
        for (LocationDto dto : locations) {
            options.add(new ParentOption(
                    dto.locationId(),
                    "[" + dto.locationType().name() + "] " + dto.hierarchyPath()
                            + (dto.status() == OrganizationStatus.ARCHIVED ? " [ARCHIVED]" : "")
            ));
        }
        parentInputBox.setItems(FXCollections.observableArrayList(options));
        selectParentOption(previousId);
    }

    private void selectParentOption(Long parentLocationId) {
        for (ParentOption opt : parentInputBox.getItems()) {
            if (Objects.equals(opt.locationId(), parentLocationId)) {
                parentInputBox.setValue(opt);
                return;
            }
        }
        parentInputBox.setValue(ParentOption.root());
    }

    private LocationType parseSelectedType() {
        String selected = typeFilterBox.getValue();
        if (selected == null || ALL_OPTION.equals(selected)) {
            return null;
        }
        return LocationType.valueOf(selected);
    }

    private OrganizationStatus parseSelectedStatus() {
        String selected = statusFilterBox.getValue();
        if (selected == null || ALL_OPTION.equals(selected)) {
            return null;
        }
        return OrganizationStatus.valueOf(selected);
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

    public record ParentOption(Long locationId, String label) {
        public static ParentOption root() {
            return new ParentOption(null, "(Root — No Parent)");
        }

        @Override
        public String toString() {
            return label;
        }
    }
}
