package org.uygar.postit.system.notification;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;
import org.uygar.postit.system.ThemeRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Last resort: a small always-on-top window in the corner of the screen,
 * used when the OS offers no notification service.
 */
public class PopupNotifier implements Notifier {

    private static final double WIDTH = 360;
    private static final double MARGIN = 16;
    private final List<Stage> visible = new ArrayList<>();

    @Override
    public void show(Notification notification) {
        Platform.runLater(() -> showOnFxThread(notification));
    }

    private void showOnFxThread(Notification notification) {
        Stage stage = new Stage(StageStyle.TRANSPARENT);
        stage.setAlwaysOnTop(true);

        Label title = new Label(notification.getTitle());
        title.getStyleClass().add("notification-title");
        title.setWrapText(true);
        Label body = new Label(notification.getBody());
        body.getStyleClass().add("notification-body");
        body.setWrapText(true);

        ImageView icon = new ImageView(new Image("org/uygar/images/app_icon_32.png"));
        VBox texts = new VBox(4, title, body);
        HBox.setHgrow(texts, Priority.ALWAYS);
        HBox header = new HBox(12, icon, texts);

        HBox buttons = new HBox(8);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        for (Notification.Action action : notification.getActions()) {
            Button button = new Button(action.label);
            button.setOnAction(e -> {
                close(stage);
                runInBackground(action.handler);
            });
            buttons.getChildren().add(button);
        }
        Button close = new Button("Chiudi");
        close.getStyleClass().add("ghost");
        close.setOnAction(e -> close(stage));
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        buttons.getChildren().add(0, spacer);
        buttons.getChildren().add(close);

        VBox root = new VBox(12, header, buttons);
        root.setPadding(new Insets(14));
        root.setPrefWidth(WIDTH);
        root.getStyleClass().add("notification-popup");
        root.setOnMouseClicked(e -> {
            if (notification.getOnClick() != null && e.getTarget() instanceof VBox) {
                close(stage);
                runInBackground(notification.getOnClick());
            }
        });

        Scene scene = new Scene(root);
        scene.setFill(Color.TRANSPARENT);
        ThemeRegistry.apply(root, "notification");
        stage.setScene(scene);
        stage.show();

        Rectangle2D bounds = Screen.getPrimary().getVisualBounds();
        double offset = visible.stream().mapToDouble(s -> s.getHeight() + 8).sum();
        stage.setX(bounds.getMaxX() - stage.getWidth() - MARGIN);
        stage.setY(bounds.getMaxY() - stage.getHeight() - MARGIN - offset);
        visible.add(stage);

        if (!notification.isUrgent()) {
            PauseTransition autoHide = new PauseTransition(Duration.seconds(12));
            autoHide.setOnFinished(e -> close(stage));
            autoHide.play();
        }
    }

    private void close(Stage stage) {
        visible.remove(stage);
        stage.close();
    }

    private void runInBackground(Runnable runnable) {
        Thread thread = new Thread(runnable, "notification-action");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public String describe() {
        return "Popup di Post Manager";
    }

}
