package org.uygar.postit.post.attachments;

import org.uygar.postit.data.database.DataMiner;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The rich document (HTML) and the web links of the post-its, both identified
 * by the creation date of the post-it (the identifier kept by export/import).
 */
public final class ContentStore {

    private static final Pattern HREF = Pattern.compile("<a\\s[^>]*href\\s*=\\s*\"([^\"]+)\"[^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private ContentStore() {
    }

    // ---------------------------------------------------------------- document

    public static String loadDocument(DataMiner miner, String postItCreationDate) {
        List<Map<String, String>> rows = miner.queryRows("SELECT document FROM postit WHERE creationDate = ?", postItCreationDate);
        return rows.isEmpty() || rows.get(0).get("document") == null ? "" : rows.get(0).get("document");
    }

    public static boolean saveDocument(DataMiner miner, String postItCreationDate, String html) {
        return miner.tryExecuteUpdate("UPDATE postit SET document = ? WHERE creationDate = ?",
                html == null || html.isBlank() ? null : html, postItCreationDate);
    }

    /** Creation dates of the post-its that have been written as a document. */
    public static Set<String> postItsWithDocument(DataMiner miner) {
        return miner.queryRows("SELECT creationDate FROM postit WHERE document IS NOT NULL AND document <> ''").stream()
                .map(row -> row.get("creationDate")).collect(Collectors.toSet());
    }

    /** The links written in a document, in order and without duplicates. */
    public static List<WebLink> linksIn(String html) {
        Map<String, WebLink> links = new LinkedHashMap<>();
        if (html == null) return new ArrayList<>();
        Matcher matcher = HREF.matcher(html);
        while (matcher.find()) {
            String url = matcher.group(1).replace("&amp;", "&");
            if (url.startsWith("#") || url.startsWith("javascript:") || url.startsWith("data:")) continue;
            String text = matcher.group(2).replaceAll("<[^>]+>", "").replace("&nbsp;", " ").strip();
            links.putIfAbsent(url, new WebLink(-1, url, text.equals(url) ? null : text));
        }
        return new ArrayList<>(links.values());
    }

    // ---------------------------------------------------------------- links

    public static List<WebLink> listLinks(DataMiner miner, String postItCreationDate) {
        return miner.queryRows("SELECT id, url, title FROM link WHERE postItCreationDate = ? ORDER BY id", postItCreationDate)
                .stream().map(row -> new WebLink(Integer.parseInt(row.get("id")), row.get("url"), row.get("title")))
                .collect(Collectors.toList());
    }

    /** Links of every post-it, by creation date. */
    public static Map<String, List<WebLink>> allLinks(DataMiner miner) {
        Map<String, List<WebLink>> links = new HashMap<>();
        miner.queryRows("SELECT id, postItCreationDate AS date, url, title FROM link ORDER BY id").forEach(row ->
                links.computeIfAbsent(row.get("date"), date -> new ArrayList<>())
                        .add(new WebLink(Integer.parseInt(row.get("id")), row.get("url"), row.get("title"))));
        return links;
    }

    /** Replaces the links of the post-it with the given ones. */
    public static List<WebLink> saveLinks(DataMiner miner, String postItCreationDate, List<WebLink> links) {
        miner.tryExecuteUpdate("DELETE FROM link WHERE postItCreationDate = ?", postItCreationDate);
        for (WebLink link : links)
            miner.tryExecuteUpdate("INSERT INTO link (postItCreationDate, url, title) VALUES (?, ?, ?)",
                    postItCreationDate, link.getUrl(), link.getTitle());
        return listLinks(miner, postItCreationDate);
    }

    /** Adds the links that are not saved yet (e.g. the ones written in the document). */
    public static List<WebLink> mergeLinks(DataMiner miner, String postItCreationDate, List<WebLink> newLinks) {
        List<WebLink> links = new ArrayList<>(listLinks(miner, postItCreationDate));
        for (WebLink link : newLinks)
            if (!links.contains(link)) links.add(link);
        return saveLinks(miner, postItCreationDate, links);
    }

    public static void removeAll(DataMiner miner, String postItCreationDate) {
        miner.tryExecuteUpdate("DELETE FROM link WHERE postItCreationDate = ?", postItCreationDate);
    }

}
