package org.uygar.postit.post.viewers.post.post_button;

import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import org.uygar.postit.post.Post;

import java.util.Locale;

/**
 * A post in the sidebar: a colored monogram (the same color every time, to recognize the
 * post at a glance), the name and how many post-its are still to do or expired.
 */
public class PostButton extends HBox {

    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private static final String[] PALETTE = {"#e0605e", "#3a6ee0", "#2c9460", "#9b72e0", "#d9822b",
            "#3fb7c4", "#c2447c", "#5b6b85", "#7a9a2e", "#b8742a"};

    private final Post post;
    private final Label avatar = new Label();
    private final Label name = new Label();
    private final Label todo = new Label();
    private final Label expired = new Label();
    private final Label shortcut = new Label();

    public PostButton(Post post) {
        this.post = post;
        getStyleClass().add("post-row");
        setAlignment(Pos.CENTER_LEFT);
        setSpacing(10);

        avatar.getStyleClass().add("post-avatar");
        avatar.setMinSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        StackPane avatarBox = new StackPane(avatar);

        name.getStyleClass().add("post-row-name");
        name.textProperty().bind(post.nameProperty());
        name.setMaxWidth(Double.MAX_VALUE);
        name.setMinWidth(0);
        HBox.setHgrow(name, Priority.ALWAYS);

        todo.getStyleClass().add("post-row-count");
        expired.getStyleClass().add("post-row-expired");
        shortcut.getStyleClass().add("post-row-shortcut");
        for (Label label : new Label[]{todo, expired, shortcut}) {
            label.setMinWidth(Region.USE_PREF_SIZE);
            label.managedProperty().bind(label.visibleProperty());
        }

        getChildren().addAll(avatarBox, name, expired, todo, shortcut);
        post.nameProperty().addListener((obs, oldName, newName) -> updateAvatar());
        updateAvatar();
        setCounts(0, 0);
        setShortcut(0);
    }

    private void updateAvatar() {
        String text = post.getName() == null ? "" : post.getName().strip();
        avatar.setText(text.isEmpty() ? "?" : text.substring(0, 1).toUpperCase(Locale.ROOT));
        avatar.setStyle("-fx-background-color: " + colorOf(post) + ";");
    }

    /** The color of a post, stable across restarts (it only depends on its id). */
    public static String colorOf(Post post) {
        return PALETTE[Math.floorMod(post.getId() * 7 + 3, PALETTE.length)];
    }

    private int shortcutNumber;

    public void setCounts(int todoCount, int expiredCount) {
        todo.setText(String.valueOf(todoCount));
        todo.setVisible(todoCount > 0);
        expired.setText("! " + expiredCount);
        expired.setVisible(expiredCount > 0);
        Tooltip.install(this, new Tooltip(post.getName() + "\n"
                + (todoCount == 0 ? "Niente da fare" : todoCount + " post-it da fare")
                + (expiredCount > 0 ? " · " + expiredCount + " scaduti" : "")
                + (shortcutNumber > 0 && shortcutNumber <= 9 ? "\nCtrl+" + shortcutNumber : "")));
    }

    /** Shows "Ctrl+N" next to the first nine posts. */
    public void setShortcut(int number) {
        shortcutNumber = number;
        shortcut.setVisible(false);
    }

    public void setSelected(boolean selected) {
        pseudoClassStateChanged(SELECTED, selected);
    }

    public Post getPost() {
        return post;
    }

}
