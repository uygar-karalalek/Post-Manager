package org.uygar.postit.integrations.ai;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the words that say when a strike happens ("am Montag", "jeudi prochain",
 * "14. Juni 2027", "25.09.") into a date. Small language models are unreliable with
 * calendar arithmetic, so they only copy the words and the date is computed here.
 */
public final class DateResolver {

    private static final Map<String, DayOfWeek> WEEKDAYS = new HashMap<>();
    private static final Map<String, Integer> MONTHS = new HashMap<>();
    private static final Map<String, Integer> RELATIVE = new LinkedHashMap<>();

    static {
        String[][] days = {
                {"montag", "lundi", "lunedì", "lunedi", "monday"},
                {"dienstag", "mardi", "martedì", "martedi", "tuesday"},
                {"mittwoch", "mercredi", "mercoledì", "mercoledi", "wednesday"},
                {"donnerstag", "jeudi", "giovedì", "giovedi", "thursday"},
                {"freitag", "vendredi", "venerdì", "venerdi", "friday"},
                {"samstag", "samedi", "sabato", "saturday"},
                {"sonntag", "dimanche", "domenica", "sunday"}};
        for (int i = 0; i < days.length; i++)
            for (String name : days[i]) WEEKDAYS.put(name, DayOfWeek.of(i + 1));
        String[][] months = {
                {"januar", "jänner", "janvier", "gennaio", "january", "jan"},
                {"februar", "février", "fevrier", "febbraio", "february", "feb"},
                {"märz", "maerz", "mars", "marzo", "march", "mär", "mar"},
                {"april", "avril", "aprile", "apr"},
                {"mai", "maggio", "may"},
                {"juni", "juin", "giugno", "june", "jun"},
                {"juli", "juillet", "luglio", "july", "jul"},
                {"august", "août", "aout", "agosto", "aug"},
                {"september", "septembre", "settembre", "sept", "sep"},
                {"oktober", "octobre", "ottobre", "october", "okt", "oct"},
                {"november", "novembre", "nov"},
                {"dezember", "décembre", "decembre", "dicembre", "december", "dez", "dec"}};
        for (int i = 0; i < months.length; i++)
            for (String name : months[i]) MONTHS.put(name, i + 1);
        // Longest first: "übermorgen" before "morgen", "après-demain" before "demain"
        RELATIVE.put("übermorgen", 2);
        RELATIVE.put("après-demain", 2);
        RELATIVE.put("dopodomani", 2);
        RELATIVE.put("day after tomorrow", 2);
        RELATIVE.put("morgen", 1);
        RELATIVE.put("demain", 1);
        RELATIVE.put("domani", 1);
        RELATIVE.put("tomorrow", 1);
        RELATIVE.put("heute", 0);
        RELATIVE.put("aujourd'hui", 0);
        RELATIVE.put("oggi", 0);
        RELATIVE.put("today", 0);
    }

    // 14. Juni 2027 · 14 juin · 14 giugno 2027 · June 14, 2027
    private static final Pattern DAY_MONTH = Pattern.compile("(\\d{1,2})\\.?\\s*(?:er\\s+)?([\\p{L}]{3,})\\.?(?:\\s+(\\d{4}))?");
    private static final Pattern MONTH_DAY = Pattern.compile("([\\p{L}]{3,})\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?(?:\\s+(\\d{4}))?");
    // 25.09.2026 · 25.09. · 25/09/2026
    private static final Pattern NUMERIC = Pattern.compile("(\\d{1,2})[./](\\d{1,2})[./]?(\\d{2,4})?");
    private static final Pattern ISO = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");

    private DateResolver() {
    }

    /**
     * @param when the words of the item (any language)
     * @param base the day those words are relative to (the publication day of the item)
     */
    public static Optional<LocalDate> resolve(String when, LocalDate base) {
        if (when == null || when.isBlank()) return Optional.empty();
        String text = when.toLowerCase(Locale.ROOT).strip();

        Matcher iso = ISO.matcher(text);
        if (iso.find()) return safe(Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3)));

        Matcher dayMonth = DAY_MONTH.matcher(text);
        while (dayMonth.find()) {
            Integer month = MONTHS.get(dayMonth.group(2));
            if (month != null) return withYear(Integer.parseInt(dayMonth.group(1)), month, dayMonth.group(3), base);
        }
        Matcher monthDay = MONTH_DAY.matcher(text);
        while (monthDay.find()) {
            Integer month = MONTHS.get(monthDay.group(1));
            if (month != null) return withYear(Integer.parseInt(monthDay.group(2)), month, monthDay.group(3), base);
        }
        Matcher numeric = NUMERIC.matcher(text);
        while (numeric.find()) {
            // "14.30" (a time) is not a date: day and month must both be valid
            int day = Integer.parseInt(numeric.group(1)), month = Integer.parseInt(numeric.group(2));
            if (day < 1 || day > 31 || month < 1 || month > 12) continue;
            String year = numeric.group(3);
            if (year != null && year.length() == 2) year = "20" + year;
            Optional<LocalDate> date = withYear(day, month, year, base);
            if (date.isPresent()) return date;
        }

        List<String> words = Arrays.asList(text.split("[^\\p{L}']+"));
        // Weekdays before "morgen": in German it also means "morning" ("um 4 Uhr morgens")
        for (String word : words) {
            DayOfWeek day = WEEKDAYS.get(word);
            if (day == null) continue;
            LocalDate date = base.plusDays(1);
            while (date.getDayOfWeek() != day) date = date.plusDays(1);
            return Optional.of(date);
        }
        for (Map.Entry<String, Integer> relative : RELATIVE.entrySet()) {
            String key = relative.getKey();
            boolean found = key.contains(" ") || key.contains("-") ? text.contains(key) : words.contains(key);
            if (found) return Optional.of(base.plusDays(relative.getValue()));
        }
        return Optional.empty();
    }

    // Without a year: the next time that day comes (a strike on "14 juin" read in September is next year)
    private static Optional<LocalDate> withYear(int day, int month, String year, LocalDate base) {
        if (year != null) return safe(Integer.parseInt(year), month, day);
        try {
            MonthDay monthDay = MonthDay.of(month, day);
            LocalDate date = monthDay.atYear(base.getYear());
            return Optional.of(date.isBefore(base.minusDays(7)) ? monthDay.atYear(base.getYear() + 1) : date);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static Optional<LocalDate> safe(int year, int month, int day) {
        try {
            return Optional.of(LocalDate.of(year, month, day));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

}
