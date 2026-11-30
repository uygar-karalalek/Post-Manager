package org.uygar.postit.controllers.post.postit.editor_manager.managers;

import javafx.beans.value.ObservableValue;
import javafx.geometry.Pos;
import javafx.css.PseudoClass;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Box;
import javafx.scene.shape.Rectangle;
import org.uygar.postit.controllers.post.postit.editor_manager.PostItEditorManager;
import org.uygar.postit.post.properties.Colore;

import java.util.EnumMap;
import java.util.Map;

public class EditorColorChangeManager extends EditorManager {

    public static final Colore DEFAULT_EDITOR_COLOR = Colore.GIALLO;
    private static final int RECTANGLE_COLOR_CHOICE_SIZE = 14;
    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private final Map<Colore, Rectangle> selectedChoice = new EnumMap<>(Colore.class);

    public EditorColorChangeManager(PostItEditorManager manager) {
        super(manager);
    }

    @Override
    public void initialize() {
        addPosItColorChoicesAsRectangles();
        initializeRectangleColor();
    }

    public void initializeRectangleColor() {
        getManager().rectangleColor.addListener(this::onPostItColorChange);
        getManager().rectangleColor.set(DEFAULT_EDITOR_COLOR);
    }

    private void onPostItColorChange(ObservableValue<? extends Colore> obs, Colore oldColore, Colore newColore) {
        getManager().getPostItController().postItRectangle.setFill(newColore.postItColor);

        double red = newColore.postItTextColor.getRed() * 255;
        double green = newColore.postItTextColor.getGreen() * 255;
        double blue = newColore.postItTextColor.getBlue() * 255;

        String fieldColor = "-fx-text-fill: rgb(" + red + ", " + green + ", " + blue + "); "
                + "-fx-prompt-text-fill: rgba(" + red + ", " + green + ", " + blue + ", 0.55);";
        getManager().getPostItController().titoloField.setStyle(fieldColor);
        // I DON'T KNOW WHY JAVAFX DOES ALSO AN ALIGNMENT OVERRIDE
        getManager().getPostItController().titoloField.setAlignment(Pos.CENTER);
        getManager().getPostItController().compitoField.setStyle(fieldColor);

        // Labels written on the paper take the ink of the note; inputs keep a light
        // background with dark text (see postit.css), readable on every color
        // Inline styles: they win over the stylesheets of the theme
        getManager().getPostItController().noteContent.lookupAll(".note-label").forEach(node ->
                node.setStyle("-fx-text-fill: " + newColore.getPostItTextColorWebFormat() + ";"));
        getManager().getPostItController().dropHint.setStyle("-fx-text-fill: " + newColore.getPostItTextColorWebFormat()
                + "; -fx-opacity: 0.6;");

        selectedChoice.forEach((colore, swatch) -> swatch.pseudoClassStateChanged(SELECTED, colore == newColore));
    }

    public void addPosItColorChoicesAsRectangles() {
        HBox colorsContainer = new HBox();
        colorsContainer.setMaxHeight(RECTANGLE_COLOR_CHOICE_SIZE);
        colorsContainer.setId("colorsContainer");

        for (Colore choice : Colore.values()) {
            Rectangle postItColorChoice = new Rectangle(RECTANGLE_COLOR_CHOICE_SIZE, RECTANGLE_COLOR_CHOICE_SIZE, choice.postItColor);
            postItColorChoice.getStyleClass().add("color");

            postItColorChoice.setOnMouseClicked(mouseEvent -> getManager().rectangleColor.set(choice));
            Tooltip.install(postItColorChoice, new Tooltip(choice.colorName));
            selectedChoice.put(choice, postItColorChoice);

            VBox colorRectangleWrapper = new VBox();
            colorRectangleWrapper.setId("colorRectangleVBoxWrapper");
            colorRectangleWrapper.getChildren().add(postItColorChoice);

            colorsContainer.getChildren().add(colorRectangleWrapper);
        }

        getManager().getPostItController().coloriTopHBox.getChildren().add(colorsContainer);
    }

}