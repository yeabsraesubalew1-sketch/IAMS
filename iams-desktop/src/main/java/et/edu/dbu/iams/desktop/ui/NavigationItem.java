package et.edu.dbu.iams.desktop.ui;

import javafx.scene.Node;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Navigation entry registered in the main desktop shell sidebar.
 * Supports non-selectable section headers and indented child items.
 */
public record NavigationItem(
        String id,
        String title,
        String subtitle,
        Supplier<Node> viewSupplier,
        boolean sectionHeader,
        boolean indented
) {
    public NavigationItem {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(title, "title must not be null");
        if (!sectionHeader) {
            Objects.requireNonNull(viewSupplier, "viewSupplier must not be null");
        }
    }

    public NavigationItem(String id, String title, String subtitle, Supplier<Node> viewSupplier) {
        this(id, title, subtitle, viewSupplier, false, false);
    }

    public static NavigationItem header(String id, String title) {
        return new NavigationItem(id, title, null, null, true, false);
    }

    @Override
    public String toString() {
        return title;
    }
}
