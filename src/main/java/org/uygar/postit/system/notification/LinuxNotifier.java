package org.uygar.postit.system.notification;

import org.uygar.postit.system.AppPaths;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Native notifications through the freedesktop notification daemon
 * (GNOME Shell, KDE Plasma, XFCE, ...) using libnotify's notify-send.
 * Buttons are supported through "--action", whose chosen id is printed
 * on stdout once the user interacts with the notification.
 */
public class LinuxNotifier implements Notifier {

    public static boolean isAvailable() {
        try {
            Process process = new ProcessBuilder("notify-send", "--version").redirectErrorStream(true).start();
            return process.waitFor() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void show(Notification notification) {
        List<String> command = new ArrayList<>();
        command.add("notify-send");
        command.add("--app-name=" + AppPaths.APP_NAME);
        if (Files.exists(AppPaths.iconFile()))
            command.add("--icon=" + AppPaths.iconFile().toAbsolutePath());
        command.add("--urgency=" + (notification.isUrgent() ? "critical" : "normal"));
        // Lets GNOME group the notification under the installed launcher
        command.add("--hint=string:desktop-entry:" + AppPaths.APP_ID);

        boolean interactive = notification.getOnClick() != null || !notification.getActions().isEmpty();
        if (notification.getOnClick() != null)
            command.add("--action=default=Apri");
        for (Notification.Action action : notification.getActions())
            command.add("--action=" + action.id + "=" + action.label);

        command.add(notification.getTitle());
        command.add(notification.getBody());

        Thread thread = new Thread(() -> run(command, notification, interactive), "notify-send");
        thread.setDaemon(true);
        thread.start();
    }

    private void run(List<String> command, Notification notification, boolean interactive) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (!interactive) {
                process.waitFor();
                return;
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String chosen = reader.readLine();
                if (chosen != null) notification.fire(chosen.trim());
            }
            process.waitFor();
        } catch (IOException e) {
            System.err.println("notify-send non disponibile: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public String describe() {
        return "Notifiche del desktop (notify-send)";
    }

}
