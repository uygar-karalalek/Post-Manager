package org.uygar.postit.system.notification;

import java.io.IOException;

/**
 * Notification Center on macOS through AppleScript. AppleScript notifications
 * cannot carry buttons, so the actions are available from the app itself.
 */
public class MacNotifier implements Notifier {

    @Override
    public void show(Notification notification) {
        String script = "display notification " + quote(notification.getBody())
                + " with title " + quote("Post Manager")
                + " subtitle " + quote(notification.getTitle())
                + (notification.isUrgent() ? " sound name \"Glass\"" : "");
        try {
            new ProcessBuilder("osascript", "-e", script).start();
        } catch (IOException e) {
            System.err.println("osascript non disponibile: " + e.getMessage());
        }
    }

    private static String quote(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    @Override
    public String describe() {
        return "Centro notifiche di macOS";
    }

}
