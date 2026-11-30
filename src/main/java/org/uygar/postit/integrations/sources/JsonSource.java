package org.uygar.postit.integrations.sources;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.uygar.postit.integrations.Connection;
import org.uygar.postit.integrations.IntegrationContext;
import org.uygar.postit.integrations.Source;
import org.uygar.postit.integrations.SourceItem;

import java.util.ArrayList;
import java.util.List;

/**
 * An HTTP API returning a JSON list. The usual field names are recognized by
 * themselves (title/name/subject, text/description/body, url/link, id/guid, date...).
 */
public class JsonSource implements Source {

    static final String[] TITLE = {"title", "name", "subject", "headline", "summary"};
    static final String[] TEXT = {"text", "description", "body", "content", "details", "message"};
    static final String[] URL = {"url", "link", "html_url", "href", "permalink", "web_url"};
    static final String[] ID = {"id", "guid", "uuid", "key", "number"};
    static final String[] DATE = {"date", "published", "published_at", "pubDate", "created_at", "start", "startDate", "updated_at"};

    @Override
    public List<SourceItem> fetch(Connection connection, IntegrationContext context) throws Exception {
        String body = context.get(connection.get("url"), connection.get("authorization"));
        return parse(JsonParser.parseString(body), connection.get("itemsPath"), connection.name);
    }

    public static List<SourceItem> parse(JsonElement root, String itemsPath, String sourceName) {
        JsonElement list = root;
        if (itemsPath != null && !itemsPath.isBlank())
            for (String part : itemsPath.split("\\."))
                list = list != null && list.isJsonObject() ? list.getAsJsonObject().get(part.strip()) : null;
        // Many APIs wrap the list: {"items": [...]}, {"data": [...]}, {"results": [...]}
        if (list != null && list.isJsonObject())
            for (String wrapper : new String[]{"items", "data", "results", "entries", "events", "articles"})
                if (list.getAsJsonObject().has(wrapper) && list.getAsJsonObject().get(wrapper).isJsonArray()) {
                    list = list.getAsJsonObject().get(wrapper);
                    break;
                }

        List<SourceItem> items = new ArrayList<>();
        if (list == null) return items;
        JsonArray array = list.isJsonArray() ? list.getAsJsonArray() : new JsonArray();
        if (list.isJsonObject()) array.add(list);
        for (JsonElement element : array) {
            if (!element.isJsonObject()) continue;
            items.add(item(element.getAsJsonObject(), sourceName));
        }
        return items;
    }

    /** One JSON object → one item (also used by the webhook). */
    public static SourceItem item(JsonObject object, String sourceName) {
        return new SourceItem(first(object, ID), first(object, TITLE), first(object, TEXT), first(object, URL),
                RssSource.date(first(object, DATE)), sourceName);
    }

    static String first(JsonObject object, String[] names) {
        for (String name : names)
            if (object.has(name) && object.get(name).isJsonPrimitive())
                return object.get(name).getAsString();
        return null;
    }

}
