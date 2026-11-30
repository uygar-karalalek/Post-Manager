package org.uygar.postit.controllers.application.utils;

import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.Image;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.uygar.postit.system.ThemeRegistry;

import java.util.Optional;

/**
 * Themed dialogs shared by every window of the application.
 */
public final class Dialogs {

    private Dialogs() {
    }

    public static void info(Window owner, String header, String message) {
        show(Alert.AlertType.INFORMATION, owner, "Post Manager", header, message);
    }

    public static void error(Window owner, String header, String message) {
        show(Alert.AlertType.ERROR, owner, "Attenzione", header, message);
    }

    public static boolean confirm(Window owner, String title, String header, String message,
                                  String confirmLabel, String cancelLabel) {
        ButtonType confirm = new ButtonType(confirmLabel, ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType(cancelLabel, ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = build(Alert.AlertType.CONFIRMATION, owner, title, header, message);
        alert.getButtonTypes().setAll(confirm, cancel);
        Optional<ButtonType> result = alert.showAndWait();
        return result.isPresent() && result.get() == confirm;
    }

    /** Confirmation for irreversible operations: the confirm button is styled as dangerous. */
    public static boolean confirmDanger(Window owner, String header, String message, String confirmLabel) {
        ButtonType confirm = new ButtonType(confirmLabel, ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType("Annulla", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = build(Alert.AlertType.WARNING, owner, "Conferma", header, message);
        alert.getButtonTypes().setAll(cancel, confirm);
        alert.getDialogPane().lookupButton(confirm).getStyleClass().add("danger");
        Optional<ButtonType> result = alert.showAndWait();
        return result.isPresent() && result.get() == confirm;
    }

    /**
     * The keyboard shortcuts of a window (F1).
     * @param rows {"Section"} starts a section, {"Ctrl+S", "What it does"} is a shortcut
     */
    public static void shortcuts(Window owner, String header, String[]... rows) {
        GridPane grid = new GridPane();
        grid.setHgap(14);
        grid.setVgap(5);
        int row = 0;
        for (String[] entry : rows) {
            if (entry.length == 1) {
                Label section = new Label(entry[0]);
                section.getStyleClass().add("shortcut-section");
                grid.add(section, 0, row++, 2, 1);
                continue;
            }
            Label key = new Label(entry[0]);
            key.getStyleClass().add("shortcut-key");
            key.setMinWidth(Region.USE_PREF_SIZE);
            Label description = new Label(entry[1]);
            description.getStyleClass().add("shortcut-description");
            description.setWrapText(true);
            grid.addRow(row++, key, description);
        }
        ScrollPane scroll = new ScrollPane(grid);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(Math.min(520, row * 27));
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");

        Alert alert = build(Alert.AlertType.NONE, owner, "Scorciatoie da tastiera", header, null);
        alert.getDialogPane().setContent(scroll);
        alert.getButtonTypes().setAll(new ButtonType("Chiudi", ButtonBar.ButtonData.CANCEL_CLOSE));
        alert.setResizable(true);
        alert.show();
    }

    private static void show(Alert.AlertType type, Window owner, String title, String header, String message) {
        build(type, owner, title, header, message).showAndWait();
    }

    public static Alert build(Alert.AlertType type, Window owner, String title, String header, String message) {
        Alert alert = new Alert(type);
        if (owner != null && owner.isShowing()) alert.initOwner(owner);
        alert.setTitle(title);
        alert.setHeaderText(header);
        alert.setContentText(message);
        style(alert.getDialogPane());
        return alert;
    }

    public static void style(DialogPane pane) {
        pane.setMinWidth(420);
        pane.setPrefWidth(520);
        // Otherwise long messages get truncated with "..." on some platforms
        pane.setMinHeight(Region.USE_PREF_SIZE);
        pane.getStyleClass().add("themed-dialog");
        ThemeRegistry.apply(pane, "dialog");
        if (pane.getScene() != null && pane.getScene().getWindow() instanceof Stage)
            ((Stage) pane.getScene().getWindow()).getIcons().add(new Image("org/uygar/images/app_icon_64.png"));
    }

}
