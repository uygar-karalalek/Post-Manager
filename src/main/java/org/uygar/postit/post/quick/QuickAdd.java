package org.uygar.postit.post.quick;

import org.uygar.postit.post.properties.Colore;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a post-it written in one line, e.g. "domani 14:30 !8 #rosso Chiamare Luca // portare i fogli":
 * when (oggi, domani, lunedì, 12/10, 12 ott, tra 3 giorni, alle 9, 14:30), priority (!1..!10, !, !!, !!!),
 * color (#rosso, #verde...) and, after "//", the text. Everything else is the title.
 */
public final class QuickAdd {

    public static final class Result {
        public final String title;
        public final String text;
        public final LocalDateTime due;
        public final boolean dueGiven;
        public final int priority;
        public final boolean priorityGiven;
        public final Colore colore;

        Result(String title, String text, LocalDateTime due, boolean dueGiven, int priority, boolean priorityGiven, Colore colore) {
            this.title = title;
            this.text = text;
            this.due = due;
            this.dueGiven = dueGiven;
            this.priority = priority;
            this.priorityGiven = priorityGiven;
            this.colore = colore;
        }

        /** "domani 14:30 · P8 · rosso", shown while typing. */
        public String describe(LocalDateTime now) {
            List<String> parts = new ArrayList<>();
            parts.add((dueGiven ? "" : "scadenza: ") + describeDay(due, now));
            if (priorityGiven) parts.add("P" + priority);
            if (colore != null) parts.add(colore.name().toLowerCase(Locale.ROOT).replace('_', ' '));
            if (!text.isEmpty()) parts.add("+ testo");
            return String.join(" · ", parts);
        }
    }

    private static final Map<String, Colore> COLORS = Map.ofEntries(
            Map.entry("rosso", Colore.ROSSO), Map.entry("red", Colore.ROSSO),
            Map.entry("arancione", Colore.ARANCIONE), Map.entry("orange", Colore.ARANCIONE),
            Map.entry("giallo", Colore.GIALLO), Map.entry("yellow", Colore.GIALLO),
            Map.entry("verde", Colore.VERDE), Map.entry("green", Colore.VERDE),
            Map.entry("cyan", Colore.CYAN), Map.entry("azzurro", Colore.AZZURRO),
            Map.entry("celeste", Colore.AZZURRO), Map.entry("blu", Colore.BLU), Map.entry("blue", Colore.BLU),
            Map.entry("viola", Colore.VIOLA), Map.entry("purple", Colore.VIOLA));

    // Only abbreviations that are not also common words ("mar" is the sea, "dom" a name...)
    private static final String[][] WEEKDAYS = {
            {"lunedì", "lunedi", "lun", "monday"}, {"martedì", "martedi", "tuesday"},
            {"mercoledì", "mercoledi", "mer", "wednesday"}, {"giovedì", "giovedi", "gio", "thursday"},
            {"venerdì", "venerdi", "ven", "friday"}, {"sabato", "sab", "saturday"},
            {"domenica", "sunday"}};

    private static final String[] MONTHS = {"gen", "feb", "mar", "apr", "mag", "giu", "lug", "ago", "set", "ott", "nov", "dic"};

    private static final Pattern TIME = Pattern.compile("(?i)^(\\d{1,2})[:.](\\d{2})$|^(\\d{1,2})h$");
    private static final Pattern NUMERIC_DATE = Pattern.compile("^(\\d{1,2})[/.](\\d{1,2})(?:[/.](\\d{2,4}))?$");
    private static final Pattern PRIORITY = Pattern.compile("^!(10|[1-9])$|^(!{1,3})$");
    private static final Pattern RELATIVE = Pattern.compile("(?i)^\\+(\\d{1,3})([gdhw])$");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ITALIAN);

    private QuickAdd() {
    }

    public static Result parse(String input, LocalDateTime now) {
        String line = input == null ? "" : input.strip();
        String text = "";
        int split = line.indexOf("//");
        if (split >= 0) {
            text = line.substring(split + 2).strip();
            line = line.substring(0, split).strip();
        }

        String[] words = line.isEmpty() ? new String[0] : line.split("\\s+");
        boolean[] used = new boolean[words.length];
        LocalDate day = null;
        LocalTime time = null;
        LocalDateTime exact = null;
        Integer priority = null;
        Colore colore = null;

        for (int i = 0; i < words.length; i++) {
            String word = words[i];
            String lower = word.toLowerCase(Locale.ROOT).replaceAll("[,;]$", "");
            String next = i + 1 < words.length ? words[i + 1].toLowerCase(Locale.ROOT) : "";
            String afterNext = i + 2 < words.length ? words[i + 2].toLowerCase(Locale.ROOT) : "";

            if (lower.startsWith("#") && COLORS.containsKey(lower.substring(1))) {
                colore = COLORS.get(lower.substring(1));
                used[i] = true;
                continue;
            }
            Matcher priorityMatch = PRIORITY.matcher(lower);
            if (priorityMatch.matches()) {
                priority = priorityMatch.group(1) != null ? Integer.parseInt(priorityMatch.group(1))
                        : new int[]{0, 7, 8, 10}[priorityMatch.group(2).length()];
                used[i] = true;
                continue;
            }
            Matcher relative = RELATIVE.matcher(lower);
            if (relative.matches()) {
                int amount = Integer.parseInt(relative.group(1));
                switch (relative.group(2).toLowerCase(Locale.ROOT)) {
                    case "h": exact = now.plusHours(amount).truncatedTo(ChronoUnit.MINUTES); break;
                    case "w": day = now.toLocalDate().plusWeeks(amount); break;
                    default: day = now.toLocalDate().plusDays(amount);
                }
                used[i] = true;
                continue;
            }
            // "tra 3 giorni", "tra 2 ore", "in 5 days"
            if ((lower.equals("tra") || lower.equals("fra") || lower.equals("in")) && next.matches("\\d{1,3}")
                    && afterNext.matches("(giorn[oi]|or[ae]|settiman[ae]|mes[ei]|days?|hours?|weeks?|months?)")) {
                int amount = Integer.parseInt(next);
                if (afterNext.startsWith("or") || afterNext.startsWith("hour")) exact = now.plusHours(amount).truncatedTo(ChronoUnit.MINUTES);
                else if (afterNext.startsWith("settiman") || afterNext.startsWith("week")) day = now.toLocalDate().plusWeeks(amount);
                else if (afterNext.startsWith("mes") || afterNext.startsWith("month")) day = now.toLocalDate().plusMonths(amount);
                else day = now.toLocalDate().plusDays(amount);
                used[i] = used[i + 1] = used[i + 2] = true;
                i += 2;
                continue;
            }
            switch (lower) {
                case "oggi": case "today":
                    day = now.toLocalDate(); used[i] = true; continue;
                case "stasera": case "tonight":
                    day = now.toLocalDate();
                    if (time == null) time = LocalTime.of(20, 0);
                    used[i] = true; continue;
                case "domani": case "tomorrow":
                    day = now.toLocalDate().plusDays(1); used[i] = true; continue;
                case "dopodomani":
                    day = now.toLocalDate().plusDays(2); used[i] = true; continue;
                default:
            }
            // "alle 9", "ore 14", "at 9"
            if ((lower.equals("alle") || lower.equals("ore") || lower.equals("at") || lower.equals("h")) && !next.isEmpty()) {
                LocalTime parsed = parseTime(next);
                if (parsed == null && next.matches("\\d{1,2}") && Integer.parseInt(next) < 24)
                    parsed = LocalTime.of(Integer.parseInt(next), 0);
                if (parsed != null) {
                    time = parsed;
                    used[i] = used[i + 1] = true;
                    i++;
                    continue;
                }
            }
            LocalTime parsedTime = parseTime(lower);
            if (parsedTime != null) {
                time = parsedTime;
                used[i] = true;
                continue;
            }
            DayOfWeek weekday = weekday(lower);
            if (weekday != null) {
                day = now.toLocalDate().with(TemporalAdjusters.next(weekday));
                used[i] = true;
                continue;
            }
            Matcher numeric = NUMERIC_DATE.matcher(lower);
            if (numeric.matches()) {
                LocalDate date = date(now.toLocalDate(), Integer.parseInt(numeric.group(1)), Integer.parseInt(numeric.group(2)),
                        numeric.group(3));
                if (date != null) {
                    day = date;
                    used[i] = true;
                    continue;
                }
            }
            // "12 ott", "3 dicembre"
            if (lower.matches("\\d{1,2}") && month(next) > 0) {
                LocalDate date = date(now.toLocalDate(), Integer.parseInt(lower), month(next), null);
                if (date != null) {
                    day = date;
                    used[i] = used[i + 1] = true;
                    i++;
                }
            }
        }

        StringBuilder title = new StringBuilder();
        for (int i = 0; i < words.length; i++)
            if (!used[i]) title.append(title.length() == 0 ? "" : " ").append(words[i]);

        boolean dueGiven = exact != null || day != null || time != null;
        LocalDateTime due;
        if (exact != null) due = exact;
        else if (day != null && time == null && day.equals(now.toLocalDate()))
            // "oggi" without a time: this evening, or in an hour when it is already evening
            due = now.getHour() < 18 ? day.atTime(18, 0) : now.plusHours(1).truncatedTo(ChronoUnit.HOURS);
        else if (day != null) due = day.atTime(time == null ? LocalTime.of(9, 0) : time);
        else if (time != null) {
            due = now.toLocalDate().atTime(time);
            if (due.isBefore(now)) due = due.plusDays(1);
        } else due = defaultDue(now);

        return new Result(title.toString().strip(), text, due, dueGiven, priority == null ? 5 : priority,
                priority != null, colore);
    }

    /** Same default as the editor: in a couple of hours, or tomorrow morning when it is late. */
    public static LocalDateTime defaultDue(LocalDateTime now) {
        return now.getHour() < 20 ? now.plusHours(2).truncatedTo(ChronoUnit.HOURS)
                : now.toLocalDate().plusDays(1).atTime(9, 0);
    }

    private static LocalTime parseTime(String word) {
        Matcher matcher = TIME.matcher(word);
        if (!matcher.matches()) return null;
        int hour = Integer.parseInt(matcher.group(1) != null ? matcher.group(1) : matcher.group(3));
        int minute = matcher.group(2) != null ? Integer.parseInt(matcher.group(2)) : 0;
        // "12.10" is a date, not a time: with a dot only when it can't be a day and month
        if (word.contains(".") && minute <= 12) return null;
        return hour < 24 && minute < 60 ? LocalTime.of(hour, minute) : null;
    }

    private static DayOfWeek weekday(String word) {
        for (int i = 0; i < WEEKDAYS.length; i++)
            for (String name : WEEKDAYS[i])
                if (name.equals(word)) return DayOfWeek.of(i + 1);
        return null;
    }

    private static int month(String word) {
        if (word.length() < 3) return 0;
        for (int i = 0; i < MONTHS.length; i++)
            if (word.startsWith(MONTHS[i])) return i + 1;
        return 0;
    }

    // A date without a year is the next one to come
    private static LocalDate date(LocalDate today, int dayOfMonth, int month, String year) {
        try {
            if (year != null) {
                int y = Integer.parseInt(year);
                return LocalDate.of(y < 100 ? 2000 + y : y, month, dayOfMonth);
            }
            LocalDate date = LocalDate.of(today.getYear(), month, dayOfMonth);
            return date.isBefore(today) ? date.plusYears(1) : date;
        } catch (Exception e) {
            return null;
        }
    }

    public static String describeDay(LocalDateTime due, LocalDateTime now) {
        LocalDate day = due.toLocalDate();
        String time = due.format(TIME_FORMAT);
        if (day.equals(now.toLocalDate())) return "oggi " + time;
        if (day.equals(now.toLocalDate().plusDays(1))) return "domani " + time;
        return due.format(DAY_FORMAT) + (day.getYear() != now.getYear() ? " " + day.getYear() : "") + " " + time;
    }

}
