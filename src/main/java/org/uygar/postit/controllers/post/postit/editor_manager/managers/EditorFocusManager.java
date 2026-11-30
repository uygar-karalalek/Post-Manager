package org.uygar.postit.controllers.post.postit.editor_manager.managers;

import javafx.application.Platform;
import org.uygar.postit.controllers.post.postit.editor_manager.PostItEditorManager;

public class EditorFocusManager extends EditorManager {

    public EditorFocusManager(PostItEditorManager manager) {
        super(manager);
    }

    @Override
    public void initialize() {
        requestTaskTextFocus();
    }

    public void requestTaskTextFocus() {
        javafx.scene.control.TextField title = getManager().getPostItController().titoloField;
        title.setFocusTraversable(true);
        Platform.runLater(this::focusTitle);
        // The window is shown after this: focus the title again once it is on screen
        if (title.getScene() != null) watchScene(title.getScene());
        title.sceneProperty().addListener((obs, oldScene, scene) -> {
            if (scene != null) watchScene(scene);
        });
    }

    private void watchScene(javafx.scene.Scene scene) {
        if (scene.getWindow() != null) watchWindow(scene.getWindow());
        scene.windowProperty().addListener((o, oldWindow, window) -> {
            if (window != null) watchWindow(window);
        });
    }

    private void watchWindow(javafx.stage.Window window) {
        window.addEventHandler(javafx.stage.WindowEvent.WINDOW_SHOWN, e -> Platform.runLater(this::focusTitle));
    }

    private void focusTitle() {
        javafx.scene.control.TextField title = getManager().getPostItController().titoloField;
        title.requestFocus();
        // The caret at the end of the title
        title.positionCaret(title.getText() == null ? 0 : title.getText().length());
    }

}