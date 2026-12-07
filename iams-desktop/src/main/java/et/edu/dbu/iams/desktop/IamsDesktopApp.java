package et.edu.dbu.iams.desktop;

import et.edu.dbu.iams.desktop.config.DesktopConfig;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import et.edu.dbu.iams.desktop.ui.MainShellController;
import javafx.application.Application;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Rectangle2D;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Screen;
import javafx.stage.Stage;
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

    private MainShellController shellController;

    @Override
    public void start(Stage primaryStage) throws IOException {
        DesktopConfig config = DesktopConfig.load();
        IamsHttpClient httpClient = new IamsHttpClient(config);

        LoadedShell loaded = loadShell(config, httpClient);
        this.shellController = loaded.controller();

        Rectangle2D visualBounds = Screen.getPrimary().getVisualBounds();
        double initWidth = Math.min(1040, visualBounds.getWidth() * 0.90);
        double initHeight = Math.min(640, visualBounds.getHeight() * 0.88);
        double minWidth = Math.min(820, visualBounds.getWidth() * 0.85);
        double minHeight = Math.min(540, visualBounds.getHeight() * 0.80);

        Scene scene = new Scene(loaded.root(), initWidth, initHeight);
        URL cssUrl = getClass().getResource(STYLESHEET);
        if (cssUrl != null) {
            scene.getStylesheets().add(cssUrl.toExternalForm());
        }

        primaryStage.setTitle("IAMS — Institutional Asset Management System");
        primaryStage.setMinWidth(minWidth);
        primaryStage.setMinHeight(minHeight);
        primaryStage.setScene(scene);
        primaryStage.centerOnScreen();
        primaryStage.show();

        log.info("IAMS Desktop shell started (backend={}).", config.backendBaseUri());
        shellController.refreshBackendHealth();
        shellController.initializeSessionAsync();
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
