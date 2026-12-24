package et.edu.dbu.iams.desktop.ui;

import et.edu.dbu.iams.contracts.AcquisitionLineDto;
import et.edu.dbu.iams.contracts.AssetCondition;
import et.edu.dbu.iams.contracts.InventoryMode;
import et.edu.dbu.iams.contracts.LocationDto;
import et.edu.dbu.iams.contracts.RecordStockReceiptRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetItemRequest;
import et.edu.dbu.iams.contracts.RegisterIndividualAssetsRequest;
import et.edu.dbu.iams.desktop.http.ApiClientException;
import et.edu.dbu.iams.desktop.http.IamsHttpClient;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Shared task modal for registering delivered acquisition items into the Central Institutional Pool.
 * Works either locked to a specific line (launched from Acquisitions) or with a dropdown of lines
 * that have Ready to Register quantity > 0 (launched from Inventory).
 */
public final class AssetRegistrationDialog {

    private AssetRegistrationDialog() {
    }

    public static void showForLine(
            Node owner,
            IamsHttpClient httpClient,
            ReferenceDataStore refStore,
            long acquisitionId,
            String acquisitionCode,
            AcquisitionLineDto line,
            Consumer<String> onSuccess,
            Consumer<String> onError
    ) {
        if (httpClient == null || line == null) {
            return;
        }
        ReferenceDataStore.PendingAcquisitionLine locked =
                new ReferenceDataStore.PendingAcquisitionLine(acquisitionId, acquisitionCode, line);
        showInternal(owner, httpClient, refStore, locked, List.of(locked), onSuccess, onError);
    }

    public static void showPicker(
            Node owner,
            IamsHttpClient httpClient,
            ReferenceDataStore refStore,
            Consumer<String> onSuccess,
            Consumer<String> onError
    ) {
        if (httpClient == null) {
            return;
        }
        refStore.loadPendingAcquisitionLinesAsync().thenAccept(readyLines ->
                Platform.runLater(() -> {
                    if (readyLines.isEmpty()) {
                        onError.accept("No acquisition lines currently have delivered items waiting to be registered. "
                                + "Record a delivery in Acquisitions first.");
                        return;
                    }
                    showInternal(owner, httpClient, refStore, null, readyLines, onSuccess, onError);
                }));
    }

    private static void showInternal(
            Node owner,
            IamsHttpClient httpClient,
            ReferenceDataStore refStore,
            ReferenceDataStore.PendingAcquisitionLine lockedLine,
            List<ReferenceDataStore.PendingAcquisitionLine> availableLines,
            Consumer<String> onSuccess,
            Consumer<String> onError
    ) {
        boolean isLocked = lockedLine != null;
        VBox body = new VBox(12);

        Label lineInfoBanner = new Label();
        lineInfoBanner.getStyleClass().add("form-panel");
        lineInfoBanner.setWrapText(true);
        lineInfoBanner.setPadding(new Insets(10, 12, 10, 12));

        ComboBox<UiSupport.EntityOption<ReferenceDataStore.PendingAcquisitionLine>> linePicker =
                UiSupport.createEntityPicker("Select delivered acquisition line...", 420);
        if (!isLocked) {
            UiSupport.populatePicker(
                    linePicker,
                    availableLines,
                    p -> p.line().acquisitionLineId(),
                    ReferenceDataStore.PendingAcquisitionLine::label,
                    false
            );
            linePicker.getSelectionModel().selectFirst();
        }

        ComboBox<UiSupport.EntityOption<LocationDto>> locationPicker =
                UiSupport.createEntityPicker("Choose active Central Pool location...", 360);
        List<LocationDto> locs = refStore.activeLocations();
        UiSupport.populatePicker(
                locationPicker,
                locs,
                LocationDto::locationId,
                l -> l.name() + " (" + l.code() + " - " + UiSupport.humanize(l.locationType()) + ")",
                false
        );
        // Prefer a STORE location if available
        locs.stream()
                .filter(l -> l.locationType().name().equalsIgnoreCase("STORE"))
                .findFirst()
                .ifPresent(store -> UiSupport.selectPickerById(locationPicker, store.locationId()));
        if (locationPicker.getValue() == null && !locs.isEmpty()) {
            locationPicker.getSelectionModel().selectFirst();
        }

        // Individual options
        VBox individualBox = new VBox(10);
        ComboBox<AssetCondition> conditionBox = new ComboBox<>(FXCollections.observableArrayList(AssetCondition.values()));
        conditionBox.setValue(AssetCondition.NEW);

        RadioButton autoModeRadio = new RadioButton("Auto-generate asset tags (recommended)");
        RadioButton manualModeRadio = new RadioButton("Enter manual tags / serial numbers");
        ToggleGroup tagGroup = new ToggleGroup();
        autoModeRadio.setToggleGroup(tagGroup);
        manualModeRadio.setToggleGroup(tagGroup);
        autoModeRadio.setSelected(true);

        Spinner<Integer> indQtySpinner = new Spinner<>(1, 500, 1);
        indQtySpinner.setEditable(true);
        indQtySpinner.setPrefWidth(110);
        Label tagPreviewLabel = UiSupport.createHintLabel("Tags will be generated automatically using the asset type code.");

        TextArea manualTagsArea = new TextArea();
        manualTagsArea.setPromptText("One item per line:\nDBU-LT-0101,SN-9901\nor leave tag blank to auto-generate:\n,SN-9902");
        manualTagsArea.setPrefRowCount(4);
        manualTagsArea.setVisible(false);
        manualTagsArea.setManaged(false);

        GridPane indGrid = UiSupport.createFormGrid();
        UiSupport.addFormRow(indGrid, 0, "Condition", conditionBox, null);
        UiSupport.addFormRow(indGrid, 1, "Tagging", new HBox(14, autoModeRadio, manualModeRadio), null);
        GridPane autoRow = UiSupport.createFormGrid();
        UiSupport.addFormRow(autoRow, 0, "Quantity to Register", indQtySpinner, null);
        VBox autoContainer = new VBox(4, autoRow, tagPreviewLabel);

        autoModeRadio.selectedProperty().addListener((obs, o, isAuto) -> {
            autoContainer.setVisible(isAuto);
            autoContainer.setManaged(isAuto);
            manualTagsArea.setVisible(!isAuto);
            manualTagsArea.setManaged(!isAuto);
        });
        individualBox.getChildren().addAll(indGrid, autoContainer, manualTagsArea);

        // Bulk quantity options
        VBox bulkBox = new VBox(10);
        Spinner<Integer> bulkQtySpinner = new Spinner<>(1, 100000, 1);
        bulkQtySpinner.setEditable(true);
        bulkQtySpinner.setPrefWidth(130);
        GridPane bulkGrid = UiSupport.createFormGrid();
        UiSupport.addFormRow(bulkGrid, 0, "Quantity to Receive", bulkQtySpinner,
                "Adds this quantity into the selected Central Pool stock bucket.");
        bulkBox.getChildren().add(bulkGrid);

        // Dynamic refresh when active line changes
        Runnable syncMode = () -> {
            ReferenceDataStore.PendingAcquisitionLine cur = isLocked
                    ? lockedLine
                    : (linePicker.getValue() != null ? linePicker.getValue().value() : null);
            if (cur == null) {
                return;
            }
            AcquisitionLineDto l = cur.line();
            boolean isInd = l.inventoryMode() == InventoryMode.INDIVIDUALLY_TRACKED;
            int rem = Math.max(1, l.remainingRegistrableQuantity());
            lineInfoBanner.setText(String.format(
                    "%s | Line %d: %s (%s)%nOrdered: %s  |  Delivered: %d  |  Already Registered: %d  |  Ready to Register: %d",
                    cur.acquisitionCode(),
                    l.lineNumber(),
                    l.assetTypeName(),
                    isInd ? "Individual Tagged" : "Bulk Quantity Stock",
                    l.expectedQuantity() != null ? l.expectedQuantity() : "-",
                    l.cumulativeReceivedQuantity(),
                    l.cumulativeRegisteredQuantity(),
                    l.remainingRegistrableQuantity()
            ));
            individualBox.setVisible(isInd);
            individualBox.setManaged(isInd);
            bulkBox.setVisible(!isInd);
            bulkBox.setManaged(!isInd);
            indQtySpinner.setValueFactory(new javafx.scene.control.SpinnerValueFactory.IntegerSpinnerValueFactory(1, Math.max(1, rem), rem));
            bulkQtySpinner.setValueFactory(new javafx.scene.control.SpinnerValueFactory.IntegerSpinnerValueFactory(1, Math.max(1, rem), rem));
            tagPreviewLabel.setText("Will auto-generate " + rem + " unique asset tag(s) for " + l.assetTypeName()
                    + " (prefix defaults to DBU-<CODE>-0001).");
        };

        indQtySpinner.valueProperty().addListener((obs, o, n) -> {
            ReferenceDataStore.PendingAcquisitionLine cur = isLocked
                    ? lockedLine
                    : (linePicker.getValue() != null ? linePicker.getValue().value() : null);
            if (cur != null && n != null) {
                tagPreviewLabel.setText("Will auto-generate " + n + " unique asset tag(s) for " + cur.line().assetTypeName() + ".");
            }
        });

        GridPane topGrid = UiSupport.createFormGrid();
        int r = 0;
        if (!isLocked) {
            UiSupport.addFormRow(topGrid, r++, "Acquisition Line", linePicker,
                    "Only lines with delivered items awaiting registration are listed.");
            linePicker.setOnAction(e -> syncMode.run());
        }
        UiSupport.addFormRow(topGrid, r, "Receiving Location", locationPicker,
                "Active Central Pool location where registered items will be stored.");

        body.getChildren().addAll(lineInfoBanner, topGrid, individualBox, bulkBox);
        syncMode.run();

        Dialog<ButtonType> dialog = UiSupport.createTaskDialog(
                owner,
                "Register Delivered Assets",
                "Move delivered items from an acquisition line into active Central Pool inventory.",
                body,
                "Register Assets",
                false
        );

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get().getButtonData() != javafx.scene.control.ButtonBar.ButtonData.OK_DONE) {
            return;
        }

        ReferenceDataStore.PendingAcquisitionLine chosen = isLocked
                ? lockedLine
                : (linePicker.getValue() != null ? linePicker.getValue().value() : null);
        Long locId = UiSupport.selectedIdOrNull(locationPicker);
        if (chosen == null || locId == null) {
            onError.accept("Please select an acquisition line and a receiving location.");
            return;
        }

        AcquisitionLineDto l = chosen.line();
        if (l.inventoryMode() == InventoryMode.INDIVIDUALLY_TRACKED) {
            List<RegisterIndividualAssetItemRequest> items = new ArrayList<>();
            if (autoModeRadio.isSelected()) {
                int qty = indQtySpinner.getValue();
                for (int i = 0; i < qty; i++) {
                    items.add(new RegisterIndividualAssetItemRequest(null, null, locId, conditionBox.getValue()));
                }
            } else {
                String raw = manualTagsArea.getText();
                if (raw == null || raw.isBlank()) {
                    onError.accept("Enter at least one tag or ,SERIAL_NUMBER line, or switch to Auto-generate.");
                    return;
                }
                for (String row : raw.split("\\R")) {
                    if (row.isBlank()) continue;
                    String[] parts = row.split(",", 2);
                    String tag = parts[0].trim();
                    String serial = parts.length > 1 && !parts[1].isBlank() ? parts[1].trim() : null;
                    items.add(new RegisterIndividualAssetItemRequest(
                            tag.isEmpty() ? null : tag, serial, locId, conditionBox.getValue()));
                }
            }
            if (items.isEmpty()) {
                onError.accept("No items to register.");
                return;
            }
            httpClient.registerIndividualAssets(new RegisterIndividualAssetsRequest(
                            chosen.acquisitionId(), l.acquisitionLineId(), l.assetTypeId(), items))
                    .handle((res, err) -> {
                        Platform.runLater(() -> {
                            if (err != null) {
                                onError.accept(formatErr(err));
                            } else if (res != null) {
                                onSuccess.accept("Registered " + res.assets().size() + " individual asset(s) from "
                                        + chosen.acquisitionCode() + " Line " + l.lineNumber()
                                        + ". Remaining ready: " + res.remainingRegistrableQuantity() + ".");
                            }
                        });
                        return null;
                    });
        } else {
            int qty = bulkQtySpinner.getValue();
            httpClient.recordStockReceipt(new RecordStockReceiptRequest(
                            chosen.acquisitionId(), l.acquisitionLineId(), l.assetTypeId(), locId, qty))
                    .handle((res, err) -> {
                        Platform.runLater(() -> {
                            if (err != null) {
                                onError.accept(formatErr(err));
                            } else if (res != null) {
                                onSuccess.accept("Added " + qty + " unit(s) of " + l.assetTypeName()
                                        + " into stock at " + res.bucket().locationName()
                                        + " (on hand: " + res.bucket().onHandQuantity() + ").");
                            }
                        });
                        return null;
                    });
        }
    }

    private static String formatErr(Throwable err) {
        Throwable c = err.getCause() != null ? err.getCause() : err;
        if (c instanceof ApiClientException apiEx) {
            return apiEx.getMessage() + (apiEx.getRequestId() != null ? " [Request ID: " + apiEx.getRequestId() + "]" : "");
        }
        return c.getMessage() != null ? c.getMessage() : "Registration failed.";
    }
}
