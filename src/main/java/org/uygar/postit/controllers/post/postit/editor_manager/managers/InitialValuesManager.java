package org.uygar.postit.controllers.post.postit.editor_manager.managers;

import javafx.scene.control.SpinnerValueFactory;
import org.uygar.postit.controllers.post.postit.editor_manager.PostItEditorManager;
import org.uygar.postit.post.properties.Reminder;

import java.util.stream.IntStream;

public class InitialValuesManager extends EditorManager {

    public static final int MAX_PRIORITY = 10;
    public static final int MIN_PRIORITY = 1;

    public InitialValuesManager(PostItEditorManager manager) {
        super(manager);
    }

    @Override
    public void initialize() {
        this.getManager().getPostItController().prioritySpinner.setValueFactory(
                new SpinnerValueFactory.IntegerSpinnerValueFactory(MIN_PRIORITY, MAX_PRIORITY));
        this.getManager().getPostItController().reminderChoice.getItems().setAll(Reminder.values());
        this.getManager().getPostItController().reminderChoice.setValue(Reminder.AT_DEADLINE);
    }

    public static boolean isPriorityValid(Integer priority) {
        return priority != null && (priority >= MIN_PRIORITY && priority <= MAX_PRIORITY);
    }

}