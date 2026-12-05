package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.HealthCheckItem;
import et.edu.dbu.iams.contracts.HealthStatus;
import et.edu.dbu.iams.contracts.LiveHealthResponse;
import et.edu.dbu.iams.contracts.ReadyHealthResponse;
import et.edu.dbu.iams.desktop.config.DesktopConfig;
import et.edu.dbu.iams.desktop.http.ApiClientException;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Controller for the primary JavaFX application shell.
 * Hosts extensible navigation, asynchronous health checks, and neutral M00 status presentation.
 */
public class MainShellController {

    private static final Logger log = LoggerFactory.getLogger(MainShellController.class);
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z").withZone(ZoneId.systemDefault());

    @FXML
    private Label titleLabel;
    @FXML
    private Label subtitleLabel;
    @FXML
    private Label backendUrlLabel;
    @FXML
    private Label connectivityBadge;
    @FXML
    private Button refreshButton;
    @FXML
    private ListView<NavigationItem> navigationListView;
    @FXML
    private StackPane contentPane;
    @FXML
    private Label statusLabel;
    @FXML
    private ProgressIndicator loadingIndicator;

    private final ObservableList<NavigationItem> navigationItems = FXCollections.observableArrayList();
    private final AtomicInteger activeRequests = new AtomicInteger(0);

    private DesktopConfig config;
    private IamsHttpClient httpClient;

    // Neutral foundation view labels updated asynchronously
    private VBox foundationView;
    private Label foundationHeadingLabel;
    private Label foundationBackendValue;
    private Label liveStatusValue;
    private Label readyStatusValue;
    private Label dbCheckValue;
    private Label migrationCheckValue;
    private Label lastRequestIdValue;
    private Label lastUpdatedValue;
    private VBox errorBanner;
    private Label errorMessageLabel;

    public void initializeContext(DesktopConfig config, IamsHttpClient httpClient) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        if (backendUrlLabel != null) {
            backendUrlLabel.setText(config.backendBaseUri().toString());
        }
        if (foundationBackendValue != null) {
            foundationBackendValue.setText(config.backendBaseUri().toString());
        }
    }

    @FXML
    public void initialize() {
        titleLabel.setText("Institutional Asset Management System (IAMS)");
        subtitleLabel.setText("Debre Berhan University • Release 1.0 Technical Foundation");

        buildFoundationView();
        configureNavigation();

        if (config != null) {
            backendUrlLabel.setText(config.backendBaseUri().toString());
            foundationBackendValue.setText(config.backendBaseUri().toString());
        }
        setLoadingState(false, "Application shell ready.");
        updateConnectivityBadge("CHECKING", "Checking backend...");
    }

    public void registerNavigationItem(NavigationItem item) {
        Objects.requireNonNull(item, "item must not be null");
        navigationItems.add(item);
    }

    @FXML
    public void onRefreshHealthClicked() {
        refreshBackendHealth();
    }

    public CompletableFuture<Void> refreshBackendHealth() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }

        runOnFxThread(() -> {
            beginLoading("Checking backend liveness and readiness...");
            updateConnectivityBadge("CHECKING", "Checking backend...");
            hideError();
        });

        CompletableFuture<LiveHealthResponse> liveFuture = httpClient.checkLiveHealth();
        CompletableFuture<ReadyHealthResponse> readyFuture = httpClient.checkReadyHealth();

        return CompletableFuture.allOf(liveFuture, readyFuture)
                .handle((ignored, throwable) -> {
                    LiveHealthResponse live = liveFuture.isDone() && !liveFuture.isCompletedExceptionally()
                            ? liveFuture.join()
                            : null;
                    ReadyHealthResponse ready = readyFuture.isDone() && !readyFuture.isCompletedExceptionally()
                            ? readyFuture.join()
                            : null;

                    Throwable liveErr = liveFuture.isCompletedExceptionally() ? extractException(liveFuture) : null;
                    Throwable readyErr = readyFuture.isCompletedExceptionally() ? extractException(readyFuture) : null;

                    runOnFxThread(() -> {
                        applyHealthResults(live, ready, liveErr, readyErr);
                        endLoading("Backend status check complete.");
                    });
                    return null;
                });
    }

    public String getConnectivityBadgeText() {
        return connectivityBadge != null ? connectivityBadge.getText() : "";
    }

    public String getStatusText() {
        return statusLabel != null ? statusLabel.getText() : "";
    }

    public boolean isLoadingIndicatorVisible() {
        return loadingIndicator != null && loadingIndicator.isVisible();
    }

    public ObservableList<NavigationItem> getNavigationItems() {
        return navigationItems;
    }

    public String getLiveStatusText() {
        return liveStatusValue != null ? liveStatusValue.getText() : "";
    }

    public String getReadyStatusText() {
        return readyStatusValue != null ? readyStatusValue.getText() : "";
    }

    private void configureNavigation() {
        navigationListView.setItems(navigationItems);
        navigationListView.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(NavigationItem item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else {
                    VBox box = new VBox(2);
                    Label name = new Label(item.title());
                    name.getStyleClass().add("nav-item-title");
                    Label sub = new Label(item.subtitle() != null ? item.subtitle() : "");
                    sub.getStyleClass().add("nav-item-subtitle");
                    box.getChildren().addAll(name, sub);
                    setGraphic(box);
                }
            }
        });

        navigationListView.getSelectionModel().selectedItemProperty().addListener((obs, oldItem, newItem) -> {
            if (newItem != null) {
                Node view = newItem.viewSupplier().get();
                contentPane.getChildren().setAll(view);
            }
        });

        registerNavigationItem(new NavigationItem(
                "foundation-overview",
                "Foundation Status",
                "M00 System & Connectivity",
                () -> foundationView
        ));
        navigationListView.getSelectionModel().selectFirst();
    }

    private void buildFoundationView() {
        foundationView = new VBox(16);
        foundationView.setPadding(new Insets(24));
        foundationView.getStyleClass().add("content-card");

        foundationHeadingLabel = new Label("IAMS Application Foundation Running");
        foundationHeadingLabel.getStyleClass().add("section-heading");

        Label introLabel = new Label(
                "This desktop client communicates exclusively with the IAMS Jakarta Servlet backend over HTTP/JSON. "
                        + "Future operational modules will mount into the navigation sidebar without altering the shell."
        );
        introLabel.setWrapText(true);
        introLabel.getStyleClass().add("muted-text");

        VBox grid = new VBox(10);
        grid.getStyleClass().add("status-panel");
        grid.setPadding(new Insets(16));

        foundationBackendValue = new Label("-");
        liveStatusValue = new Label("Pending...");
        readyStatusValue = new Label("Pending...");
        dbCheckValue = new Label("Pending...");
        migrationCheckValue = new Label("Pending...");
        lastRequestIdValue = new Label("-");
        lastUpdatedValue = new Label("-");

        grid.getChildren().addAll(
                statusRow("Backend Base URI", foundationBackendValue),
                statusRow("Liveness (/health/live)", liveStatusValue),
                statusRow("Readiness (/health/ready)", readyStatusValue),
                statusRow("Database Check", dbCheckValue),
                statusRow("Migration Check", migrationCheckValue),
                statusRow("Last Request ID", lastRequestIdValue),
                statusRow("Last Checked", lastUpdatedValue)
        );

        errorBanner = new VBox(4);
        errorBanner.getStyleClass().add("error-banner");
        errorBanner.setPadding(new Insets(12));
        Label errorTitle = new Label("Backend Communication Notice");
        errorTitle.getStyleClass().add("error-banner-title");
        errorMessageLabel = new Label();
        errorMessageLabel.setWrapText(true);
        errorMessageLabel.getStyleClass().add("error-banner-text");
        errorBanner.getChildren().addAll(errorTitle, errorMessageLabel);
        errorBanner.setVisible(false);
        errorBanner.setManaged(false);

        foundationView.getChildren().addAll(foundationHeadingLabel, introLabel, grid, errorBanner);
    }

    private HBox statusRow(String key, Label valueLabel) {
        Label keyLabel = new Label(key + ":");
        keyLabel.setMinWidth(200);
        keyLabel.getStyleClass().add("status-key");
        valueLabel.getStyleClass().add("status-value");
        valueLabel.setWrapText(true);
        HBox row = new HBox(12, keyLabel, valueLabel);
        HBox.setHgrow(valueLabel, Priority.ALWAYS);
        return row;
    }

    private void applyHealthResults(
            LiveHealthResponse live,
            ReadyHealthResponse ready,
            Throwable liveErr,
            Throwable readyErr
    ) {
        if (live != null) {
            liveStatusValue.setText(live.status().name() + " (" + live.service() + " " + live.version() + ")");
            lastRequestIdValue.setText(live.requestId() != null ? live.requestId() : "-");
            lastUpdatedValue.setText(TIME_FMT.format(live.timestamp()));
        } else {
            liveStatusValue.setText("UNREACHABLE");
        }

        if (ready != null) {
            readyStatusValue.setText(ready.status().name());
            if (ready.requestId() != null) {
                lastRequestIdValue.setText(ready.requestId());
            }
            lastUpdatedValue.setText(TIME_FMT.format(ready.timestamp()));
            Map<String, HealthCheckItem> checks = ready.checks();
            HealthCheckItem db = checks.get("database");
            HealthCheckItem mig = checks.get("migrations");
            dbCheckValue.setText(db != null ? db.status().name() + " — " + db.message() : "Not reported");
            migrationCheckValue.setText(mig != null ? mig.status().name() + " — " + mig.message() : "Not reported");
        } else {
            readyStatusValue.setText("UNAVAILABLE");
            dbCheckValue.setText("Unavailable");
            migrationCheckValue.setText("Unavailable");
        }

        if (live != null && ready != null && ready.status() == HealthStatus.UP) {
            updateConnectivityBadge("CONNECTED", "Connected (Ready)");
            hideError();
        } else if (live != null && ready != null && ready.status() == HealthStatus.DOWN) {
            updateConnectivityBadge("DEGRADED", "Live (Not Ready)");
            showError("Backend is running, but readiness checks reported DOWN. Ensure MySQL is running and Flyway migrations are applied.");
        } else {
            updateConnectivityBadge("DISCONNECTED", "Disconnected");
            Throwable primaryError = liveErr != null ? liveErr : readyErr;
            showError(formatErrorMessage(primaryError));
        }
    }

    private String formatErrorMessage(Throwable error) {
        if (error instanceof ApiClientException apiEx) {
            String reqPart = apiEx.getRequestId() != null ? " [Request ID: " + apiEx.getRequestId() + "]" : "";
            return apiEx.getMessage() + reqPart;
        }
        if (error != null && error.getMessage() != null) {
            return error.getMessage();
        }
        return "Could not connect to the backend server.";
    }

    private void updateConnectivityBadge(String state, String text) {
        connectivityBadge.setText(text);
        connectivityBadge.getStyleClass().removeAll("badge-checking", "badge-connected", "badge-degraded", "badge-disconnected");
        switch (state) {
            case "CONNECTED" -> connectivityBadge.getStyleClass().add("badge-connected");
            case "DEGRADED" -> connectivityBadge.getStyleClass().add("badge-degraded");
            case "DISCONNECTED" -> connectivityBadge.getStyleClass().add("badge-disconnected");
            default -> connectivityBadge.getStyleClass().add("badge-checking");
        }
    }

    private void beginLoading(String message) {
        activeRequests.incrementAndGet();
        setLoadingState(true, message);
    }

    private void endLoading(String message) {
        int remaining = Math.max(0, activeRequests.decrementAndGet());
        setLoadingState(remaining > 0, message);
    }

    private void setLoadingState(boolean loading, String message) {
        if (loadingIndicator != null) {
            loadingIndicator.setVisible(loading);
            loadingIndicator.setManaged(loading);
        }
        if (refreshButton != null) {
            refreshButton.setDisable(loading);
        }
        if (statusLabel != null && message != null) {
            statusLabel.setText(message);
        }
    }

    private void showError(String message) {
        errorMessageLabel.setText(message);
        errorBanner.setVisible(true);
        errorBanner.setManaged(true);
    }

    private void hideError() {
        errorMessageLabel.setText("");
        errorBanner.setVisible(false);
        errorBanner.setManaged(false);
    }

    private static Throwable extractException(CompletableFuture<?> future) {
        try {
            future.join();
            return null;
        } catch (Exception ex) {
            return ex.getCause() != null ? ex.getCause() : ex;
        }
    }

    private static void runOnFxThread(Runnable runnable) {
        if (Platform.isFxApplicationThread()) {
            runnable.run();
        } else {
            try {
                Platform.runLater(runnable);
            } catch (IllegalStateException ex) {
                log.debug("JavaFX toolkit not running; ignoring UI update.", ex);
            }
        }
    }
}
