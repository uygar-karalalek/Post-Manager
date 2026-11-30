package org.uygar.postit.integrations.sources;

import org.uygar.postit.integrations.Connection;
import org.uygar.postit.integrations.IntegrationContext;
import org.uygar.postit.integrations.Source;
import org.uygar.postit.integrations.SourceItem;

import java.util.List;

/**
 * News search through the public Google News RSS feeds: free and without keys,
 * in German, French, Italian or English, from Swiss sources first.
 */
public class GoogleNewsSource implements Source {

    @Override
    public List<SourceItem> fetch(Connection connection, IntegrationContext context) throws Exception {
        String language = connection.get("language", "de");
        int days = Math.max(1, connection.getInt(Connection.MAX_AGE_DAYS, 30));
        String url = "https://news.google.com/rss/search?q=" + IntegrationContext.encode(connection.get("query") + " when:" + days + "d")
                + "&hl=" + language + "&gl=CH&ceid=CH:" + language;
        return RssSource.parse(context.get(url), "Google News");
    }

}
