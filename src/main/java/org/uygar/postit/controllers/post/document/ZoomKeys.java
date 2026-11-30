package org.uygar.postit.controllers.post.document;

import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

/**
 * Ctrl + "+" / "-" / "0" for zooming, whatever the keyboard: on a Swiss or Italian layout "+" is
 * typed with Shift (Shift+1, Shift+]), on an English one with Shift+=; the keypad has its own keys.
 */
final class ZoomKeys {

    private ZoomKeys() {
    }

    static boolean zoomIn(KeyEvent event) {
        if (!event.isShortcutDown() || event.isAltDown()) return false;
        KeyCode code = event.getCode();
        return code == KeyCode.PLUS || code == KeyCode.ADD || code == KeyCode.EQUALS
                || "+".equals(event.getText()) || "=".equals(event.getText())
                // Swiss layouts: "+" is Shift+1 (Ctrl+Shift+1 has no other use)
                || (event.isShiftDown() && (code == KeyCode.DIGIT1));
    }

    static boolean zoomOut(KeyEvent event) {
        if (!event.isShortcutDown() || event.isAltDown()) return false;
        KeyCode code = event.getCode();
        return code == KeyCode.MINUS || code == KeyCode.SUBTRACT || "-".equals(event.getText());
    }

    static boolean reset(KeyEvent event) {
        if (!event.isShortcutDown() || event.isAltDown() || event.isShiftDown()) return false;
        return event.getCode() == KeyCode.DIGIT0 || event.getCode() == KeyCode.NUMPAD0;
    }
}
