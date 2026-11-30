package org.uygar.postit.controllers.application.utils.app_loader;

import javafx.stage.Modality;
import javafx.stage.Stage;
import org.uygar.postit.controllers.ControllerType;
import org.uygar.postit.controllers.application.FXLoader;
import org.uygar.postit.controllers.WindowDimensions;
import org.uygar.postit.controllers.application.app_controller.AppController;
import org.uygar.postit.controllers.application.filter_controller.FilterController;
import org.uygar.postit.controllers.application.utils.ButtonDisableBinding;
import org.uygar.postit.controllers.application.utils.WindowInitializer;
import org.uygar.postit.controllers.loader.WindowLoader;

public class FilterLoader extends WindowLoader<AppController, FilterController> {

    public static final double FADE_INIT_TIME_FILTER = 0.4;

    public FilterLoader(AppController controller) {
        super(controller, ControllerType.APPLICATION);
    }

    @Override
    public void load() {
        ButtonDisableBinding filterDisableBinding =
                new ButtonDisableBinding(parentController.filterButton);
        filterDisableBinding.disableOpenWindowButton();
        initFilterController();
        Stage stage = getWindow();
        parentController.setHidingStageEventAndShowAndWait(stage, filterDisableBinding);
    }

    private void initFilterController() {
        this.childController = (FilterController) FXLoader.getLoadedController("filter", "app");
        this.childController.init(parentController.postGrid);
        parentController.styleManager.bindStyleSheetWithControllerName("filter", childController.filter);
        initFilterFade();
    }

    private Stage getWindow() {
        Stage stage = windowInitializer.
                initializeApplicationWindowAndGet(WindowDimensions.FILTER_WINDOW_DIMENSION, Modality.WINDOW_MODAL, childController.filter, true);
        // It can grow, not shrink below its fields
        stage.setMinWidth(WindowDimensions.FILTER_WINDOW_DIMENSION.getWidth());
        stage.setMinHeight(WindowDimensions.FILTER_WINDOW_DIMENSION.getHeight());
        return stage;
    }

    private void initFilterFade() {
        WindowInitializer.fadeWindowEffect(childController.filter, FADE_INIT_TIME_FILTER);
    }

}