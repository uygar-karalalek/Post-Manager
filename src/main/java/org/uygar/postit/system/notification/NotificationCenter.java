package org.uygar.postit.system.notification;

import org.uygar.postit.system.AppPaths;
import org.uygar.postit.system.TrayIntegration;

/**
 * Picks the best way the running OS offers to show a notification.
 */
public final class NotificationCenter {

    private static Notifier notifier;

    private NotificationCenter() {
    }

    public static synchronized void init(TrayIntegration tray) {
        if (AppPaths.os() == AppPaths.OS.LINUX && LinuxNotifier.isAvailable())
            notifier = new LinuxNotifier();
        else if (AppPaths.os() == AppPaths.OS.MAC)
            notifier = new MacNotifier();
        else if (tray != null && tray.isInstalled())
            notifier = tray;
        else
            notifier = new PopupNotifier();
        System.out.println("Notifiche: " + notifier.describe());
    }

    public static synchronized Notifier get() {
        if (notifier == null) init(null);
        return notifier;
    }

    public static void show(Notification notification) {
        get().show(notification);
    }

}
