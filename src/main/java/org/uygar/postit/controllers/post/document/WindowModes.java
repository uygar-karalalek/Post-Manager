package org.uygar.postit.controllers.post.document;

import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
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
