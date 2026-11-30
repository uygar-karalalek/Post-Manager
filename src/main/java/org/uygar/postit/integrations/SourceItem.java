package org.uygar.postit.integrations;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Something a connected service found (an article, a press release, an event...):
 * it becomes a post-it when it passes the filters of the connection.
 */
public class SourceItem {

    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    public final String externalId;
    public final String title;
    public final String text;
    public final String url;
    public final LocalDateTime published;
    public final String sourceName;

    public SourceItem(String externalId, String title, String text, String url, LocalDateTime published, String sourceName) {
        this.externalId = externalId == null || externalId.isBlank() ? (url != null ? url : title) : externalId;
        this.title = title == null ? "" : title.strip();
        this.text = text == null ? "" : text.strip();
        this.url = url;
        this.published = published;
        this.sourceName = sourceName;
    }

    /**
     * Normalized title, used to recognize the same news published by different
     * sources ("Streik bei Bernmobil - Der Bund" and "Streik bei Bernmobil - SRF").
     */
    public String titleKey() {
        String clean = title.replaceAll("\\s+[-–|]\\s+[^-–|]{2,40}$", "");   // " - Name of the newspaper"
        return NOT_WORD.matcher(clean.toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
    }

    /** Title and text, to search keywords in. */
    public String searchableText() {
        return (title + "\n" + text).toLowerCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return title + (url == null ? "" : " <" + url + ">");
    }

}
