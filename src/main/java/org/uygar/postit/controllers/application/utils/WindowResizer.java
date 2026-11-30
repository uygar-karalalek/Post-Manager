package org.uygar.postit.controllers.application.utils;

import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;

/**
 * Resizes a window without the system frame (undecorated or transparent) by dragging its
 * edges and corners, like a normal window. The limits are the min/max sizes of the stage.
 */
public final class WindowResizer {

    private final Stage stage;
    private final double border;

    // Which edges are being dragged: -1 left/top, 1 right/bottom, 0 none
    private int horizontal, vertical;
    private boolean resizing;
    private double startScreenX, startScreenY, startX, startY, startWidth, startHeight;

    private WindowResizer(Stage stage, double border) {
        this.stage = stage;
        this.border = border;
    }

    /** @param border how wide (in pixels) the grip along the edges is */
    public static void install(Stage stage, double border) {
        WindowResizer resizer = new WindowResizer(stage, border);
        Scene scene = stage.getScene();
        // Filters: they come before the nodes, which would otherwise move the window or take the click
        scene.addEventFilter(MouseEvent.MOUSE_MOVED, resizer::onMoved);
        scene.addEventFilter(MouseEvent.MOUSE_EXITED_TARGET, resizer::onExited);
        scene.addEventFilter(MouseEvent.MOUSE_PRESSED, resizer::onPressed);
        scene.addEventFilter(MouseEvent.MOUSE_DRAGGED, resizer::onDragged);
        scene.addEventFilter(MouseEvent.MOUSE_RELEASED, resizer::onReleased);
    }

    private boolean resizable() {
        return stage.isResizable() && !stage.isMaximized() && !stage.isFullScreen();
    }

    private void onMoved(MouseEvent event) {
        if (resizing) return;
        if (!resizable()) {
            setCursor(0, 0);
            return;
        }
        setCursor(edgeX(event), edgeY(event));
    }

    private void onExited(MouseEvent event) {
        if (!resizing && event.getTarget() == stage.getScene()) stage.getScene().setCursor(null);
    }

    private void onPressed(MouseEvent event) {
        if (event.getButton() != MouseButton.PRIMARY || !resizable()) return;
        horizontal = edgeX(event);
        vertical = edgeY(event);
        if (horizontal == 0 && vertical == 0) return;
        resizing = true;
        startScreenX = event.getScreenX();
        startScreenY = event.getScreenY();
        startX = stage.getX();
        startY = stage.getY();
        startWidth = stage.getWidth();
        startHeight = stage.getHeight();
        event.consume();
    }

    private void onDragged(MouseEvent event) {
        if (!resizing) return;
        double dx = event.getScreenX() - startScreenX;
        double dy = event.getScreenY() - startScreenY;
        if (horizontal != 0) {
            double width = clamp(startWidth + horizontal * dx, stage.getMinWidth(), stage.getMaxWidth());
            // Dragging the left edge keeps the right one still
            if (horizontal < 0) stage.setX(startX + startWidth - width);
            stage.setWidth(width);
        }
        if (vertical != 0) {
            double height = clamp(startHeight + vertical * dy, stage.getMinHeight(), stage.getMaxHeight());
            if (vertical < 0) stage.setY(startY + startHeight - height);
            stage.setHeight(height);
        }
        event.consume();
    }

    private void onReleased(MouseEvent event) {
        if (!resizing) return;
        resizing = false;
        setCursor(edgeX(event), edgeY(event));
        event.consume();
    }

    private int edgeX(MouseEvent event) {
        if (event.getSceneX() < border) return -1;
        if (event.getSceneX() > stage.getScene().getWidth() - border) return 1;
        return 0;
    }

    private int edgeY(MouseEvent event) {
        if (event.getSceneY() < border) return -1;
        if (event.getSceneY() > stage.getScene().getHeight() - border) return 1;
        return 0;
    }

    private void setCursor(int x, int y) {
        Cursor cursor = null;
        if (x < 0 && y < 0) cursor = Cursor.NW_RESIZE;
        else if (x > 0 && y < 0) cursor = Cursor.NE_RESIZE;
        else if (x < 0 && y > 0) cursor = Cursor.SW_RESIZE;
        else if (x > 0 && y > 0) cursor = Cursor.SE_RESIZE;
        else if (x != 0) cursor = x < 0 ? Cursor.W_RESIZE : Cursor.E_RESIZE;
        else if (y != 0) cursor = y < 0 ? Cursor.N_RESIZE : Cursor.S_RESIZE;
        // null: every node shows its own cursor again (e.g. the text cursor of the fields)
        if (stage.getScene().getCursor() != cursor) stage.getScene().setCursor(cursor);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(value, max));
    }

}
