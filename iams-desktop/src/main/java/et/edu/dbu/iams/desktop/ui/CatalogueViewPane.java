package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.AssetCategoryListResponse;
import et.edu.dbu.iams.contracts.AssetTypeDto;
import et.edu.dbu.iams.contracts.AssetTypeListResponse;
import et.edu.dbu.iams.contracts.CreateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.CreateAssetTypeRequest;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.OrganizationStatus;
import et.edu.dbu.iams.contracts.UpdateAssetCategoryRequest;
import et.edu.dbu.iams.contracts.UpdateAssetTypeRequest;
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
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Asset Catalogue view managing Level 1 Asset Categories and Level 2 Asset Types
 * with OD-M03-02 optional manufacturer/model, OD-M03-03 QUANTITY_TRACKED flag rules,
 * and OD-M03-04 inventory mode lock visibility.
 */
public final class CatalogueViewPane {

    private static final String ALL_OPTION = "ALL";

    private final Consumer<String> beginLoading;
    private final Consumer<String> endLoading;

    private IamsHttpClient httpClient;
    private boolean canManage;
    private Long editingCategoryId;
    private Long editingAssetTypeId;
    private AssetTypeDto editingOriginalType;

    private final ScrollPane rootScroll;

    // Categories UI
    private final TextField catSearchField;
    private final ComboBox<String> catStatusFilterBox;
    private final ObservableList<AssetCategoryDto> categoryItems = FXCollections.observableArrayList();
    private final TableView<AssetCategoryDto> categoryTable;
    private final Label catEditorHeadingLabel;
    private final TextField catCodeField;
    private final TextField catNameField;
    private final TextField catDescriptionField;
    private final TextField catArchiveReasonField;
    private final Button catSaveButton;
    private final Button catClearButton;
    private final Button catArchiveButton;

    // Asset Types UI
    private final TextField typeSearchField;
    private final ComboBox<CategoryOption> typeCategoryFilterBox;
    private final ComboBox<String> typeModeFilterBox;
    private final ComboBox<String> typeStatusFilterBox;
    private final ObservableList<AssetTypeDto> typeItems = FXCollections.observableArrayList();
    private final TableView<AssetTypeDto> typeTable;
    private final Label typeEditorHeadingLabel;
    private final ComboBox<CategoryOption> typeCategoryInputBox;
    private final TextField typeCodeField;
    private final TextField typeNameField;
    private final TextField manufacturerField;
    private final TextField modelField;
    private final TextArea typeDescriptionArea;
    private final ComboBox<InventoryMode> inventoryModeBox;
    private final Label modeLockBadgeLabel;
    private final CheckBox borrowEligibleCheck;
    private final CheckBox mandatoryCustodianCheck;
    private final TextField typeArchiveReasonField;
    private final Button typeSaveButton;
    private final Button typeClearButton;
    private final Button typeArchiveButton;

    private final Label readOnlyNoticeLabel;
    private final Label feedbackLabel;

    public CatalogueViewPane(Consumer<String> beginLoading, Consumer<String> endLoading) {
        this.beginLoading = beginLoading;
        this.endLoading = endLoading;

        VBox container = new VBox(16);
        container.setPadding(new Insets(20));
        container.getStyleClass().add("content-card");

        Label heading = new Label("Asset Catalogue - Categories & Asset Types");
        heading.getStyleClass().add("section-heading");

        Label intro = new Label("Manage institutional asset categories and equipment/resource definitions. "
                + "QUANTITY_TRACKED types forbid borrowing and mandatory custodians; inventory mode locks permanently after first registration.");
        intro.setWrapText(true);
        intro.getStyleClass().add("muted-text");

        readOnlyNoticeLabel = new Label(
                "Read-only mode: Asset Manager role is required to create, edit, or archive categories and asset types.");
        readOnlyNoticeLabel.setWrapText(true);
        readOnlyNoticeLabel.getStyleClass().addAll("pill-badge", "pill-system");

        // --- Categories section ---
        Label catHeading = new Label("Level 1: Asset Categories");
        catHeading.getStyleClass().add("form-heading");

        catSearchField = new TextField();
        catSearchField.setPromptText("Search category code or name");
        HBox.setHgrow(catSearchField, Priority.ALWAYS);

        catStatusFilterBox = new ComboBox<>(FXCollections.observableArrayList(
                ALL_OPTION, OrganizationStatus.ACTIVE.name(), OrganizationStatus.ARCHIVED.name()));
        catStatusFilterBox.setValue(ALL_OPTION);

        Button catRefreshButton = new Button("Refresh Categories");
        catRefreshButton.getStyleClass().add("action-button");
        catRefreshButton.setOnAction(e -> refreshCategoriesAsync());
        DesktopErrorSupport.bindEnter(this::refreshCategoriesAsync, catSearchField);

        HBox catFilterBar = new HBox(10, catSearchField, catStatusFilterBox, catRefreshButton);

        categoryTable = buildCategoryTable();
        categoryTable.setPrefHeight(175);
        categoryTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, sel) -> {
            if (sel != null) {
                populateCategoryEditor(sel);
            }
        });

        VBox catEditorPanel = new VBox(8);
        catEditorPanel.setPadding(new Insets(12));
        catEditorPanel.getStyleClass().add("form-panel");

        catEditorHeadingLabel = new Label("Create Asset Category");
        catEditorHeadingLabel.getStyleClass().add("form-heading");

        catCodeField = new TextField();
        catCodeField.setPromptText("Code (optional, e.g., COMP)");
        catCodeField.setPrefWidth(180);

        catNameField = new TextField();
        catNameField.setPromptText("Category name (required)");
        HBox.setHgrow(catNameField, Priority.ALWAYS);

        catDescriptionField = new TextField();
        catDescriptionField.setPromptText("Description (optional)");

        catSaveButton = new Button("Create Category");
        catSaveButton.getStyleClass().add("action-button");
        catSaveButton.setOnAction(e -> saveCategoryFromForm());

        catClearButton = new Button("New / Clear Category");
        catClearButton.getStyleClass().add("secondary-button");
        catClearButton.setOnAction(e -> resetCategoryForm());

        catArchiveReasonField = new TextField();
        catArchiveReasonField.setPromptText("Optional archive reason");
        HBox.setHgrow(catArchiveReasonField, Priority.ALWAYS);

        catArchiveButton = new Button("Archive Category");
        catArchiveButton.getStyleClass().add("secondary-button");
        catArchiveButton.setOnAction(e -> confirmAndArchiveCategory());

        catEditorPanel.getChildren().addAll(
                catEditorHeadingLabel,
                new HBox(10, catCodeField, catNameField),
                catDescriptionField,
                new HBox(10, catSaveButton, catClearButton),
                new HBox(10, catArchiveReasonField, catArchiveButton)
        );

        // --- Asset Types section ---
        Label typeHeading = new Label("Level 2: Asset Types");
        typeHeading.getStyleClass().add("form-heading");

        typeSearchField = new TextField();
        typeSearchField.setPromptText("Search type code, name, manufacturer, or model");
        HBox.setHgrow(typeSearchField, Priority.ALWAYS);

        typeCategoryFilterBox = new ComboBox<>();
        typeCategoryFilterBox.getItems().add(CategoryOption.all());
        typeCategoryFilterBox.setValue(CategoryOption.all());
        configureCategoryCombo(typeCategoryFilterBox);

        typeModeFilterBox = new ComboBox<>(FXCollections.observableArrayList(
                ALL_OPTION, InventoryMode.INDIVIDUALLY_TRACKED.name(), InventoryMode.QUANTITY_TRACKED.name()));
        typeModeFilterBox.setValue(ALL_OPTION);

        typeStatusFilterBox = new ComboBox<>(FXCollections.observableArrayList(
                ALL_OPTION, OrganizationStatus.ACTIVE.name(), OrganizationStatus.ARCHIVED.name()));
        typeStatusFilterBox.setValue(ALL_OPTION);

        Button typeRefreshButton = new Button("Refresh Types");
        typeRefreshButton.getStyleClass().add("action-button");
        typeRefreshButton.setOnAction(e -> refreshAssetTypesAsync());
        DesktopErrorSupport.bindEnter(this::refreshAssetTypesAsync, typeSearchField);

        HBox typeFilterBar = new HBox(10, typeSearchField, typeCategoryFilterBox, typeModeFilterBox,
                typeStatusFilterBox, typeRefreshButton);

        typeTable = buildTypeTable();
        typeTable.setPrefHeight(210);
        typeTable.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, sel) -> {
            if (sel != null) {
                populateTypeEditor(sel);
            }
        });

        VBox typeEditorPanel = new VBox(8);
        typeEditorPanel.setPadding(new Insets(12));
        typeEditorPanel.getStyleClass().add("form-panel");

        typeEditorHeadingLabel = new Label("Create Asset Type");
        typeEditorHeadingLabel.getStyleClass().add("form-heading");

        typeCategoryInputBox = new ComboBox<>();
        configureCategoryCombo(typeCategoryInputBox);
        typeCategoryInputBox.setPrefWidth(220);

        typeCodeField = new TextField();
        typeCodeField.setPromptText("Type code (optional)");
        typeCodeField.setPrefWidth(160);

        typeNameField = new TextField();
        typeNameField.setPromptText("Asset type name (required)");
        HBox.setHgrow(typeNameField, Priority.ALWAYS);

        manufacturerField = new TextField();
        manufacturerField.setPromptText("Manufacturer (optional)");
        HBox.setHgrow(manufacturerField, Priority.ALWAYS);

        modelField = new TextField();
        modelField.setPromptText("Model (optional)");
        HBox.setHgrow(modelField, Priority.ALWAYS);

        inventoryModeBox = new ComboBox<>(FXCollections.observableArrayList(InventoryMode.values()));
        inventoryModeBox.setValue(InventoryMode.INDIVIDUALLY_TRACKED);
        inventoryModeBox.valueProperty().addListener((obs, oldMode, newMode) -> applyQuantityPolicyUiRule());

        modeLockBadgeLabel = new Label("MODE: UNLOCKED");
        modeLockBadgeLabel.getStyleClass().add("muted-text");

        borrowEligibleCheck = new CheckBox("Borrow Eligible");
        mandatoryCustodianCheck = new CheckBox("Mandatory Custodian");

        typeDescriptionArea = new TextArea();
        typeDescriptionArea.setPromptText("Optional description");
        typeDescriptionArea.setPrefRowCount(2);

        typeSaveButton = new Button("Create Asset Type");
        typeSaveButton.getStyleClass().add("action-button");
        typeSaveButton.setOnAction(e -> saveTypeFromForm());

        typeClearButton = new Button("New / Clear Type");
        typeClearButton.getStyleClass().add("secondary-button");
        typeClearButton.setOnAction(e -> resetTypeForm());

        typeArchiveReasonField = new TextField();
        typeArchiveReasonField.setPromptText("Optional archive reason");
        HBox.setHgrow(typeArchiveReasonField, Priority.ALWAYS);

        typeArchiveButton = new Button("Archive Asset Type");
        typeArchiveButton.getStyleClass().add("secondary-button");
        typeArchiveButton.setOnAction(e -> confirmAndArchiveType());

        typeEditorPanel.getChildren().addAll(
                typeEditorHeadingLabel,
                new HBox(10, typeCategoryInputBox, typeCodeField, typeNameField),
                new HBox(10, manufacturerField, modelField),
                new HBox(12, inventoryModeBox, modeLockBadgeLabel, borrowEligibleCheck, mandatoryCustodianCheck),
                typeDescriptionArea,
                new HBox(10, typeSaveButton, typeClearButton),
                new HBox(10, typeArchiveReasonField, typeArchiveButton)
        );

        feedbackLabel = new Label();
        feedbackLabel.setWrapText(true);
        feedbackLabel.getStyleClass().add("muted-text");

        container.getChildren().addAll(
                heading, intro, readOnlyNoticeLabel,
                catHeading, catFilterBar, categoryTable, catEditorPanel,
                typeHeading, typeFilterBar, typeTable, typeEditorPanel,
                feedbackLabel
        );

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
        readOnlyNoticeLabel.setVisible(!canManage);
        readOnlyNoticeLabel.setManaged(!canManage);
        catSaveButton.setDisable(!canManage);
        catClearButton.setDisable(!canManage);
        catArchiveButton.setDisable(!canManage);
        catCodeField.setEditable(canManage);
        catNameField.setEditable(canManage);
        catDescriptionField.setEditable(canManage);
        catArchiveReasonField.setEditable(canManage);

        typeSaveButton.setDisable(!canManage);
        typeClearButton.setDisable(!canManage);
        typeArchiveButton.setDisable(!canManage);
        typeCategoryInputBox.setDisable(!canManage);
        typeCodeField.setEditable(canManage);
        typeNameField.setEditable(canManage);
        manufacturerField.setEditable(canManage);
        modelField.setEditable(canManage);
        typeDescriptionArea.setEditable(canManage);
        typeArchiveReasonField.setEditable(canManage);
        applyModeAndPolicyDisableState();
    }

    public boolean isManageEnabled() {
        return canManage && !catSaveButton.isDisabled();
    }

    public TableView<AssetCategoryDto> getCategoryTable() {
        return categoryTable;
    }

    public TableView<AssetTypeDto> getTypeTable() {
        return typeTable;
    }

    public ComboBox<InventoryMode> getInventoryModeBox() {
        return inventoryModeBox;
    }

    public CheckBox getBorrowEligibleCheck() {
        return borrowEligibleCheck;
    }

    public CheckBox getMandatoryCustodianCheck() {
        return mandatoryCustodianCheck;
    }

    public String getModeLockBadgeText() {
        return modeLockBadgeLabel.getText();
    }

    public String getFeedbackText() {
        return feedbackLabel.getText();
    }

    public CompletableFuture<Void> refreshAllAsync() {
        return refreshCategoriesAsync().thenCompose(ignored -> refreshAssetTypesAsync()).thenApply(ignored -> null);
    }

    public CompletableFuture<AssetCategoryListResponse> refreshCategoriesAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(new AssetCategoryListResponse(List.of()));
        }
        String query = catSearchField.getText();
        OrganizationStatus status = parseStatus(catStatusFilterBox.getValue());
        runOnFx(() -> beginLoading.accept("Loading asset categories..."));
        return httpClient.listCategories(query, status)
                .handle((resp, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            categoryItems.setAll(resp.categories());
                            syncCategorySelectors(resp.categories());
                            feedbackLabel.setText("Loaded " + resp.categories().size() + " category(s).");
                        }
                        endLoading.accept("Categories loaded.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return resp;
                });
    }

    public CompletableFuture<AssetTypeListResponse> refreshAssetTypesAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(new AssetTypeListResponse(List.of()));
        }
        String query = typeSearchField.getText();
        CategoryOption catOpt = typeCategoryFilterBox.getValue();
        Long catId = catOpt != null ? catOpt.categoryId() : null;
        InventoryMode mode = parseMode(typeModeFilterBox.getValue());
        OrganizationStatus status = parseStatus(typeStatusFilterBox.getValue());
        runOnFx(() -> beginLoading.accept("Loading asset types..."));
        return httpClient.listAssetTypes(query, catId, mode, null, status)
                .handle((resp, err) -> {
                    runOnFx(() -> {
                        if (err != null) {
                            feedbackLabel.setText(formatError(unwrap(err)));
                        } else {
                            typeItems.setAll(resp.assetTypes());
                            feedbackLabel.setText("Loaded " + resp.assetTypes().size() + " asset type(s).");
                        }
                        endLoading.accept("Asset types loaded.");
                    });
                    if (err != null) {
                        throw new RuntimeException(unwrap(err));
                    }
                    return resp;
                });
    }

    public CompletableFuture<AssetCategoryDto> saveCategoryAsync(String code, String name, String description) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept(editingCategoryId == null ? "Creating category..." : "Updating category..."));
        CompletableFuture<AssetCategoryDto> call = editingCategoryId == null
                ? httpClient.createCategory(new CreateAssetCategoryRequest(emptyToNull(code), name, emptyToNull(description)))
                : httpClient.updateCategory(editingCategoryId, new UpdateAssetCategoryRequest(
                        emptyToNull(code), name, emptyToNull(description)));
        return call.handle((saved, err) -> {
            runOnFx(() -> {
                if (err != null) {
                    feedbackLabel.setText(formatError(unwrap(err)));
                } else {
                    feedbackLabel.setText("Saved category '" + saved.name() + "' (" + saved.status() + ").");
                    resetCategoryForm();
                }
                endLoading.accept("Category operation complete.");
            });
            if (err != null) {
                throw new RuntimeException(unwrap(err));
            }
            return saved;
        }).thenCompose(saved -> refreshCategoriesAsync().thenApply(ignored -> saved));
    }

    public CompletableFuture<AssetTypeDto> saveAssetTypeAsync(
            Long categoryId,
            String code,
            String name,
            String manufacturer,
            String model,
            String description,
            InventoryMode mode,
            boolean borrowEligible,
            boolean mandatoryCustodian
    ) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFx(() -> beginLoading.accept(editingAssetTypeId == null ? "Creating asset type..." : "Updating asset type..."));
        CompletableFuture<AssetTypeDto> call;
        if (editingAssetTypeId == null) {
            call = httpClient.createAssetType(new CreateAssetTypeRequest(
                    categoryId, emptyToNull(code), name, emptyToNull(manufacturer),
                    emptyToNull(model), emptyToNull(description), mode, borrowEligible, mandatoryCustodian));
        } else {
            UpdateAssetTypeRequest.Builder builder = UpdateAssetTypeRequest.builder()
                    .categoryId(categoryId)
                    .code(emptyToNull(code))
                    .name(name)
                    .manufacturer(emptyToNull(manufacturer))
                    .model(emptyToNull(model))
                    .description(emptyToNull(description))
                    .borrowEligible(borrowEligible)
                    .mandatoryCustodian(mandatoryCustodian);
            if (editingOriginalType == null || !editingOriginalType.inventoryModeLocked()) {
                builder.inventoryMode(mode);
            }
            call = httpClient.updateAssetType(editingAssetTypeId, builder.build());
        }
        return call.handle((saved, err) -> {
            runOnFx(() -> {
                if (err != null) {
                    feedbackLabel.setText(formatError(unwrap(err)));
                } else {
                    feedbackLabel.setText("Saved asset type '" + saved.name() + "' (" + saved.inventoryMode() + ").");
                    resetTypeForm();
                }
                endLoading.accept("Asset type operation complete.");
            });
            if (err != null) {
                throw new RuntimeException(unwrap(err));
            }
            return saved;
        }).thenCompose(saved -> refreshAssetTypesAsync().thenApply(ignored -> saved));
    }

    public void populateCategoryEditor(AssetCategoryDto cat) {
        editingCategoryId = cat.categoryId();
        catEditorHeadingLabel.setText("Edit Category #" + cat.categoryId());
        catCodeField.setText(cat.code() != null ? cat.code() : "");
        catNameField.setText(cat.name());
        catDescriptionField.setText(cat.description() != null ? cat.description() : "");
        catSaveButton.setText("Update Category");
    }

    public void resetCategoryForm() {
        editingCategoryId = null;
        catEditorHeadingLabel.setText("Create Asset Category");
        catCodeField.clear();
        catNameField.clear();
        catDescriptionField.clear();
        catArchiveReasonField.clear();
        catSaveButton.setText("Create Category");
        categoryTable.getSelectionModel().clearSelection();
    }

    public void populateTypeEditor(AssetTypeDto type) {
        editingAssetTypeId = type.assetTypeId();
        editingOriginalType = type;
        typeEditorHeadingLabel.setText("Edit Asset Type #" + type.assetTypeId());
        selectCategoryInput(type.categoryId());
        typeCodeField.setText(type.code() != null ? type.code() : "");
        typeNameField.setText(type.name());
        manufacturerField.setText(type.manufacturer() != null ? type.manufacturer() : "");
        modelField.setText(type.model() != null ? type.model() : "");
        typeDescriptionArea.setText(type.description() != null ? type.description() : "");
        inventoryModeBox.setValue(type.inventoryMode());
        borrowEligibleCheck.setSelected(type.borrowEligible());
        mandatoryCustodianCheck.setSelected(type.mandatoryCustodian());
        modeLockBadgeLabel.setText(type.inventoryModeLocked() ? "MODE: LOCKED" : "MODE: UNLOCKED");
        typeSaveButton.setText("Update Asset Type");
        applyModeAndPolicyDisableState();
    }

    public void resetTypeForm() {
        editingAssetTypeId = null;
        editingOriginalType = null;
        typeEditorHeadingLabel.setText("Create Asset Type");
        typeCodeField.clear();
        typeNameField.clear();
        manufacturerField.clear();
        modelField.clear();
        typeDescriptionArea.clear();
        typeArchiveReasonField.clear();
        inventoryModeBox.setValue(InventoryMode.INDIVIDUALLY_TRACKED);
        borrowEligibleCheck.setSelected(false);
        mandatoryCustodianCheck.setSelected(false);
        modeLockBadgeLabel.setText("MODE: UNLOCKED");
        typeSaveButton.setText("Create Asset Type");
        typeTable.getSelectionModel().clearSelection();
        applyModeAndPolicyDisableState();
    }

    private void saveCategoryFromForm() {
        saveCategoryAsync(catCodeField.getText(), catNameField.getText(), catDescriptionField.getText());
    }

    private void saveTypeFromForm() {
        CategoryOption catOpt = typeCategoryInputBox.getValue();
        Long catId = catOpt != null ? catOpt.categoryId() : null;
        saveAssetTypeAsync(
                catId,
                typeCodeField.getText(),
                typeNameField.getText(),
                manufacturerField.getText(),
                modelField.getText(),
                typeDescriptionArea.getText(),
                inventoryModeBox.getValue(),
                borrowEligibleCheck.isSelected(),
                mandatoryCustodianCheck.isSelected()
        );
    }

    private void confirmAndArchiveCategory() {
        AssetCategoryDto selected = categoryTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            feedbackLabel.setText("Select a category to archive.");
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("Confirm Category Archival");
        confirm.setHeaderText("Archive Asset Category '" + selected.name() + "'?");
        confirm.setContentText("Archived categories cannot accept new asset types or restricted scope assignments.");
        Optional<ButtonType> choice = confirm.showAndWait();
        if (choice.isPresent() && choice.get() == ButtonType.OK) {
            runOnFx(() -> beginLoading.accept("Archiving category..."));
            httpClient.archiveCategory(selected.categoryId(), catArchiveReasonField.getText())
                    .handle((archived, err) -> {
                        runOnFx(() -> {
                            if (err != null) {
                                feedbackLabel.setText(formatError(unwrap(err)));
                            } else {
                                feedbackLabel.setText("Archived category '" + archived.name() + "'.");
                                resetCategoryForm();
                            }
                            endLoading.accept("Category archive complete.");
                        });
                        return null;
                    })
                    .thenRun(this::refreshCategoriesAsync);
        }
    }

    private void confirmAndArchiveType() {
        AssetTypeDto selected = typeTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            feedbackLabel.setText("Select an asset type to archive.");
            return;
        }
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("Confirm Asset Type Archival");
        confirm.setHeaderText("Archive Asset Type '" + selected.name() + "'?");
        confirm.setContentText("Archived asset types cannot be referenced by new acquisitions.");
        Optional<ButtonType> choice = confirm.showAndWait();
        if (choice.isPresent() && choice.get() == ButtonType.OK) {
            runOnFx(() -> beginLoading.accept("Archiving asset type..."));
            httpClient.archiveAssetType(selected.assetTypeId(), typeArchiveReasonField.getText())
                    .handle((archived, err) -> {
                        runOnFx(() -> {
                            if (err != null) {
                                feedbackLabel.setText(formatError(unwrap(err)));
                            } else {
                                feedbackLabel.setText("Archived asset type '" + archived.name() + "'.");
                                resetTypeForm();
                            }
                            endLoading.accept("Asset type archive complete.");
                        });
                        return null;
                    })
                    .thenRun(this::refreshAssetTypesAsync);
        }
    }

    private void applyQuantityPolicyUiRule() {
        if (inventoryModeBox.getValue() == InventoryMode.QUANTITY_TRACKED) {
            borrowEligibleCheck.setSelected(false);
            mandatoryCustodianCheck.setSelected(false);
        }
        applyModeAndPolicyDisableState();
    }

    private void applyModeAndPolicyDisableState() {
        boolean locked = editingOriginalType != null && editingOriginalType.inventoryModeLocked();
        inventoryModeBox.setDisable(!canManage || locked);
        boolean quantityMode = inventoryModeBox.getValue() == InventoryMode.QUANTITY_TRACKED;
        borrowEligibleCheck.setDisable(!canManage || quantityMode);
        mandatoryCustodianCheck.setDisable(!canManage || quantityMode);
    }

    private void syncCategorySelectors(List<AssetCategoryDto> categories) {
        CategoryOption prevFilter = typeCategoryFilterBox.getValue();
        CategoryOption prevInput = typeCategoryInputBox.getValue();

        List<CategoryOption> filterOpts = new ArrayList<>();
        filterOpts.add(CategoryOption.all());
        List<CategoryOption> activeInputOpts = new ArrayList<>();
        for (AssetCategoryDto c : categories) {
            CategoryOption opt = new CategoryOption(c.categoryId(), c.name() + " (" + c.status() + ")");
            filterOpts.add(opt);
            if (c.status() == OrganizationStatus.ACTIVE) {
                activeInputOpts.add(new CategoryOption(c.categoryId(), c.name()));
            }
        }
        typeCategoryFilterBox.setItems(FXCollections.observableArrayList(filterOpts));
        typeCategoryFilterBox.setValue(prevFilter != null && filterOpts.contains(prevFilter)
                ? prevFilter : CategoryOption.all());

        typeCategoryInputBox.setItems(FXCollections.observableArrayList(activeInputOpts));
        if (prevInput != null && activeInputOpts.contains(prevInput)) {
            typeCategoryInputBox.setValue(prevInput);
        } else if (!activeInputOpts.isEmpty()) {
            typeCategoryInputBox.setValue(activeInputOpts.get(0));
        }
    }

    private void selectCategoryInput(long categoryId) {
        for (CategoryOption opt : typeCategoryInputBox.getItems()) {
            if (Objects.equals(opt.categoryId(), categoryId)) {
                typeCategoryInputBox.setValue(opt);
                return;
            }
        }
    }

    private TableView<AssetCategoryDto> buildCategoryTable() {
        TableView<AssetCategoryDto> table = new TableView<>(categoryItems);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<AssetCategoryDto, Long> idCol = new TableColumn<>("ID");
        idCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().categoryId()));
        idCol.setMaxWidth(70);

        TableColumn<AssetCategoryDto, String> codeCol = new TableColumn<>("Code");
        codeCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().code() != null ? c.getValue().code() : ""));

        TableColumn<AssetCategoryDto, String> nameCol = new TableColumn<>("Category Name");
        nameCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().name()));

        TableColumn<AssetCategoryDto, String> statusCol = new TableColumn<>("Status");
        statusCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().status().name()));

        TableColumn<AssetCategoryDto, Integer> typesCol = new TableColumn<>("Active Types");
        typesCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().activeAssetTypeCount()));

        table.getColumns().addAll(List.of(idCol, codeCol, nameCol, statusCol, typesCol));
        return table;
    }

    private TableView<AssetTypeDto> buildTypeTable() {
        TableView<AssetTypeDto> table = new TableView<>(typeItems);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<AssetTypeDto, Long> idCol = new TableColumn<>("ID");
        idCol.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().assetTypeId()));
        idCol.setMaxWidth(70);

        TableColumn<AssetTypeDto, String> catCol = new TableColumn<>("Category");
        catCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().categoryName()));

        TableColumn<AssetTypeDto, String> nameCol = new TableColumn<>("Type Name");
        nameCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().name()));

        TableColumn<AssetTypeDto, String> mfrCol = new TableColumn<>("Manufacturer / Model");
        mfrCol.setCellValueFactory(c -> {
            String m = c.getValue().manufacturer() != null ? c.getValue().manufacturer() : "";
            String mo = c.getValue().model() != null ? c.getValue().model() : "";
            String combined = (m + " " + mo).trim();
            return new SimpleStringProperty(combined.isEmpty() ? "(Generic)" : combined);
        });

        TableColumn<AssetTypeDto, String> modeCol = new TableColumn<>("Mode");
        modeCol.setCellValueFactory(c -> new SimpleStringProperty(
                c.getValue().inventoryMode().name() + (c.getValue().inventoryModeLocked() ? " [LOCKED]" : "")));

        TableColumn<AssetTypeDto, String> statusCol = new TableColumn<>("Status");
        statusCol.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().status().name()));

        table.getColumns().addAll(List.of(idCol, catCol, nameCol, mfrCol, modeCol, statusCol));
        return table;
    }

    private static void configureCategoryCombo(ComboBox<CategoryOption> box) {
        box.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(CategoryOption item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.label());
            }
        });
        box.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(CategoryOption item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.label());
            }
        });
    }

    private static OrganizationStatus parseStatus(String raw) {
        if (raw == null || raw.equals(ALL_OPTION)) {
            return null;
        }
        return OrganizationStatus.valueOf(raw);
    }

    private static InventoryMode parseMode(String raw) {
        if (raw == null || raw.equals(ALL_OPTION)) {
            return null;
        }
        return InventoryMode.valueOf(raw);
    }

    private static String emptyToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    private static Throwable unwrap(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && (cur instanceof java.util.concurrent.CompletionException
                || cur instanceof java.util.concurrent.ExecutionException)) {
            cur = cur.getCause();
        }
        return cur;
    }

    private static String formatError(Throwable t) {
        if (t instanceof ApiClientException apiEx) {
            String code = apiEx.getApiError() != null ? apiEx.getApiError().code() : String.valueOf(apiEx.getStatusCode());
            String req = apiEx.getRequestId() != null ? " [req:" + apiEx.getRequestId() + "]" : "";
            return "Error (" + code + "): " + apiEx.getMessage() + req;
        }
        return "Error: " + t.getMessage();
    }

    private static void runOnFx(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            Platform.runLater(action);
        }
    }

    public record CategoryOption(Long categoryId, String label) {
        static CategoryOption all() {
            return new CategoryOption(null, "All Categories");
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof CategoryOption that)) return false;
            return Objects.equals(categoryId, that.categoryId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(categoryId);
        }
    }
}
