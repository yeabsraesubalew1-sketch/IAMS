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
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Organization -> Physical Locations view providing a hierarchy tree browser,
 * filtering, location details, creation, editing/reparenting, and confirmation-gated archival.
 */
public final class LocationsViewPane {

    private static final String ALL_OPTION = "ALL";
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
    private static final Set<LocationType> ROOT_PERMITTED_TYPES = EnumSet.of(
            LocationType.SITE,
            LocationType.BUILDING,
            LocationType.STORAGE_AREA,
            LocationType.OTHER
    );
    private static final Map<LocationType, Set<LocationType>> PERMITTED_PARENT_TYPES = buildPermittedParentTypes();

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private boolean canManage;
    private Long editingLocationId;
    private LocationDto editingOriginalLocation;
    private boolean parentResolutionBlocked;
    private boolean parentDirectoryAvailable = true;
    private final AtomicLong refreshGeneration = new AtomicLong(0);
    private final List<LocationDto> displayedLocations = new ArrayList<>();
    private final List<LocationDto> directoryLocations = new ArrayList<>();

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

        Label heading = new Label("Physical Locations");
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
        DesktopErrorSupport.bindEnter(this::refreshLocationsAsync, searchField);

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
        typeInputBox.valueProperty().addListener((obs, oldType, newType) -> {
            if (parentDirectoryAvailable) {
                rebuildParentOptions(directoryLocations);
            }
        });

        parentInputBox = new ComboBox<>(FXCollections.observableArrayList(ParentOption.root()));
        parentInputBox.setValue(ParentOption.root());
        parentInputBox.setPromptText("No legal parent available for selected type");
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
        DesktopErrorSupport.bindEnter(this::saveFromForm, nameField, codeField);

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
        updateSaveButtonDisabled();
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

    public boolean isParentResolutionBlocked() {
        return parentResolutionBlocked;
    }

    public TreeView<LocationDto> getLocationTreeView() {
        return locationTreeView;
    }

    public ComboBox<ParentOption> getParentInputBox() {
        return parentInputBox;
    }

    public TextField getNameField() {
        return nameField;
    }

    public TextField getCodeField() {
        return codeField;
    }

    public TextArea getDescriptionArea() {
        return descriptionArea;
    }

    public ComboBox<LocationType> getTypeInputBox() {
        return typeInputBox;
    }

    public Button getSaveButton() {
        return saveButton;
    }

    public void setFilters(String searchQuery, LocationType typeFilter, OrganizationStatus statusFilter, boolean rootOnly) {
        searchField.setText(searchQuery != null ? searchQuery : "");
        typeFilterBox.setValue(typeFilter != null ? typeFilter.name() : ALL_OPTION);
        statusFilterBox.setValue(statusFilter != null ? statusFilter.name() : ALL_OPTION);
        rootOnlyCheck.setSelected(rootOnly);
    }

    public boolean selectLocationInTree(long locationId) {
        TreeItem<LocationDto> root = locationTreeView.getRoot();
        if (root == null) {
            return false;
        }
        TreeItem<LocationDto> match = findTreeItem(root, locationId);
        if (match != null) {
            locationTreeView.getSelectionModel().select(match);
            return true;
        }
        return false;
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
        boolean hasFilter = (query != null && !query.isBlank())
                || typeFilter != null
                || statusFilter != null
                || rootOnly;

        runOnFx(() -> beginLoading.accept("Loading physical locations..."));
        long generation = refreshGeneration.incrementAndGet();

        CompletableFuture<LocationListResponse> filteredFuture =
                httpClient.listLocations(query, null, rootOnly, typeFilter, statusFilter);
        CompletableFuture<LocationListResponse> directoryFuture = hasFilter
                ? httpClient.listLocations(null, null, false, null, null)
                : filteredFuture;

        return CompletableFuture.allOf(filteredFuture, directoryFuture)
                .handle((ignored, combinedErr) -> {
                    LocationListResponse filtered = !filteredFuture.isCompletedExceptionally()
                            ? filteredFuture.join()
                            : null;
                    LocationListResponse directory = !directoryFuture.isCompletedExceptionally()
                            ? directoryFuture.join()
                            : null;
                    Throwable filteredErr = filteredFuture.isCompletedExceptionally()
                            ? unwrapFuture(filteredFuture)
                            : null;
                    Throwable directoryErr = directoryFuture.isCompletedExceptionally()
                            ? unwrapFuture(directoryFuture)
                            : null;

                    CompletableFuture<Void> fxApplied = new CompletableFuture<>();
                    runOnFx(() -> {
                        try {
                            if (generation != refreshGeneration.get()) {
                                return;
                            }
                            if (filteredErr != null) {
                                if (directoryErr != null) {
                                    parentDirectoryAvailable = false;
                                }
                                feedbackLabel.setText(formatError(filteredErr));
                            } else {
                                displayedLocations.clear();
                                displayedLocations.addAll(filtered.locations());
                                rebuildTree(filtered.locations());

                                if (directoryErr == null && directory != null) {
                                    parentDirectoryAvailable = true;
                                    directoryLocations.clear();
                                    directoryLocations.addAll(directory.locations());
                                    rebuildParentOptions(directory.locations());
                                    feedbackLabel.setText("Loaded " + filtered.locations().size() + " physical location(s).");
                                } else {
                                    parentDirectoryAvailable = false;
                                    directoryLocations.clear();
                                    parentInputBox.setItems(FXCollections.observableArrayList(ParentOption.root()));
                                    if (editingOriginalLocation != null && editingOriginalLocation.parentLocationId() != null) {
                                        markUnresolvedParent(editingOriginalLocation.parentLocationId(),
                                                editingOriginalLocation.parentLocationName(), directoryErr);
                                    } else {
                                        feedbackLabel.setText("Loaded " + filtered.locations().size()
                                                + " physical location(s), but the parent directory failed to load: "
                                                + formatError(directoryErr));
                                    }
                                }
                            }
                        } finally {
                            endLoading.accept("Locations lookup complete.");
                            fxApplied.complete(null);
                        }
                    }, () -> fxApplied.complete(null));
                    return fxApplied.thenApply(v -> {
                        if (filteredErr != null) {
                            rethrowUnwrapped(filteredErr);
                        }
                        return filtered;
                    });
                })
                .thenCompose(f -> f);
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
        return updateLocationAsync(
                locationId,
                new UpdateLocationRequest(parentLocationId, locationType, name, code, description)
        );
    }

    public CompletableFuture<LocationDto> updateLocationAsync(long locationId, UpdateLocationRequest request) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept("Updating physical location..."));
        return httpClient.updateLocation(locationId, request)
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

    public CompletableFuture<LocationDto> saveEditorChangesAsync() {
        if (!canManage) {
            feedbackLabel.setText("You have read-only access to physical locations.");
            return CompletableFuture.failedFuture(new IllegalStateException("Read-only access"));
        }
        if (editingLocationId == null) {
            ParentOption selectedParent = parentInputBox.getValue();
            if (selectedParent == null) {
                feedbackLabel.setText("Select a valid parent location or '(Root - No Parent)'.");
                return CompletableFuture.failedFuture(new IllegalStateException("Parent option is not resolved"));
            }
            return createLocationAsync(
                    selectedParent.locationId(),
                    typeInputBox.getValue(),
                    nameField.getText(),
                    codeField.getText(),
                    descriptionArea.getText()
            );
        }
        if (parentResolutionBlocked || editingOriginalLocation == null) {
            String msg = "Cannot save changes because the existing parent location could not be loaded.";
            feedbackLabel.setText(msg);
            return CompletableFuture.failedFuture(new IllegalStateException(msg));
        }
        ParentOption selectedParent = parentInputBox.getValue();
        if (selectedParent == null) {
            String msg = "Cannot save changes while parent selection is unresolved.";
            feedbackLabel.setText(msg);
            return CompletableFuture.failedFuture(new IllegalStateException(msg));
        }

        UpdateLocationRequest.Builder builder = UpdateLocationRequest.builder();
        Long selectedParentId = selectedParent.locationId();
        if (!Objects.equals(selectedParentId, editingOriginalLocation.parentLocationId())) {
            builder.parentLocationId(selectedParentId);
        }
        LocationType selectedType = typeInputBox.getValue();
        if (selectedType != editingOriginalLocation.locationType()) {
            builder.locationType(selectedType);
        }
        String enteredName = nameField.getText() != null ? nameField.getText().trim() : "";
        if (!Objects.equals(enteredName, editingOriginalLocation.name())) {
            builder.name(nameField.getText());
        }
        String enteredCode = normalizeBlankToNull(codeField.getText());
        if (!Objects.equals(enteredCode, editingOriginalLocation.code())) {
            builder.code(enteredCode);
        }
        String enteredDesc = normalizeBlankToNull(descriptionArea.getText());
        if (!Objects.equals(enteredDesc, editingOriginalLocation.description())) {
            builder.description(enteredDesc);
        }
        return updateLocationAsync(editingLocationId, builder.build());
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
        saveEditorChangesAsync();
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
        editingOriginalLocation = null;
        parentResolutionBlocked = false;
        updateSaveButtonDisabled();
        editorHeadingLabel.setText("Create Physical Location");
        saveButton.setText("Create Location");
        nameField.clear();
        codeField.clear();
        descriptionArea.clear();
        archiveReasonField.clear();
        if (parentDirectoryAvailable) {
            rebuildParentOptions(directoryLocations);
        }
        if (currentSelection != null && currentSelection.getValue() != null) {
            LocationDto parent = currentSelection.getValue();
            if (!selectExistingOption(parent.locationId())) {
                selectDefaultParentForType(typeInputBox.getValue());
            }
        } else {
            selectDefaultParentForType(typeInputBox.getValue());
        }
    }

    private void populateEditor(LocationDto dto) {
        editingLocationId = dto.locationId();
        editingOriginalLocation = dto;
        editorHeadingLabel.setText("Edit Location #" + dto.locationId() + " [" + dto.status().name() + "]");
        typeInputBox.setValue(dto.locationType());
        resolveAndSelectParentForExisting(dto);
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

    private void rebuildParentOptions(List<LocationDto> directory) {
        ParentOption previous = parentInputBox.getValue();
        Long previousId = previous != null ? previous.locationId() : null;
        LocationType selectedType = typeInputBox.getValue() != null ? typeInputBox.getValue() : LocationType.SITE;
        Set<LocationType> allowedParentTypes = PERMITTED_PARENT_TYPES.getOrDefault(selectedType, Set.of());
        Long existingParentId = editingOriginalLocation != null ? editingOriginalLocation.parentLocationId() : null;

        Map<Long, Long> parentById = new HashMap<>();
        for (LocationDto dto : directory) {
            parentById.put(dto.locationId(), dto.parentLocationId());
        }

        List<ParentOption> options = new ArrayList<>();
        if (ROOT_PERMITTED_TYPES.contains(selectedType)) {
            options.add(ParentOption.root());
        }
        for (LocationDto dto : directory) {
            if (!allowedParentTypes.contains(dto.locationType())) {
                continue;
            }
            if (dto.status() == OrganizationStatus.ARCHIVED && !Objects.equals(dto.locationId(), existingParentId)) {
                continue;
            }
            if (editingLocationId != null && isSelfOrDescendant(dto.locationId(), editingLocationId, parentById)) {
                continue;
            }
            options.add(new ParentOption(
                    dto.locationId(),
                    "[" + dto.locationType().name() + "] " + dto.hierarchyPath()
                            + (dto.status() == OrganizationStatus.ARCHIVED ? " [ARCHIVED]" : "")
            ));
        }
        parentInputBox.setItems(FXCollections.observableArrayList(options));

        if (editingLocationId != null && editingOriginalLocation != null) {
            if (previous != null && selectExistingOption(previousId)) {
                parentResolutionBlocked = false;
                updateSaveButtonDisabled();
            } else if (selectedType == editingOriginalLocation.locationType()) {
                resolveAndSelectParentForExisting(editingOriginalLocation);
            } else {
                selectDefaultParentForType(selectedType);
                parentResolutionBlocked = false;
                updateSaveButtonDisabled();
            }
            return;
        }

        if (previous != null && selectExistingOption(previousId)) {
            parentResolutionBlocked = false;
        } else {
            selectDefaultParentForType(selectedType);
            parentResolutionBlocked = false;
        }
        updateSaveButtonDisabled();
    }

    private void selectDefaultParentForType(LocationType childType) {
        if (childType != null && ROOT_PERMITTED_TYPES.contains(childType) && selectExistingOption(null)) {
            return;
        }
        if (!parentInputBox.getItems().isEmpty()) {
            parentInputBox.setValue(parentInputBox.getItems().get(0));
        } else {
            parentInputBox.setValue(null);
        }
    }

    private static boolean isSelfOrDescendant(long candidateId, long targetId, Map<Long, Long> parentById) {
        Long cursor = candidateId;
        Set<Long> visited = new HashSet<>();
        while (cursor != null && visited.add(cursor)) {
            if (cursor == targetId) {
                return true;
            }
            cursor = parentById.get(cursor);
        }
        return false;
    }

    private static Map<LocationType, Set<LocationType>> buildPermittedParentTypes() {
        EnumMap<LocationType, Set<LocationType>> map = new EnumMap<>(LocationType.class);
        map.put(LocationType.SITE, Set.of());
        map.put(LocationType.BUILDING, EnumSet.of(LocationType.SITE));
        map.put(LocationType.FLOOR, EnumSet.of(LocationType.BUILDING));
        map.put(LocationType.ROOM, EnumSet.of(LocationType.FLOOR, LocationType.BUILDING));
        map.put(LocationType.STORAGE_AREA, EnumSet.of(LocationType.SITE, LocationType.BUILDING, LocationType.FLOOR));
        map.put(LocationType.OTHER, EnumSet.of(
                LocationType.SITE, LocationType.BUILDING, LocationType.FLOOR, LocationType.ROOM));
        return map;
    }

    private void resolveAndSelectParentForExisting(LocationDto dto) {
        Long requiredParentId = dto.parentLocationId();
        if (requiredParentId == null) {
            parentInputBox.setValue(ParentOption.root());
            parentResolutionBlocked = false;
            updateSaveButtonDisabled();
            return;
        }
        if (!parentDirectoryAvailable || !selectExistingOption(requiredParentId)) {
            markUnresolvedParent(requiredParentId, dto.parentLocationName(), null);
            return;
        }
        parentResolutionBlocked = false;
        updateSaveButtonDisabled();
    }

    private boolean selectExistingOption(Long parentLocationId) {
        for (ParentOption opt : parentInputBox.getItems()) {
            if (Objects.equals(opt.locationId(), parentLocationId)) {
                parentInputBox.setValue(opt);
                return true;
            }
        }
        return false;
    }

    private void markUnresolvedParent(Long parentId, String parentName, Throwable cause) {
        parentResolutionBlocked = true;
        parentInputBox.setValue(null);
        updateSaveButtonDisabled();
        String label = parentName != null && !parentName.isBlank() ? parentName : ("#" + parentId);
        String detail = cause != null ? " (" + formatError(cause) + ")" : "";
        feedbackLabel.setText("Existing parent location '" + label + "' (ID " + parentId
                + ") could not be resolved in the parent directory" + detail
                + ". Saving is disabled to prevent silently detaching this location.");
    }

    private void updateSaveButtonDisabled() {
        saveButton.setDisable(!canManage || parentResolutionBlocked);
    }

    private static TreeItem<LocationDto> findTreeItem(TreeItem<LocationDto> node, long locationId) {
        if (node.getValue() != null && node.getValue().locationId() == locationId) {
            return node;
        }
        for (TreeItem<LocationDto> child : node.getChildren()) {
            TreeItem<LocationDto> found = findTreeItem(child, locationId);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static String normalizeBlankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static Throwable unwrapFuture(CompletableFuture<?> future) {
        try {
            future.join();
            return null;
        } catch (Exception ex) {
            return unwrap(ex);
        }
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
        runOnFx(action, () -> {
        });
    }

    private static void runOnFx(Runnable action, Runnable onToolkitUnavailable) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            try {
                Platform.runLater(action);
            } catch (IllegalStateException ignored) {
                onToolkitUnavailable.run();
            }
        }
    }

    public record ParentOption(Long locationId, String label) {
        public static ParentOption root() {
            return new ParentOption(null, "(Root - No Parent)");
        }

        @Override
        public String toString() {
            return label;
        }
    }
}
