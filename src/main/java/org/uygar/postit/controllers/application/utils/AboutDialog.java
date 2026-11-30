package org.uygar.postit.controllers.application.utils;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import org.uygar.postit.system.AppPaths;
import org.uygar.postit.system.DesktopIntegration;
import org.uygar.postit.system.notification.NotificationCenter;

public final class AboutDialog {

    public static final String VERSION = "1.1";

    private AboutDialog() {
    }

    public static void show(Window owner) {
        Alert alert = Dialogs.build(Alert.AlertType.NONE, owner, "Informazioni su Post Manager", null, null);
        alert.getButtonTypes().setAll(ButtonType.CLOSE);

        ImageView icon = new ImageView(new Image("org/uygar/images/app_icon_256.png", 88, 88, true, true));
        Label name = new Label(AppPaths.APP_NAME);
        name.getStyleClass().add("page-title");
        Label version = new Label("Versione " + VERSION + "  ·  Java " + System.getProperty("java.version")
                + "  ·  JavaFX " + System.getProperty("javafx.runtime.version", "?"));
        version.getStyleClass().add("muted");
        Label description = new Label("Organizza i tuoi compiti in post e post-it colorati, "
                + "con priorità, scadenze e promemoria sul desktop.");
        description.setWrapText(true);
        description.setMaxWidth(360);

        Label system = new Label("Sistema: " + System.getProperty("os.name") + "\nNotifiche: "
                + NotificationCenter.get().describe());
        system.getStyleClass().add("muted");

        Hyperlink dataFolder = new Hyperlink("Apri la cartella dei dati");
        dataFolder.setOnAction(e -> DesktopIntegration.open(AppPaths.dataDir()));

        VBox texts = new VBox(8, name, version, description, system, dataFolder);
        HBox content = new HBox(20, icon, texts);
        content.setAlignment(Pos.TOP_LEFT);
        content.setPadding(new Insets(8, 4, 0, 4));
        alert.getDialogPane().setContent(content);
        alert.showAndWait();
    }

}
