package et.edu.dbu.iams.desktop;

import et.edu.dbu.iams.desktop.config.DesktopConfig;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import et.edu.dbu.iams.desktop.ui.MainShellController;
import javafx.application.Application;
import javafx.collections.ObservableList;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URL;

/**
 * Main JavaFX Application entry point for IAMS desktop client.
 */
public class IamsDesktopApp extends Application {

    private static final Logger log = LoggerFactory.getLogger(IamsDesktopApp.class);
    private static final String SHELL_FXML = "/et/edu/dbu/iams/desktop/ui/main-shell.fxml";
    private static final String STYLESHEET = "/et/edu/dbu/iams/desktop/ui/styles.css";
    private static final double RESIZE_BORDER = 6.0;

    private MainShellController shellController;
    private boolean maximized;
    private double restoreX;
    private double restoreY;
    private double restoreW;
    private double restoreH;

    @Override
    public void start(Stage primaryStage) throws IOException {
        DesktopConfig config = DesktopConfig.load();
        IamsHttpClient httpClient = new IamsHttpClient(config);

        LoadedShell loaded = loadShell(config, httpClient);
        this.shellController = loaded.controller();

        Rectangle2D visualBounds = Screen.getPrimary().getVisualBounds();
        double initWidth = Math.min(1120, visualBounds.getWidth() * 0.90);
        double initHeight = Math.min(700, visualBounds.getHeight() * 0.88);
        double minWidth = Math.min(820, visualBounds.getWidth() * 0.85);
        double minHeight = Math.min(540, visualBounds.getHeight() * 0.80);

        Scene scene = new Scene(loaded.root(), initWidth, initHeight);
        URL cssUrl = getClass().getResource(STYLESHEET);
        if (cssUrl != null) {
            scene.getStylesheets().add(cssUrl.toExternalForm());
        }

        primaryStage.initStyle(StageStyle.UNDECORATED);
        primaryStage.setTitle("IAMS - Institutional Asset Management System");
        et.edu.dbu.iams.desktop.ui.AppIconFactory.applyIcons(primaryStage);
        primaryStage.setMinWidth(minWidth);
        primaryStage.setMinHeight(minHeight);
        primaryStage.setScene(scene);
        primaryStage.centerOnScreen();

        Runnable toggleMaximize = () -> toggleStageMaximize(primaryStage);
        shellController.bindWindowControls(primaryStage, toggleMaximize);
        installHeaderDrag(primaryStage, shellController.getHeaderBar(), toggleMaximize);
        installEdgeResize(primaryStage, scene);

        primaryStage.show();

        log.info("IAMS Desktop shell started (backend={}).", config.backendBaseUri());
        shellController.refreshBackendHealth();
        shellController.initializeSessionAsync();
    }

    private void toggleStageMaximize(Stage stage) {
        if (!maximized) {
            restoreX = stage.getX();
            restoreY = stage.getY();
            restoreW = stage.getWidth();
            restoreH = stage.getHeight();
            ObservableList<Screen> screens = Screen.getScreensForRectangle(
                    stage.getX(), stage.getY(), Math.max(1, stage.getWidth()), Math.max(1, stage.getHeight()));
            Rectangle2D bounds = (screens.isEmpty() ? Screen.getPrimary() : screens.get(0)).getVisualBounds();
            stage.setX(bounds.getMinX());
            stage.setY(bounds.getMinY());
            stage.setWidth(bounds.getWidth());
            stage.setHeight(bounds.getHeight());
            maximized = true;
        } else {
            stage.setX(restoreX);
            stage.setY(restoreY);
            stage.setWidth(restoreW);
            stage.setHeight(restoreH);
            maximized = false;
        }
        shellController.setWindowMaximizedVisual(maximized);
    }

    private void installHeaderDrag(Stage stage, HBox headerBar, Runnable toggleMaximize) {
        if (headerBar == null) {
            return;
        }
        final double[] offset = new double[2];
        final boolean[] dragging = new boolean[1];

        headerBar.setOnMousePressed(e -> {
            if (e.getButton() != MouseButton.PRIMARY || isInsideInteractiveControl(e.getTarget())) {
                dragging[0] = false;
                return;
            }
            if (e.getClickCount() == 2) {
                toggleMaximize.run();
                dragging[0] = false;
                return;
            }
            dragging[0] = true;
            offset[0] = e.getSceneX();
            offset[1] = e.getSceneY();
        });

        headerBar.setOnMouseDragged(e -> {
            if (!dragging[0]) {
                return;
            }
            if (maximized) {
                double ratioX = e.getSceneX() / Math.max(1, stage.getWidth());
                toggleMaximize.run();
                offset[0] = stage.getWidth() * ratioX;
                offset[1] = Math.min(20, e.getSceneY());
            }
            stage.setX(e.getScreenX() - offset[0]);
            stage.setY(e.getScreenY() - offset[1]);
        });

        headerBar.setOnMouseReleased(e -> dragging[0] = false);
    }

    private void installEdgeResize(Stage stage, Scene scene) {
        final double[] start = new double[6]; // screenX, screenY, x, y, w, h
        final Cursor[] activeCursor = {Cursor.DEFAULT};

        scene.setOnMouseMoved(e -> {
            if (maximized) {
                scene.setCursor(Cursor.DEFAULT);
                return;
            }
            scene.setCursor(cursorFor(e.getSceneX(), e.getSceneY(), scene.getWidth(), scene.getHeight()));
        });

        scene.setOnMousePressed(e -> {
            if (maximized || e.getButton() != MouseButton.PRIMARY) {
                activeCursor[0] = Cursor.DEFAULT;
                return;
            }
            Cursor c = cursorFor(e.getSceneX(), e.getSceneY(), scene.getWidth(), scene.getHeight());
            activeCursor[0] = c;
            if (c != Cursor.DEFAULT) {
                start[0] = e.getScreenX();
                start[1] = e.getScreenY();
                start[2] = stage.getX();
                start[3] = stage.getY();
                start[4] = stage.getWidth();
                start[5] = stage.getHeight();
            }
        });

        scene.setOnMouseDragged(e -> {
            Cursor c = activeCursor[0];
            if (c == Cursor.DEFAULT || maximized) {
                return;
            }
            double dx = e.getScreenX() - start[0];
            double dy = e.getScreenY() - start[1];
            double minW = stage.getMinWidth();
            double minH = stage.getMinHeight();

            if (c == Cursor.E_RESIZE || c == Cursor.NE_RESIZE || c == Cursor.SE_RESIZE) {
                stage.setWidth(Math.max(minW, start[4] + dx));
            }
            if (c == Cursor.S_RESIZE || c == Cursor.SE_RESIZE || c == Cursor.SW_RESIZE) {
                stage.setHeight(Math.max(minH, start[5] + dy));
            }
            if (c == Cursor.W_RESIZE || c == Cursor.NW_RESIZE || c == Cursor.SW_RESIZE) {
                double newW = Math.max(minW, start[4] - dx);
                stage.setX(start[2] + (start[4] - newW));
                stage.setWidth(newW);
            }
            if (c == Cursor.N_RESIZE || c == Cursor.NE_RESIZE || c == Cursor.NW_RESIZE) {
                double newH = Math.max(minH, start[5] - dy);
                stage.setY(start[3] + (start[5] - newH));
                stage.setHeight(newH);
            }
        });

        scene.setOnMouseReleased(e -> activeCursor[0] = Cursor.DEFAULT);
    }

    private static Cursor cursorFor(double x, double y, double w, double h) {
        boolean left = x <= RESIZE_BORDER;
        boolean right = x >= w - RESIZE_BORDER;
        boolean top = y <= RESIZE_BORDER;
        boolean bottom = y >= h - RESIZE_BORDER;
        if (left && top) return Cursor.NW_RESIZE;
        if (right && top) return Cursor.NE_RESIZE;
        if (left && bottom) return Cursor.SW_RESIZE;
        if (right && bottom) return Cursor.SE_RESIZE;
        if (left) return Cursor.W_RESIZE;
        if (right) return Cursor.E_RESIZE;
        if (top) return Cursor.N_RESIZE;
        if (bottom) return Cursor.S_RESIZE;
        return Cursor.DEFAULT;
    }

    private static boolean isInsideInteractiveControl(Object target) {
        Node node = target instanceof Node n ? n : null;
        while (node != null) {
            if (node instanceof ButtonBase) {
                return true;
            }
            node = node.getParent();
        }
        return false;
    }

    public static LoadedShell loadShell(DesktopConfig config, IamsHttpClient httpClient) throws IOException {
        URL fxmlUrl = IamsDesktopApp.class.getResource(SHELL_FXML);
        if (fxmlUrl == null) {
            throw new IllegalStateException("Missing FXML resource: " + SHELL_FXML);
        }
        FXMLLoader loader = new FXMLLoader(fxmlUrl);
        loader.setControllerFactory(type -> {
            if (type == MainShellController.class) {
                MainShellController controller = new MainShellController();
                controller.initializeContext(config, httpClient);
                return controller;
            }
            try {
                return type.getDeclaredConstructor().newInstance();
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to instantiate controller " + type.getName(), ex);
            }
        });
        Parent root = loader.load();
        MainShellController controller = loader.getController();
        return new LoadedShell(root, controller);
    }

    public MainShellController getShellController() {
        return shellController;
    }

    public record LoadedShell(Parent root, MainShellController controller) {
    }
}
