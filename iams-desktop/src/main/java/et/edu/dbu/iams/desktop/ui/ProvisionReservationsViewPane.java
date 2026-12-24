package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.CancelReservationRequest;
import et.edu.dbu.iams.contracts.ExtendReservationRequest;
import et.edu.dbu.iams.contracts.ProvisionReservationState;
import et.edu.dbu.iams.contracts.ProvisionReservationSummaryDto;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Timed reservations view with plain countdown badges, clean modals for extensions/cancellations,
 * and hidden optimistic-lock version metadata.
 */
public class ProvisionReservationsViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final VBox root = new VBox(12);
    private final Label feedbackLabel = new Label();
    private final Button conflictRefreshBtn = new Button("Refresh Latest");

    private final ObservableList<ProvisionReservationSummaryDto> rows = FXCollections.observableArrayList();
    private final TableView<ProvisionReservationSummaryDto> table = new TableView<>(rows);
    private final ComboBox<ProvisionReservationState> stateFilter = new ComboBox<>();
    private final Button extendBtn = new Button("Extend Selected...");
    private final Button cancelBtn = new Button("Release Hold...");
    private final Button expireBtn = new Button("Run Expiry Sweep");

    private IamsHttpClient httpClient;
    private final AtomicBoolean inFlight = new AtomicBoolean(false);

    public ProvisionReservationsViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(20));
        root.getStyleClass().add("content-card");

        Label heading = new Label("Reservations & Expiry");
        heading.getStyleClass().add("section-heading");
        Label subtitle = new Label("Temporary holds placed on Central Pool assets awaiting department pickup.");
        subtitle.getStyleClass().add("muted-text");

        conflictRefreshBtn.setVisible(false);
        conflictRefreshBtn.setManaged(false);
        conflictRefreshBtn.setOnAction(e -> refreshAllAsync());
        feedbackLabel.setWrapText(true);

        stateFilter.getItems().add(null);
        stateFilter.getItems().addAll(ProvisionReservationState.values());
        stateFilter.setPromptText("All States");
        stateFilter.setOnAction(e -> refreshAllAsync());
        Button refreshBtn = new Button("Refresh");
        refreshBtn.getStyleClass().add("action-button");
        refreshBtn.setOnAction(e -> refreshAllAsync());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        expireBtn.getStyleClass().add("secondary-button");
        expireBtn.setMinWidth(Region.USE_PREF_SIZE);
        expireBtn.setOnAction(e -> handleExpireDue());

        HBox filterBar = new HBox(10, stateFilter, refreshBtn, spacer, expireBtn);
        filterBar.setAlignment(Pos.CENTER_LEFT);

        table.setPrefHeight(300);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("No reservations match this filter."));

        TableColumn<ProvisionReservationSummaryDto, UiSupport.StatusBadge> stateCol = new TableColumn<>("Status");
        UiSupport.installBadgeColumn(stateCol, r -> new UiSupport.StatusBadge(
                UiSupport.humanize(r.state()), UiSupport.toneForStatusName(r.state().name())));

        TableColumn<ProvisionReservationSummaryDto, UiSupport.StatusBadge> dueCol = new TableColumn<>("Expiry");
        UiSupport.installBadgeColumn(dueCol, r -> {
            if (r.state() == ProvisionReservationState.FULFILLED || r.state() == ProvisionReservationState.CANCELLED) {
                return new UiSupport.StatusBadge("-", UiSupport.Tone.NEUTRAL);
            }
            if (r.isExpired() || r.state() == ProvisionReservationState.EXPIRED) {
                return new UiSupport.StatusBadge("Expired", UiSupport.Tone.DANGER);
            }
            return UiSupport.formatRelativeDueBadge(
                    r.expiresAtUtc().atZone(ZoneId.systemDefault()).toLocalDate());
        });

        table.getColumns().addAll(List.of(
                col("Code", ProvisionReservationSummaryDto::reservationCode),
                col("Request", ProvisionReservationSummaryDto::requestCode),
                col("Department", ProvisionReservationSummaryDto::primaryDepartmentName),
                col("Type", r -> r.reservationKind().name().contains("INDIVIDUAL") ? "Tagged Items" : "Bulk Stock"),
                stateCol,
                col("Progress", r -> r.fulfilledQuantity() + " of " + r.reservedQuantity() + " picked up"
                        + (r.unfulfilledReservedQuantity() > 0 ? " (" + r.unfulfilledReservedQuantity() + " held)" : "")),
                col("Extensions Used", r -> r.extensionCount() + " of " + r.maxExtensionsSnapshot()),
                dueCol
        ));

        extendBtn.getStyleClass().add("action-button");
        extendBtn.setMinWidth(Region.USE_PREF_SIZE);
        extendBtn.setOnAction(e -> openExtendDialog());
        cancelBtn.getStyleClass().add("danger-button");
        cancelBtn.setMinWidth(Region.USE_PREF_SIZE);
        cancelBtn.setOnAction(e -> openCancelDialog());

        HBox actionBar = new HBox(10, extendBtn, cancelBtn);
        actionBar.setAlignment(Pos.CENTER_LEFT);

        root.getChildren().addAll(
                heading, subtitle, filterBar, table, actionBar,
                new HBox(8, feedbackLabel, conflictRefreshBtn));
    }

    public Node getView() {
        return root;
    }

    public void setHttpClient(IamsHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public void setCapabilities(boolean canManage, boolean canRunExpirySweep) {
        extendBtn.setVisible(canManage);
        extendBtn.setManaged(canManage);
        cancelBtn.setVisible(canManage);
        cancelBtn.setManaged(canManage);
        expireBtn.setVisible(canRunExpirySweep);
        expireBtn.setManaged(canRunExpirySweep);
    }

    public void clearState() {
        rows.clear();
        DesktopErrorSupport.clearFeedback(feedbackLabel);
        conflictRefreshBtn.setVisible(false);
        conflictRefreshBtn.setManaged(false);
    }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        loadingStart.accept("Loading reservations...");
        httpClient.listProvisionReservations(null, stateFilter.getValue(), 0, 50).handle((resp, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                } else {
                    rows.setAll(resp.items());
                }
                loadingEnd.accept("Reservations loaded.");
            });
            return null;
        });
    }

    private void openExtendDialog() {
        ProvisionReservationSummaryDto sel = table.getSelectionModel().getSelectedItem();
        if (sel == null) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn,
                    new IllegalArgumentException("Select a reservation first."));
            return;
        }
        Spinner<Integer> daysSpinner = new Spinner<>(1, 30, 7);
        daysSpinner.setEditable(true);
        TextField reasonField = new TextField();
        reasonField.setPromptText("Why is extra pickup time needed?");

        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Add Days", daysSpinner,
                "Extensions used: " + sel.extensionCount() + " of " + sel.maxExtensionsSnapshot());
        UiSupport.addFormRow(grid, 1, "Reason *", reasonField, null);

        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(root, "Extend Reservation",
                sel.reservationCode() + " (" + sel.requestCode() + ")", grid, "Extend Hold", false);
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
        if (httpClient == null || !inFlight.compareAndSet(false, true)) return;

        loadingStart.accept("Extending reservation...");
        httpClient.extendProvisionReservation(sel.reservationId(),
                        new ExtendReservationRequest(sel.version(), daysSpinner.getValue(), reasonField.getText()))
                .handle((updated, err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        inFlight.set(false);
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                        else {
                            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn,
                                    "Extended " + updated.summary().reservationCode() + " by " + daysSpinner.getValue() + " day(s).");
                            refreshAllAsync();
                        }
                        loadingEnd.accept("Done.");
                    });
                    return null;
                });
    }

    private void openCancelDialog() {
        ProvisionReservationSummaryDto sel = table.getSelectionModel().getSelectedItem();
        if (sel == null) {
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn,
                    new IllegalArgumentException("Select a reservation first."));
            return;
        }
        TextField reasonField = new TextField();
        reasonField.setPromptText("Reason for releasing this hold");
        GridPane grid = UiSupport.createFormGrid();
        UiSupport.addFormRow(grid, 0, "Reason *", reasonField,
                "Unfulfilled items return immediately to available Central Pool stock.");

        Dialog<ButtonType> dlg = UiSupport.createTaskDialog(root, "Release Reservation Hold",
                sel.reservationCode() + " (" + sel.requestCode() + ")", grid, "Release Hold", true);
        Optional<ButtonType> res = dlg.showAndWait();
        if (res.isEmpty() || res.get().getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
        if (httpClient == null || !inFlight.compareAndSet(false, true)) return;

        loadingStart.accept("Releasing reservation...");
        httpClient.cancelProvisionReservation(sel.reservationId(),
                        new CancelReservationRequest(sel.version(), reasonField.getText()))
                .handle((updated, err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        inFlight.set(false);
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                        else {
                            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn,
                                    "Released reservation " + updated.summary().reservationCode() + ".");
                            refreshAllAsync();
                        }
                        loadingEnd.accept("Done.");
                    });
                    return null;
                });
    }

    private void handleExpireDue() {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Expire all overdue reservations now and release their unfulfilled stock back to the Central Pool?",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.setHeaderText("Run Expiry Sweep");
        Optional<ButtonType> ans = confirm.showAndWait();
        if (ans.isEmpty() || ans.get() != ButtonType.OK) return;

        if (httpClient == null || !inFlight.compareAndSet(false, true)) return;
        loadingStart.accept("Running expiry sweep...");
        httpClient.expireDueProvisionReservations(100).handle((res, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                inFlight.set(false);
                if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                else {
                    DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn,
                            "Checked " + res.scannedCount() + " hold(s): expired " + res.expiredCount()
                                    + ", released " + res.releasedUnitsTotal() + " unit(s).");
                    refreshAllAsync();
                }
                loadingEnd.accept("Done.");
            });
            return null;
        });
    }

    private static TableColumn<ProvisionReservationSummaryDto, String> col(
            String title, java.util.function.Function<ProvisionReservationSummaryDto, String> fn) {
        TableColumn<ProvisionReservationSummaryDto, String> c = new TableColumn<>(title);
        c.setCellValueFactory(d -> new SimpleStringProperty(fn.apply(d.getValue())));
        return c;
    }
}
