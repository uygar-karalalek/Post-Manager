package org.uygar.postit.post.viewers.links;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import org.uygar.postit.post.attachments.WebLink;
import org.uygar.postit.system.DesktopIntegration;

/**
 * The icon of a saved link: a colored badge with the initial of the site.
 * Clicking it opens the link in the browser.
 */
public final class LinkIcons {

    private LinkIcons() {
    }

    /** Just the icon (used on the post-its of the board). */
    public static Node icon(WebLink link, double size) {
        Label letter = new Label(link.getMonogram());
        letter.getStyleClass().add("link-icon-letter");
        letter.setStyle("-fx-font-size: " + Math.round(size * 0.52) + "px;");
        StackPane icon = new StackPane(letter);
        icon.getStyleClass().add("link-icon");
        icon.setStyle("-fx-background-color: " + link.getColor() + ";");
        icon.setMinSize(size, size);
        icon.setPrefSize(size, size);
        icon.setMaxSize(size, size);
        Tooltip.install(icon, new Tooltip(link.getLabel() + "\n" + link.getUrl()));
        open(icon, link);
        return icon;
    }

    /** Icon and name, with a menu to copy or remove the link (used in the editor). */
    public static Node chip(WebLink link, Runnable onRemove) {
        Label name = new Label(link.getLabel());
        name.getStyleClass().add("link-chip-name");
        name.setMaxWidth(130);
        HBox chip = new HBox(6, icon(link, 18), name);
        chip.setAlignment(Pos.CENTER_LEFT);
        chip.getStyleClass().add("link-chip");
        if (link.isPending()) chip.getStyleClass().add("pending");
        open(chip, link);

        MenuItem openItem = new MenuItem("Apri nel browser");
        openItem.setOnAction(e -> DesktopIntegration.openUrl(link.getUrl()));
        MenuItem copy = new MenuItem("Copia indirizzo");
        copy.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(link.getUrl());
            Clipboard.getSystemClipboard().setContent(content);
        });
        MenuItem remove = new MenuItem("Rimuovi il link");
        remove.setOnAction(e -> onRemove.run());
        ContextMenu menu = new ContextMenu(openItem, copy, remove);
        chip.setOnContextMenuRequested(e -> menu.show(chip, e.getScreenX(), e.getScreenY()));
        return chip;
    }

    private static void open(Node node, WebLink link) {
        node.getStyleClass().add("clickable");
        node.addEventHandler(MouseEvent.MOUSE_CLICKED, event -> {
            if (event.getButton() != MouseButton.PRIMARY) return;
            DesktopIntegration.openUrl(link.getUrl());
            // Do not also open the editor of the post-it under the icon
            event.consume();
        });
    }

}
