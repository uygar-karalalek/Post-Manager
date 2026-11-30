package org.uygar.postit.system;

import javafx.application.Platform;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Notices when the window stops responding (the JavaFX thread is stuck) and writes what every
 * thread was doing to "blocchi/" in the data folder, so the cause of a freeze can be found
 * even if the app then has to be force-quit.
 */
public final class FreezeWatchdog {

    private static final long CHECK_MS = 2000, STUCK_MS = 8000;
    private static volatile long lastAnswer = System.currentTimeMillis();
    private static volatile boolean waiting;

    private FreezeWatchdog() {
    }

    public static void start() {
        Thread thread = new Thread(FreezeWatchdog::run, "freeze-watchdog");
        thread.setDaemon(true);
        thread.start();
    }

    private static void run() {
        boolean reported = false;
        while (true) {
            try {
                Thread.sleep(CHECK_MS);
            } catch (InterruptedException e) {
                return;
            }
            if (!waiting) {
                waiting = true;
                Platform.runLater(() -> {
                    lastAnswer = System.currentTimeMillis();
                    waiting = false;
                });
            }
            long stuck = System.currentTimeMillis() - lastAnswer;
            if (stuck > STUCK_MS && !reported) {
                reported = true;
                report(stuck);
            } else if (stuck <= STUCK_MS) {
                reported = false;
            }
        }
    }

    private static void report(long stuckMs) {
        StringBuilder out = new StringBuilder("Post Manager bloccato da " + stuckMs / 1000 + " s - "
                + LocalDateTime.now() + "\n\n");
        for (ThreadInfo info : ManagementFactory.getThreadMXBean().dumpAllThreads(true, true)) {
            out.append('"').append(info.getThreadName()).append("\" ").append(info.getThreadState());
            if (info.getLockName() != null) out.append(" on ").append(info.getLockName());
            if (info.getLockOwnerName() != null) out.append(" owned by \"").append(info.getLockOwnerName()).append('"');
            out.append('\n');
            for (StackTraceElement element : info.getStackTrace()) out.append("    at ").append(element).append('\n');
            out.append('\n');
        }
        try {
            Path folder = AppPaths.dataDir().resolve("blocchi");
            Files.createDirectories(folder);
            Path file = folder.resolve("blocco-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt");
            Files.writeString(file, out, StandardCharsets.UTF_8);
            System.err.println("Post Manager non risponde: dettagli in " + file);
        } catch (IOException e) {
            System.err.println("Post Manager non risponde (impossibile scrivere i dettagli): " + e);
        }
    }
}
