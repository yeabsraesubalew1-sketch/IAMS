package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AuditLogListResponse;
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
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.function.Consumer;

public class AuditLogViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final VBox root = new VBox(10);
    private final Label feedbackLabel = new Label();
    private final ComboBox<String> categoryBox = new ComboBox<>();
    private final TextField actionField = new TextField();
    private final TextField entityTypeField = new TextField();
    private final ObservableList<AuditLogListResponse.AuditLogEntryDto> rows = FXCollections.observableArrayList();
    private final TableView<AuditLogListResponse.AuditLogEntryDto> table = new TableView<>(rows);
    private final TextArea detailArea = new TextArea();
    private IamsHttpClient httpClient;

    public AuditLogViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(18));
        root.getStyleClass().add("content-card");
        Label heading = new Label("Audit Log Inspector");
        heading.getStyleClass().add("section-heading");
        Label note = new Label("Read-only append-only activity log with category indicators and filtered CSV export.");
        note.getStyleClass().add("muted-text");

        categoryBox.getItems().addAll("", "BUSINESS", "AUTHENTICATION", "AUTHORIZATION_DENIAL");
        categoryBox.setPromptText("All Categories");
        actionField.setPromptText("Action filter...");
        entityTypeField.setPromptText("Entity type...");
        Button searchBtn = new Button("Search");
        searchBtn.getStyleClass().add("action-button");
        searchBtn.setOnAction(e -> refreshAllAsync());
        DesktopErrorSupport.bindEnter(this::refreshAllAsync, actionField, entityTypeField);
        Button exportBtn = new Button("Export CSV");
        exportBtn.setOnAction(e -> exportCsv());

        table.setPrefHeight(290);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<AuditLogListResponse.AuditLogEntryDto, String> catCol = new TableColumn<>("Category");
        catCol.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().eventCategory()));
        catCol.setCellFactory(tc -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    Label pill = new Label(item.replace("_", " "));
                    String cls = switch (item) {
                        case "AUTHENTICATION" -> "pill-auth";
                        case "AUTHORIZATION_DENIAL" -> "pill-denial";
                        default -> "pill-business";
                    };
                    pill.getStyleClass().addAll("pill-badge", cls);
                    setGraphic(pill);
                    setText(null);
                }
            }
        });

        TableColumn<AuditLogListResponse.AuditLogEntryDto, String> actorCol = new TableColumn<>("Actor");
        actorCol.setCellValueFactory(d -> new SimpleStringProperty(
                d.getValue().actorType() + (d.getValue().institutionalPersonId() != null
                        ? " (" + d.getValue().institutionalPersonId() + ")" : "")));
        actorCol.setCellFactory(tc -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else if (item.startsWith("SYSTEM")) {
                    Label pill = new Label(item);
                    pill.getStyleClass().addAll("pill-badge", "pill-system");
                    setGraphic(pill);
                    setText(null);
                } else {
                    setGraphic(null);
                    setText(item);
                }
            }
        });

        table.getColumns().addAll(List.of(
                col("ID", r -> String.valueOf(r.eventId())),
                col("UTC Time", r -> String.valueOf(r.occurredAtUtc())),
                actorCol,
                catCol,
                col("Action", r -> r.actionType()),
                col("Entity", r -> r.targetEntityType() + "#" + r.targetEntityId()),
                col("Reason", r -> r.reason() != null ? r.reason() : "")
        ));
        table.getSelectionModel().selectedItemProperty().addListener((obs, o, sel) -> {
            if (sel != null) {
                detailArea.setText("Request ID: " + sel.requestId()
                        + "\nBefore: " + sel.beforeSummaryJson()
                        + "\nAfter:  " + sel.afterSummaryJson()
                        + "\nReason: " + sel.reason());
            }
        });
        detailArea.setEditable(false);
        detailArea.setPrefRowCount(4);

        root.getChildren().addAll(heading, note, feedbackLabel,
                new HBox(8, categoryBox, actionField, entityTypeField, searchBtn, exportBtn),
                table, new Label("Event Details:"), detailArea);
    }

    public Node getView() { return root; }
    public void setHttpClient(IamsHttpClient c) { this.httpClient = c; }
    public void clearFeedback() { DesktopErrorSupport.clearFeedback(feedbackLabel); }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        loadingStart.accept("Loading audit logs...");
        httpClient.listAuditLogs(categoryBox.getValue(), actionField.getText(), entityTypeField.getText(), 0, 100)
                .handle((resp, err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                        else {
                            rows.setAll(resp.items());
                            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null,
                                    "Loaded " + resp.items().size() + " of " + resp.totalElements() + " audit entries.");
                        }
                        loadingEnd.accept("Audit log loaded.");
                    });
                    return null;
                });
    }

    private void exportCsv() {
        if (httpClient == null) return;
        StringBuilder path = new StringBuilder("/api/v1/audit-logs?format=csv");
        String cat = categoryBox.getValue();
        if (cat != null && !cat.isBlank()) {
            path.append("&category=").append(java.net.URLEncoder.encode(cat.trim(), StandardCharsets.UTF_8));
        }
        String act = actionField.getText();
        if (act != null && !act.isBlank()) {
            path.append("&action=").append(java.net.URLEncoder.encode(act.trim(), StandardCharsets.UTF_8));
        }
        String ent = entityTypeField.getText();
        if (ent != null && !ent.isBlank()) {
            path.append("&entityType=").append(java.net.URLEncoder.encode(ent.trim(), StandardCharsets.UTF_8));
        }
        loadingStart.accept("Exporting audit CSV...");
        httpClient.downloadCsvAsync(path.toString()).handle((csv, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                } else {
                    saveTextFile("iams-audit-log.csv", csv);
                }
                loadingEnd.accept("Done.");
            });
            return null;
        });
    }

    private void saveTextFile(String defaultName, String content) {
        try {
            FileChooser chooser = new FileChooser();
            chooser.setInitialFileName(defaultName);
            File file = chooser.showSaveDialog(root.getScene() != null ? root.getScene().getWindow() : null);
            if (file != null) {
                Files.writeString(file.toPath(), content, StandardCharsets.UTF_8);
                DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Exported to " + file.getAbsolutePath());
            }
        } catch (Exception ex) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, ex);
        }
    }

    private static TableColumn<AuditLogListResponse.AuditLogEntryDto, String> col(
            String t, java.util.function.Function<AuditLogListResponse.AuditLogEntryDto, String> fn) {
        TableColumn<AuditLogListResponse.AuditLogEntryDto, String> c = new TableColumn<>(t);
        c.setCellValueFactory(d -> new SimpleStringProperty(fn.apply(d.getValue())));
        return c;
    }
}
