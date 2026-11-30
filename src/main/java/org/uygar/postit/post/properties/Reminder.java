package org.uygar.postit.post.properties;

/**
 * When the desktop notification of a post-it should be shown,
 * expressed in minutes before its deadline.
 */
public enum Reminder {

    NONE(-1, "Nessun promemoria"),
    AT_DEADLINE(0, "Alla scadenza"),
    FIVE_MINUTES(5, "5 minuti prima"),
    FIFTEEN_MINUTES(15, "15 minuti prima"),
    THIRTY_MINUTES(30, "30 minuti prima"),
    ONE_HOUR(60, "1 ora prima"),
    THREE_HOURS(180, "3 ore prima"),
    ONE_DAY(1440, "1 giorno prima");

    public final int minutesBefore;
    private final String label;

    Reminder(int minutesBefore, String label) {
        this.minutesBefore = minutesBefore;
        this.label = label;
    }

    public static Reminder fromMinutes(int minutes) {
        for (Reminder reminder : values())
            if (reminder.minutesBefore == minutes)
                return reminder;
        return minutes < 0 ? NONE : AT_DEADLINE;
    }

    @Override
    public String toString() {
        return label;
    }

}
