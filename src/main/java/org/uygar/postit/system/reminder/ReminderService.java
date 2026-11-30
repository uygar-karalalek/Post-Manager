package org.uygar.postit.system.reminder;

import org.uygar.postit.data.database.DatabaseSetup;
import org.uygar.postit.system.notification.Notification;
import org.uygar.postit.system.notification.NotificationCenter;

import java.sql.*;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Watches the deadlines of the post-its and fires a desktop notification when
 * a reminder is due. It runs on its own thread with its own database connection,
 * so it keeps working while the main window is hidden in the background.
 *
 * A reminder is due when "deadline - reminder minutes" has passed. Once shown, the
 * deadline it was shown for is stored in the reminderSent column: changing the
 * deadline therefore re-arms the reminder automatically.
 */
public class ReminderService {

    public interface Listener {
        void onPostItMarkedDone(int postItId);
        void onOpenPost(int postId);
    }

    /** Reminders missed while the app was not running are still shown for this long. */
    private static final Duration GRACE = Duration.ofHours(12);
    private static final Duration SNOOZE = Duration.ofMinutes(10);
    private static final long CHECK_PERIOD_SECONDS = 20;

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM 'alle' HH:mm");

    private final Listener listener;
    private final Map<Integer, LocalDateTime> snoozed = new ConcurrentHashMap<>();
    private ScheduledExecutorService executor;
    private Connection connection;
    private volatile boolean enabled = true;
    private volatile boolean persistent = true;

    public ReminderService(Listener listener) {
        this.listener = listener;
    }

    public synchronized void start() {
        if (executor != null) return;
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "reminders");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::checkSafely, 3, CHECK_PERIOD_SECONDS, TimeUnit.SECONDS);
    }

    public synchronized void stop() {
        if (executor != null) executor.shutdownNow();
        executor = null;
        try {
            if (connection != null) connection.close();
        } catch (SQLException ignored) {
        }
        connection = null;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** Whether reminders stay on screen until dismissed (critical urgency). */
    public void setPersistent(boolean persistent) {
        this.persistent = persistent;
    }

    /** Asks for an immediate check, e.g. right after a post-it has been saved. */
    public void checkSoon() {
        ScheduledExecutorService current = executor;
        if (current != null) current.schedule(this::checkSafely, 1, TimeUnit.SECONDS);
    }

    private void checkSafely() {
        try {
            if (enabled) check();
        } catch (Exception e) {
            System.err.println("Controllo promemoria fallito: " + e.getMessage());
            // Reopen the connection next time, the database may have been replaced
            try {
                if (connection != null) connection.close();
            } catch (SQLException ignored) {
            }
            connection = null;
        }
    }

    private Connection connection() throws SQLException {
        if (connection == null || connection.isClosed()) {
            connection = DriverManager.getConnection(DatabaseSetup.url());
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA busy_timeout = 3000");
            }
        }
        return connection;
    }

    private synchronized void check() throws SQLException {
        LocalDateTime now = LocalDateTime.now();

        for (DueReminder reminder : pendingReminders()) {
            LocalDateTime fireAt = reminder.deadline.minusMinutes(reminder.minutesBefore);
            boolean due = !now.isBefore(fireAt);
            boolean stillRelevant = now.isBefore(reminder.deadline.plus(GRACE));
            if (due && stillRelevant) {
                markSent(reminder);
                notifyReminder(reminder, now);
            } else if (due) {
                markSent(reminder); // too old, silently skip it
            }
        }

        snoozed.forEach((postItId, until) -> {
            if (!now.isBefore(until)) {
                snoozed.remove(postItId);
                try {
                    DueReminder reminder = loadReminder(postItId);
                    if (reminder != null) notifyReminder(reminder, now);
                } catch (SQLException e) {
                    System.err.println("Promemoria posticipato non disponibile: " + e.getMessage());
                }
            }
        });
    }

    private static final String SELECT = "SELECT pi.id, pi.title, pi.text, pi.endDate, pi.reminder, pi.priority, " +
            "p.id AS postId, p.name AS postName FROM postit pi JOIN post p ON pi.postId = p.id ";

    private List<DueReminder> pendingReminders() throws SQLException {
        String sql = SELECT + "WHERE (pi.done IS NULL OR pi.done <> 'true') AND pi.reminder >= 0 " +
                "AND (pi.reminderSent IS NULL OR pi.reminderSent <> pi.endDate)";
        List<DueReminder> result = new ArrayList<>();
        try (Statement statement = connection().createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            while (resultSet.next()) result.add(DueReminder.from(resultSet));
        }
        return result;
    }

    private DueReminder loadReminder(int postItId) throws SQLException {
        String sql = SELECT + "WHERE pi.id = ? AND (pi.done IS NULL OR pi.done <> 'true')";
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            statement.setInt(1, postItId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? DueReminder.from(resultSet) : null;
            }
        }
    }

    private void markSent(DueReminder reminder) throws SQLException {
        try (PreparedStatement statement = connection().prepareStatement(
                "UPDATE postit SET reminderSent = endDate WHERE id = ?")) {
            statement.setInt(1, reminder.postItId);
            statement.executeUpdate();
        }
    }

    private void markDone(int postItId) {
        try (PreparedStatement statement = connection().prepareStatement(
                "UPDATE postit SET done = 'true' WHERE id = ?")) {
            statement.setInt(1, postItId);
            statement.executeUpdate();
        } catch (SQLException e) {
            System.err.println("Impossibile segnare il post-it come fatto: " + e.getMessage());
            return;
        }
        listener.onPostItMarkedDone(postItId);
    }

    private void notifyReminder(DueReminder reminder, LocalDateTime now) {
        Notification notification = new Notification(reminder.title(), describe(reminder, now))
                .urgent(persistent || reminder.deadline.isBefore(now))
                .onClick(() -> listener.onOpenPost(reminder.postId))
                .action("done", "Fatto", () -> {
                    synchronized (this) {
                        markDone(reminder.postItId);
                    }
                })
                .action("snooze", "Posticipa 10 min",
                        () -> snoozed.put(reminder.postItId, LocalDateTime.now().plus(SNOOZE)));
        NotificationCenter.show(notification);
    }

    static String describe(DueReminder reminder, LocalDateTime now) {
        String when;
        if (reminder.deadline.isBefore(now))
            when = "Scaduto " + formatDeadline(reminder.deadline, now);
        else
            when = "Scade " + formatDeadline(reminder.deadline, now)
                    + " (tra " + formatDuration(Duration.between(now, reminder.deadline)) + ")";

        String text = reminder.text == null ? "" : reminder.text.strip();
        if (text.length() > 140) text = text.substring(0, 137) + "...";
        return reminder.postName + " · " + when + (text.isEmpty() ? "" : "\n" + text);
    }

    static String formatDeadline(LocalDateTime deadline, LocalDateTime now) {
        LocalDate day = deadline.toLocalDate();
        if (day.equals(now.toLocalDate())) return "oggi alle " + deadline.format(TIME);
        if (day.equals(now.toLocalDate().plusDays(1))) return "domani alle " + deadline.format(TIME);
        if (day.equals(now.toLocalDate().minusDays(1))) return "ieri alle " + deadline.format(TIME);
        return "il " + deadline.format(DATE_TIME);
    }

    static String formatDuration(Duration duration) {
        long minutes = Math.max(1, (duration.getSeconds() + 59) / 60);
        if (minutes < 60) return minutes + " min";
        long hours = minutes / 60;
        if (hours < 24) return hours + (hours == 1 ? " ora" : " ore");
        long days = hours / 24;
        return days + (days == 1 ? " giorno" : " giorni");
    }

    static class DueReminder {
        int postItId, postId, minutesBefore, priority;
        String title, text, postName;
        LocalDateTime deadline;

        static DueReminder from(ResultSet resultSet) throws SQLException {
            DueReminder reminder = new DueReminder();
            reminder.postItId = resultSet.getInt("id");
            reminder.postId = resultSet.getInt("postId");
            reminder.minutesBefore = Math.max(0, resultSet.getInt("reminder"));
            reminder.priority = resultSet.getInt("priority");
            reminder.title = resultSet.getString("title");
            reminder.text = resultSet.getString("text");
            reminder.postName = resultSet.getString("postName");
            reminder.deadline = LocalDateTime.parse(resultSet.getString("endDate"));
            return reminder;
        }

        String title() {
            String name = title == null || title.isBlank() ? "Post-it" : title.strip();
            return "⏰ " + name;
        }
    }

}
