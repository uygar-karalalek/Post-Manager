package org.uygar.postit.controllers.post.controller_utilities.loader.postit_responsabilities;

import javafx.geometry.Bounds;
import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;
import javafx.stage.Stage;
import org.uygar.postit.Main;
import org.uygar.postit.controllers.WindowDimensions;
import org.uygar.postit.controllers.application.utils.WindowResizer;
import org.uygar.postit.controllers.post.controller_utilities.loader.PostItCreator;

public class DimensionalBoundResponsibilities extends Responsibilities {

    // Smaller than this, the fields of the date and the buttons no longer fit
    private static final double MIN_WIDTH = 420, MIN_HEIGHT = 440;
    // The size chosen by dragging the edges is kept for the next post-it
    private static final String WIDTH = "postit_editor_width", HEIGHT = "postit_editor_height";
    // The transparent margin around the paper is the grip to resize it
    private static final double RESIZE_BORDER = 14;

    public DimensionalBoundResponsibilities(PostItCreator postItCreator) {
        super(postItCreator);
    }

    public void initStageBounds(Stage stage) {
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        double minWidth = Math.min(MIN_WIDTH, screen.getWidth()), minHeight = Math.min(MIN_HEIGHT, screen.getHeight());
        double width = clamp(savedSize(WIDTH, WindowDimensions.POST_IT_WINDOW_DIMENSION.getWidth()), minWidth, screen.getWidth());
        double height = clamp(savedSize(HEIGHT, WindowDimensions.POST_IT_WINDOW_DIMENSION.getHeight()), minHeight, screen.getHeight());
        stage.setMinWidth(minWidth);
        stage.setMinHeight(minHeight);
        stage.setWidth(width);
        stage.setHeight(height);
        setInitialBoundsToPostItStage(stage, width, height);
        WindowResizer.install(stage, RESIZE_BORDER);
        stage.setOnHiding(e -> storeSize(stage));
    }

    // The editor opens right over the note that was clicked, always fully on screen
    private void setInitialBoundsToPostItStage(Stage postItStage, double width, double height) {
        Bounds note = postItCreator.getPostItViewer() == null ? null
                : postItCreator.getPostItViewer().localToScreen(postItCreator.getPostItViewer().getBoundsInLocal());
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();

        double x, y;
        if (note != null) {
            x = note.getMinX() + note.getWidth() / 2 - width / 2;
            y = note.getMinY() + note.getHeight() / 2 - height / 2;
        } else {
            // A new post-it: it was centered for the default size, keep the same center
            x = postItStage.getX() + (WindowDimensions.POST_IT_WINDOW_DIMENSION.getWidth() - width) / 2;
            y = postItStage.getY() + (WindowDimensions.POST_IT_WINDOW_DIMENSION.getHeight() - height) / 2;
        }
        postItStage.setX(Math.max(screen.getMinX(), Math.min(x, screen.getMaxX() - width)));
        postItStage.setY(Math.max(screen.getMinY(), Math.min(y, screen.getMaxY() - height)));
    }

    private static double savedSize(String key, double orValue) {
        return Main.current().map(main -> main.getApplicationProperties().getDoublePropertyOr(key, orValue)).orElse(orValue);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(value, max));
    }

    private static void storeSize(Stage stage) {
        Main.current().ifPresent(main -> {
            main.getApplicationProperties().putProperty(WIDTH, Double.toString(stage.getWidth()));
            main.getApplicationProperties().putProperty(HEIGHT, Double.toString(stage.getHeight()));
            main.getApplicationProperties().storeProperties();
        });
    }

}
