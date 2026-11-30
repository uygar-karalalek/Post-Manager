package org.uygar.postit.controllers.application.app_controller.app_controller_managers;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.value.ObservableValue;
import javafx.scene.Cursor;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;
import org.uygar.postit.controllers.application.app_controller.AppController;
import org.uygar.postit.post.Post;
import org.uygar.postit.post.viewers.post.PostGridViewer;


public class AppControllerManager extends AppManager {

    public AppControllerManager(AppController controller) {
        super(controller);
    }

    public AppInitializer appInitializer = new AppInitializer();

    public class AppInitializer {

        public void initialize() {
            initPostGrid();
            initPostCounter();
            appController.searchField.textProperty().addListener(this::onSearchChanged);
            Platform.runLater(appController.searchField::requestFocus);
        }

        private void initPostGrid() {
            // I WILL USE THIS OBJECT FROM NOW TO ADD POSTS TO THE GRID!
            appController.postGrid = new PostGridViewer(appController.postOrganizer);
            appController.postGrid.selected.addListener(this::onSelectedPostChange);
            appController.scrollPane.setContent(appController.postGrid);
        }

        private void initPostCounter() {
            appController.postCountLabel.textProperty().bind(Bindings.createStringBinding(() -> {
                int count = appController.postOrganizer.getPostList().size();
                return String.valueOf(count);
            }, appController.postOrganizer.getPostList()));
        }

        public void onSearchChanged(ObservableValue<? extends String> obs, String oldVal, String newVal) {
            appController.postGrid.filterPostsNameContaining(newVal);
        }

        public void onSelectedPostChange(ObservableValue<? extends Post> v, Post oldV, Post newV) {
            appController.showPost(newV);
        }
    }

    public AppPositionResponsivenessManager positionManager = new AppPositionResponsivenessManager();

    public class AppPositionResponsivenessManager {
        private double onClickedX, onClickedY;

        public void savePositionOnMousePressed(MouseEvent event) {
            onClickedX = event.getSceneX();
            onClickedY = event.getSceneY();
        }

        public void changePositionOnMouseDragged(MouseEvent event) {
            Stage mainStage = (Stage) appController.application.getScene().getWindow();
            // Near the border the drag resizes the window instead (see WindowResizer)
            Cursor cursor = mainStage.getScene().getCursor();
            if (mainStage.isMaximized() || (cursor != null && cursor != Cursor.DEFAULT)) return;
            double xDiff = event.getScreenX() - onClickedX;
            double yDiff = event.getScreenY() - onClickedY;

            mainStage.setX(xDiff);
            mainStage.setY(yDiff);
        }

    }

}
