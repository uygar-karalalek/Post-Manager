package org.uygar.postit.controllers.application.utils;

import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.geometry.Dimension2D;
import javafx.geometry.Rectangle2D;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.scene.layout.Pane;
import javafx.stage.Modality;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;

public class WindowInitializer {

    // ROOT STAGE IS FOR ALIGNING THE NEW
    // WINDOW IN CENTER BASED ON ROOT!
    private final Stage rootStage;

    public WindowInitializer(Stage rootStage) {
        this.rootStage = rootStage;
    }

    public Stage getStageWithModality(double prefWidth, double prefHeight, Modality modality, boolean resizable) {
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        prefWidth = Math.min(prefWidth, screen.getWidth());
        prefHeight = Math.min(prefHeight, screen.getHeight());
        Stage stage = getStageWithModality(modality, resizable);
        stage.setWidth(prefWidth);
        stage.setHeight(prefHeight);
        setStageX(prefWidth, stage);
        setStageY(prefHeight, stage);
        return stage;
    }

    public Stage getStageWithModality(Modality modality, boolean resizable) {
        Stage stage = new Stage();
        if (modality != Modality.NONE && this.rootStage != null && this.rootStage.isShowing())
            stage.initOwner(this.rootStage);
        stage.initModality(modality);
        stage.setResizable(resizable);
        return stage;
    }

    // Centered on the root window, but always inside the screen
    void setStageX(double prefWidth, Stage stage) {
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        double x = (this.rootStage.getWidth() / 2 - prefWidth / 2) + this.rootStage.getX();
        stage.setX(Math.max(screen.getMinX(), Math.min(x, screen.getMaxX() - prefWidth)));
    }

    void setStageY(double prefHeight, Stage stage) {
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        double y = (this.rootStage.getHeight() / 2 - prefHeight / 2) + this.rootStage.getY();
        stage.setY(Math.max(screen.getMinY(), Math.min(y, screen.getMaxY() - prefHeight)));
    }

    public Stage initializeApplicationWindowAndGet(Dimension2D dimension, Modality modality, Parent root, boolean resizable) {
        Stage stage = this.getStageWithModality(dimension.getWidth(), dimension.getHeight(), modality, resizable);
        Scene scene = new Scene(root);
        stage.setScene(scene);
        stage.getIcons().addAll(new Image("org/uygar/images/app_icon_64.png"), new Image("org/uygar/images/app_icon_32.png"));
        stage.setTitle("Post Manager");
        return stage;
    }

    public static void fadeWindowEffect(Parent root, double seconds) {
        FadeTransition transition = new FadeTransition(Duration.seconds(seconds), root);
        transition.setInterpolator(Interpolator.EASE_BOTH);
        transition.setFromValue(0);
        transition.setToValue(1);
        transition.play();
    }

}