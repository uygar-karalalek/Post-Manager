package org.uygar.postit.controllers.post.postit;

import org.uygar.postit.post.PostIt;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Optional;

import static java.lang.Integer.parseInt;

public class PostItUtils {

    public static final int MAX_TITLE_LENGTH = 100;

    public static void copyFirstToSecond(PostIt first, PostIt second) {
        second.setId(first.getId());
        second.setColore(first.getColore());
        second.setTitolo(first.getTitolo());
        second.setPriority(first.getPriority());
        second.setDataScadenza(first.getDataScadenza());
        second.setColore(first.getColore());
        second.setTesto(first.getTesto());
        second.setReminder(first.getReminder());
        second.setAttachmentCount(first.getAttachmentCount());
    }

    /** @return a message describing what is wrong in the editor, if anything */
    public static Optional<String> validate(PostItController controller) {
        if (controller.titoloField.getText() == null || controller.titoloField.getText().isBlank())
            return Optional.of("Dai un titolo al post-it.");
        if (controller.titoloField.getText().length() > MAX_TITLE_LENGTH)
            return Optional.of("Il titolo può avere al massimo " + MAX_TITLE_LENGTH + " caratteri.");
        if (controller.dataField.getValue() == null)
            return Optional.of("Scegli la data di scadenza.");
        if (!isNumberBetween(controller.oraField.getText(), 0, 23))
            return Optional.of("L'ora deve essere un numero da 0 a 23.");
        if (!isNumberBetween(controller.minutoField.getText(), 0, 59))
            return Optional.of("I minuti devono essere un numero da 0 a 59.");
        return Optional.empty();
    }

    // An editable spinner only commits the typed text on ENTER: read it anyway
    private static void commitTypedPriority(PostItController controller) {
        try {
            Integer typed = controller.prioritySpinner.getValueFactory().getConverter()
                    .fromString(controller.prioritySpinner.getEditor().getText().trim());
            if (typed != null) controller.prioritySpinner.getValueFactory().setValue(typed);
        } catch (Exception ignored) {
            // not a number: keep the last valid value
        }
    }

    private static boolean isNumberBetween(String text, int min, int max) {
        try {
            int value = parseInt(text.trim());
            return value >= min && value <= max;
        } catch (Exception e) {
            return false;
        }
    }

    public static Optional<PostIt> getPostItFromControllerWhenModifying(PostItController postItController) {
        Optional<PostIt> returned;
        try {
            // in this line we get postIt with values that you specify when create a completely new postIt
            // that is, without id and creation date, that in this case I fill if postIt data is valid.
            returned = getPostItFromControllerWhenCreating(postItController);
            if (returned.isPresent()) {
                returned.get().setId(postItController.loadedPostIt.getId());
                returned.get().setDataCreazione(postItController.loadedPostIt.getDataCreazione());
            }
        } catch (Exception e) {
            returned = Optional.empty();
        }
        return returned;
    }

    public static Optional<PostIt> getPostItFromControllerWhenCreating(PostItController postItController) {
        try {
            PostIt postIt = PostIt.empty();

            postIt.setTitolo(postItController.titoloField.getText());
            postIt.setTesto(postItController.compitoField.getText() == null ? "" : postItController.compitoField.getText());
            postIt.setPostFatherId(postItController.postItGrid.getPostItOrganizer().getFatherPost().getId());

            postIt.setDataCreazione(LocalDateTime.now());
            postIt.setDataScadenza(LocalDateTime.of(postItController.dataField.getValue(),
                    LocalTime.of(parseInt(postItController.oraField.getText().trim()),
                            parseInt(postItController.minutoField.getText().trim()))));

            postIt.setColore(postItController.postItEditorManager.rectangleColor.get());
            commitTypedPriority(postItController);
            postIt.setPriority(postItController.prioritySpinner.getValue());
            postIt.setReminder(postItController.reminderChoice.getValue().minutesBefore);
            return Optional.of(postIt);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

}