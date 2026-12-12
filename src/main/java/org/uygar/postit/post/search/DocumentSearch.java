package org.uygar.postit.post.search;

import org.uygar.postit.data.database.DataMiner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Search in the full text of the documents (not only titles and excerpts): the board's "Cerca nei post-it" box and
 * "Cerca in tutti i post". The database is only read. The plain text of each document is kept in memory and read
 * again only when the document changes (its {@code modified} stamp).
 * <p>
 * A search of several words finds the documents that contain all of them, in any order; case and accents of the
 * letters don't matter ("perche" finds "perché").
 */
public final class DocumentSearch {

    private record Cached(String modified, String text, String folded) {
    }

    private static final Map<Integer, Cached> CACHE = new ConcurrentHashMap<>();

    private DocumentSearch() {
    }

    /** One document found by {@link #searchAll}. */
    public record Hit(int postId, String post, int postItId, String title, String snippet, int count, String modified) {
    }

    /** The words of the query, folded (lower case, without accents); empty when there is nothing to search. */
    public static List<String> words(String query) {
        List<String> words = new ArrayList<>();
        if (query == null) return words;
        for (String word : fold(query).split("\\s+")) if (!word.isEmpty()) words.add(word);
        return words;
    }

    /** True when every word is somewhere in the text (already folded). */
    public static boolean containsAll(String folded, List<String> words) {
        for (String word : words) if (!folded.contains(word)) return false;
        return true;
    }

    /** Lower case and without accents, the same length as the original (so positions match it). */
    public static String fold(String text) {
        if (text == null) return "";
        String lower = text.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            String base = java.text.Normalizer.normalize(String.valueOf(c), java.text.Normalizer.Form.NFD);
            char first = base.isEmpty() ? c : base.charAt(0);
            out.append(first < 128 && Character.isLetter(first) ? first : c);
        }
        return out.toString();
    }

    /** The folded full text of every document of the post, by post-it id (the post-its without a document are left out). */
    public static Map<Integer, String> foldedTextsOfPost(DataMiner miner, int postId) {
        Map<Integer, String> texts = new HashMap<>();
        for (Map<String, String> row : miner.queryRows(
                "SELECT id, coalesce(modified, creationDate) AS m FROM postit WHERE postId = ? AND document IS NOT NULL", postId)) {
            Cached cached = cached(miner, Integer.parseInt(row.get("id")), row.get("m"));
            if (cached != null) texts.put(Integer.parseInt(row.get("id")), cached.folded);
        }
        return texts;
    }

    /**
     * Every post-it of every post whose title, text or document contains all the words, best first
     * (more matches, then the most recently changed), with a piece of text around the first match.
     */
    public static List<Hit> searchAll(DataMiner miner, String query, int limit) {
        List<String> words = words(query);
        List<Hit> hits = new ArrayList<>();
        if (words.isEmpty()) return hits;
        for (Map<String, String> row : miner.queryRows("SELECT pi.id, pi.postId, p.name, pi.title, pi.text, "
                + "coalesce(pi.modified, pi.creationDate) AS m, pi.document IS NOT NULL AS hasDoc "
                + "FROM postit pi JOIN post p ON p.id = pi.postId")) {
            int id = Integer.parseInt(row.get("id"));
            String title = row.get("title") == null ? "" : row.get("title");
            String text = row.get("text") == null ? "" : row.get("text");
            Cached doc = "1".equals(row.get("hasDoc")) ? cached(miner, id, row.get("m")) : null;
            String plain = title + "\n" + text + (doc == null ? "" : "\n" + doc.text);
            String folded = fold(title) + "\n" + fold(text) + (doc == null ? "" : "\n" + doc.folded);
            if (!containsAll(folded, words)) continue;
            int count = 0;
            for (String word : words)
                for (int at = folded.indexOf(word); at >= 0; at = folded.indexOf(word, at + word.length())) count++;
            hits.add(new Hit(Integer.parseInt(row.get("postId")), row.get("name"), id, title,
                    snippet(plain, folded, words.get(0)), count, row.get("m")));
        }
        hits.sort((a, b) -> a.count != b.count ? Integer.compare(b.count, a.count) : String.valueOf(b.modified).compareTo(String.valueOf(a.modified)));
        return hits.size() > limit ? new ArrayList<>(hits.subList(0, limit)) : hits;
    }

    /** About 160 characters around the first match, on one line. */
    static String snippet(String plain, String folded, String word) {
        // the title is already shown: the piece comes from the rest when the word is there too
        int titleEnd = folded.indexOf('\n');
        int at = folded.indexOf(word, Math.max(0, titleEnd));
        if (at < 0) at = folded.indexOf(word);
        if (at < 0 || at >= plain.length()) at = 0;
        int from = Math.max(0, at - 60), to = Math.min(plain.length(), at + word.length() + 100);
        // whole words at both ends
        if (from > 0) {
            int space = plain.indexOf(' ', from);
            if (space >= 0 && space < at) from = space + 1;
        }
        if (to < plain.length()) {
            int space = plain.lastIndexOf(' ', to);
            if (space > at + word.length()) to = space;
        }
        String piece = plain.substring(from, to).replaceAll("\\s+", " ").strip();
        return (from > 0 ? "…" : "") + piece + (to < plain.length() ? "…" : "");
    }

    private static Cached cached(DataMiner miner, int id, String modified) {
        Cached cached = CACHE.get(id);
        if (cached != null && cached.modified.equals(String.valueOf(modified))) return cached;
        List<Map<String, String>> rows = miner.queryRows("SELECT document FROM postit WHERE id = ?", id);
        String html = rows.isEmpty() ? null : rows.get(0).get("document");
        if (html == null || html.isBlank()) {
            CACHE.remove(id);
            return null;
        }
        String text = plain(html);
        cached = new Cached(String.valueOf(modified), text, fold(text));
        CACHE.put(id, cached);
        return cached;
    }

    /** The text of a document (also a board): a line per paragraph, no tags, no images. */
    static String plain(String html) {
        String lined = html.replaceAll("(?i)</(p|h[1-6]|li|div|tr|pre|blockquote|ul|ol|table)>|<br\\s*/?>", "$0\n");
        org.jsoup.nodes.Document document = org.jsoup.Jsoup.parse(lined);
        document.select("script, style").remove();
        String text = document.body().wholeText().replace(' ', ' ');
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\\R")) if (!line.isBlank()) out.append(line.strip().replaceAll("\\s+", " ")).append('\n');
        return out.toString();
    }
}
