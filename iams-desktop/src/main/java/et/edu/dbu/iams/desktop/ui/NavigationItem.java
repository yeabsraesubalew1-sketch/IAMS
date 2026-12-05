package et.edu.dbu.iams.desktop.ui;

import javafx.scene.Node;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Extensible navigation entry registered in the main desktop shell sidebar.
 */
public record NavigationItem(
        String id,
        String title,
        String subtitle,
        Supplier<Node> viewSupplier
) {
    public NavigationItem {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(title, "title must not be null");
        Objects.requireNonNull(viewSupplier, "viewSupplier must not be null");
    }

    @Override
    public String toString() {
        return title;
    }
}
