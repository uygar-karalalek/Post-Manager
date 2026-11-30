package org.uygar.postit.controllers.post.postit.editor_manager.managers;

import org.uygar.postit.Main;
import org.uygar.postit.controllers.post.postit.PostItUtils;
import org.uygar.postit.controllers.post.postit.editor_manager.PostItEditorManager;
import org.uygar.postit.post.PostIt;
import org.uygar.postit.post.properties.Reminder;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import static org.uygar.postit.data.query_utils.QueryUtils.tryCreateNewPostItOnDB;
import static org.uygar.postit.data.query_utils.QueryUtils.tryModifyPostItOnDB;

public class EditorDataManager extends EditorManager {

    public EditorDataManager(PostItEditorManager manager) {
        super(manager);
    }

    @Override
    public void initialize() {
        loadValuesIfModifying();
    }

    private void loadValuesIfModifying() {
        if (!getManager().getPostItController().modifying) {
            loadDefaultValues();
            return;
        }
        PostIt loadedPostIt = getManager().getPostItController().loadedPostIt;

        getManager().rectangleColor.set(loadedPostIt.getColore());

        getManager().getPostItController().rimuoviBtn.setDisable(false);
        getManager().getPostItController().titoloField.setText(loadedPostIt.getTitolo());
        getManager().getPostItController().compitoField.setText(loadedPostIt.getTesto());
        getManager().getPostItController().dataField.setValue(loadedPostIt.getDataScadenza().toLocalDate());
        getManager().getPostItController().oraField.setText(String.format("%02d", loadedPostIt.getDataScadenza().getHour()));
        getManager().getPostItController().minutoField.setText(String.format("%02d", loadedPostIt.getDataScadenza().getMinute()));
        if (InitialValuesManager.isPriorityValid(loadedPostIt.getPriority()))
            getManager().getPostItController().prioritySpinner.getValueFactory().setValue(loadedPostIt.getPriority());
        getManager().getPostItController().reminderChoice.setValue(Reminder.fromMinutes(loadedPostIt.getReminder()));
    }

    // A new post-it is due in a couple of hours, or tomorrow morning if it is already late
    private void loadDefaultValues() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime due = now.getHour() < 20 ? now.plusHours(2).truncatedTo(ChronoUnit.HOURS)
                : now.toLocalDate().plusDays(1).atTime(9, 0);
        getManager().getPostItController().dataField.setValue(due.toLocalDate());
        getManager().getPostItController().oraField.setText(String.format("%02d", due.getHour()));
        getManager().getPostItController().minutoField.setText("00");
        getManager().getPostItController().prioritySpinner.getValueFactory().setValue(5);
        getManager().getPostItController().reminderChoice.setValue(Reminder.fromMinutes(Main.defaultReminderMinutes()));
    }

    public boolean trySavePostIt(PostIt postIt) {
        boolean operationSucceed;
        if (getManager().getPostItController().modifying) {
            if (operationSucceed = tryModifyPostItOnDB(getManager().getPostItController().miner, postIt)) {
                PostItUtils.copyFirstToSecond(postIt, getManager().getPostItController().loadedPostIt);
                // The new values may change its place in the order or in the filters
                getManager().getPostItController().postItGrid.refreshView();
            }
        } else {
            if (operationSucceed = tryCreateNewPostItOnDB(getManager().getPostItController().miner, postIt)) {
                getManager().getPostItController().postItGrid.add(postIt);
            }
        }
        return operationSucceed;
    }

}