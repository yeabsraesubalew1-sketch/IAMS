package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.NotificationListResponse;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * In-app notifications inbox with unread sidebar badge sync, local timestamps,
 * full message preview, bold unread row styling, smart button states, and jump-to-source navigation.
 */
public class NotificationsViewPane {

    private static final DateTimeFormatter LOCAL_TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final VBox root = new VBox(12);
    private final Label summaryLabel = new Label("Notifications");
    private final Label feedbackLabel = new Label();
    private final CheckBox unreadOnlyCheck = new CheckBox("Unread only");
    private final ObservableList<NotificationListResponse.NotificationDto> rows = FXCollections.observableArrayList();
    private final TableView<NotificationListResponse.NotificationDto> table = new TableView<>(rows);

    private final Button readOneBtn = new Button("Mark Selected Read");
    private final Button readAllBtn = new Button("Mark All Read");
    private final Button openRelatedBtn = new Button("Open Related");
    private final Label detailTitleLabel = new Label("Select a notification to read the full message.");
    private final TextArea detailMessageArea = new TextArea();

    private IamsHttpClient httpClient;
    private LongConsumer onUnreadCountChanged;
    private BiConsumer<String, Long> onOpenEntity;
    private long lastUnreadCount;

    public NotificationsViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(20));
        root.getStyleClass().add("content-card");
        summaryLabel.getStyleClass().add("section-heading");
        feedbackLabel.setWrapText(true);
        feedbackLabel.visibleProperty().bind(feedbackLabel.textProperty().isNotEmpty());
        feedbackLabel.managedProperty().bind(feedbackLabel.textProperty().isNotEmpty());

        Button refreshBtn = new Button("Refresh");
        refreshBtn.getStyleClass().add("action-button");
        refreshBtn.setOnAction(e -> refreshAllAsync());

        readOneBtn.getStyleClass().add("secondary-button");
        readOneBtn.setDisable(true);
        readOneBtn.setOnAction(e -> markSelectedRead());

        readAllBtn.getStyleClass().add("secondary-button");
        readAllBtn.setDisable(true);
        readAllBtn.setOnAction(e -> markAllRead());

        openRelatedBtn.getStyleClass().add("secondary-button");
        openRelatedBtn.setDisable(true);
        openRelatedBtn.setOnAction(e -> openSelectedEntity());

        unreadOnlyCheck.setOnAction(e -> refreshAllAsync());

        table.setPrefHeight(270);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("You're all caught up — no notifications right now."));
        table.setRowFactory(tv -> {
            TableRow<NotificationListResponse.NotificationDto> row = new TableRow<>() {
                @Override
                protected void updateItem(NotificationListResponse.NotificationDto item, boolean empty) {
                    super.updateItem(item, empty);
                    getStyleClass().remove("notification-unread-row");
                    if (!empty && item != null && item.acknowledgedAtUtc() == null) {
                        getStyleClass().add("notification-unread-row");
                    }
                }
            };
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    NotificationListResponse.NotificationDto n = row.getItem();
                    if (n.acknowledgedAtUtc() == null) {
                        markNotificationReadAsync(n.notificationId());
                    }
                }
            });
            return row;
        });

        TableColumn<NotificationListResponse.NotificationDto, UiSupport.StatusBadge> stCol = new TableColumn<>("Status");
        stCol.setMaxWidth(90);
        UiSupport.installBadgeColumn(stCol, n -> n.acknowledgedAtUtc() == null
                ? new UiSupport.StatusBadge("Unread", UiSupport.Tone.INFO)
                : new UiSupport.StatusBadge("Read", UiSupport.Tone.NEUTRAL));

        TableColumn<NotificationListResponse.NotificationDto, String> whenCol =
                col("When", n -> formatLocalTime(n.createdAtUtc()));
        whenCol.setMaxWidth(155);

        table.getColumns().addAll(List.of(
                stCol,
                col("Event", n -> UiSupport.humanize(n.eventType())),
                col("Title", NotificationListResponse.NotificationDto::title),
                col("Message", NotificationListResponse.NotificationDto::message),
                whenCol
        ));

        table.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> updateSelectionUi(sel));

        VBox detailCard = new VBox(6);
        detailCard.getStyleClass().add("form-panel");
        detailCard.setPadding(new Insets(12));
        detailTitleLabel.getStyleClass().add("form-heading");
        detailMessageArea.setEditable(false);
        detailMessageArea.setWrapText(true);
        detailMessageArea.setPrefRowCount(3);
        detailMessageArea.setPromptText("Full notification details appear here.");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox detailHdr = new HBox(10, detailTitleLabel, sp, openRelatedBtn);
        detailHdr.setAlignment(Pos.CENTER_LEFT);
        detailCard.getChildren().addAll(detailHdr, detailMessageArea);

        HBox toolbar = new HBox(10, unreadOnlyCheck, refreshBtn, readOneBtn, readAllBtn);
        toolbar.setAlignment(Pos.CENTER_LEFT);

        root.getChildren().addAll(summaryLabel, toolbar, table, detailCard, feedbackLabel);
    }

    public Node getView() { return root; }
    public void setHttpClient(IamsHttpClient c) { this.httpClient = c; }
    public void setOnUnreadCountChanged(LongConsumer callback) { this.onUnreadCountChanged = callback; }
    public void setOnOpenEntity(BiConsumer<String, Long> callback) { this.onOpenEntity = callback; }
    public void clearFeedback() { DesktopErrorSupport.clearFeedback(feedbackLabel); }

    public void clearState() {
        rows.clear();
        lastUnreadCount = 0;
        summaryLabel.setText("Notifications");
        detailTitleLabel.setText("Select a notification to read the full message.");
        detailMessageArea.clear();
        readOneBtn.setDisable(true);
        readAllBtn.setDisable(true);
        openRelatedBtn.setDisable(true);
        DesktopErrorSupport.clearFeedback(feedbackLabel);
        notifyUnreadCount(0);
    }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        loadingStart.accept("Loading notifications...");
        httpClient.listNotifications(unreadOnlyCheck.isSelected()).handle((resp, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                } else {
                    DesktopErrorSupport.clearFeedback(feedbackLabel);
                    rows.setAll(resp.items());
                    lastUnreadCount = resp.unreadCount();
                    summaryLabel.setText(resp.unreadCount() > 0
                            ? "Notifications (" + resp.unreadCount() + " unread)"
                            : "Notifications");
                    readAllBtn.setDisable(resp.unreadCount() <= 0);
                    notifyUnreadCount(resp.unreadCount());
                    updateSelectionUi(table.getSelectionModel().getSelectedItem());
                }
                loadingEnd.accept("Notifications loaded.");
            });
            return null;
        });
    }

    private void updateSelectionUi(NotificationListResponse.NotificationDto sel) {
        if (sel == null) {
            detailTitleLabel.setText("Select a notification to read the full message.");
            detailMessageArea.clear();
            readOneBtn.setDisable(true);
            openRelatedBtn.setDisable(true);
            return;
        }
        detailTitleLabel.setText(sel.title() + "  (" + formatLocalTime(sel.createdAtUtc()) + ")");
        detailMessageArea.setText(sel.message());
        readOneBtn.setDisable(sel.acknowledgedAtUtc() != null);
        boolean navigable = onOpenEntity != null && isNavigableEntityType(sel.entityType());
        openRelatedBtn.setDisable(!navigable);
    }

    private void openSelectedEntity() {
        var sel = table.getSelectionModel().getSelectedItem();
        if (sel == null || onOpenEntity == null) return;
        onOpenEntity.accept(sel.entityType(), sel.entityId());
        if (sel.acknowledgedAtUtc() == null) {
            markNotificationReadAsync(sel.notificationId());
        }
    }

    private void markSelectedRead() {
        var sel = table.getSelectionModel().getSelectedItem();
        if (sel == null || sel.acknowledgedAtUtc() != null) return;
        markNotificationReadAsync(sel.notificationId());
    }

    private void markNotificationReadAsync(long notificationId) {
        if (httpClient == null) return;
        httpClient.markNotificationRead(notificationId).handle((r, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                else refreshAllAsync();
            });
            return null;
        });
    }

    private void markAllRead() {
        if (httpClient == null || lastUnreadCount <= 0) return;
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

    private void notifyUnreadCount(long count) {
        if (onUnreadCountChanged != null) {
            onUnreadCountChanged.accept(Math.max(0, count));
        }
    }

    private static boolean isNavigableEntityType(String entityType) {
        if (entityType == null) return false;
        return switch (entityType.toUpperCase()) {
            case "CORRECTION_NOTE", "ACQUISITION",
                 "PROVISION_REQUEST", "PROVISION_RESERVATION",
                 "ASSET_TRANSFER",
                 "INCIDENT_REPORT", "MAINTENANCE_TASK", "DISPOSAL_RECORD" -> true;
            default -> false;
        };
    }

    private static String formatLocalTime(Instant instant) {
        return instant == null ? "-" : LOCAL_TIME_FMT.format(instant);
    }

    private static TableColumn<NotificationListResponse.NotificationDto, String> col(
            String t, java.util.function.Function<NotificationListResponse.NotificationDto, String> fn) {
        TableColumn<NotificationListResponse.NotificationDto, String> c = new TableColumn<>(t);
        c.setCellValueFactory(d -> new SimpleStringProperty(fn.apply(d.getValue())));
        return c;
    }
}
