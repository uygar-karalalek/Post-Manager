package org.uygar.postit.controllers.application.app_controller.app_controller_managers;

import javafx.scene.Parent;
import org.uygar.postit.controllers.application.app_controller.AppController;
import org.uygar.postit.system.ThemeRegistry;

public class AppStyleManager extends AppManager {

    public AppStyleManager(AppController controller) {
        super(controller);
    }

    /**
     * Styles a window with the current theme plus its own stylesheet
     * (stylesheets/&lt;controllerName&gt;.css) and keeps it updated when the theme changes.
     */
    public void bindStyleSheetWithControllerName(String controllerName, Parent pane) {
        ThemeRegistry.apply(pane, controllerName);
    }

    public void setTheme(ThemeRegistry.Theme theme) {
        ThemeRegistry.setTheme(theme);
        appController.appProperties.putProperty("theme", theme.id);
        appController.appProperties.storeProperties();
    }

}
