package org.uygar.postit.system.notification;

public interface Notifier {

    /**
     * Shows the notification. Implementations must not block the caller:
     * action callbacks are invoked later, on a background thread.
     */
    void show(Notification notification);

    /**
     * Human readable name of the mechanism, shown in the settings.
     */
    String describe();

}
