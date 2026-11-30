package org.uygar.postit.system;

import org.uygar.postit.system.notification.Notification;
import org.uygar.postit.system.notification.Notifier;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.net.URL;

/**
 * Icon in the system tray / notification area (Windows, KDE, XFCE, Cinnamon, ...).
 *
 * GNOME Shell does not show legacy tray icons, so there the icon is not installed:
 * the application is reachable again through its launcher instead (see {@link SingleInstance}).
 */
public class TrayIntegration implements Notifier {

    private TrayIcon trayIcon;
    private Notification lastNotification;

    public static boolean isUsable() {
        String desktop = String.valueOf(System.getenv("XDG_CURRENT_DESKTOP")).toUpperCase();
        if (AppPaths.os() == AppPaths.OS.LINUX && desktop.contains("GNOME")) return false;
        try {
            return !GraphicsEnvironment.isHeadless() && SystemTray.isSupported();
        } catch (Throwable e) {
            return false;
        }
    }

    public boolean install(Runnable onOpen, Runnable onNewPost, Runnable onQuit) {
        if (!isUsable()) return false;
        try {
            URL iconUrl = TrayIntegration.class.getResource("/org/uygar/images/app_icon_32.png");
            Image image = Toolkit.getDefaultToolkit().getImage(iconUrl);

            PopupMenu menu = new PopupMenu();
            menu.add(menuItem("Apri Post Manager", onOpen));
            menu.add(menuItem("Nuovo post...", onNewPost));
            menu.addSeparator();
            menu.add(menuItem("Esci", onQuit));

            trayIcon = new TrayIcon(image, AppPaths.APP_NAME, menu);
            trayIcon.setImageAutoSize(true);
            trayIcon.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON1) onOpen.run();
                }
            });
            // Clicking the balloon opens what the last notification was about
            trayIcon.addActionListener(e -> {
                if (lastNotification != null && lastNotification.getOnClick() != null)
                    lastNotification.getOnClick().run();
                else onOpen.run();
            });
            SystemTray.getSystemTray().add(trayIcon);
            return true;
        } catch (Throwable e) {
            System.err.println("Icona nella system tray non disponibile: " + e.getMessage());
            trayIcon = null;
            return false;
        }
    }

    private MenuItem menuItem(String label, Runnable action) {
        MenuItem item = new MenuItem(label);
        item.addActionListener(e -> action.run());
        return item;
    }

    public boolean isInstalled() {
        return trayIcon != null;
    }

    public void remove() {
        if (trayIcon != null) {
            SystemTray.getSystemTray().remove(trayIcon);
            trayIcon = null;
        }
    }

    @Override
    public void show(Notification notification) {
        if (trayIcon == null) return;
        lastNotification = notification;
        trayIcon.displayMessage(notification.getTitle(), notification.getBody(),
                notification.isUrgent() ? TrayIcon.MessageType.WARNING : TrayIcon.MessageType.INFO);
    }

    @Override
    public String describe() {
        return "Notifiche della system tray";
    }

}
