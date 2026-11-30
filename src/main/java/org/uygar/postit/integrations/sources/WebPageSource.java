package org.uygar.postit.integrations.sources;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.uygar.postit.integrations.Connection;
import org.uygar.postit.integrations.IntegrationContext;
import org.uygar.postit.integrations.Source;
import org.uygar.postit.integrations.SourceItem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A web page without a feed (e.g. the press releases of a union). Every link on the
 * page (or inside the optional CSS selector) is an item: the keyword filter of the
 * pipeline then keeps only the interesting ones. The page is downloaded directly, or
 * through ScrapingBee for sites that block requests or need JavaScript.
 */
public class WebPageSource implements Source {

    private static final int MIN_TITLE_LENGTH = 12;

    @Override
    public List<SourceItem> fetch(Connection connection, IntegrationContext context) throws Exception {
        String url = connection.get("url");
        String html = connection.isOn("scrapingBee", false)
                ? context.getWithScrapingBee(url, connection.isOn("renderJs", false), connection.getInt("waitMs", 4000),
                        connection.get("proxy", IntegrationContext.PROXY_NORMAL))
                : context.get(url);
        return parse(html, url, connection.get("selector"), connection.name);
    }

    public static List<SourceItem> parse(String html, String pageUrl, String selector, String sourceName) {
        Document page = Jsoup.parse(html, pageUrl);
        // Menus and the header/footer of the page only repeat the same navigation links.
        // Not the headers of the articles (they hold the titles, e.g. on sgb.ch) and not
        // forms (some sites wrap the whole list in a filter form).
        page.select("nav, script, style, noscript").remove();
        for (Element element : page.select("header, footer"))
            if (element.closest("article, li, .teaser, .card") == null || element.parents().stream().noneMatch(
                    parent -> parent.is("article, li, .teaser, .card"))) {
                if (element.parent() != null) element.remove();
            }

        List<Element> links = new ArrayList<>();
        if (selector == null || selector.isBlank()) {
            links.addAll(page.select("a[href]"));
        } else {
            for (Element element : page.select(selector)) {
                if (element.is("a[href]")) links.add(element);
                else links.addAll(element.select("a[href]"));
            }
        }

        Map<String, SourceItem> items = new LinkedHashMap<>();
        for (Element link : links) {
            String href = link.absUrl("href");
            String title = link.text().strip();
            // Cards that are one big link often keep the title only in the attributes (e.g. unia.ch)
            if (title.length() < MIN_TITLE_LENGTH) title = link.attr("title").strip();
            if (title.length() < MIN_TITLE_LENGTH) title = link.attr("aria-label").strip();
            if (href.isBlank() || href.startsWith("mailto:") || href.startsWith("javascript:")) continue;
            if (title.length() < MIN_TITLE_LENGTH) continue;
            // The text around the link (e.g. the teaser of the article) helps the filter and the reader
            Element block = link.closest("article, li, .teaser, .news, .card, .item, tr, p, div");
            String context = block == null ? "" : block.text().replace(title, "").strip();
            if (context.length() > 400) context = context.substring(0, 397) + "...";
            items.putIfAbsent(href, new SourceItem(href, title, context, href, null, sourceName));
        }
        return new ArrayList<>(items.values());
    }

}
