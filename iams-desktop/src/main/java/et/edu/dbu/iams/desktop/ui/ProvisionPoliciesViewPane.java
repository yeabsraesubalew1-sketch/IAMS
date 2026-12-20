package et.edu.dbu.iams.desktop.ui;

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
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.function.Consumer;

public class ProvisionPoliciesViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final VBox root = new VBox(12);
    private final Label feedbackLabel = new Label();
    private final TextField globalDaysField = new TextField("7");
    private final TextField globalMaxExtField = new TextField("2");
    private final TextField globalExtDaysField = new TextField("7");
    private final TextField catIdField = new TextField();
    private final TextField catDaysField = new TextField();
    private final TextField catMaxExtField = new TextField();
    private final TextField catExtDaysField = new TextField();
    private final ObservableList<ProvisionPoliciesResponse.CategoryProvisionPolicyDto> rows = FXCollections.observableArrayList();
    private final TableView<ProvisionPoliciesResponse.CategoryProvisionPolicyDto> table = new TableView<>(rows);

    private IamsHttpClient httpClient;

    public ProvisionPoliciesViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(18));
        root.getStyleClass().add("content-card");

        Label heading = new Label("Provisioning Reservation Policies (Admin)");
        heading.getStyleClass().add("section-heading");
        feedbackLabel.setWrapText(true);

        GridPane gg = new GridPane();
        gg.setHgap(8);
        gg.setVgap(6);
        gg.add(new Label("Default Days (1-30):"), 0, 0); gg.add(globalDaysField, 1, 0);
        gg.add(new Label("Max Extensions (0-5):"), 2, 0); gg.add(globalMaxExtField, 3, 0);
        gg.add(new Label("Max Ext Days (1-30):"), 4, 0); gg.add(globalExtDaysField, 5, 0);
        Button saveGlobalBtn = new Button("Save Global Defaults");
        saveGlobalBtn.getStyleClass().add("action-button");
        saveGlobalBtn.setOnAction(e -> saveGlobal());

        table.setPrefHeight(200);
        table.getColumns().addAll(List.of(
                col("Category ID", c -> String.valueOf(c.categoryId())),
                col("Category", c -> c.categoryName()),
                col("Eff. Days", c -> String.valueOf(c.effectiveDefaultReservationDays())),
                col("Eff. Max Ext", c -> String.valueOf(c.effectiveMaxReservationExtensions())),
                col("Eff. Ext Days", c -> String.valueOf(c.effectiveMaxExtensionDays()))
        ));

        catIdField.setPromptText("Category ID");
        catDaysField.setPromptText("Days (blank=global)");
        catMaxExtField.setPromptText("Max ext");
        catExtDaysField.setPromptText("Ext days");
        Button saveCatBtn = new Button("Save Category Override");
        saveCatBtn.setOnAction(e -> saveCategory());

        root.getChildren().addAll(heading, feedbackLabel, gg, saveGlobalBtn, table,
                new HBox(8, catIdField, catDaysField, catMaxExtField, catExtDaysField, saveCatBtn));
    }

    public Node getView() {
        return root;
    }

    public void setHttpClient(IamsHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        loadingStart.accept("Loading policies...");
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
                        DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Global policy updated.");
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
        try {
            long catId = DesktopErrorSupport.parsePositiveLong(catIdField.getText(), "Category ID");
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
