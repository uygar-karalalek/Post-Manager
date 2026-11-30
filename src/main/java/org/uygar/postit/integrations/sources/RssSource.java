package org.uygar.postit.integrations.sources;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.uygar.postit.integrations.Connection;
import org.uygar.postit.integrations.IntegrationContext;
import org.uygar.postit.integrations.Source;
import org.uygar.postit.integrations.SourceItem;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** RSS 2.0 and Atom feeds. */
public class RssSource implements Source {

    @Override
    public List<SourceItem> fetch(Connection connection, IntegrationContext context) throws Exception {
        return parse(context.get(connection.get("url")), connection.name);
    }

    public static List<SourceItem> parse(String xml, String sourceName) {
        Document feed = Jsoup.parse(xml, "", Parser.xmlParser());
        List<SourceItem> items = new ArrayList<>();
        // RSS
        for (Element item : feed.select("item")) {
            String link = item.selectFirst("link") != null ? item.selectFirst("link").text() : null;
            String guid = item.selectFirst("guid") != null ? item.selectFirst("guid").text() : link;
            String publisher = item.selectFirst("source") != null ? item.selectFirst("source").text() : sourceName;
            items.add(new SourceItem(guid, textOf(item, "title"), plain(textOf(item, "description")), link,
                    date(textOf(item, "pubDate")), publisher));
        }
        // Atom
        for (Element entry : feed.select("entry")) {
            Element linkElement = entry.selectFirst("link[rel=alternate], link");
            String link = linkElement == null ? null : linkElement.attr("href");
            String summary = textOf(entry, "summary");
            if (summary.isBlank()) summary = textOf(entry, "content");
            String published = textOf(entry, "published");
            if (published.isBlank()) published = textOf(entry, "updated");
            items.add(new SourceItem(textOf(entry, "id"), textOf(entry, "title"), plain(summary), link,
                    date(published), sourceName));
        }
        return items;
    }

    private static String textOf(Element parent, String tag) {
        Element child = parent.selectFirst(tag);
        return child == null ? "" : child.text();
    }

    /** Descriptions often contain HTML: only the text is kept. */
    static String plain(String html) {
        return html == null || html.isBlank() ? "" : Jsoup.parse(html).text();
    }

    static LocalDateTime date(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.strip();
        try {
            return ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (Exception ignored) {
        }
        try {
            return OffsetDateTime.parse(text).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (Exception ignored) {
        }
        try {
            return ZonedDateTime.parse(text, DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.ENGLISH))
                    .withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (Exception ignored) {
        }
        try {
            return LocalDateTime.parse(text);
        } catch (Exception ignored) {
        }
        return null;
    }

}
