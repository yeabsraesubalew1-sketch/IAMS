package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AuditLogListResponse;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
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
    private final ComboBox<Integer> pageSizeBox = new ComboBox<>();
    private final Button firstBtn = new Button("<<");
    private final Button prevBtn = new Button("< Prev");
    private final Button nextBtn = new Button("Next >");
    private final Button lastBtn = new Button(">>");
    private final Label pageInfoLabel = new Label("Page 1 of 1");
    private final ObservableList<AuditLogListResponse.AuditLogEntryDto> rows = FXCollections.observableArrayList();
    private final TableView<AuditLogListResponse.AuditLogEntryDto> table = new TableView<>(rows);
    private final TextArea detailArea = new TextArea();

    private IamsHttpClient httpClient;
    private int currentPage;
    private int totalPages = 1;
    private long totalElements;

    public AuditLogViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(18));
        root.getStyleClass().add("content-card");
        Label heading = new Label("Audit Log Inspector");
        heading.getStyleClass().add("section-heading");
        Label note = new Label("Read-only append-only activity log with category indicators, pagination, and filtered CSV export.");
        note.getStyleClass().add("muted-text");
        feedbackLabel.setWrapText(true);
        feedbackLabel.visibleProperty().bind(feedbackLabel.textProperty().isNotEmpty());
        feedbackLabel.managedProperty().bind(feedbackLabel.textProperty().isNotEmpty());

        categoryBox.getItems().addAll("", "BUSINESS", "AUTHENTICATION", "AUTHORIZATION_DENIAL");
        categoryBox.setPromptText("All Categories");
        categoryBox.setOnAction(e -> loadPage(0));
        actionField.setPromptText("Action filter...");
        entityTypeField.setPromptText("Entity type...");
        Button searchBtn = new Button("Search");
        searchBtn.getStyleClass().add("action-button");
        searchBtn.setOnAction(e -> loadPage(0));
        DesktopErrorSupport.bindEnter(() -> loadPage(0), actionField, entityTypeField);
        Button exportBtn = new Button("Export CSV");
        exportBtn.setOnAction(e -> exportCsv());

        table.setPrefHeight(290);
        table.setPlaceholder(new Label("No audit log entries match the current filters."));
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

        // Pagination controls
        pageSizeBox.getItems().addAll(50, 100, 200);
        pageSizeBox.setValue(100);
        pageSizeBox.setOnAction(e -> loadPage(0));

        firstBtn.getStyleClass().add("secondary-button");
        prevBtn.getStyleClass().add("secondary-button");
        nextBtn.getStyleClass().add("secondary-button");
        lastBtn.getStyleClass().add("secondary-button");
        firstBtn.setOnAction(e -> loadPage(0));
        prevBtn.setOnAction(e -> loadPage(Math.max(0, currentPage - 1)));
        nextBtn.setOnAction(e -> loadPage(Math.min(Math.max(0, totalPages - 1), currentPage + 1)));
        lastBtn.setOnAction(e -> loadPage(Math.max(0, totalPages - 1)));
        pageInfoLabel.getStyleClass().add("muted-text");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox paginationBar = new HBox(8,
                firstBtn, prevBtn, pageInfoLabel, nextBtn, lastBtn,
                spacer,
                new Label("Per page:"), pageSizeBox);
        paginationBar.setAlignment(Pos.CENTER_LEFT);
        updatePaginationControls();

        root.getChildren().addAll(heading, note, feedbackLabel,
                new HBox(8, categoryBox, actionField, entityTypeField, searchBtn, exportBtn),
                table, paginationBar, new Label("Event Details:"), detailArea);
    }

    public Node getView() { return root; }
    public void setHttpClient(IamsHttpClient c) { this.httpClient = c; }
    public void clearFeedback() { DesktopErrorSupport.clearFeedback(feedbackLabel); }

    public void clearState() {
        rows.clear();
        actionField.clear();
        entityTypeField.clear();
        detailArea.clear();
        currentPage = 0;
        totalPages = 1;
        totalElements = 0;
        updatePaginationControls();
        DesktopErrorSupport.clearFeedback(feedbackLabel);
    }

    public void refreshAllAsync() {
        loadPage(0);
    }

    private void loadPage(int page) {
        if (httpClient == null) return;
        int targetPage = Math.max(0, page);
        int size = pageSizeBox.getValue() != null ? pageSizeBox.getValue() : 100;
        loadingStart.accept("Loading audit logs (page " + (targetPage + 1) + ")...");
        httpClient.listAuditLogs(categoryBox.getValue(), actionField.getText(), entityTypeField.getText(), targetPage, size)
                .handle((resp, err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        if (err != null) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                        } else {
                            this.currentPage = resp.page();
                            this.totalPages = Math.max(1, resp.totalPages());
                            this.totalElements = resp.totalElements();
                            rows.setAll(resp.items());
                            updatePaginationControls();
                            int fromIdx = resp.totalElements() == 0 ? 0 : (resp.page() * resp.size() + 1);
                            int toIdx = (int) Math.min(resp.totalElements(), (long) resp.page() * resp.size() + resp.items().size());
                            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null,
                                    "Showing " + fromIdx + "-" + toIdx + " of " + resp.totalElements() + " audit entries.");
                        }
                        loadingEnd.accept("Audit log loaded.");
                    });
                    return null;
                });
    }

    private void updatePaginationControls() {
        int displayPage = totalElements == 0 ? 0 : currentPage + 1;
        int displayTotalPages = totalElements == 0 ? 0 : totalPages;
        pageInfoLabel.setText("Page " + displayPage + " of " + displayTotalPages
                + " (" + totalElements + " total)");
        boolean atStart = currentPage <= 0 || totalElements == 0;
        boolean atEnd = currentPage >= totalPages - 1 || totalElements == 0;
        firstBtn.setDisable(atStart);
        prevBtn.setDisable(atStart);
        nextBtn.setDisable(atEnd);
        lastBtn.setDisable(atEnd);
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
