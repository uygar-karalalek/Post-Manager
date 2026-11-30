package org.uygar.postit.integrations.ai;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.time.LocalDate;
import java.util.Optional;

/**
 * What the AI says about one item found by the services of a post.
 */
public record Verdict(
        @JsonPropertyDescription("The number of the item, as in the list") int index,
        @JsonPropertyDescription("At most 12 words in Italian: why it is or is not a real strike, before deciding")
        String reason,
        @JsonPropertyDescription("true only if the item announces, calls for or reports an actual strike: a collective "
                + "stoppage of work, including warning strikes, climate strikes and the feminist strike. false for debates, "
                + "opinions, anniversaries, court cases, metaphors or military strikes.")
        boolean isStrike,
        @JsonPropertyDescription("true if it takes place in Bern or Biel/Bienne (cities or surroundings) or is nationwide in "
                + "Switzerland and therefore also affects them")
        boolean concernsBern,
        @JsonPropertyDescription("NONE if not a strike; SMALL = one workplace, a few dozen people; MEDIUM = a local sector, "
                + "hundreds; LARGE = thousands, or public transport / essential services stopped; GENERAL = general or nationwide strike")
        Scale scale,
        @JsonPropertyDescription("The exact words of the item that say when the strike happens, copied in the original "
                + "language (e.g. 'am Montag', 'jeudi prochain', '14. Juni 2027'); empty if the item does not say")
        String when,
        @JsonPropertyDescription("Day the strike takes place (first day), format YYYY-MM-DD; empty if the item does not say")
        String eventDate,
        @JsonPropertyDescription("Number of the known event this item is about (from the list of known events), 0 if it is a new event")
        int sameAsEvent,
        @JsonPropertyDescription("Sector in Italian, e.g. trasporti, sanità, edilizia, scuola, clima; empty if unknown")
        String sector,
        @JsonPropertyDescription("Who organizes it; empty if unknown")
        String organizer,
        @JsonPropertyDescription("At most 20 words in Italian: what, where, when")
        String summary) {

    public enum Scale {NONE, SMALL, MEDIUM, LARGE, GENERAL}

    /**
     * The day of the strike: computed from the copied words (reliable), or else the date written by the
     * model. Relative words ("am Montag") are relative to the day the item was published.
     */
    public Optional<LocalDate> day(LocalDate published) {
        Optional<LocalDate> fromWords = DateResolver.resolve(when, published == null ? LocalDate.now() : published);
        if (fromWords.isPresent()) return fromWords;
        // The model tends to invent a date when the text has none: only trusted if it also copied some words
        return when == null || when.isBlank() ? Optional.empty() : date();
    }

    /** The date written by the model, if valid. */
    public Optional<LocalDate> date() {
        try {
            return eventDate == null || eventDate.isBlank() ? Optional.empty() : Optional.of(LocalDate.parse(eventDate.strip()));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public static String describe(Verdict verdict) {
        if (verdict == null) return "non valutato";
        if (!verdict.isStrike()) return "non è uno sciopero";
        return "sciopero " + scaleLabel(verdict.scale()) + (verdict.concernsBern() ? "" : " (non a Berna)")
                + verdict.day(null).map(day -> " · " + day).orElse("");
    }

    public static String scaleLabel(Scale scale) {
        switch (scale == null ? Scale.NONE : scale) {
            case SMALL: return "piccolo";
            case MEDIUM: return "medio";
            case LARGE: return "grande";
            case GENERAL: return "generale";
            default: return "–";
        }
    }

    public static Optional<String> nonBlank(String value) {
        return value == null || value.isBlank() ? Optional.empty() : Optional.of(value.strip());
    }

}
