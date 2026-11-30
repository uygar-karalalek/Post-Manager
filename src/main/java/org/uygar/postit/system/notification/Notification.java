package org.uygar.postit.system.notification;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A desktop notification, independent from the way the host OS shows it.
 */
public class Notification {

    public static class Action {
        public final String id;
        public final String label;
        public final Runnable handler;

        public Action(String id, String label, Runnable handler) {
            this.id = id;
            this.label = label;
            this.handler = handler;
        }
    }

    private final String title;
    private final String body;
    private boolean urgent;
    private Runnable onClick;
    private final List<Action> actions = new ArrayList<>();

    public Notification(String title, String body) {
        this.title = title;
        this.body = body;
    }

    public Notification urgent(boolean urgent) {
        this.urgent = urgent;
        return this;
    }

    public Notification onClick(Runnable onClick) {
        this.onClick = onClick;
        return this;
    }

    public Notification action(String id, String label, Runnable handler) {
        this.actions.add(new Action(id, label, handler));
        return this;
    }

    public String getTitle() {
        return title;
    }

    public String getBody() {
        return body;
    }

    public boolean isUrgent() {
        return urgent;
    }

    public Runnable getOnClick() {
        return onClick;
    }

    public List<Action> getActions() {
        return Collections.unmodifiableList(actions);
    }

    void fire(String actionId) {
        if (actionId == null) return;
        if (actionId.equals("default")) {
            if (onClick != null) onClick.run();
            return;
        }
        actions.stream().filter(action -> action.id.equals(actionId)).findFirst()
                .ifPresent(action -> action.handler.run());
    }

}
