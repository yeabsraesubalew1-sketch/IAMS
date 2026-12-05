package et.edu.dbu.iams.desktop;

import javafx.application.Application;

/**
 * Non-Application launcher entry point for Maven JavaFX plugin and classpath runs.
 */
public final class IamsDesktopLauncher {

    private IamsDesktopLauncher() {
    }

    public static void main(String[] args) {
        Application.launch(IamsDesktopApp.class, args);
    }
}
