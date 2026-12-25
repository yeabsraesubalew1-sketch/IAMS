package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AuthPolicyUpdateRequest;
import et.edu.dbu.iams.contracts.BootstrapAdminRequest;
import et.edu.dbu.iams.contracts.CapabilityCode;
import et.edu.dbu.iams.contracts.DeactivateUserResponse;
import et.edu.dbu.iams.contracts.HealthCheckItem;
import et.edu.dbu.iams.contracts.HealthStatus;
import et.edu.dbu.iams.contracts.LiveHealthResponse;
import et.edu.dbu.iams.contracts.LoginRequest;
import et.edu.dbu.iams.contracts.PasswordChangeRequest;
import et.edu.dbu.iams.contracts.ReadyHealthResponse;
import et.edu.dbu.iams.contracts.SessionInfoResponse;
import et.edu.dbu.iams.contracts.UserSummaryDto;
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
import javafx.scene.control.PasswordField;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.SVGPath;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Controller for the primary JavaFX application shell.
 * Coordinates asynchronous health monitoring, one-time loopback bootstrap setup,
 * cookie-backed session authentication, logout, 401 session-expiry transitions,
 * and capability-scoped navigation visibility (UI hint only; server remains authoritative).
 */
public class MainShellController {

    public static final String NAV_FOUNDATION_ID = "foundation-overview";
    public static final String NAV_ACCESS_ID = "auth-access";
    public static final String NAV_SESSION_ID = "session-profile";
    public static final String NAV_USERS_ID = "user-governance";
    public static final String NAV_DEPARTMENTS_ID = "org-departments";
    public static final String NAV_LOCATIONS_ID = "org-locations";
    public static final String NAV_CATALOGUE_ID = "asset-catalogue";
    public static final String NAV_ACQUISITIONS_ID = "acquisitions";
    public static final String NAV_INVENTORY_ID = "inventory-ledger";
    public static final String NAV_ALLOCATIONS_ID = "allocations";
    public static final String NAV_MOVEMENTS_ID = "inventory-movements";
    public static final String NAV_TRANSFERS_ID = "asset-transfers";
    public static final String NAV_PROVISION_REQUESTS_ID = "provision-requests";
    public static final String NAV_PROVISION_RESERVATIONS_ID = "provision-reservations";
    public static final String NAV_PROVISION_POLICIES_ID = "provision-policies";
    public static final String NAV_DASHBOARD_ID = "dashboard-reports";
    public static final String NAV_NOTIFICATIONS_ID = "notifications-inbox";
    public static final String NAV_OPERATIONS_ID = "incidents-maint-disposal";
    public static final String NAV_AUDIT_LOG_ID = "audit-log-inspector";

    private static final Logger log = LoggerFactory.getLogger(MainShellController.class);
    private final ReferenceDataStore referenceDataStore = new ReferenceDataStore();
    private long unreadNotificationCount;
    private javafx.animation.Timeline notificationPollTimeline;
    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z").withZone(ZoneId.systemDefault());

    @FXML
    private BorderPane rootPane;
    @FXML
    private HBox headerBar;
    @FXML
    private Button windowMinButton;
    @FXML
    private Button windowMaxButton;
    @FXML
    private SVGPath windowMaxIcon;
    @FXML
    private Button windowCloseButton;
    @FXML
    private Label titleLabel;

    private Stage hostStage;
    private Runnable toggleMaximizeAction;
    @FXML
    private Label subtitleLabel;
    @FXML
    private Label sessionUserLabel;
    @FXML
    private Button logoutButton;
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
    private volatile SessionInfoResponse currentSession;
    private volatile boolean bootstrapAvailable;

    // Foundation status view
    private VBox foundationView;
    private Label foundationBackendValue;
    private Label liveStatusValue;
    private Label readyStatusValue;
    private Label dbCheckValue;
    private Label migrationCheckValue;
    private Label lastRequestIdValue;
    private Label lastUpdatedValue;
    private VBox errorBanner;
    private Label errorMessageLabel;

    // Access (Login + Bootstrap) view
    private ScrollPane accessScrollView;
    private VBox bootstrapCard;
    private TextField bootstrapPersonIdField;
    private TextField bootstrapUsernameField;
    private TextField bootstrapEmailField;
    private TextField bootstrapDisplayNameField;
    private PasswordField bootstrapPasswordField;
    private PasswordField bootstrapChallengeField;
    private TextField loginIdentifierField;
    private PasswordField loginPasswordField;
    private Label accessFeedbackLabel;

    // Authenticated Session & Password view
    private VBox sessionProfileView;
    private Label profileSummaryLabel;
    private PasswordField currentPasswordField;
    private PasswordField newPasswordField;
    private Label passwordFeedbackLabel;

    // Capability-gated Users & Governance view
    private UsersGovernanceViewPane usersGovernanceViewPane;
    private ScrollPane usersGovernanceView;
    private TextField userSearchField;
    private TextArea usersResultArea;
    private TextField targetUserIdField;
    private TextField lifecycleReasonField;
    private TextField policyTimeoutField;
    private Label governanceFeedbackLabel;

    // M02 Organization views (Departments & Physical Locations)
    private DepartmentsViewPane departmentsViewPane;
    private LocationsViewPane locationsViewPane;

    // M03 Asset Catalogue & Acquisitions views
    private CatalogueViewPane catalogueViewPane;
    private AcquisitionsViewPane acquisitionsViewPane;

    // M04 Inventory State & Stock Ledger view
    private InventoryViewPane inventoryViewPane;

    // M05 Allocations, Movements & Transfers views
    private AllocationsViewPane allocationsViewPane;
    private MovementsViewPane movementsViewPane;
    private TransfersViewPane transfersViewPane;

    // M06 Resource Provisioning & Fulfillment views
    private ProvisionRequestsViewPane provisionRequestsViewPane;
    private ProvisionReservationsViewPane provisionReservationsViewPane;
    private ProvisionPoliciesViewPane provisionPoliciesViewPane;

    // M07, M09/M10 & Reporting views
    private DashboardReportsViewPane dashboardReportsViewPane;
    private NotificationsViewPane notificationsViewPane;
    private OperationsViewPane operationsViewPane;
    private AuditLogViewPane auditLogViewPane;

    public void initializeContext(DesktopConfig config, IamsHttpClient httpClient) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        this.httpClient.setUnauthorizedListener(ex -> {
            this.currentSession = null;
            runOnFxThread(() ->
                    handleSessionExpired("Session expired or invalidated. Please sign in again.")
            );
        });
        if (backendUrlLabel != null) {
            backendUrlLabel.setText(config.backendBaseUri().toString());
        }
        if (foundationBackendValue != null) {
            foundationBackendValue.setText(config.backendBaseUri().toString());
        }
        if (departmentsViewPane != null) {
            departmentsViewPane.setHttpClient(httpClient);
        }
        if (locationsViewPane != null) {
            locationsViewPane.setHttpClient(httpClient);
        }
        if (catalogueViewPane != null) {
            catalogueViewPane.setHttpClient(httpClient);
        }
        referenceDataStore.setHttpClient(httpClient);
        if (acquisitionsViewPane != null) {
            acquisitionsViewPane.setHttpClient(httpClient);
            acquisitionsViewPane.setReferenceDataStore(referenceDataStore);
        }
        if (inventoryViewPane != null) {
            inventoryViewPane.setHttpClient(httpClient);
            inventoryViewPane.setReferenceDataStore(referenceDataStore);
        }
        if (allocationsViewPane != null) {
            allocationsViewPane.setHttpClient(httpClient);
            allocationsViewPane.setReferenceDataStore(referenceDataStore);
        }
        if (movementsViewPane != null) {
            movementsViewPane.setHttpClient(httpClient);
            movementsViewPane.setReferenceDataStore(referenceDataStore);
        }
        if (transfersViewPane != null) {
            transfersViewPane.setHttpClient(httpClient);
            transfersViewPane.setReferenceDataStore(referenceDataStore);
        }
        if (provisionRequestsViewPane != null) {
            provisionRequestsViewPane.setHttpClient(httpClient);
            provisionRequestsViewPane.setReferenceDataStore(referenceDataStore);
        }
        if (provisionReservationsViewPane != null) {
            provisionReservationsViewPane.setHttpClient(httpClient);
        }
        if (provisionPoliciesViewPane != null) {
            provisionPoliciesViewPane.setHttpClient(httpClient);
            provisionPoliciesViewPane.setReferenceDataStore(referenceDataStore);
        }
        if (dashboardReportsViewPane != null) {
            dashboardReportsViewPane.setHttpClient(httpClient);
        }
        if (notificationsViewPane != null) {
            notificationsViewPane.setHttpClient(httpClient);
            notificationsViewPane.setOnUnreadCountChanged(this::updateUnreadNotificationBadge);
            notificationsViewPane.setOnOpenEntity(this::openEntityFromNotification);
        }
        if (operationsViewPane != null) {
            operationsViewPane.setHttpClient(httpClient);
            operationsViewPane.setReferenceDataStore(referenceDataStore);
        }
        if (auditLogViewPane != null) {
            auditLogViewPane.setHttpClient(httpClient);
        }
        if (usersGovernanceViewPane != null) {
            usersGovernanceViewPane.setHttpClient(httpClient);
        }
    }

    @FXML
    public void initialize() {
        titleLabel.setText("IAMS");
        subtitleLabel.setText("");
        subtitleLabel.setVisible(false);
        subtitleLabel.setManaged(false);
        if (backendUrlLabel != null) {
            backendUrlLabel.setVisible(false);
            backendUrlLabel.setManaged(false);
        }

        buildFoundationView();
        buildAccessView();
        buildSessionProfileView();
        buildUsersGovernanceView();
        usersGovernanceViewPane = new UsersGovernanceViewPane(this::beginLoading, this::endLoading);
        departmentsViewPane = new DepartmentsViewPane(this::beginLoading, this::endLoading);
        locationsViewPane = new LocationsViewPane(this::beginLoading, this::endLoading);
        catalogueViewPane = new CatalogueViewPane(this::beginLoading, this::endLoading);
        acquisitionsViewPane = new AcquisitionsViewPane(this::beginLoading, this::endLoading);
        inventoryViewPane = new InventoryViewPane(this::beginLoading, this::endLoading);
        allocationsViewPane = new AllocationsViewPane(this::beginLoading, this::endLoading);
        movementsViewPane = new MovementsViewPane(this::beginLoading, this::endLoading);
        transfersViewPane = new TransfersViewPane(this::beginLoading, this::endLoading);
        provisionRequestsViewPane = new ProvisionRequestsViewPane(this::beginLoading, this::endLoading);
        provisionReservationsViewPane = new ProvisionReservationsViewPane(this::beginLoading, this::endLoading);
        provisionPoliciesViewPane = new ProvisionPoliciesViewPane(this::beginLoading, this::endLoading);
        dashboardReportsViewPane = new DashboardReportsViewPane(this::beginLoading, this::endLoading);
        notificationsViewPane = new NotificationsViewPane(this::beginLoading, this::endLoading);
        operationsViewPane = new OperationsViewPane(this::beginLoading, this::endLoading);
        auditLogViewPane = new AuditLogViewPane(this::beginLoading, this::endLoading);
        if (httpClient != null) {
            referenceDataStore.setHttpClient(httpClient);
            usersGovernanceViewPane.setHttpClient(httpClient);
            departmentsViewPane.setHttpClient(httpClient);
            locationsViewPane.setHttpClient(httpClient);
            catalogueViewPane.setHttpClient(httpClient);
            acquisitionsViewPane.setHttpClient(httpClient);
            acquisitionsViewPane.setReferenceDataStore(referenceDataStore);
            inventoryViewPane.setHttpClient(httpClient);
            inventoryViewPane.setReferenceDataStore(referenceDataStore);
            allocationsViewPane.setHttpClient(httpClient);
            allocationsViewPane.setReferenceDataStore(referenceDataStore);
            movementsViewPane.setHttpClient(httpClient);
            movementsViewPane.setReferenceDataStore(referenceDataStore);
            transfersViewPane.setHttpClient(httpClient);
            transfersViewPane.setReferenceDataStore(referenceDataStore);
            provisionRequestsViewPane.setHttpClient(httpClient);
            provisionRequestsViewPane.setReferenceDataStore(referenceDataStore);
            provisionReservationsViewPane.setHttpClient(httpClient);
            provisionPoliciesViewPane.setHttpClient(httpClient);
            provisionPoliciesViewPane.setReferenceDataStore(referenceDataStore);
            dashboardReportsViewPane.setHttpClient(httpClient);
            notificationsViewPane.setHttpClient(httpClient);
            notificationsViewPane.setOnUnreadCountChanged(this::updateUnreadNotificationBadge);
            notificationsViewPane.setOnOpenEntity(this::openEntityFromNotification);
            operationsViewPane.setHttpClient(httpClient);
            operationsViewPane.setReferenceDataStore(referenceDataStore);
            auditLogViewPane.setHttpClient(httpClient);
        }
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
        if (currentSession != null) {
            refreshUnreadNotificationCountAsync();
        }
    }

    @FXML
    public void onLogoutClicked() {
        logoutAsync();
    }

    public void bindWindowControls(Stage stage, Runnable toggleMaximize) {
        this.hostStage = stage;
        this.toggleMaximizeAction = toggleMaximize;
    }

    public HBox getHeaderBar() {
        return headerBar;
    }

    public void setWindowMaximizedVisual(boolean isMaximized) {
        if (rootPane != null) {
            if (isMaximized) {
                if (!rootPane.getStyleClass().contains("window-maximized")) {
                    rootPane.getStyleClass().add("window-maximized");
                }
            } else {
                rootPane.getStyleClass().remove("window-maximized");
            }
        }
        if (windowMaxIcon != null) {
            windowMaxIcon.setContent(isMaximized
                    ? "M2.5,0.5 L9.5,0.5 L9.5,7.5 M0.5,2.5 L7.5,2.5 L7.5,9.5 L0.5,9.5 Z"
                    : "M1,1 L9,1 L9,9 L1,9 Z");
        }
    }

    @FXML
    public void onWindowMinimize() {
        if (hostStage != null) {
            hostStage.setIconified(true);
        }
    }

    @FXML
    public void onWindowMaximize() {
        if (toggleMaximizeAction != null) {
            toggleMaximizeAction.run();
        }
    }

    @FXML
    public void onWindowClose() {
        if (hostStage != null) {
            hostStage.close();
        } else {
            Platform.exit();
        }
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

    public CompletableFuture<SessionInfoResponse> initializeSessionAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        runOnFxThread(() -> beginLoading("Checking existing session..."));
        return httpClient.sendAsync("GET", "/api/v1/auth/session", null, null, SessionInfoResponse.class, false)
                .handle((session, err) -> {
                    if (err == null && session != null) {
                        this.currentSession = session;
                        runOnFxThread(() -> {
                            applyAuthenticatedSession(session);
                            endLoading("Session active for " + session.username() + ".");
                        });
                        return session;
                    }
                    this.currentSession = null;
                    checkBootstrapAvailabilityAsync();
                    runOnFxThread(() -> {
                        applyUnauthenticatedState(null);
                        endLoading("Sign in required.");
                    });
                    return null;
                });
    }

    public CompletableFuture<Boolean> checkBootstrapAvailabilityAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(false);
        }
        return httpClient.checkBootstrapStatus()
                .handle((status, err) -> {
                    boolean available = err == null && status != null && status.available();
                    this.bootstrapAvailable = available;
                    runOnFxThread(() -> {
                        bootstrapCard.setVisible(available);
                        bootstrapCard.setManaged(available);
                    });
                    return available;
                });
    }

    public CompletableFuture<SessionInfoResponse> loginAsync(String identifier, String password) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFxThread(() -> {
            beginLoading("Signing in...");
            accessFeedbackLabel.setText("");
        });
        return httpClient.login(new LoginRequest(identifier, password))
                .handle((session, err) -> {
                    if (err != null) {
                        Throwable cause = unwrap(err);
                        runOnFxThread(() -> {
                            accessFeedbackLabel.setText(formatErrorMessage(cause));
                            endLoading("Sign in failed.");
                        });
                        throw new RuntimeException(cause);
                    }
                    this.currentSession = session;
                    runOnFxThread(() -> {
                        if (loginPasswordField != null) {
                            loginPasswordField.clear();
                        }
                        applyAuthenticatedSession(session);
                        endLoading("Signed in as " + session.username() + ".");
                    });
                    return session;
                });
    }

    public CompletableFuture<UserSummaryDto> bootstrapAsync(
            String challengeToken,
            BootstrapAdminRequest request
    ) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFxThread(() -> {
            beginLoading("Completing one-time administrator bootstrap...");
            accessFeedbackLabel.setText("");
        });
        return httpClient.bootstrapAdmin(challengeToken, request)
                .handle((created, err) -> {
                    if (err != null) {
                        Throwable cause = unwrap(err);
                        runOnFxThread(() -> {
                            accessFeedbackLabel.setText(formatErrorMessage(cause));
                            endLoading("Bootstrap failed.");
                        });
                        throw new RuntimeException(cause);
                    }
                    this.bootstrapAvailable = false;
                    runOnFxThread(() -> {
                        if (bootstrapPasswordField != null) bootstrapPasswordField.clear();
                        if (bootstrapChallengeField != null) bootstrapChallengeField.clear();
                        bootstrapCard.setVisible(false);
                        bootstrapCard.setManaged(false);
                        accessFeedbackLabel.setText(
                                "Initial Institutional Administrator '" + created.username()
                                        + "' created. Bootstrap permanently disabled; please sign in."
                        );
                        endLoading("Bootstrap complete.");
                    });
                    return created;
                });
    }

    public CompletableFuture<Void> logoutAsync() {
        if (httpClient == null) {
            return CompletableFuture.completedFuture(null);
        }
        runOnFxThread(() -> beginLoading("Signing out..."));
        return httpClient.logout()
                .handle((ignored, err) -> {
                    this.currentSession = null;
                    runOnFxThread(() -> {
                        applyUnauthenticatedState("Signed out cleanly.");
                        endLoading("Signed out.");
                    });
                    return null;
                });
    }

    public CompletableFuture<Void> changePasswordAsync(String currentPassword, String newPassword) {
        if (httpClient == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("HTTP client not initialized"));
        }
        runOnFxThread(() -> {
            beginLoading("Updating password...");
            passwordFeedbackLabel.setText("");
        });
        return httpClient.changeOwnPassword(new PasswordChangeRequest(currentPassword, newPassword))
                .handle((ignored, err) -> {
                    if (err != null) {
                        Throwable cause = unwrap(err);
                        runOnFxThread(() -> {
                            passwordFeedbackLabel.setText(formatErrorMessage(cause));
                            endLoading("Password update failed.");
                        });
                        throw new RuntimeException(cause);
                    }
                    runOnFxThread(() -> {
                        if (currentPasswordField != null) currentPasswordField.clear();
                        if (newPasswordField != null) newPasswordField.clear();
                        handleSessionExpired("Password changed. All sessions were invalidated; please sign in again.");
                        endLoading("Password changed.");
                    });
                    return null;
                });
    }

    public SessionInfoResponse getCurrentSession() {
        return currentSession;
    }

    public boolean isBootstrapAvailable() {
        return bootstrapAvailable;
    }

    public String getSelectedNavigationId() {
        NavigationItem selected = navigationListView != null
                ? navigationListView.getSelectionModel().getSelectedItem()
                : null;
        return selected != null ? selected.id() : null;
    }

    public void selectNavigationItem(String id) {
        for (NavigationItem item : navigationItems) {
            if (item.id().equals(id)) {
                navigationListView.getSelectionModel().select(item);
                return;
            }
        }
    }

    public String getConnectivityBadgeText() {
        return connectivityBadge != null ? connectivityBadge.getText() : "";
    }

    public String getStatusText() {
        return statusLabel != null ? statusLabel.getText() : "";
    }

    public String getSessionUserText() {
        return sessionUserLabel != null ? sessionUserLabel.getText() : "";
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

    public DepartmentsViewPane getDepartmentsViewPane() {
        return departmentsViewPane;
    }

    public LocationsViewPane getLocationsViewPane() {
        return locationsViewPane;
    }

    public CatalogueViewPane getCatalogueViewPane() {
        return catalogueViewPane;
    }

    public AcquisitionsViewPane getAcquisitionsViewPane() {
        return acquisitionsViewPane;
    }

    public InventoryViewPane getInventoryViewPane() {
        return inventoryViewPane;
    }

    public AllocationsViewPane getAllocationsViewPane() {
        return allocationsViewPane;
    }

    public MovementsViewPane getMovementsViewPane() {
        return movementsViewPane;
    }

    public TransfersViewPane getTransfersViewPane() {
        return transfersViewPane;
    }

    private void applyAuthenticatedSession(SessionInfoResponse session) {
        this.currentSession = session;
        if (sessionUserLabel != null) {
            String roleSummary = session.roles().stream().map(r -> r.displayName()).collect(Collectors.joining(", "));
            sessionUserLabel.setText(session.displayName() + "  |  " + roleSummary);
            sessionUserLabel.setVisible(true);
            sessionUserLabel.setManaged(true);
        }
        referenceDataStore.clear();
        referenceDataStore.refreshCoreAsync();
        if (acquisitionsViewPane != null) acquisitionsViewPane.clearState();
        if (inventoryViewPane != null) inventoryViewPane.clearState();
        if (allocationsViewPane != null) allocationsViewPane.clearState();
        if (movementsViewPane != null) movementsViewPane.clearState();
        if (transfersViewPane != null) transfersViewPane.clearState();
        if (provisionRequestsViewPane != null) provisionRequestsViewPane.clearState();
        if (provisionReservationsViewPane != null) provisionReservationsViewPane.clearState();
        if (provisionPoliciesViewPane != null) provisionPoliciesViewPane.clearState();
        if (usersGovernanceViewPane != null) {
            usersGovernanceViewPane.clearState();
            usersGovernanceViewPane.setCanManage(session.capabilities().contains(CapabilityCode.USER_ACCOUNT_MANAGE));
        }
        if (dashboardReportsViewPane != null) dashboardReportsViewPane.clearState();
        if (notificationsViewPane != null) notificationsViewPane.clearState();
        if (operationsViewPane != null) operationsViewPane.clearState();
        if (auditLogViewPane != null) auditLogViewPane.clearState();
        if (accessFeedbackLabel != null) accessFeedbackLabel.setText("");
        if (passwordFeedbackLabel != null) passwordFeedbackLabel.setText("");
        if (governanceFeedbackLabel != null) governanceFeedbackLabel.setText("");
        if (logoutButton != null) {
            logoutButton.setVisible(true);
            logoutButton.setManaged(true);
        }
        if (profileSummaryLabel != null) {
            profileSummaryLabel.setText(
                    "User ID: " + session.userId()
                            + "\nPerson ID: " + session.institutionalPersonId()
                            + "\nRoles: " + session.roles()
                            + "\nAffiliations: " + session.affiliations()
                            + "\nDepartments: " + session.departmentIds()
                            + "\nSession Timeout (min): " + session.sessionInactivityTimeoutMinutes()
            );
        }
        if (departmentsViewPane != null) {
            departmentsViewPane.setManageEnabled(session.capabilities().contains(CapabilityCode.ORG_POLICY_MANAGE));
        }
        if (locationsViewPane != null) {
            locationsViewPane.setManageEnabled(session.capabilities().contains(CapabilityCode.ORG_POLICY_MANAGE));
        }
        if (catalogueViewPane != null) {
            catalogueViewPane.setManageEnabled(session.capabilities().contains(CapabilityCode.ASSET_CATALOGUE_MANAGE));
        }
        if (acquisitionsViewPane != null) {
            acquisitionsViewPane.setManageEnabled(session.capabilities().contains(CapabilityCode.ASSET_CATALOGUE_MANAGE));
            acquisitionsViewPane.setApproveCostCorrectionsEnabled(
                    session.capabilities().contains(CapabilityCode.ACQUISITION_COST_CORRECTION_APPROVE));
        }
        if (inventoryViewPane != null) {
            inventoryViewPane.setRegisterEnabled(session.capabilities().contains(CapabilityCode.ASSET_CATALOGUE_MANAGE));
        }
        Set<CapabilityCode> caps = session.capabilities();
        if (allocationsViewPane != null) {
            allocationsViewPane.setManageEnabled(caps.contains(CapabilityCode.ALLOCATION_MANAGE));
        }
        if (movementsViewPane != null) {
            movementsViewPane.setCapabilities(
                    caps.contains(CapabilityCode.ASSET_MOVEMENT_MANAGE)
                            || caps.contains(CapabilityCode.ALLOCATION_MANAGE),
                    caps.contains(CapabilityCode.INDIVIDUAL_CUSTODY_MANAGE),
                    caps.contains(CapabilityCode.ALLOCATION_MANAGE));
        }
        if (transfersViewPane != null) {
            transfersViewPane.setCapabilities(
                    caps.contains(CapabilityCode.TRANSFER_REQUEST),
                    caps.contains(CapabilityCode.TRANSFER_APPROVE),
                    caps.contains(CapabilityCode.TRANSFER_HANDOVER)
                            || caps.contains(CapabilityCode.TRANSFER_APPROVE)
                            || caps.contains(CapabilityCode.ALLOCATION_MANAGE));
        }
        if (provisionRequestsViewPane != null) {
            provisionRequestsViewPane.setCapabilities(
                    caps.contains(CapabilityCode.PROVISION_CREATE),
                    caps.contains(CapabilityCode.PROVISION_STAGE1_APPROVE),
                    caps.contains(CapabilityCode.PROVISION_STAGE2_APPROVE),
                    caps.contains(CapabilityCode.ALLOCATION_MANAGE));
        }
        if (provisionReservationsViewPane != null) {
            provisionReservationsViewPane.setCapabilities(
                    caps.contains(CapabilityCode.PROVISION_STAGE2_APPROVE),
                    caps.contains(CapabilityCode.ORG_POLICY_MANAGE));
        }
        if (operationsViewPane != null) {
            operationsViewPane.setCapabilities(
                    caps.contains(CapabilityCode.INCIDENT_REPORT),
                    caps.contains(CapabilityCode.INCIDENT_REVIEW_HOLD),
                    caps.contains(CapabilityCode.INCIDENT_HOLD_RELEASE),
                    caps.contains(CapabilityCode.MAINTENANCE_READ),
                    caps.contains(CapabilityCode.MAINTENANCE_MANAGE),
                    caps.contains(CapabilityCode.MAINTENANCE_EXECUTE),
                    caps.contains(CapabilityCode.DISPOSAL_READ),
                    caps.contains(CapabilityCode.DISPOSAL_PROPOSE_COMPLETE),
                    caps.contains(CapabilityCode.DISPOSAL_APPROVE));
        }
        rebuildNavigationForSession(session);
        selectNavigationItem(NAV_DASHBOARD_ID);
        refreshUnreadNotificationCountAsync();
        startNotificationPolling();
    }

    private void handleSessionExpired(String notice) {
        applyUnauthenticatedState(notice);
    }

    private void applyUnauthenticatedState(String notice) {
        this.currentSession = null;
        if (sessionUserLabel != null) {
            sessionUserLabel.setText("Not signed in");
            sessionUserLabel.setVisible(false);
            sessionUserLabel.setManaged(false);
        }
        if (logoutButton != null) {
            logoutButton.setVisible(false);
            logoutButton.setManaged(false);
        }
        if (accessFeedbackLabel != null && notice != null) {
            accessFeedbackLabel.setText(notice);
        }
        if (departmentsViewPane != null) {
            departmentsViewPane.setManageEnabled(false);
        }
        if (locationsViewPane != null) {
            locationsViewPane.setManageEnabled(false);
        }
        if (catalogueViewPane != null) {
            catalogueViewPane.setManageEnabled(false);
        }
        if (acquisitionsViewPane != null) {
            acquisitionsViewPane.setManageEnabled(false);
            acquisitionsViewPane.setApproveCostCorrectionsEnabled(false);
        }
        if (inventoryViewPane != null) {
            inventoryViewPane.setRegisterEnabled(false);
        }
        if (allocationsViewPane != null) {
            allocationsViewPane.setManageEnabled(false);
        }
        if (movementsViewPane != null) {
            movementsViewPane.setCapabilities(false, false, false);
        }
        if (transfersViewPane != null) {
            transfersViewPane.setCapabilities(false, false, false);
        }
        referenceDataStore.clear();
        if (acquisitionsViewPane != null) acquisitionsViewPane.clearState();
        if (inventoryViewPane != null) inventoryViewPane.clearState();
        if (allocationsViewPane != null) allocationsViewPane.clearState();
        if (movementsViewPane != null) movementsViewPane.clearState();
        if (transfersViewPane != null) transfersViewPane.clearState();
        if (provisionRequestsViewPane != null) provisionRequestsViewPane.clearState();
        if (provisionReservationsViewPane != null) provisionReservationsViewPane.clearState();
        if (provisionPoliciesViewPane != null) provisionPoliciesViewPane.clearState();
        if (usersGovernanceViewPane != null) {
            usersGovernanceViewPane.setCanManage(false);
            usersGovernanceViewPane.clearState();
        }
        if (dashboardReportsViewPane != null) dashboardReportsViewPane.clearState();
        if (notificationsViewPane != null) notificationsViewPane.clearState();
        if (operationsViewPane != null) {
            operationsViewPane.setCapabilities(false, false, false, false, false, false, false, false, false);
            operationsViewPane.clearState();
        }
        if (auditLogViewPane != null) auditLogViewPane.clearState();
        if (passwordFeedbackLabel != null) passwordFeedbackLabel.setText("");
        if (governanceFeedbackLabel != null) governanceFeedbackLabel.setText("");
        stopNotificationPolling();
        updateUnreadNotificationBadge(0);
        rebuildNavigationForSession(null);
        selectNavigationItem(NAV_ACCESS_ID);
    }

    private void rebuildNavigationForSession(SessionInfoResponse session) {
        navigationItems.clear();
        if (session == null) {
            navigationItems.add(new NavigationItem(
                    NAV_ACCESS_ID,
                    "Sign In & Setup",
                    "Authentication & Bootstrap",
                    () -> accessScrollView
            ));
            return;
        }
        navigationItems.add(new NavigationItem(
                NAV_DASHBOARD_ID,
                "Dashboard & Reports",
                "KPIs, Charts & Exports",
                () -> dashboardReportsViewPane.getView()
        ));
        navigationItems.add(new NavigationItem(
                NAV_NOTIFICATIONS_ID,
                "Notifications",
                "In-App Alerts Inbox",
                () -> notificationsViewPane.getView()
        ));
        Set<CapabilityCode> caps = session.capabilities();
        if (caps.contains(CapabilityCode.ORG_POLICY_READ) || caps.contains(CapabilityCode.ORG_POLICY_MANAGE)) {
            boolean canManageOrg = caps.contains(CapabilityCode.ORG_POLICY_MANAGE);
            navigationItems.add(NavigationItem.header("org-header", "ORGANIZATION"));
            navigationItems.add(new NavigationItem(
                    NAV_DEPARTMENTS_ID,
                    "Departments",
                    canManageOrg ? "Manage Departments" : "Department Directory",
                    () -> departmentsViewPane.getView(),
                    false,
                    true
            ));
            navigationItems.add(new NavigationItem(
                    NAV_LOCATIONS_ID,
                    "Locations",
                    canManageOrg ? "Physical Hierarchy" : "Location Browser",
                    () -> locationsViewPane.getView(),
                    false,
                    true
            ));
        }
        if (caps.contains(CapabilityCode.ASSET_CATALOGUE_READ)
                || caps.contains(CapabilityCode.ASSET_CATALOGUE_MANAGE)
                || caps.contains(CapabilityCode.ACQUISITION_COST_CORRECTION_APPROVE)) {
            boolean canManageCat = caps.contains(CapabilityCode.ASSET_CATALOGUE_MANAGE);
            navigationItems.add(new NavigationItem(
                    NAV_CATALOGUE_ID,
                    "Asset Catalogue",
                    canManageCat ? "Categories & Asset Types" : "Browse Catalogue",
                    () -> catalogueViewPane.getView()
            ));
            boolean canViewAcquisitions = canManageCat
                    || caps.contains(CapabilityCode.ACQUISITION_COST_CORRECTION_APPROVE)
                    || session.roles().contains(et.edu.dbu.iams.contracts.OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR)
                    || session.roles().contains(et.edu.dbu.iams.contracts.OperationalRoleCode.ASSET_MANAGER)
                    || session.roles().contains(et.edu.dbu.iams.contracts.OperationalRoleCode.DEPARTMENT_SUPERVISOR);
            if (canViewAcquisitions) {
                navigationItems.add(new NavigationItem(
                        NAV_ACQUISITIONS_ID,
                        "Acquisitions",
                        canManageCat
                                ? "Deliveries & Notes"
                                : (caps.contains(CapabilityCode.ACQUISITION_COST_CORRECTION_APPROVE)
                                        ? "Approve Cost Corrections"
                                        : "Acquisition Provenance"),
                        () -> acquisitionsViewPane.getView()
                ));
            }
        }
        if (caps.contains(CapabilityCode.ALLOCATION_READ)
                || caps.contains(CapabilityCode.ASSET_CATALOGUE_MANAGE)) {
            boolean canRegister = caps.contains(CapabilityCode.ASSET_CATALOGUE_MANAGE);
            navigationItems.add(new NavigationItem(
                    NAV_INVENTORY_ID,
                    "Inventory & Stock",
                    canRegister ? "Register Assets & Ledger" : "Scoped Inventory",
                    () -> inventoryViewPane.getView()
            ));
        }
        if (caps.contains(CapabilityCode.ALLOCATION_READ) || caps.contains(CapabilityCode.ALLOCATION_MANAGE)) {
            boolean canAllocate = caps.contains(CapabilityCode.ALLOCATION_MANAGE);
            navigationItems.add(new NavigationItem(
                    NAV_ALLOCATIONS_ID,
                    "Allocations & Batches",
                    canAllocate ? "Pool Assets & Stock" : "Allocation Batches",
                    () -> allocationsViewPane.getView()
            ));
        }
        if (caps.contains(CapabilityCode.ALLOCATION_READ)
                || caps.contains(CapabilityCode.ALLOCATION_MANAGE)
                || caps.contains(CapabilityCode.ASSET_MOVEMENT_MANAGE)
                || caps.contains(CapabilityCode.INDIVIDUAL_CUSTODY_MANAGE)
                || caps.contains(CapabilityCode.TRANSFER_REQUEST)) {
            navigationItems.add(new NavigationItem(
                    NAV_MOVEMENTS_ID,
                    "Movements & Custody",
                    "Moves, Custody & Stock",
                    () -> movementsViewPane.getView()
            ));
        }
        if (caps.contains(CapabilityCode.ALLOCATION_READ)
                || caps.contains(CapabilityCode.ALLOCATION_MANAGE)
                || caps.contains(CapabilityCode.TRANSFER_REQUEST)
                || caps.contains(CapabilityCode.TRANSFER_APPROVE)
                || caps.contains(CapabilityCode.TRANSFER_HANDOVER)) {
            navigationItems.add(new NavigationItem(
                    NAV_TRANSFERS_ID,
                    "Asset Transfers",
                    "Permanent & Temporary",
                    () -> transfersViewPane.getView()
            ));
        }
        if (caps.contains(CapabilityCode.PROVISION_READ)
                || caps.contains(CapabilityCode.PROVISION_CREATE)
                || caps.contains(CapabilityCode.PROVISION_STAGE1_APPROVE)
                || caps.contains(CapabilityCode.PROVISION_STAGE2_APPROVE)) {
            navigationItems.add(new NavigationItem(
                    NAV_PROVISION_REQUESTS_ID,
                    "Provision Requests",
                    "Requests & Approvals",
                    () -> provisionRequestsViewPane.getView()
            ));
            navigationItems.add(new NavigationItem(
                    NAV_PROVISION_RESERVATIONS_ID,
                    "Reservations & Expiry",
                    "Timed Holds & Extensions",
                    () -> provisionReservationsViewPane.getView()
            ));
        }
        if (caps.contains(CapabilityCode.ORG_POLICY_MANAGE)) {
            navigationItems.add(new NavigationItem(
                    NAV_PROVISION_POLICIES_ID,
                    "Provision Policies",
                    "Global & Category Defaults",
                    () -> provisionPoliciesViewPane.getView()
            ));
        }
        if (caps.contains(CapabilityCode.INCIDENT_REPORT)
                || caps.contains(CapabilityCode.MAINTENANCE_READ)
                || caps.contains(CapabilityCode.DISPOSAL_READ)) {
            navigationItems.add(new NavigationItem(
                    NAV_OPERATIONS_ID,
                    "Incidents & Maintenance",
                    "Holds, Repairs & Disposal",
                    () -> operationsViewPane.getView()
            ));
        }
        if (caps.contains(CapabilityCode.AUDIT_READ_ALL)
                || caps.contains(CapabilityCode.AUDIT_READ_INVENTORY_WORKFLOW)
                || caps.contains(CapabilityCode.AUDIT_READ_DEPARTMENT)) {
            navigationItems.add(new NavigationItem(
                    NAV_AUDIT_LOG_ID,
                    "Audit Log Inspector",
                    "Activity Trail & Export",
                    () -> auditLogViewPane.getView()
            ));
        }
        if (caps.contains(CapabilityCode.USER_ACCOUNT_READ) || caps.contains(CapabilityCode.USER_ACCOUNT_MANAGE)) {
            navigationItems.add(new NavigationItem(
                    NAV_USERS_ID,
                    "Users & Governance",
                    caps.contains(CapabilityCode.USER_ACCOUNT_MANAGE) ? "Accounts, Roles & Policy" : "Directory Read",
                    () -> usersGovernanceViewPane.getView()
            ));
        }
        navigationItems.add(new NavigationItem(
                NAV_SESSION_ID,
                "My Session",
                "Profile & Password",
                () -> sessionProfileView
        ));
        if (session.roles().contains(et.edu.dbu.iams.contracts.OperationalRoleCode.INSTITUTIONAL_ADMINISTRATOR)) {
            navigationItems.add(new NavigationItem(
                    NAV_FOUNDATION_ID,
                    "System Status",
                    "Connectivity & Checks",
                    () -> foundationView
            ));
        }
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
                    setDisable(false);
                } else if (item.sectionHeader()) {
                    Label hdr = new Label(item.title());
                    hdr.getStyleClass().add("nav-group-label");
                    setGraphic(hdr);
                    setText(null);
                    setDisable(true);
                } else {
                    VBox box = new VBox(2);
                    box.getStyleClass().add("nav-cell-box");
                    if (item.indented()) {
                        box.getStyleClass().add("nav-cell-indented");
                    }
                    Label name = new Label(item.title());
                    name.getStyleClass().add("nav-item-title");
                    Label sub = new Label(item.subtitle() != null ? item.subtitle() : "");
                    sub.getStyleClass().add("nav-item-subtitle");
                    if (NAV_NOTIFICATIONS_ID.equals(item.id()) && unreadNotificationCount > 0) {
                        Label badge = new Label(unreadNotificationCount > 99 ? "99+" : String.valueOf(unreadNotificationCount));
                        badge.getStyleClass().add("nav-unread-badge");
                        javafx.scene.layout.Region spacer = new javafx.scene.layout.Region();
                        HBox.setHgrow(spacer, Priority.ALWAYS);
                        HBox titleRow = new HBox(6, name, spacer, badge);
                        titleRow.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
                        box.getChildren().addAll(titleRow, sub);
                    } else {
                        box.getChildren().addAll(name, sub);
                    }
                    setGraphic(box);
                    setText(null);
                    setDisable(false);
                }
            }
        });

        navigationListView.getSelectionModel().selectedItemProperty().addListener((obs, oldItem, newItem) -> {
            if (newItem != null && !newItem.sectionHeader()) {
                Node view = newItem.viewSupplier().get();
                DesktopErrorSupport.installTableCopySupport(view, msg -> setLoadingState(false, msg));
                contentPane.getChildren().setAll(view);
                if (NAV_USERS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    usersGovernanceViewPane.refreshAllAsync();
                } else if (NAV_DEPARTMENTS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    departmentsViewPane.refreshDepartmentsAsync();
                } else if (NAV_LOCATIONS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    locationsViewPane.refreshLocationsAsync();
                } else if (NAV_CATALOGUE_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    catalogueViewPane.refreshAllAsync();
                } else if (NAV_ACQUISITIONS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    acquisitionsViewPane.refreshAllAsync();
                } else if (NAV_INVENTORY_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    inventoryViewPane.refreshAllAsync();
                } else if (NAV_ALLOCATIONS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    allocationsViewPane.refreshAllAsync();
                } else if (NAV_MOVEMENTS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    movementsViewPane.refreshAllAsync();
                } else if (NAV_TRANSFERS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    transfersViewPane.refreshAllAsync();
                } else if (NAV_PROVISION_REQUESTS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    provisionRequestsViewPane.refreshAllAsync();
                } else if (NAV_PROVISION_RESERVATIONS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    provisionReservationsViewPane.refreshAllAsync();
                } else if (NAV_PROVISION_POLICIES_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    provisionPoliciesViewPane.refreshAllAsync();
                } else if (NAV_DASHBOARD_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    dashboardReportsViewPane.refreshAllAsync();
                } else if (NAV_NOTIFICATIONS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    notificationsViewPane.refreshAllAsync();
                } else if (NAV_OPERATIONS_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    operationsViewPane.refreshAllAsync();
                } else if (NAV_AUDIT_LOG_ID.equals(newItem.id()) && httpClient != null && currentSession != null) {
                    auditLogViewPane.refreshAllAsync();
                }
            }
        });

        rebuildNavigationForSession(null);
        navigationListView.getSelectionModel().selectFirst();
    }

    private void buildFoundationView() {
        foundationView = new VBox(16);
        foundationView.setPadding(new Insets(24));
        foundationView.getStyleClass().add("content-card");

        Label foundationHeadingLabel = new Label("IAMS Application Foundation & Runtime Status");
        foundationHeadingLabel.getStyleClass().add("section-heading");

        Label introLabel = new Label(
                "This desktop client communicates exclusively with the IAMS Jakarta Servlet backend over HTTP/JSON. "
                        + "Authentication, role evaluation, and audit logging are enforced server-side."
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

    private void buildAccessView() {
        VBox container = new VBox(16);
        container.setPadding(new Insets(20));

        VBox loginCard = new VBox(10);
        loginCard.setPadding(new Insets(18));
        loginCard.getStyleClass().add("content-card");

        Label loginHeading = new Label("Sign In");
        loginHeading.getStyleClass().add("section-heading");
        loginIdentifierField = new TextField();
        loginIdentifierField.setPromptText("Username or institutional email");
        loginPasswordField = new PasswordField();
        loginPasswordField.setPromptText("Password");

        Button loginButton = new Button("Sign In");
        loginButton.getStyleClass().add("action-button");
        loginButton.setDefaultButton(true);
        Runnable submitLogin = () -> loginAsync(loginIdentifierField.getText(), loginPasswordField.getText());
        loginButton.setOnAction(e -> submitLogin.run());
        loginIdentifierField.setOnAction(e -> submitLogin.run());
        loginPasswordField.setOnAction(e -> submitLogin.run());

        accessFeedbackLabel = new Label();
        accessFeedbackLabel.setWrapText(true);
        accessFeedbackLabel.getStyleClass().add("muted-text");

        loginCard.getChildren().addAll(
                loginHeading,
                new Label("Identifier (Username or Email)"),
                loginIdentifierField,
                new Label("Password"),
                loginPasswordField,
                loginButton,
                accessFeedbackLabel
        );

        bootstrapCard = new VBox(10);
        bootstrapCard.setPadding(new Insets(18));
        bootstrapCard.getStyleClass().add("form-panel");
        bootstrapCard.setVisible(false);
        bootstrapCard.setManaged(false);

        Label bootHeading = new Label("One-Time Initial Administrator Bootstrap");
        bootHeading.getStyleClass().add("form-heading");
        Label bootHint = new Label("Loopback only. Generate a 10-minute challenge via BootstrapAdminCommand on the server host.");
        bootHint.setWrapText(true);
        bootHint.getStyleClass().add("muted-text");

        bootstrapPersonIdField = new TextField();
        bootstrapPersonIdField.setPromptText("Institutional Person ID (e.g., DBU-ADM-001)");
        bootstrapUsernameField = new TextField();
        bootstrapUsernameField.setPromptText("Username (3-64 chars)");
        bootstrapEmailField = new TextField();
        bootstrapEmailField.setPromptText("Institutional email");
        bootstrapDisplayNameField = new TextField();
        bootstrapDisplayNameField.setPromptText("Full display name");
        bootstrapPasswordField = new PasswordField();
        bootstrapPasswordField.setPromptText("Password (min 12 chars)");
        bootstrapChallengeField = new PasswordField();
        bootstrapChallengeField.setPromptText("One-time operator challenge token");

        Button bootstrapButton = new Button("Complete Initial Bootstrap");
        bootstrapButton.getStyleClass().add("action-button");
        bootstrapButton.setOnAction(e -> bootstrapAsync(
                bootstrapChallengeField.getText(),
                new BootstrapAdminRequest(
                        bootstrapPersonIdField.getText(),
                        bootstrapUsernameField.getText(),
                        bootstrapEmailField.getText(),
                        bootstrapDisplayNameField.getText(),
                        bootstrapPasswordField.getText()
                )
        ));
        DesktopErrorSupport.bindEnter(bootstrapButton::fire,
                bootstrapPersonIdField, bootstrapUsernameField, bootstrapEmailField,
                bootstrapDisplayNameField, bootstrapPasswordField, bootstrapChallengeField);

        bootstrapCard.getChildren().addAll(
                bootHeading, bootHint,
                bootstrapPersonIdField, bootstrapUsernameField, bootstrapEmailField,
                bootstrapDisplayNameField, bootstrapPasswordField, bootstrapChallengeField,
                bootstrapButton
        );

        container.getChildren().addAll(loginCard, bootstrapCard);
        accessScrollView = new ScrollPane(container);
        accessScrollView.setFitToWidth(true);
    }

    private void buildSessionProfileView() {
        sessionProfileView = new VBox(16);
        sessionProfileView.setPadding(new Insets(24));
        sessionProfileView.getStyleClass().add("content-card");

        Label heading = new Label("Authenticated Session");
        heading.getStyleClass().add("section-heading");

        profileSummaryLabel = new Label("Not authenticated.");
        profileSummaryLabel.setWrapText(true);
        profileSummaryLabel.getStyleClass().add("status-value");

        VBox pwdBox = new VBox(8);
        pwdBox.setPadding(new Insets(14));
        pwdBox.getStyleClass().add("form-panel");
        Label pwdHeading = new Label("Change Own Password");
        pwdHeading.getStyleClass().add("form-heading");
        currentPasswordField = new PasswordField();
        currentPasswordField.setPromptText("Current password");
        newPasswordField = new PasswordField();
        newPasswordField.setPromptText("New password (min 12 chars)");
        passwordFeedbackLabel = new Label();
        passwordFeedbackLabel.setWrapText(true);

        Button changePwdBtn = new Button("Update Password & Re-authenticate");
        changePwdBtn.getStyleClass().add("action-button");
        changePwdBtn.setOnAction(e ->
                changePasswordAsync(currentPasswordField.getText(), newPasswordField.getText()));
        DesktopErrorSupport.bindEnter(changePwdBtn::fire, currentPasswordField, newPasswordField);

        pwdBox.getChildren().addAll(pwdHeading, currentPasswordField, newPasswordField, changePwdBtn, passwordFeedbackLabel);
        sessionProfileView.getChildren().addAll(heading, profileSummaryLabel, pwdBox);
    }

    private void buildUsersGovernanceView() {
        VBox box = new VBox(12);
        box.setPadding(new Insets(20));
        box.getStyleClass().add("content-card");

        Label heading = new Label("User Governance & Session Policy");
        heading.getStyleClass().add("section-heading");

        userSearchField = new TextField();
        userSearchField.setPromptText("Search username, email, or Person ID");
        DesktopErrorSupport.bindEnter(this::refreshUsersDirectory, userSearchField);
        Button loadUsersBtn = new Button("Search Users");
        loadUsersBtn.getStyleClass().add("action-button");
        loadUsersBtn.setOnAction(e -> refreshUsersDirectory());

        HBox searchRow = new HBox(10, userSearchField, loadUsersBtn);
        HBox.setHgrow(userSearchField, Priority.ALWAYS);

        usersResultArea = new TextArea();
        usersResultArea.setEditable(false);
        usersResultArea.setPrefRowCount(10);

        targetUserIdField = new TextField();
        targetUserIdField.setPromptText("Target User ID");
        lifecycleReasonField = new TextField();
        lifecycleReasonField.setPromptText("Audit reason");

        Button activateBtn = new Button("Activate");
        activateBtn.getStyleClass().add("action-button");
        activateBtn.setOnAction(e -> runUserLifecycleAction(true));

        Button deactivateBtn = new Button("Deactivate");
        deactivateBtn.getStyleClass().add("secondary-button");
        deactivateBtn.setOnAction(e -> runUserLifecycleAction(false));

        HBox lifecycleRow = new HBox(10, targetUserIdField, lifecycleReasonField, activateBtn, deactivateBtn);
        HBox.setHgrow(lifecycleReasonField, Priority.ALWAYS);

        policyTimeoutField = new TextField();
        policyTimeoutField.setPromptText("Inactivity timeout (5-120 min)");
        Button updatePolicyBtn = new Button("Update Session Timeout");
        updatePolicyBtn.getStyleClass().add("action-button");
        updatePolicyBtn.setOnAction(e -> updatePolicyFromUi());
        HBox policyRow = new HBox(10, policyTimeoutField, updatePolicyBtn);

        governanceFeedbackLabel = new Label();
        governanceFeedbackLabel.setWrapText(true);

        box.getChildren().addAll(heading, searchRow, usersResultArea, lifecycleRow, policyRow, governanceFeedbackLabel);
        usersGovernanceView = new ScrollPane(box);
        usersGovernanceView.setFitToWidth(true);
    }

    private void refreshUsersDirectory() {
        if (httpClient == null) return;
        beginLoading("Loading user accounts...");
        httpClient.listUsers(userSearchField.getText())
                .handle((res, err) -> {
                    runOnFxThread(() -> {
                        if (err != null) {
                            governanceFeedbackLabel.setText(formatErrorMessage(unwrap(err)));
                        } else {
                            String formatted = res.users().stream()
                                    .map(u -> String.format("#%d | %s | %s | %s | status=%s | roles=%s | depts=%s",
                                            u.userId(), u.institutionalPersonId(), u.username(),
                                            u.displayName(), u.accountStatus(), u.roles(), u.departmentIds()))
                                    .collect(Collectors.joining("\n"));
                            usersResultArea.setText(formatted.isEmpty() ? "No matching users found." : formatted);
                            governanceFeedbackLabel.setText("Loaded " + res.users().size() + " user(s).");
                        }
                        endLoading("User lookup complete.");
                    });
                    return null;
                });
    }

    private void runUserLifecycleAction(boolean activate) {
        if (httpClient == null) return;
        long userId;
        try {
            userId = Long.parseLong(targetUserIdField.getText().trim());
        } catch (NumberFormatException ex) {
            governanceFeedbackLabel.setText("Enter a valid numeric Target User ID.");
            return;
        }
        String reason = lifecycleReasonField.getText();
        beginLoading(activate ? "Activating user..." : "Deactivating user...");
        if (activate) {
            httpClient.activateUser(userId, reason).handle((res, err) -> {
                runOnFxThread(() -> {
                    governanceFeedbackLabel.setText(err != null
                            ? formatErrorMessage(unwrap(err))
                            : "Activated user #" + res.userId());
                    endLoading("Activation request finished.");
                });
                return null;
            });
        } else {
            httpClient.deactivateUser(userId, reason).handle((DeactivateUserResponse res, Throwable err) -> {
                runOnFxThread(() -> {
                    governanceFeedbackLabel.setText(err != null
                            ? formatErrorMessage(unwrap(err))
                            : "Deactivated user #" + res.user().userId()
                                    + " (escalated items: " + res.escalatedWorkflowItemCount() + ")");
                    endLoading("Deactivation request finished.");
                });
                return null;
            });
        }
    }

    private void updatePolicyFromUi() {
        if (httpClient == null) return;
        int minutes;
        try {
            minutes = Integer.parseInt(policyTimeoutField.getText().trim());
        } catch (NumberFormatException ex) {
            governanceFeedbackLabel.setText("Enter an integer between 5 and 120.");
            return;
        }
        beginLoading("Updating session policy...");
        httpClient.updateAuthPolicy(new AuthPolicyUpdateRequest(minutes)).handle((res, err) -> {
            runOnFxThread(() -> {
                governanceFeedbackLabel.setText(err != null
                        ? formatErrorMessage(unwrap(err))
                        : "Updated session inactivity timeout to " + res.sessionInactivityTimeoutMinutes() + " minutes.");
                endLoading("Policy update finished.");
            });
            return null;
        });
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
            dbCheckValue.setText(db != null ? db.status().name() + " - " + db.message() : "Not reported");
            migrationCheckValue.setText(mig != null ? mig.status().name() + " - " + mig.message() : "Not reported");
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
        connectivityBadge.setGraphic(null);
        connectivityBadge.getStyleClass().removeAll("badge-checking", "badge-connected", "badge-degraded", "badge-disconnected");
        switch (state) {
            case "CONNECTED" -> connectivityBadge.getStyleClass().add("badge-connected");
            case "DEGRADED" -> connectivityBadge.getStyleClass().add("badge-degraded");
            case "DISCONNECTED" -> connectivityBadge.getStyleClass().add("badge-disconnected");
            default -> connectivityBadge.getStyleClass().add("badge-checking");
        }
    }

    private void updateUnreadNotificationBadge(long count) {
        long safe = Math.max(0, count);
        if (this.unreadNotificationCount != safe) {
            this.unreadNotificationCount = safe;
            if (navigationListView != null) {
                navigationListView.refresh();
            }
        }
    }

    private void refreshUnreadNotificationCountAsync() {
        if (httpClient == null || currentSession == null) {
            return;
        }
        httpClient.listNotifications(true).handle((resp, err) -> {
            if (err == null && resp != null) {
                DesktopErrorSupport.runOnFxThread(() -> updateUnreadNotificationBadge(resp.unreadCount()));
            }
            return null;
        });
    }

    private void startNotificationPolling() {
        stopNotificationPolling();
        notificationPollTimeline = new javafx.animation.Timeline(
                new javafx.animation.KeyFrame(javafx.util.Duration.seconds(60), e -> refreshUnreadNotificationCountAsync())
        );
        notificationPollTimeline.setCycleCount(javafx.animation.Animation.INDEFINITE);
        notificationPollTimeline.play();
    }

    private void stopNotificationPolling() {
        if (notificationPollTimeline != null) {
            notificationPollTimeline.stop();
            notificationPollTimeline = null;
        }
    }

    private void openEntityFromNotification(String entityType, Long entityId) {
        if (entityType == null) {
            return;
        }
        switch (entityType.toUpperCase()) {
            case "CORRECTION_NOTE", "ACQUISITION" -> selectNavigationItem(NAV_ACQUISITIONS_ID);
            case "PROVISION_REQUEST" -> selectNavigationItem(NAV_PROVISION_REQUESTS_ID);
            case "PROVISION_RESERVATION" -> selectNavigationItem(NAV_PROVISION_RESERVATIONS_ID);
            case "ASSET_TRANSFER" -> selectNavigationItem(NAV_TRANSFERS_ID);
            case "INCIDENT_REPORT", "MAINTENANCE_TASK", "DISPOSAL_RECORD" -> selectNavigationItem(NAV_OPERATIONS_ID);
            default -> { }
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

    private static Throwable unwrap(Throwable err) {
        return err.getCause() != null ? err.getCause() : err;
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
