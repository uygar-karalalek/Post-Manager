package org.uygar.postit.controllers.application.utils.app_loader;

import javafx.stage.Modality;
import javafx.stage.Stage;
import org.uygar.postit.controllers.ControllerType;
import org.uygar.postit.controllers.WindowDimensions;
import org.uygar.postit.controllers.application.FXLoader;
import org.uygar.postit.controllers.application.app_controller.AppController;
import org.uygar.postit.controllers.application.settings_controller.SettingsController;
import org.uygar.postit.controllers.loader.WindowLoader;

public class SettingsLoader extends WindowLoader<AppController, SettingsController> {

    public SettingsLoader(AppController controller) {
        super(controller, ControllerType.APPLICATION);
    }

    @Override
    public void load() {
        this.childController = (SettingsController) FXLoader.getLoadedController("settings", "app");
        parentController.styleManager.bindStyleSheetWithControllerName("settings", childController.settings);

        Stage stage = windowInitializer.initializeApplicationWindowAndGet(WindowDimensions.SETTINGS_WINDOW_DIMENSION,
                Modality.WINDOW_MODAL, childController.settings, true);
        stage.setTitle("Impostazioni - Post Manager");
        this.childController.setStage(stage);
        this.childController.init(parentController);
        stage.showAndWait();
    }

}
