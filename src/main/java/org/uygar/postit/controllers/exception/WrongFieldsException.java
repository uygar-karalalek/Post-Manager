package org.uygar.postit.controllers.exception;

import javafx.scene.control.Alert;
import org.uygar.postit.controllers.application.utils.Dialogs;

public class WrongFieldsException extends Exception {

    private final WindowCoordinatesContainer coordinatesManager;

    public WrongFieldsException(String message, WindowCoordinatesContainer coordinatesManager) {
        super(message);
        this.coordinatesManager = coordinatesManager;
        coordinatesManager.centerBasedOnAlertAndFatherWindowDimensions();
        showExceptionMessage();
    }

    private void showExceptionMessage() {
        showExceptionMessage(coordinatesManager.getWindowX(), coordinatesManager.getWindowY());
    }

    private void showExceptionMessage(double x, double y) {
        Alert alert = Dialogs.build(Alert.AlertType.ERROR, null, "Attenzione!", "Controlla i campi", this.getMessage());
        alert.setX(x);
        alert.setY(y);
        alert.showAndWait();
    }

    public static void throwWrongFieldExceptionIf(boolean condition, String message,
                                           WindowCoordinatesContainer errorViewCordinates) throws WrongFieldsException {
        if (condition)
            throw new WrongFieldsException(message, errorViewCordinates);
    }

}