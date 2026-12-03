package org.uygar.postit.controllers.post.document;

import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.stage.Modality;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.uygar.postit.Main;

/**
 * Full screen (F11) and "open it as big as it was": shared by the document windows.
 * The choice is remembered per kind of window (e.g. "document_editor").
 */
public final class WindowModes {

    private WindowModes() {
    }

    public static void install(Stage stage, Scene scene, String key) {
        stage.setFullScreenExitHint("Premi F11 o Esc per uscire dallo schermo intero");
        stage.setFullScreenExitKeyCombination(KeyCombination.NO_MATCH);
        scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.F11) {
                toggleFullScreen(stage);
                event.consume();
            } else if (event.getCode() == KeyCode.ESCAPE && stage.isFullScreen()) {
                stage.setFullScreen(false);
                event.consume();
            }
        });
        if (getBoolean(key + "_maximized")) stage.setMaximized(true);
        if (getBoolean(key + "_fullscreen")) stage.setFullScreen(true);
        stage.setOnHiding(e -> {
            putBoolean(key + "_maximized", stage.isMaximized());
            putBoolean(key + "_fullscreen", stage.isFullScreen());
        });
    }

    public static void toggleFullScreen(Stage stage) {
        stage.setFullScreen(!stage.isFullScreen());
    }

    /**
     * Whether a document window must belong to the window it is opened from. Only when that window is
     * modal (a post-it being edited): otherwise the document could not be used while it is open. A window
     * that belongs to another one gets no maximize/minimize buttons from the desktop, so a document
     * opened from a board is a window of its own.
     */
    public static boolean ownerNeeded(Window owner) {
        return owner instanceof Stage && ((Stage) owner).getModality() != Modality.NONE;
    }

    private static final Object RESTORE = new Object();

    /** Maximize / back to the size it had. Out of full screen first. */
    public static void toggleMaximize(Stage stage) {
        if (stage.isFullScreen()) {
            stage.setFullScreen(false);
            return;
        }
        if (stage.getOwner() == null) {
            stage.setMaximized(!stage.isMaximized());
            return;
        }
        // A window that belongs to another one: the desktop does not maximize it, so it is made as big
        // as the screen it is on (and put back as it was the next time)
        Object saved = stage.getProperties().remove(RESTORE);
        if (saved instanceof Rectangle2D) {
            Rectangle2D r = (Rectangle2D) saved;
            stage.setX(r.getMinX()); stage.setY(r.getMinY()); stage.setWidth(r.getWidth()); stage.setHeight(r.getHeight());
            return;
        }
        Rectangle2D now = new Rectangle2D(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
        Screen screen = Screen.getScreensForRectangle(now).stream().findFirst().orElse(Screen.getPrimary());
        Rectangle2D area = screen.getVisualBounds();
        stage.getProperties().put(RESTORE, now);
        stage.setX(area.getMinX()); stage.setY(area.getMinY()); stage.setWidth(area.getWidth()); stage.setHeight(area.getHeight());
    }

    /** A double click on an empty part of a toolbar (not on a button or a field) maximizes, like on a title bar. */
    public static void doubleClickMaximizes(Stage stage, Node... bars) {
        for (Node bar : bars) {
            if (bar == null) continue;
            bar.addEventHandler(MouseEvent.MOUSE_CLICKED, event -> {
                if (event.getButton() != MouseButton.PRIMARY || event.getClickCount() != 2) return;
                for (Object n = event.getTarget(); n instanceof Node && n != bar; n = ((Node) n).getParent())
                    if (n instanceof Control && !(n instanceof Label)) return;
                toggleMaximize(stage);
                event.consume();
            });
        }
    }

    public static boolean getBoolean(String key) {
        return Main.current().map(main -> main.getApplicationProperties().getBooleanPropertyOr(key, false)).orElse(false);
    }

    public static void putBoolean(String key, boolean value) {
        Main.current().ifPresent(main -> {
            main.getApplicationProperties().putProperty(key, Boolean.toString(value));
            main.getApplicationProperties().storeProperties();
        });
    }

}
