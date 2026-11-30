package org.uygar.postit.controllers.post.document;

import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * At most one window per key (e.g. one document editor per post-it): two windows on the
 * same document would save over each other.
 */
final class SingleWindows {

    private static final Map<String, Stage> OPEN = new HashMap<>();

    private SingleWindows() {
    }

    static Optional<Stage> get(String key) {
        return Optional.ofNullable(OPEN.get(key)).filter(Stage::isShowing);
    }

    static void register(String key, Stage stage) {
        OPEN.put(key, stage);
        stage.addEventHandler(WindowEvent.WINDOW_HIDDEN, e -> OPEN.remove(key, stage));
    }

    static void focus(Stage stage) {
        if (stage.isIconified()) stage.setIconified(false);
        stage.toFront();
        stage.requestFocus();
    }

    /**
     * False when a modal window (e.g. the post-it editor) asks for it but the window was opened
     * from somewhere else: the modal window blocks it, it could not be used.
     */
    static boolean usableFrom(Stage stage, Window requester) {
        if (!(requester instanceof Stage) || ((Stage) requester).getModality() == Modality.NONE) return true;
        for (Window owner = stage.getOwner(); owner != null; owner = owner instanceof Stage ? ((Stage) owner).getOwner() : null)
            if (owner == requester) return true;
        return false;
    }

}
