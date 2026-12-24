package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.OperationsContracts;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.PieChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.Consumer;

/**
 * Role-scoped executive dashboard with built-in JavaFX charts and RFC 4180 CSV exports (FR-RPT-01..03).
 */
public class DashboardReportsViewPane {

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final ScrollPane rootScroll;
    private final Label feedbackLabel = new Label();
    private final GridPane kpiGrid = new GridPane();
    private final PieChart categoryPie = new PieChart();
    private final CategoryAxis deptXAxis = new CategoryAxis();
    private final BarChart<String, Number> deptBar;
    private IamsHttpClient httpClient;

    public DashboardReportsViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        VBox root = new VBox(14);
        root.setPadding(new Insets(18));
        root.getStyleClass().add("content-card");

        Label heading = new Label("Dashboard & Reports");
        heading.getStyleClass().add("section-heading");
        Label note = new Label("Live asset totals scoped to your role, plus downloadable CSV reports.");
        note.getStyleClass().add("muted-text");
        feedbackLabel.setWrapText(true);
        feedbackLabel.visibleProperty().bind(feedbackLabel.textProperty().isNotEmpty());
        feedbackLabel.managedProperty().bind(feedbackLabel.textProperty().isNotEmpty());

        kpiGrid.setHgap(10);
        kpiGrid.setVgap(10);

        categoryPie.setTitle("Assets by Category");
        categoryPie.setAnimated(false);
        categoryPie.setPrefHeight(260);
        deptXAxis.setAnimated(false);
        NumberAxis y = new NumberAxis();
        y.setAnimated(false);
        deptBar = new BarChart<>(deptXAxis, y);
        deptBar.setTitle("Assets by Department / Pool");
        deptBar.setAnimated(false);
        deptBar.setLegendVisible(false);
        deptBar.setCategoryGap(22);
        deptBar.setBarGap(4);
        deptBar.setPrefHeight(280);
        deptBar.setMinWidth(420);

        Button refreshBtn = new Button("Refresh Dashboard");
        refreshBtn.getStyleClass().add("action-button");
        refreshBtn.setOnAction(e -> refreshAllAsync());

        HBox exportBar = new HBox(8,
                exportButton("Export Inventory (CSV)", "inventory"),
                exportButton("Export Accountability (CSV)", "accountability"),
                exportButton("Export Operational (CSV)", "operational"),
                exportButton("Export Acquisitions (CSV)", "acquisitions"));

        root.getChildren().addAll(heading, note, feedbackLabel, refreshBtn, kpiGrid,
                new HBox(14, categoryPie, deptBar), new Label("CSV Report Exports:"), exportBar);
        rootScroll = new ScrollPane(root);
        rootScroll.setFitToWidth(true);
    }

    public Node getView() { return rootScroll; }
    public void setHttpClient(IamsHttpClient c) { this.httpClient = c; }
    public void clearFeedback() { DesktopErrorSupport.clearFeedback(feedbackLabel); }

    public void clearState() {
        kpiGrid.getChildren().clear();
        categoryPie.setData(FXCollections.observableArrayList());
        deptBar.getData().clear();
        deptXAxis.setCategories(FXCollections.observableArrayList());
        DesktopErrorSupport.clearFeedback(feedbackLabel);
    }

    public void refreshAllAsync() {
        if (httpClient == null) return;
        DesktopErrorSupport.clearFeedback(feedbackLabel);
        loadingStart.accept("Loading dashboard metrics...");
        httpClient.getDashboardSummary().handle((d, err) -> {
            DesktopErrorSupport.runOnFxThread(() -> {
                if (err != null) {
                    DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                } else {
                    DesktopErrorSupport.clearFeedback(feedbackLabel);
                    renderDashboard(d);
                }
                loadingEnd.accept("Dashboard ready.");
            });
            return null;
        });
    }

    private void renderDashboard(OperationsContracts.DashboardSummaryResponse d) {
        kpiGrid.getChildren().clear();
        addKpi(0, 0, "Total Assets", d.totalIndividualAssets());
        addKpi(1, 0, "In Service", d.inServiceAssets());
        addKpi(2, 0, "Central Pool Avail.", d.centralPoolAvailableAssets());
        addKpi(3, 0, "Allocated", d.allocatedAssets());
        addKpi(0, 1, "Under Maintenance", d.underMaintenanceAssets());
        addKpi(1, 1, "Reviewer Holds", d.reviewerHoldAssets());
        addKpi(2, 1, "Retired", d.retiredAssets());
        addKpi(3, 1, "Stock On Hand / Res", d.totalStockOnHand() + " / " + d.totalStockReserved());
        addKpi(0, 2, "Open Provision Reqs", d.openProvisionRequests());
        addKpi(1, 2, "Active Reservations", d.activeReservations());
        addKpi(2, 2, "Open Incidents / Maint", d.openIncidents() + " / " + d.openMaintenanceTasks());
        addKpi(3, 2, "Pending Disposals", d.pendingDisposals());

        categoryPie.setData(FXCollections.observableArrayList(
                d.assetsByCategory().stream()
                        .map(c -> new PieChart.Data(c.categoryName() + " (" + c.count() + ")", c.count()))
                        .toList()));
        java.util.List<String> labels = new java.util.ArrayList<>();
        XYChart.Series<String, Number> series = new XYChart.Series<>();
        for (var item : d.assetsByDepartment()) {
            String rawName = item.departmentName() != null ? item.departmentName() : "Central Pool";
            String label = rawName.equalsIgnoreCase("Central Institutional Pool") ? "Central Pool" : rawName;
            labels.add(label);
            series.getData().add(new XYChart.Data<>(label, item.count()));
        }
        deptXAxis.setTickLabelRotation(labels.size() >= 4 ? -20 : 0);
        deptXAxis.setCategories(FXCollections.observableArrayList(labels));
        deptBar.getData().setAll(FXCollections.singletonObservableList(series));
        javafx.application.Platform.runLater(() -> {
            deptXAxis.requestAxisLayout();
            deptBar.requestLayout();
        });
    }

    private void addKpi(int col, int row, String label, Object value) {
        VBox card = new VBox(4);
        String accent = switch (row) {
            case 0 -> "kpi-accent-blue";
            case 1 -> "kpi-accent-teal";
            default -> (col >= 2 ? "kpi-accent-amber" : "kpi-accent-rose");
        };
        card.getStyleClass().addAll("kpi-card", accent);
        card.setMinWidth(180);
        Label k = new Label(label.toUpperCase());
        k.getStyleClass().add("kpi-card-title");
        Label v = new Label(String.valueOf(value));
        v.getStyleClass().add("kpi-card-value");
        card.getChildren().addAll(k, v);
        kpiGrid.add(card, col, row);
    }

    private Button exportButton(String text, String family) {
        Button b = new Button(text);
        b.setOnAction(e -> {
            if (httpClient == null) return;
            loadingStart.accept("Exporting " + family + " CSV...");
            httpClient.downloadCsvAsync("/api/v1/reports/" + family + "/export").handle((csv, err) -> {
                DesktopErrorSupport.runOnFxThread(() -> {
                    if (err != null) {
                        DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, err);
                    } else {
                        try {
                            FileChooser fc = new FileChooser();
                            fc.setInitialFileName("iams-" + family + "-report.csv");
                            File file = fc.showSaveDialog(rootScroll.getScene() != null ? rootScroll.getScene().getWindow() : null);
                            if (file != null) {
                                Files.writeString(file.toPath(), csv, StandardCharsets.UTF_8);
                                DesktopErrorSupport.applySuccessFeedback(feedbackLabel, null, "Exported " + file.getName());
                            }
                        } catch (Exception ex) {
                            DesktopErrorSupport.applyErrorFeedback(feedbackLabel, null, ex);
                        }
                    }
                    loadingEnd.accept("Done.");
                });
                return null;
            });
        });
        return b;
    }
}
