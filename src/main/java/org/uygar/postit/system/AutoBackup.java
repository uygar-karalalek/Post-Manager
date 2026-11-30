package org.uygar.postit.system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Copies the database (all post-its and documents) into "backups/automatici/" in the data folder:
 * when the app starts and then every {@link #EVERY_MINUTES} minutes, but only if something changed
 * since the last copy. Works on its own connection in the background, so the window never waits.
 *
 * Kept: every copy of the last 2 days, then one per day for 60 days, then one per month.
 * To restore one: close the app and copy it over post.db (after keeping a copy of post.db).
 */
public final class AutoBackup {

    static final long EVERY_MINUTES = 30;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final String PREFIX = "post-", SUFFIX = ".db";

    private static volatile FileTime lastCopied;

    private AutoBackup() {
    }

    public static Path folder() {
        return AppPaths.dataDir().resolve("backups").resolve("automatici");
    }

    public static void start() {
        Thread thread = new Thread(AutoBackup::run, "auto-backup");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    private static void run() {
        try {
            Thread.sleep(20_000); // after the start-up work
        } catch (InterruptedException e) {
            return;
        }
        while (true) {
            try {
                backupIfChanged();
            } catch (Throwable e) {
                System.err.println("Backup automatico non riuscito: " + e);
            }
            try {
                Thread.sleep(EVERY_MINUTES * 60_000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** @return the new copy, or null if nothing changed since the last one */
    public static synchronized Path backupIfChanged() throws Exception {
        Path db = AppPaths.databaseFile();
        if (!Files.isRegularFile(db)) return null;
        FileTime changed = lastChange(db);
        Path folder = folder();
        Files.createDirectories(folder);
        if (lastCopied == null) {
            // First run: the newest existing copy tells whether the database changed since
            Optional<Path> newest = copies(folder).stream().max(Comparator.naturalOrder());
            if (newest.isPresent()) lastCopied = Files.getLastModifiedTime(newest.get());
        }
        if (lastCopied != null && changed.compareTo(lastCopied) <= 0) return null;

        Path target = folder.resolve(PREFIX + LocalDateTime.now().format(STAMP) + SUFFIX);
        Path partial = folder.resolve(target.getFileName() + ".parziale");
        Files.deleteIfExists(partial);
        // SQLite's own backup: a consistent copy even while the app is writing
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(60);
            statement.executeUpdate("backup to \"" + partial.toAbsolutePath() + "\"");
        }
        if (Files.size(partial) == 0) {
            Files.deleteIfExists(partial);
            throw new IOException("copia vuota");
        }
        Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE);
        lastCopied = Files.getLastModifiedTime(target);
        prune(folder);
        return target;
    }

    private static FileTime lastChange(Path db) throws IOException {
        FileTime time = Files.getLastModifiedTime(db);
        for (String extra : new String[]{"-wal", "-journal"}) {
            Path side = db.resolveSibling(db.getFileName() + extra);
            if (Files.exists(side)) {
                FileTime sideTime = Files.getLastModifiedTime(side);
                if (sideTime.compareTo(time) > 0) time = sideTime;
            }
        }
        return time;
    }

    static List<Path> copies(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return List.of();
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(p -> stamp(p) != null).sorted().collect(Collectors.toList());
        }
    }

    private static LocalDateTime stamp(Path file) {
        String name = file.getFileName().toString();
        if (!name.startsWith(PREFIX) || !name.endsWith(SUFFIX)) return null;
        try {
            return LocalDateTime.parse(name.substring(PREFIX.length(), name.length() - SUFFIX.length()), STAMP);
        } catch (Exception e) {
            return null;
        }
    }

    /** Thins out old copies; the newest copy of each day / month is the one kept. */
    static void prune(Path folder) throws IOException {
        LocalDateTime now = LocalDateTime.now();
        List<Path> all = new ArrayList<>(copies(folder));
        Collections.reverse(all); // newest first
        Set<String> daysKept = new HashSet<>(), monthsKept = new HashSet<>();
        for (int i = 0; i < all.size(); i++) {
            Path copy = all.get(i);
            LocalDateTime time = stamp(copy);
            boolean keep;
            if (i < 5 || time.isAfter(now.minusDays(2))) keep = true;
            else if (time.isAfter(now.minusDays(60))) keep = daysKept.add(time.toLocalDate().toString());
            else keep = monthsKept.add(time.getYear() + "-" + time.getMonthValue());
            if (keep) {
                daysKept.add(time.toLocalDate().toString());
                monthsKept.add(time.getYear() + "-" + time.getMonthValue());
            } else {
                Files.deleteIfExists(copy);
            }
        }
    }
}
