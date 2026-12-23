package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.ApiError;
import et.edu.dbu.iams.desktop.http.ApiClientException;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Shared client-side error formatting, conflict-refresh presentation, and input parsing utilities
 * for M05 JavaFX views. Keeps transport errors safe, non-duplicated, and never exposes stack traces.
 */
final class DesktopErrorSupport {

    private DesktopErrorSupport() {
    }

    static Throwable unwrap(Throwable error) {
        if (error instanceof CompletionException && error.getCause() != null) {
            return unwrap(error.getCause());
        }
        return error != null && error.getCause() != null && error instanceof java.util.concurrent.ExecutionException
                ? unwrap(error.getCause())
                : error;
    }

    static boolean isConflict(Throwable error) {
        Throwable unwrapped = unwrap(error);
        return unwrapped instanceof ApiClientException apiEx && apiEx.getStatusCode() == 409;
    }

    static String formatError(Throwable error) {
        Throwable unwrapped = unwrap(error);
        if (unwrapped instanceof ApiClientException apiEx) {
            int status = apiEx.getStatusCode();
            String req = apiEx.getRequestId() != null ? " [Request ID: " + apiEx.getRequestId() + "]" : "";
            String baseMsg = sanitizeMessage(apiEx.getMessage(), "Request failed.");
            String detailsText = formatDetails(apiEx.getApiError());

            return switch (status) {
                case 400 -> "Validation error (400): " + baseMsg + detailsText + req;
                case 401 -> "Session expired (401): " + baseMsg + req;
                case 403 -> "Insufficient permission or scope (403): " + baseMsg + detailsText + req;
                case 404 -> "Resource unavailable (404): " + baseMsg + req;
                case 409 -> "Workflow conflict / stale state (409): " + baseMsg + detailsText
                        + " - Use Refresh to load the latest state." + req;
                default -> {
                    if (status >= 500) {
                        yield "Server error (" + status + "): " + baseMsg + req;
                    }
                    yield (status > 0 ? "HTTP " + status + ": " : "") + baseMsg + detailsText + req;
                }
            };
        }
        return "Request failed: " + sanitizeMessage(
                unwrapped != null ? unwrapped.getMessage() : null, "Unexpected client error.");
    }

    static void clearFeedback(Label feedbackLabel) {
        if (feedbackLabel != null) {
            feedbackLabel.getStyleClass().removeAll("error-banner-text", "success-banner-text", "muted-text");
            feedbackLabel.setText("");
        }
    }

    static void bindEnter(Runnable action, javafx.scene.control.TextField... fields) {
        for (javafx.scene.control.TextField field : fields) {
            if (field != null) {
                field.setOnAction(e -> action.run());
            }
        }
    }

    static void installTableCopySupport(Node root, Consumer<String> statusNotifier) {
        if (root == null) {
            return;
        }
        if (root instanceof TableView<?> table) {
            attachCopyHandlers(table, statusNotifier);
        }
        if (root instanceof ScrollPane scroll && scroll.getContent() != null) {
            installTableCopySupport(scroll.getContent(), statusNotifier);
        }
        if (root instanceof TabPane tabPane) {
            for (Tab tab : tabPane.getTabs()) {
                if (tab.getContent() != null) {
                    installTableCopySupport(tab.getContent(), statusNotifier);
                }
            }
        }
        if (root instanceof SplitPane splitPane) {
            for (Node item : splitPane.getItems()) {
                installTableCopySupport(item, statusNotifier);
            }
        }
        if (root instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                installTableCopySupport(child, statusNotifier);
            }
        }
    }

    private static <T> void attachCopyHandlers(TableView<T> table, Consumer<String> statusNotifier) {
        if (Boolean.TRUE.equals(table.getProperties().get("iams.copyInstalled"))) {
            return;
        }
        table.getProperties().put("iams.copyInstalled", Boolean.TRUE);

        AtomicReference<String> lastCellValue = new AtomicReference<>(null);
        AtomicReference<String> lastCellLabel = new AtomicReference<>(null);

        table.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
            TableCell<?, ?> cell = findEnclosingTableCell(event.getTarget());
            if (cell != null && !cell.isEmpty()) {
                String value = extractCellText(cell);
                String colTitle = cell.getTableColumn() != null ? cell.getTableColumn().getText() : "Value";
                lastCellValue.set(value);
                lastCellLabel.set(colTitle);
            } else {
                lastCellValue.set(null);
                lastCellLabel.set(null);
            }
        });

        table.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.isShortcutDown() && event.getCode() == KeyCode.C) {
                String cellVal = lastCellValue.get();
                if (cellVal != null && !cellVal.isEmpty()) {
                    copyToClipboard(cellVal, statusNotifier);
                    event.consume();
                    return;
                }
                T selected = table.getSelectionModel().getSelectedItem();
                if (selected != null) {
                    copyToClipboard(formatRow(table, selected), statusNotifier);
                    event.consume();
                }
            }
        });

        table.addEventHandler(ContextMenuEvent.CONTEXT_MENU_REQUESTED, event -> {
            TableCell<?, ?> cell = findEnclosingTableCell(event.getTarget());
            T selected = table.getSelectionModel().getSelectedItem();
            if ((cell == null || cell.isEmpty()) && selected == null) {
                return;
            }
            ContextMenu menu = new ContextMenu();
            if (cell != null && !cell.isEmpty()) {
                String val = extractCellText(cell);
                String colTitle = cell.getTableColumn() != null && cell.getTableColumn().getText() != null
                        ? cell.getTableColumn().getText() : "Cell";
                if (!val.isEmpty()) {
                    String preview = val.length() > 36 ? val.substring(0, 36) + "..." : val;
                    MenuItem copyCell = new MenuItem("Copy " + colTitle + " (" + preview + ")");
                    copyCell.setOnAction(e -> copyToClipboard(val, statusNotifier));
                    menu.getItems().add(copyCell);
                }
                if (selected == null && cell.getTableRow() != null) {
                    @SuppressWarnings("unchecked")
                    T rowItem = (T) cell.getTableRow().getItem();
                    selected = rowItem;
                }
            }
            if (selected != null) {
                T rowToCopy = selected;
                MenuItem copyRow = new MenuItem("Copy Row");
                copyRow.setOnAction(e -> copyToClipboard(formatRow(table, rowToCopy), statusNotifier));
                menu.getItems().add(copyRow);
            }
            if (!menu.getItems().isEmpty()) {
                menu.show(table, event.getScreenX(), event.getScreenY());
                event.consume();
            }
        });
    }

    private static TableCell<?, ?> findEnclosingTableCell(Object target) {
        Node node = target instanceof Node n ? n : null;
        while (node != null) {
            if (node instanceof TableCell<?, ?> cell) {
                return cell;
            }
            node = node.getParent();
        }
        return null;
    }

    private static String extractCellText(TableCell<?, ?> cell) {
        Object item = cell.getItem();
        if (item != null) {
            String s = String.valueOf(item).trim();
            if (!s.isEmpty()) {
                return s;
            }
        }
        String text = cell.getText();
        return text != null ? text.trim() : "";
    }

    private static <T> String formatRow(TableView<T> table, T item) {
        int rowIndex = table.getItems().indexOf(item);
        StringJoiner joiner = new StringJoiner("\t");
        for (TableColumn<T, ?> col : table.getColumns()) {
            if (!col.isVisible()) {
                continue;
            }
            Object data = rowIndex >= 0 ? col.getCellData(rowIndex) : null;
            joiner.add(data != null ? String.valueOf(data) : "");
        }
        return joiner.toString();
    }

    private static void copyToClipboard(String text, Consumer<String> statusNotifier) {
        try {
            ClipboardContent content = new ClipboardContent();
            content.putString(text);
            Clipboard.getSystemClipboard().setContent(content);
            if (statusNotifier != null) {
                String preview = text.length() > 40 ? text.substring(0, 40) + "..." : text;
                statusNotifier.accept("Copied: " + preview);
            }
        } catch (Exception ignored) {
        }
    }

    static void applySuccessFeedback(Label feedbackLabel, Button refreshSuggestionButton, String message) {
        feedbackLabel.getStyleClass().removeAll("error-banner-text", "muted-text");
        if (!feedbackLabel.getStyleClass().contains("success-banner-text")) {
            feedbackLabel.getStyleClass().add("success-banner-text");
        }
        feedbackLabel.setText(message);
        if (refreshSuggestionButton != null) {
            refreshSuggestionButton.setVisible(false);
            refreshSuggestionButton.setManaged(false);
        }
    }

    static void applyErrorFeedback(Label feedbackLabel, Button refreshSuggestionButton, Throwable error) {
        feedbackLabel.getStyleClass().removeAll("success-banner-text", "muted-text");
        if (!feedbackLabel.getStyleClass().contains("error-banner-text")) {
            feedbackLabel.getStyleClass().add("error-banner-text");
        }
        feedbackLabel.setText(formatError(error));
        boolean conflict = isConflict(error);
        if (refreshSuggestionButton != null) {
            refreshSuggestionButton.setVisible(conflict);
            refreshSuggestionButton.setManaged(conflict);
        }
    }

    static String formatDetails(ApiError apiError) {
        if (apiError == null || apiError.details() == null || apiError.details().isEmpty()) {
            return "";
        }
        StringJoiner joiner = new StringJoiner(", ", " (", ")");
        for (Map.Entry<String, Object> entry : apiError.details().entrySet()) {
            joiner.add(entry.getKey() + "=" + sanitizeMessage(String.valueOf(entry.getValue()), ""));
        }
        return joiner.toString();
    }

    static String sanitizeMessage(String message, String fallback) {
        if (message == null || message.isBlank()) {
            return fallback;
        }
        int newline = message.indexOf('\n');
        String firstLine = (newline >= 0 ? message.substring(0, newline) : message).trim();
        if (firstLine.contains("\tat ") || firstLine.startsWith("java.") || firstLine.startsWith("jakarta.")) {
            return fallback;
        }
        return firstLine.isEmpty() ? fallback : firstLine;
    }

    static long parsePositiveLong(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(fieldName + " is required.");
        }
        try {
            long value = Long.parseLong(raw.trim());
            if (value <= 0) {
                throw new IllegalArgumentException(fieldName + " must be positive.");
            }
            return value;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(fieldName + " must be a positive integer.");
        }
    }

    static Long parseOptionalPositiveLong(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return parsePositiveLong(raw, fieldName);
    }

    static int parsePositiveInt(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(fieldName + " is required.");
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value <= 0) {
                throw new IllegalArgumentException(fieldName + " must be positive.");
            }
            return value;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(fieldName + " must be a positive integer.");
        }
    }

    static List<Long> parsePositiveIdList(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("At least one " + fieldName + " is required.");
        }
        String[] tokens = raw.split("[,\\s]+");
        List<Long> ids = new ArrayList<>();
        for (String token : tokens) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                ids.add(parsePositiveLong(trimmed, fieldName));
            }
        }
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("At least one " + fieldName + " is required.");
        }
        return ids;
    }

    static LocalDate parseOptionalLocalDate(String raw, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(fieldName + " must follow YYYY-MM-DD format.");
        }
    }

    static String optionalText(String raw) {
        return raw != null && !raw.isBlank() ? raw.trim() : null;
    }

    static void runOnFxThread(Runnable runnable) {
        if (Platform.isFxApplicationThread()) {
            runnable.run();
        } else {
            try {
                Platform.runLater(runnable);
            } catch (IllegalStateException ignored) {
            }
        }
    }
}
