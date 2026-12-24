package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.NotificationListResponse;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.function.Consumer;

public class NotificationsViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final VBox root = new VBox(12);
    private final Label summaryLabel = new Label("Notifications");
    private final Label feedbackLabel = new Label();
    private final CheckBox unreadOnlyCheck = new CheckBox("Unread only");
    private final ObservableList<NotificationListResponse.NotificationDto> rows = FXCollections.observableArrayList();
    private final TableView<NotificationListResponse.NotificationDto> table = new TableView<>(rows);
    private IamsHttpClient httpClient;

    public NotificationsViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(18));
        root.getStyleClass().add("content-card");
        summaryLabel.getStyleClass().add("section-heading");

        Button refreshBtn = new Button("Refresh");
        refreshBtn.getStyleClass().add("action-button");
        refreshBtn.setOnAction(e -> refreshAllAsync());
        Button readOneBtn = new Button("Mark Selected Read");
        readOneBtn.setOnAction(e -> markSelectedRead());
        Button readAllBtn = new Button("Mark All Read");
        readAllBtn.setOnAction(e -> markAllRead());

        unreadOnlyCheck.setOnAction(e -> refreshAllAsync());
        table.setPrefHeight(340);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("No notifications right now."));
        TableColumn<NotificationListResponse.NotificationDto, UiSupport.StatusBadge> stCol = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(stCol, n -> n.acknowledgedAtUtc() == null
                ? new UiSupport.StatusBadge("Unread", UiSupport.Tone.INFO)
                : new UiSupport.StatusBadge("Read", UiSupport.Tone.NEUTRAL));
        table.getColumns().addAll(List.of(
                stCol,
                col("Event", n -> UiSupport.humanize(n.eventType())),
                col("Title", NotificationListResponse.NotificationDto::title),
                col("Message", NotificationListResponse.NotificationDto::message),
                col("When", n -> String.valueOf(n.createdAtUtc()))
        ));

        root.getChildren().addAll(summaryLabel, feedbackLabel,
                new HBox(10, unreadOnlyCheck, refreshBtn, readOneBtn, readAllBtn), table);
    }

    public Node getView() { return root; }
    public void setHttpClient(IamsHttpClient c) { this.httpClient = c; }
    public void clearFeedback() { DesktopErrorSupport.clearFeedback(feedbackLabel); }

    public void clearState() {
        rows.clear();
        summaryLabel.setText("In-App Notifications");
        DesktopErrorSupport.clearFeedback(feedbackLabel);
    }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        loadingStart.accept("Loading notifications...");
        httpClient.listNotifications(unreadOnlyCheck.isSelected()).handle((resp, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                else {
                    DesktopErrorSupport.clearFeedback(feedbackLabel);
                    rows.setAll(resp.items());
                    summaryLabel.setText("In-App Notifications (" + resp.unreadCount() + " unread)");
                }
                loadingEnd.accept("Notifications loaded.");
            });
            return null;
        });
    }

    private void markSelectedRead() {
        var sel = table.getSelectionModel().getSelectedItem();
        if (sel == null || httpClient == null) return;
        httpClient.markNotificationRead(sel.notificationId()).handle((r, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                else refreshAllAsync();
            });
            return null;
        });
    }

    private void markAllRead() {
        if (httpClient == null) return;
        httpClient.markAllNotificationsRead().handle((r, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                else {
                    DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Marked all notifications read.");
                    refreshAllAsync();
                }
            });
            return null;
        });
    }

    private static TableColumn<NotificationListResponse.NotificationDto, String> col(
            String t, java.util.function.Function<NotificationListResponse.NotificationDto, String> fn) {
        TableColumn<NotificationListResponse.NotificationDto, String> c = new TableColumn<>(t);
        c.setCellValueFactory(d -> new SimpleStringProperty(fn.apply(d.getValue())));
        return c;
    }
}
