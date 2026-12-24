package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AssetCategoryDto;
import et.edu.dbu.iams.contracts.ProvisionPoliciesResponse;
import et.edu.dbu.iams.contracts.UpdateCategoryProvisionPolicyRequest;
import et.edu.dbu.iams.contracts.UpdateGlobalProvisionPolicyRequest;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.function.Consumer;

/**
 * Reservation policy settings with plain-language helper text and a Category dropdown
 * instead of raw category ID entry.
 */
public class ProvisionPoliciesViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final VBox root = new VBox(14);
    private final Label feedbackLabel = new Label();
    private final TextField globalDaysField = new TextField("7");
    private final TextField globalMaxExtField = new TextField("2");
    private final TextField globalExtDaysField = new TextField("7");

    private final ComboBox<UiSupport.EntityOption<AssetCategoryDto>> categoryPicker =
            UiSupport.createEntityPicker("Choose a category...", 240);
    private final TextField catDaysField = new TextField();
    private final TextField catMaxExtField = new TextField();
    private final TextField catExtDaysField = new TextField();
    private final ObservableList<ProvisionPoliciesResponse.CategoryProvisionPolicyDto> rows = FXCollections.observableArrayList();
    private final TableView<ProvisionPoliciesResponse.CategoryProvisionPolicyDto> table = new TableView<>(rows);

    private IamsHttpClient httpClient;
    private ReferenceDataStore refStore;

    public ProvisionPoliciesViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(20));
        root.getStyleClass().add("content-card");

        Label heading = new Label("Provisioning Policies");
        heading.getStyleClass().add("section-heading");
        Label subtitle = new Label("Control how long Central Pool reservations stay held before expiring automatically.");
        subtitle.getStyleClass().add("muted-text");
        feedbackLabel.setWrapText(true);

        VBox globalCard = new VBox(10);
        globalCard.getStyleClass().add("form-panel");
        globalCard.setPadding(new Insets(14));
        Label globalHeading = new Label("Institution-Wide Defaults");
        globalHeading.getStyleClass().add("form-heading");

        GridPane gg = UiSupport.createFormGrid();
        UiSupport.addFormRow(gg, 0, "Hold Duration (days)", globalDaysField,
                "Allowed: 1 to 30 days. Applies unless a category overrides it.");
        UiSupport.addFormRow(gg, 1, "Max Extensions", globalMaxExtField,
                "Allowed: 0 to 5 times per reservation.");
        UiSupport.addFormRow(gg, 2, "Days Added per Extension", globalExtDaysField,
                "Allowed: 1 to 30 days added each time.");
        Button saveGlobalBtn = new Button("Save Global Defaults");
        saveGlobalBtn.getStyleClass().add("action-button");
        saveGlobalBtn.setOnAction(e -> saveGlobal());
        globalCard.getChildren().addAll(globalHeading, gg, saveGlobalBtn);

        VBox overrideCard = new VBox(10);
        overrideCard.getStyleClass().add("form-panel");
        overrideCard.setPadding(new Insets(14));
        Label ovHeading = new Label("Category Overrides");
        ovHeading.getStyleClass().add("form-heading");

        table.setPrefHeight(200);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("No category overrides configured yet."));
        table.getColumns().addAll(List.of(
                col("Category", ProvisionPoliciesResponse.CategoryProvisionPolicyDto::categoryName),
                col("Hold Duration (days)", c -> String.valueOf(c.effectiveDefaultReservationDays())),
                col("Max Extensions", c -> String.valueOf(c.effectiveMaxReservationExtensions())),
                col("Days per Extension", c -> String.valueOf(c.effectiveMaxExtensionDays()))
        ));
        table.getSelectionModel().selectedItemProperty().addListener((obs, o, sel) -> {
            if (sel != null) {
                UiSupport.selectPickerById(categoryPicker, sel.categoryId());
                catDaysField.setText(String.valueOf(sel.effectiveDefaultReservationDays()));
                catMaxExtField.setText(String.valueOf(sel.effectiveMaxReservationExtensions()));
                catExtDaysField.setText(String.valueOf(sel.effectiveMaxExtensionDays()));
            }
        });

        catDaysField.setPromptText("Days (blank = global)");
        catMaxExtField.setPromptText("Max ext");
        catExtDaysField.setPromptText("Ext days");
        Button saveCatBtn = new Button("Save Override");
        saveCatBtn.getStyleClass().add("action-button");
        saveCatBtn.setOnAction(e -> saveCategory());

        overrideCard.getChildren().addAll(
                ovHeading,
                UiSupport.createHintLabel("Pick a category below (or click a row) to override the institution default."),
                table,
                new HBox(10, categoryPicker, catDaysField, catMaxExtField, catExtDaysField, saveCatBtn)
        );

        root.getChildren().addAll(heading, subtitle, globalCard, overrideCard, feedbackLabel);
    }

    public Node getView() {
        return root;
    }

    public void setHttpClient(IamsHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public void setReferenceDataStore(ReferenceDataStore refStore) {
        this.refStore = refStore;
    }

    public void clearState() {
        rows.clear();
        DesktopErrorSupport.clearFeedback(feedbackLabel);
    }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        loadingStart.accept("Loading policies...");
        if (refStore != null) {
            refStore.refreshCategoriesAsync().thenRun(() -> DesktopErrorSupport.runOnFxThread(() ->
                    UiSupport.populatePicker(categoryPicker, refStore.activeCategories(),
                            AssetCategoryDto::categoryId, c -> c.name() + " (" + c.code() + ")", true)));
        }
        httpClient.getProvisionPolicies().handle((resp, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                } else {
                    globalDaysField.setText(String.valueOf(resp.global().defaultReservationDays()));
                    globalMaxExtField.setText(String.valueOf(resp.global().maxReservationExtensions()));
                    globalExtDaysField.setText(String.valueOf(resp.global().maxExtensionDays()));
                    rows.setAll(resp.categoryOverrides());
                }
                loadingEnd.accept("Policies loaded.");
            });
            return null;
        });
    }

    private void saveGlobal() {
        if (httpClient == null) return;
        try {
            UpdateGlobalProvisionPolicyRequest req = new UpdateGlobalProvisionPolicyRequest(
                    Integer.parseInt(globalDaysField.getText().trim()),
                    Integer.parseInt(globalMaxExtField.getText().trim()),
                    Integer.parseInt(globalExtDaysField.getText().trim()));
            httpClient.updateGlobalProvisionPolicy(req).handle((res, err) -> {
                DesktopErrorSupport.runOnFxThread(() -> {
                    if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                    else {
                        DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Global defaults updated.");
                        refreshAllAsync();
                    }
                });
                return null;
            });
        } catch (IllegalArgumentException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, ex);
        }
    }

    private void saveCategory() {
        if (httpClient == null) return;
        Long catId = UiSupport.selectedIdOrNull(categoryPicker);
        if (catId == null) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null,
                    new IllegalArgumentException("Choose a category from the dropdown first."));
            return;
        }
        try {
            Integer d = catDaysField.getText().isBlank() ? null : Integer.parseInt(catDaysField.getText().trim());
            Integer m = catMaxExtField.getText().isBlank() ? null : Integer.parseInt(catMaxExtField.getText().trim());
            Integer ed = catExtDaysField.getText().isBlank() ? null : Integer.parseInt(catExtDaysField.getText().trim());
            httpClient.updateCategoryProvisionPolicy(catId, new UpdateCategoryProvisionPolicyRequest(d, m, ed))
                    .handle((res, err) -> {
                        DesktopErrorSupport.runOnFxThread(() -> {
                            if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                            else {
                                DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Category override saved.");
                                refreshAllAsync();
                            }
                        });
                        return null;
                    });
        } catch (IllegalArgumentException ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, ex);
        }
    }

    private static TableColumn<ProvisionPoliciesResponse.CategoryProvisionPolicyDto, String> col(
            String title, java.util.function.Function<ProvisionPoliciesResponse.CategoryProvisionPolicyDto, String> fn) {
        TableColumn<ProvisionPoliciesResponse.CategoryProvisionPolicyDto, String> c = new TableColumn<>(title);
        c.setCellValueFactory(d -> new SimpleStringProperty(fn.apply(d.getValue())));
        return c;
    }
}
