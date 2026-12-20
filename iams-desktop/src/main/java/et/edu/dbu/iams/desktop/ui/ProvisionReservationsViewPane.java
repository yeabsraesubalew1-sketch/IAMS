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
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public class ProvisionReservationsViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final VBox root = new VBox(12);
    private final Label feedbackLabel = new Label();
    private final Button conflictRefreshBtn = new Button("Refresh Latest");

    private final ObservableList<ProvisionReservationSummaryDto> rows = FXCollections.observableArrayList();
    private final TableView<ProvisionReservationSummaryDto> table = new TableView<>(rows);
    private final ComboBox<ProvisionReservationState> stateFilter = new ComboBox<>();
    private final TextField extDaysField = new TextField("7");
    private final TextField reasonField = new TextField();
    private final Button extendBtn = new Button("Extend Selected");
    private final Button cancelBtn = new Button("Cancel / Release Selected");
    private final Button expireBtn = new Button("Run Expiry Sweep (Admin)");

    private IamsHttpClient httpClient;
    private final AtomicBoolean inFlight = new AtomicBoolean(false);

    public ProvisionReservationsViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        root.setPadding(new Insets(18));
        root.getStyleClass().add("content-card");

        Label heading = new Label("Provision Reservations & Expiry (M06)");
        heading.getStyleClass().add("section-heading");
        conflictRefreshBtn.setVisible(false);
        conflictRefreshBtn.setManaged(false);
        conflictRefreshBtn.setOnAction(e -> refreshAllAsync());
        feedbackLabel.setWrapText(true);

        stateFilter.getItems().add(null);
        stateFilter.getItems().addAll(ProvisionReservationState.values());
        stateFilter.setPromptText("All States");
        Button refreshBtn = new Button("Refresh");
        refreshBtn.getStyleClass().add("action-button");
        refreshBtn.setOnAction(e -> refreshAllAsync());

        table.setPrefHeight(260);
        table.getColumns().addAll(List.of(
                col("Code", r -> r.reservationCode()),
                col("Request", r -> r.requestCode()),
                col("Dept", r -> r.primaryDepartmentName()),
                col("Kind", r -> r.reservationKind().name()),
                col("State", r -> r.state().name()),
                col("Res/Ful/Rel/Open", r -> r.reservedQuantity() + "/" + r.fulfilledQuantity() + "/"
                        + r.releasedQuantity() + "/" + r.unfulfilledReservedQuantity()),
                col("Ext", r -> r.extensionCount() + "/" + r.maxExtensionsSnapshot()),
                col("Expires (UTC)", r -> String.valueOf(r.expiresAtUtc())),
                col("Expired?", r -> r.isExpired() ? "YES" : "No"),
                col("Ver", r -> String.valueOf(r.version()))
        ));

        extDaysField.setPrefWidth(65);
        reasonField.setPromptText("Mandatory reason for extension or cancellation...");
        extendBtn.getStyleClass().add("action-button");
        extendBtn.setOnAction(e -> handleExtend());
        cancelBtn.setOnAction(e -> handleCancel());
        expireBtn.setOnAction(e -> handleExpireDue());

        HBox actionBar = new HBox(8, new Label("Add Days:"), extDaysField, reasonField, extendBtn, cancelBtn, expireBtn);
        HBox.setHgrow(reasonField, Priority.ALWAYS);

        root.getChildren().addAll(heading, new HBox(8, feedbackLabel, conflictRefreshBtn),
                new HBox(8, stateFilter, refreshBtn), table, actionBar);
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

    private void handleExtend() {
        ProvisionReservationSummaryDto sel = table.getSelectionModel().getSelectedItem();
        if (sel == null || httpClient == null || !inFlight.compareAndSet(false, true)) return;
        try {
            int days = DesktopErrorSupport.parsePositiveInt(extDaysField.getText(), "Additional Days");
            loadingStart.accept("Extending reservation...");
            httpClient.extendProvisionReservation(sel.reservationId(),
                    new ExtendReservationRequest(sel.version(), days, reasonField.getText()))
                    .handle((res, err) -> {
                        DesktopErrorSupport.runOnFxThread(() -> {
                            inFlight.set(false);
                            if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                            else {
                                DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn,
                                        "Extended " + res.summary().reservationCode());
                                refreshAllAsync();
                            }
                            loadingEnd.accept("Done.");
                        });
                        return null;
                    });
        } catch (IllegalArgumentException ex) {
            inFlight.set(false);
            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, ex);
        }
    }

    private void handleCancel() {
        ProvisionReservationSummaryDto sel = table.getSelectionModel().getSelectedItem();
        if (sel == null || httpClient == null || !inFlight.compareAndSet(false, true)) return;
        loadingStart.accept("Cancelling reservation...");
        httpClient.cancelProvisionReservation(sel.reservationId(),
                new CancelReservationRequest(sel.version(), reasonField.getText()))
                .handle((res, err) -> {
                    DesktopErrorSupport.runOnFxThread(() -> {
                        inFlight.set(false);
                        if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                        else {
                            DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn,
                                    "Released reservation " + res.summary().reservationCode());
                            refreshAllAsync();
                        }
                        loadingEnd.accept("Done.");
                    });
                    return null;
                });
    }

    private void handleExpireDue() {
        if (httpClient == null || !inFlight.compareAndSet(false, true)) return;
        loadingStart.accept("Running expiry sweep...");
        httpClient.expireDueProvisionReservations(100).handle((res, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                inFlight.set(false);
                if (err != null) DesktopErrorSupport.applyErrorFeedback(feedbackLabel, conflictRefreshBtn, err);
                else {
                    DesktopErrorSupport.applySuccessFeedback(feedbackLabel, conflictRefreshBtn,
                            "Expiry sweep done: scanned=" + res.scannedCount() + ", expired=" + res.expiredCount()
                                    + ", releasedUnits=" + res.releasedUnitsTotal());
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
