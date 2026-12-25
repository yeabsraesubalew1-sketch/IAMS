package et.edu.dbu.iams.desktop.ui;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.StringConverter;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Shared UI building blocks for plain-language labels, status pills, searchable entity pickers,
 * workflow steppers, and styled task dialogs.
 */
public final class UiSupport {

    private UiSupport() {
    }

    public enum Tone {
        SUCCESS("pill-success"),
        INFO("pill-info"),
        WARNING("pill-warning"),
        DANGER("pill-danger"),
        PURPLE("pill-purple"),
        NEUTRAL("pill-neutral");

        private final String styleClass;

        Tone(String styleClass) {
            this.styleClass = styleClass;
        }

        public String styleClass() {
            return styleClass;
        }
    }

    public record StatusBadge(String text, Tone tone, String tooltip) {
        public StatusBadge(String text, Tone tone) {
            this(text, tone, null);
        }
    }

    public record EntityOption<T>(long id, String label, T value) {
        @Override
        public String toString() {
            return label;
        }
    }

    public static <T> ComboBox<EntityOption<T>> createEntityPicker(String prompt, double prefWidth) {
        ComboBox<EntityOption<T>> combo = new ComboBox<>();
        combo.setPromptText(prompt);
        if (prefWidth > 0) {
            combo.setPrefWidth(prefWidth);
        }
        combo.setMaxWidth(Double.MAX_VALUE);
        combo.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(EntityOption<T> item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.label());
            }
        });
        combo.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(EntityOption<T> item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? prompt : item.label());
            }
        });
        combo.setConverter(new StringConverter<>() {
            @Override
            public String toString(EntityOption<T> opt) {
                return opt == null ? "" : opt.label();
            }

            @Override
            public EntityOption<T> fromString(String s) {
                return combo.getItems().stream()
                        .filter(o -> o.label().equalsIgnoreCase(s))
                        .findFirst()
                        .orElse(null);
            }
        });
        return combo;
    }

    public static <T> void populatePicker(
            ComboBox<EntityOption<T>> combo,
            Collection<T> source,
            Function<T, Long> idFn,
            Function<T, String> labelFn,
            boolean preserveSelection
    ) {
        Long prevId = preserveSelection && combo.getValue() != null ? combo.getValue().id() : null;
        List<EntityOption<T>> options = source.stream()
                .map(item -> new EntityOption<>(idFn.apply(item), labelFn.apply(item), item))
                .toList();
        combo.setItems(FXCollections.observableArrayList(options));
        if (prevId != null) {
            selectPickerById(combo, prevId);
        }
    }

    public static <T> void populatePickerWithNone(
            ComboBox<EntityOption<T>> combo,
            String noneLabel,
            Collection<T> source,
            Function<T, Long> idFn,
            Function<T, String> labelFn,
            boolean preserveSelection
    ) {
        Long prevId = preserveSelection && combo.getValue() != null ? combo.getValue().id() : null;
        List<EntityOption<T>> options = new java.util.ArrayList<>();
        options.add(new EntityOption<>(0L, noneLabel, null));
        for (T item : source) {
            options.add(new EntityOption<>(idFn.apply(item), labelFn.apply(item), item));
        }
        combo.setItems(FXCollections.observableArrayList(options));
        if (prevId != null) {
            selectPickerById(combo, prevId);
        } else {
            combo.getSelectionModel().selectFirst();
        }
    }

    public static <T> void selectPickerById(ComboBox<EntityOption<T>> combo, Long id) {
        if (id == null) {
            combo.getSelectionModel().clearSelection();
            return;
        }
        for (EntityOption<T> opt : combo.getItems()) {
            if (opt.id() == id) {
                combo.getSelectionModel().select(opt);
                return;
            }
        }
    }

    public static <T> Long selectedIdOrNull(ComboBox<EntityOption<T>> combo) {
        EntityOption<T> opt = combo.getValue();
        if (opt == null || opt.value() == null) {
            return null;
        }
        return opt.id();
    }

    public static Label createStatusPill(String text, Tone tone) {
        Label pill = new Label(text);
        pill.getStyleClass().addAll("status-pill", tone.styleClass());
        pill.setMinWidth(Region.USE_PREF_SIZE);
        return pill;
    }

    public static Label createStatusPill(StatusBadge badge) {
        Label pill = createStatusPill(badge.text(), badge.tone());
        if (badge.tooltip() != null && !badge.tooltip().isBlank()) {
            Tooltip tip = new Tooltip(badge.tooltip());
            tip.setWrapText(true);
            tip.setMaxWidth(320);
            tip.setShowDelay(javafx.util.Duration.millis(250));
            pill.setTooltip(tip);
        }
        return pill;
    }

    public static <S> void installBadgeColumn(
            TableColumn<S, StatusBadge> column,
            Function<S, StatusBadge> mapper
    ) {
        column.setCellValueFactory(c -> new javafx.beans.property.SimpleObjectProperty<>(mapper.apply(c.getValue())));
        column.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(StatusBadge item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                    setTooltip(null);
                } else {
                    setText(null);
                    setGraphic(createStatusPill(item));
                    setAlignment(Pos.CENTER_LEFT);
                }
            }
        });
    }

    public static HBox createStepperBar(List<String> steps, int activeIndex, boolean failed) {
        HBox bar = new HBox(6);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("stepper-bar");
        for (int i = 0; i < steps.size(); i++) {
            String marker;
            String stateClass;
            if (failed && i == activeIndex) {
                marker = "x";
                stateClass = "stepper-failed";
            } else if (i < activeIndex) {
                marker = "✓";
                stateClass = "stepper-done";
            } else if (i == activeIndex) {
                marker = String.valueOf(i + 1);
                stateClass = "stepper-active";
            } else {
                marker = String.valueOf(i + 1);
                stateClass = "stepper-todo";
            }
            Label badge = new Label(marker);
            badge.getStyleClass().addAll("stepper-dot", stateClass);
            badge.setMinWidth(Region.USE_PREF_SIZE);

            Label text = new Label(steps.get(i));
            text.getStyleClass().addAll("stepper-label", stateClass);
            text.setMinWidth(Region.USE_PREF_SIZE);

            HBox step = new HBox(5, badge, text);
            step.setAlignment(Pos.CENTER_LEFT);
            bar.getChildren().add(step);

            if (i < steps.size() - 1) {
                Label sep = new Label(">");
                sep.getStyleClass().add("stepper-sep");
                bar.getChildren().add(sep);
            }
        }
        return bar;
    }

    public static GridPane createFormGrid() {
        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(10);
        grid.setPadding(new Insets(4, 0, 4, 0));
        return grid;
    }

    public static void addFormRow(GridPane grid, int row, String labelText, Node control, String hint) {
        Label lbl = new Label(labelText);
        lbl.getStyleClass().add("field-label");
        lbl.setMinWidth(Region.USE_PREF_SIZE);
        GridPane.setHgrow(control, Priority.ALWAYS);
        grid.add(lbl, 0, row);
        if (hint != null && !hint.isBlank()) {
            VBox box = new VBox(3, control, createHintLabel(hint));
            GridPane.setHgrow(box, Priority.ALWAYS);
            grid.add(box, 1, row);
        } else {
            grid.add(control, 1, row);
        }
    }

    public static Label createHintLabel(String text) {
        Label hint = new Label(text);
        hint.getStyleClass().add("hint-label");
        hint.setWrapText(true);
        return hint;
    }

    public static Dialog<ButtonType> createTaskDialog(
            Node ownerNode,
            String title,
            String subtitle,
            Node content,
            String primaryButtonLabel,
            boolean danger
    ) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(title);
        dialog.initStyle(javafx.stage.StageStyle.UNDECORATED);
        dialog.setResizable(false);
        if (ownerNode != null && ownerNode.getScene() != null) {
            Window window = ownerNode.getScene().getWindow();
            if (window != null) {
                dialog.initOwner(window);
            }
        }

        DialogPane pane = dialog.getDialogPane();
        pane.getStylesheets().add(UiSupport.class.getResource("styles.css").toExternalForm());
        pane.getStyleClass().add("task-dialog");
        pane.setMinWidth(490);
        pane.setPadding(Insets.EMPTY);

        // Matching dark-slate custom title bar with IA logo, drag support, and close button
        Label brand = new Label("IA");
        brand.getStyleClass().add("task-dialog-brand");
        Label barTitle = new Label(title);
        barTitle.getStyleClass().add("task-dialog-title");
        Region barSpacer = new Region();
        HBox.setHgrow(barSpacer, Priority.ALWAYS);

        javafx.scene.shape.SVGPath closeIcon = new javafx.scene.shape.SVGPath();
        closeIcon.setContent("M1,1 L9,9 M9,1 L1,9");
        closeIcon.getStyleClass().add("window-control-icon");
        Button closeBtn = new Button();
        closeBtn.setGraphic(closeIcon);
        closeBtn.setFocusTraversable(false);
        closeBtn.getStyleClass().add("task-dialog-close");
        closeBtn.setOnAction(e -> {
            dialog.setResult(ButtonType.CANCEL);
            dialog.close();
        });

        HBox titleBar = new HBox(10, brand, barTitle, barSpacer, closeBtn);
        titleBar.setAlignment(Pos.CENTER_LEFT);
        titleBar.getStyleClass().add("task-dialog-titlebar");

        final double[] dragOffset = new double[2];
        titleBar.setOnMousePressed(e -> {
            Window w = pane.getScene() != null ? pane.getScene().getWindow() : null;
            if (w != null) {
                dragOffset[0] = e.getScreenX() - w.getX();
                dragOffset[1] = e.getScreenY() - w.getY();
            }
        });
        titleBar.setOnMouseDragged(e -> {
            Window w = pane.getScene() != null ? pane.getScene().getWindow() : null;
            if (w != null) {
                w.setX(e.getScreenX() - dragOffset[0]);
                w.setY(e.getScreenY() - dragOffset[1]);
            }
        });

        VBox bodyBox = new VBox(12);
        bodyBox.setPadding(new Insets(16, 18, 14, 18));
        if (subtitle != null && !subtitle.isBlank()) {
            Label subLbl = new Label(subtitle);
            subLbl.getStyleClass().add("dialog-subtitle");
            subLbl.setWrapText(true);
            VBox subWrap = new VBox(subLbl);
            subWrap.getStyleClass().add("modal-header");
            bodyBox.getChildren().add(subWrap);
        }
        bodyBox.getChildren().add(content);

        VBox wrapper = new VBox(0, titleBar, bodyBox);
        pane.setContent(wrapper);

        ButtonType primary = new ButtonType(primaryButtonLabel, ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);
        pane.getButtonTypes().addAll(primary, cancel);

        Button okBtn = (Button) pane.lookupButton(primary);
        okBtn.getStyleClass().add(danger ? "danger-button" : "action-button");
        okBtn.setMinWidth(Region.USE_PREF_SIZE);
        Button cancelBtn = (Button) pane.lookupButton(cancel);
        cancelBtn.getStyleClass().add("secondary-button");
        cancelBtn.setMinWidth(Region.USE_PREF_SIZE);

        dialog.setOnShowing(e -> {
            if (pane.getScene() != null && pane.getScene().getWindow() instanceof javafx.stage.Stage st) {
                AppIconFactory.applyIcons(st);
            }
        });

        return dialog;
    }

    public static String humanize(Enum<?> value) {
        return value == null ? "-" : humanize(value.name());
    }

    public static String humanize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "-";
        }
        String[] parts = raw.trim().toLowerCase(Locale.ROOT).split("[_\\s]+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }

    public static StatusBadge formatRelativeDueBadge(LocalDate dueDate) {
        if (dueDate == null) {
            return new StatusBadge("No deadline", Tone.NEUTRAL);
        }
        long days = ChronoUnit.DAYS.between(LocalDate.now(), dueDate);
        if (days < 0) {
            long overdue = -days;
            return new StatusBadge("Overdue " + overdue + "d", Tone.DANGER, "Due date was " + dueDate);
        }
        if (days == 0) {
            return new StatusBadge("Expires Today", Tone.WARNING, "Due on " + dueDate);
        }
        if (days <= 2) {
            return new StatusBadge("Due in " + days + "d", Tone.WARNING, "Due on " + dueDate);
        }
        return new StatusBadge("Due in " + days + "d", Tone.INFO, "Due on " + dueDate);
    }

    public static String formatMoney(BigDecimal amount, String currency) {
        if (amount == null) return "-";
        DecimalFormat df = new DecimalFormat("#,##0.00");
        String cur = currency != null && !currency.isBlank() ? currency + " " : "";
        return cur + df.format(amount);
    }

    public static Tone toneForStatusName(String status) {
        if (status == null) return Tone.NEUTRAL;
        String s = status.toUpperCase(Locale.ROOT);
        if (s.contains("APPROV") || s.contains("COMPLET") || s.contains("ACTIVE")
                || s.contains("FULFILL") || s.contains("ACCEPT") || s.contains("REPAIR")
                || s.contains("IN_SERVICE") || s.contains("RETURNED") || s.equals("AVAILABLE") || s.startsWith("AVAILABLE_")) {
            return Tone.SUCCESS;
        }
        if (s.contains("REJECT") || s.contains("EXDIR") || s.contains("EXPIR")
                || s.contains("CANCEL") || s.contains("OVER") || s.contains("DISPOS")
                || s.contains("RETIRED") || s.contains("BEYOND") || s.contains("HOLD")
                || s.contains("INACTIVE") || s.contains("DEACTIVAT") || s.contains("LOST")) {
            return Tone.DANGER;
        }
        if (s.contains("PEND") || s.contains("WAIT") || s.contains("CLARIF")
                || s.contains("MAINT") || s.contains("PARTIAL") || s.contains("DAMAG")
                || s.contains("SUSPEND")) {
            return Tone.WARNING;
        }
        if (s.contains("SUBMIT") || s.contains("DISPATCH") || s.contains("PROGRESS")
                || s.contains("RESERV") || s.contains("ALLOCAT") || s.contains("OPEN")) {
            return Tone.INFO;
        }
        if (s.contains("DRAFT") || s.contains("ARCHIVE")) {
            return Tone.NEUTRAL;
        }
        return Tone.PURPLE;
    }
}
