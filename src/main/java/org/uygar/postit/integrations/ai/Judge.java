package org.uygar.postit.integrations.ai;

import org.uygar.postit.integrations.SourceItem;

import java.time.LocalDate;
import java.util.List;

/**
 * Decides which items are real, current strikes: a local model (Ollama) or Claude.
 */
public interface Judge {

    /** A strike already known, shown to the model so it can recognize the same event. */
    record KnownEvent(int id, String title, LocalDate date, String summary) {
    }

    String describe();

    boolean isConfigured();

    /**
     * @param known for each item (same order), the most similar known events
     * @return one verdict per item, same order (null where the model skipped an item)
     */
    List<Verdict> judge(List<SourceItem> items, List<List<KnownEvent>> known) throws Exception;

    /** The instructions shared by every model. */
    static String instructions() {
        return "You check news items and web links collected automatically for a person who wants to know about every "
                + "strike in Bern or Biel/Bienne, Switzerland, that happens today or in the coming days and months.\n"
                + "For each numbered item first write a short reason, then decide:\n"
                + "- isStrike: true if the item announces, calls for, or reports a strike: a collective stoppage of work, "
                + "including warning strikes, climate strikes and the feminist strike. An announcement of a future strike day "
                + "(e.g. 'Feministischer Streik 14. Juni 2027', 'Warnstreik am Montag') IS a strike.\n"
                + "  false for political debates, votes or decisions ABOUT strikes (e.g. 'the city rejects a free strike day "
                + "for its employees'), opinions, anniversaries, FAQs, merchandise, metaphors and military strikes.\n"
                + "- concernsBern: true if it happens in Bern or Biel/Bienne (the cities or their surroundings) or in all of Switzerland; false for other places, e.g. Thun, Zurich, Bielefeld.\n"
                + "- scale: SMALL one workplace; MEDIUM a local sector; LARGE thousands of people or public transport stopped; "
                + "GENERAL general or nationwide strike; NONE if not a strike.\n"
                + "- when: copy exactly the words of the item that say when the strike happens (e.g. 'am Montag', "
                + "'jeudi prochain', '14. Juni 2027'); an empty string if the item does not say.\n"
                + "- eventDate: the same day as YYYY-MM-DD if you can, otherwise an empty string. Never use today's date "
                + "just because the news is from today.\n"
                + "- sameAsEvent: if the item is about one of the known events listed with it, that event's number (and "
                + "isStrike true); otherwise 0.\n"
                + "The items come in German, French, Italian or English; write reason, sector and summary in Italian, "
                + "summary at most 20 words. Return exactly one verdict per item, with the same index.";
    }

    /** The items, today's date and the known events as one prompt. */
    static String prompt(List<SourceItem> items, List<List<KnownEvent>> known) {
        StringBuilder prompt = new StringBuilder("Today is ").append(LocalDate.now()).append(" (")
                .append(LocalDate.now().getDayOfWeek()).append(").\n");
        // Small models are bad at calendar arithmetic but good at copying: the next two weeks, in every language
        prompt.append("Calendar of the next days (copy the date from here):\n");
        for (int day = 0; day < 14; day++) {
            LocalDate date = LocalDate.now().plusDays(day);
            prompt.append("  ").append(date).append(" = ")
                    .append(date.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.GERMAN)).append(" / ")
                    .append(date.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.FRENCH)).append(" / ")
                    .append(date.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ITALIAN))
                    .append(day == 0 ? " (today)" : day == 1 ? " (tomorrow)" : "").append('\n');
        }
        prompt.append('\n');
        for (int i = 0; i < items.size(); i++) {
            SourceItem item = items.get(i);
            prompt.append("<item index=\"").append(i + 1).append("\">\n")
                    .append("Source: ").append(item.sourceName).append('\n')
                    .append("Title: ").append(item.title).append('\n');
            if (!item.text.isBlank())
                prompt.append("Text: ").append(item.text.length() > 600 ? item.text.substring(0, 600) + "..." : item.text).append('\n');
            if (item.published != null) prompt.append("Published: ").append(item.published.toLocalDate()).append('\n');
            List<KnownEvent> events = i < known.size() ? known.get(i) : List.of();
            if (!events.isEmpty()) {
                prompt.append("Known events that may be the same:\n");
                for (KnownEvent event : events)
                    prompt.append("  #").append(event.id()).append(" ").append(event.date()).append(" – ")
                            .append(event.title()).append(event.summary() == null ? "" : ": " + event.summary()).append('\n');
            }
            prompt.append("</item>\n");
        }
        return prompt.toString();
    }

}
