package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.OperationsContracts;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import javafx.stage.FileChooser;
import javafx.util.Duration;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Role-scoped executive dashboard with crisp animated donut and bar visualizations
 * (immune to JavaFX PieChart/CategoryAxis layout bugs) and CSV report exports.
 */
public class DashboardReportsViewPane {

    private static final String[] CHART_COLORS = {
            "#2563eb", "#0d9488", "#7c3aed", "#d97706", "#e11d48", "#0284c7"
    };

    private record ChartSlice(String label, long value, Color color) {}

    private final Consumer<String> loadingStart;
    private final Consumer<String> loadingEnd;
    private final ScrollPane rootScroll;
    private final Label feedbackLabel = new Label();
    private final GridPane kpiGrid = new GridPane();

    // Category Donut Chart card
    private final Canvas donutCanvas = new Canvas(192, 192);
    private final VBox categoryLegendBox = new VBox(8);
    private List<ChartSlice> categorySlices = List.of();
    private final DoubleProperty donutProgress = new SimpleDoubleProperty(1.0);
    private Timeline donutAnim;

    // Department Bar Chart card
    private final HBox deptBarsContainer = new HBox(16);
    private final Label deptEmptyLabel = new Label("No department data yet.");
    private Timeline barsAnim;

    private IamsHttpClient httpClient;

    public DashboardReportsViewPane(Consumer<String> loadingStart, Consumer<String> loadingEnd) {
        this.loadingStart = loadingStart;
        this.loadingEnd = loadingEnd;
        VBox root = new VBox(16);
        root.setPadding(new Insets(20));
        root.getStyleClass().add("content-card");

        Label heading = new Label("Dashboard & Reports");
        heading.getStyleClass().add("section-heading");
        Label note = new Label("Live asset totals scoped to your role, plus downloadable CSV reports.");
        note.getStyleClass().add("muted-text");
        feedbackLabel.setWrapText(true);
        feedbackLabel.visibleProperty().bind(feedbackLabel.textProperty().isNotEmpty());
        feedbackLabel.managedProperty().bind(feedbackLabel.textProperty().isNotEmpty());

        kpiGrid.setHgap(12);
        kpiGrid.setVgap(12);

        Button refreshBtn = new Button("Refresh Dashboard");
        refreshBtn.getStyleClass().add("action-button");
        refreshBtn.setOnAction(e -> refreshAllAsync());

        // --- Donut Chart Card ---
        VBox donutCard = new VBox(14);
        donutCard.getStyleClass().add("form-panel");
        donutCard.setPadding(new Insets(16, 20, 16, 20));
        Label donutTitle = new Label("Assets by Category");
        donutTitle.getStyleClass().add("form-heading");
        donutProgress.addListener((obs, o, n) -> drawDonut());
        drawDonut();

        categoryLegendBox.setAlignment(Pos.CENTER_LEFT);
        categoryLegendBox.setMinWidth(220);
        HBox.setHgrow(categoryLegendBox, Priority.ALWAYS);

        HBox donutBody = new HBox(22, new StackPane(donutCanvas), categoryLegendBox);
        donutBody.setAlignment(Pos.CENTER_LEFT);
        donutCard.getChildren().addAll(donutTitle, donutBody);
        HBox.setHgrow(donutCard, Priority.ALWAYS);
        donutCard.setMaxWidth(Double.MAX_VALUE);

        // --- Department Bar Chart Card ---
        VBox barCard = new VBox(14);
        barCard.getStyleClass().add("form-panel");
        barCard.setPadding(new Insets(16, 20, 16, 20));
        Label barTitle = new Label("Assets by Department / Pool");
        barTitle.getStyleClass().add("form-heading");

        deptBarsContainer.setAlignment(Pos.BOTTOM_CENTER);
        deptBarsContainer.setMinHeight(210);
        deptBarsContainer.setPrefHeight(210);
        deptBarsContainer.setPadding(new Insets(16, 8, 4, 8));
        deptEmptyLabel.getStyleClass().add("muted-text");

        StackPane barStage = new StackPane(deptBarsContainer, deptEmptyLabel);
        VBox.setVgrow(barStage, Priority.ALWAYS);
        barCard.getChildren().addAll(barTitle, barStage);
        HBox.setHgrow(barCard, Priority.ALWAYS);
        barCard.setMaxWidth(Double.MAX_VALUE);

        HBox chartsRow = new HBox(16, donutCard, barCard);
        chartsRow.setAlignment(Pos.TOP_LEFT);

        HBox exportBar = new HBox(8,
                exportButton("Export Inventory (CSV)", "inventory"),
                exportButton("Export Accountability (CSV)", "accountability"),
                exportButton("Export Operational (CSV)", "operational"),
                exportButton("Export Acquisitions (CSV)", "acquisitions"));

        Label exportLabel = new Label("CSV Report Exports");
        exportLabel.getStyleClass().add("form-heading");

        root.getChildren().addAll(heading, note, feedbackLabel, refreshBtn, kpiGrid,
                chartsRow, new VBox(8, exportLabel, exportBar));
        rootScroll = new ScrollPane(root);
        rootScroll.setFitToWidth(true);
    }

    public Node getView() { return rootScroll; }
    public void setHttpClient(IamsHttpClient c) { this.httpClient = c; }
    public void clearFeedback() { DesktopErrorSupport.clearFeedback(feedbackLabel); }

    public void clearState() {
        stopAnimations();
        kpiGrid.getChildren().clear();
        categorySlices = List.of();
        categoryLegendBox.getChildren().clear();
        donutProgress.set(1.0);
        drawDonut();
        deptBarsContainer.getChildren().clear();
        deptEmptyLabel.setVisible(true);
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

        renderCategoryDonut(d);
        renderDepartmentBars(d);
    }

    private void renderCategoryDonut(OperationsContracts.DashboardSummaryResponse d) {
        List<ChartSlice> slices = new ArrayList<>();
        long total = 0;
        for (int i = 0; i < d.assetsByCategory().size(); i++) {
            var c = d.assetsByCategory().get(i);
            if (c.count() <= 0) continue;
            total += c.count();
            slices.add(new ChartSlice(
                    c.categoryName() != null ? c.categoryName() : "Uncategorized",
                    c.count(),
                    Color.web(CHART_COLORS[i % CHART_COLORS.length])));
        }
        this.categorySlices = slices;
        categoryLegendBox.getChildren().clear();

        if (slices.isEmpty()) {
            Label empty = new Label("No categorized assets yet.");
            empty.getStyleClass().add("muted-text");
            categoryLegendBox.getChildren().add(empty);
        } else {
            for (ChartSlice s : slices) {
                double pct = total > 0 ? (s.value() * 100.0 / total) : 0;
                Rectangle swatch = new Rectangle(10, 10, s.color());
                swatch.setArcWidth(3);
                swatch.setArcHeight(3);
                Label nameLbl = new Label(s.label());
                nameLbl.setStyle("-fx-font-size: 12.5px; -fx-text-fill: #1e293b; -fx-font-weight: bold;");
                nameLbl.setMinWidth(Region.USE_PREF_SIZE);
                Region sp = new Region();
                HBox.setHgrow(sp, Priority.ALWAYS);
                Label countLbl = new Label(s.value() + " (" + Math.round(pct) + "%)");
                countLbl.setStyle("-fx-font-size: 12px; -fx-text-fill: #64748b;");
                countLbl.setMinWidth(Region.USE_PREF_SIZE);
                HBox row = new HBox(9, swatch, nameLbl, sp, countLbl);
                row.setAlignment(Pos.CENTER_LEFT);
                categoryLegendBox.getChildren().add(row);
            }
        }

        if (donutAnim != null) donutAnim.stop();
        donutProgress.set(0.0);
        donutAnim = new Timeline(
                new KeyFrame(Duration.ZERO, new KeyValue(donutProgress, 0.0)),
                new KeyFrame(Duration.millis(520), new KeyValue(donutProgress, 1.0, Interpolator.EASE_OUT))
        );
        donutAnim.play();
    }

    private void drawDonut() {
        double w = donutCanvas.getWidth();
        double h = donutCanvas.getHeight();
        GraphicsContext gc = donutCanvas.getGraphicsContext2D();
        gc.clearRect(0, 0, w, h);

        double cx = w / 2.0;
        double cy = h / 2.0;
        double outer = Math.min(w, h) - 10;
        double outerR = outer / 2.0;
        double ox = cx - outerR;
        double oy = cy - outerR;
        double innerR = outerR - 30.0;
        Color cardBg = Color.web("#f8fafc");

        // Subtle empty track circle
        gc.setFill(Color.web("#e2e8f0"));
        gc.fillOval(ox, oy, outer, outer);

        long total = categorySlices.stream().mapToLong(ChartSlice::value).sum();
        if (total > 0) {
            double p = donutProgress.get();
            double startAngle = 90.0;
            double maxSweep = 360.0 * p;
            double consumed = 0.0;
            List<Double> dividerAngles = new ArrayList<>();

            // Draw filled pie wedges (zero square-cap overhang or protruding corners)
            for (ChartSlice s : categorySlices) {
                double fullSlice = (s.value() * 360.0) / total;
                double remaining = maxSweep - consumed;
                if (remaining <= 0) break;
                double drawAngle = Math.min(fullSlice, remaining);

                gc.setFill(s.color());
                gc.fillArc(ox, oy, outer, outer, startAngle, -drawAngle, ArcType.ROUND);

                dividerAngles.add(startAngle);
                startAngle -= fullSlice;
                consumed += fullSlice;
            }

            // Crisp radial separator lines matching the card background
            if (categorySlices.size() > 1) {
                gc.setStroke(cardBg);
                gc.setLineWidth(2.6);
                gc.setLineCap(javafx.scene.shape.StrokeLineCap.BUTT);
                for (double deg : dividerAngles) {
                    double rad = Math.toRadians(deg);
                    gc.strokeLine(cx, cy, cx + Math.cos(rad) * (outerR + 1.5), cy - Math.sin(rad) * (outerR + 1.5));
                }
            }
        }

        // Clean inner donut cutout matching .form-panel (#f8fafc)
        gc.setFill(cardBg);
        gc.fillOval(cx - innerR, cy - innerR, innerR * 2.0, innerR * 2.0);

        // Center total readout
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFill(Color.web("#0f172a"));
        gc.setFont(Font.font("Segoe UI", FontWeight.BOLD, 28));
        gc.fillText(String.valueOf(total), cx, cy + 5);
        gc.setFill(Color.web("#64748b"));
        gc.setFont(Font.font("Segoe UI", FontWeight.NORMAL, 11));
        gc.fillText(total == 1 ? "Asset" : "Total Assets", cx, cy + 22);
    }

    private void renderDepartmentBars(OperationsContracts.DashboardSummaryResponse d) {
        if (barsAnim != null) barsAnim.stop();
        deptBarsContainer.getChildren().clear();

        var items = d.assetsByDepartment();
        if (items == null || items.isEmpty()) {
            deptEmptyLabel.setVisible(true);
            return;
        }
        deptEmptyLabel.setVisible(false);

        long maxVal = Math.max(1, items.stream().mapToLong(OperationsContracts.DashboardSummaryResponse.DepartmentCountItem::count).max().orElse(1));
        double maxBarPx = 132.0;

        Timeline anim = new Timeline();
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            String rawName = item.departmentName() != null ? item.departmentName() : "Central Pool";
            String label = rawName.equalsIgnoreCase("Central Institutional Pool") ? "Central Pool" : rawName;
            Color barColor = Color.web(CHART_COLORS[i % CHART_COLORS.length]);

            Label valLbl = new Label(String.valueOf(item.count()));
            valLbl.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #334155;");

            double targetH = item.count() <= 0 ? 4.0 : Math.max(10.0, (item.count() / (double) maxVal) * maxBarPx);
            Rectangle bar = new Rectangle(42, 0, barColor);
            bar.setArcWidth(8);
            bar.setArcHeight(8);
            Tooltip.install(bar, new Tooltip(rawName + ": " + item.count() + " asset(s)"));
            bar.setOnMouseEntered(e -> bar.setOpacity(0.82));
            bar.setOnMouseExited(e -> bar.setOpacity(1.0));

            Region baseLine = new Region();
            baseLine.setMinHeight(1);
            baseLine.setMaxHeight(1);
            baseLine.setPrefWidth(64);
            baseLine.setStyle("-fx-background-color: #cbd5e1;");

            Label nameLbl = new Label(label);
            nameLbl.setWrapText(true);
            nameLbl.setTextAlignment(TextAlignment.CENTER);
            nameLbl.setAlignment(Pos.TOP_CENTER);
            nameLbl.setPrefWidth(92);
            nameLbl.setMinHeight(34);
            nameLbl.setStyle("-fx-font-size: 11px; -fx-text-fill: #475569;");

            VBox col = new VBox(5, valLbl, bar, baseLine, nameLbl);
            col.setAlignment(Pos.BOTTOM_CENTER);
            HBox.setHgrow(col, Priority.ALWAYS);
            deptBarsContainer.getChildren().add(col);

            anim.getKeyFrames().addAll(
                    new KeyFrame(Duration.ZERO, new KeyValue(bar.heightProperty(), 0.0)),
                    new KeyFrame(Duration.millis(480 + i * 55L),
                            new KeyValue(bar.heightProperty(), targetH, Interpolator.EASE_OUT))
            );
        }
        this.barsAnim = anim;
        anim.play();
    }

    private void stopAnimations() {
        if (donutAnim != null) donutAnim.stop();
        if (barsAnim != null) barsAnim.stop();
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
        b.getStyleClass().add("secondary-button");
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
