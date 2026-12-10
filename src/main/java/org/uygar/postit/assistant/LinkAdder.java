package org.uygar.postit.assistant;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.uygar.postit.integrations.ai.OllamaClient;

import java.util.*;
import java.util.function.Consumer;

/**
 * Puts links to marxist.com articles on phrases of the user's text, and never changes the text itself.
 * The search finds the articles closest to each paragraph; the model only proposes "this exact phrase → that article";
 * the code keeps a proposal only if the phrase is really in the text (and not already linked), and builds the result
 * out of pieces of the original text. Before giving it back it checks that, without the links, it is the same text
 * character by character.
 */
public final class LinkAdder {

    /** A link put on the text. */
    public static final class Link {
        public final String phrase, title, url;
        final int start;

        Link(int start, String phrase, String title, String url) {
            this.start = start;
            this.phrase = phrase;
            this.title = title;
            this.url = url;
        }
    }

    /** The text with its links, in three forms: Markdown to read, HTML to paste into a document, and the list. */
    public static final class Result {
        public final String original, markdown, html;
        public final List<Link> links;

        Result(String original, List<Link> links) {
            this.original = original;
            this.links = links;
            this.markdown = render(original, links, false);
            this.html = render(original, links, true);
        }

        /** The text without the links: must be exactly the original. */
        String unlinked() {
            StringBuilder out = new StringBuilder();
            int at = 0;
            for (Link link : links) {
                out.append(original, at, link.start).append(link.phrase);
                at = link.start + link.phrase.length();
            }
            return out.append(original.substring(at)).toString();
        }
    }

    private final OllamaClient ollama;
    private final MarxistAssistant assistant;

    public LinkAdder(OllamaClient ollama) {
        this.ollama = ollama;
        this.assistant = new MarxistAssistant(ollama);
    }

    public Result add(String text, String wish, Consumer<String> progress) throws Exception {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("Incolla il testo a cui mettere i link");
        if (!MarxistIndex.isInstalled()) throw new IllegalStateException("L'indice degli articoli non è installato");
        String original = text;

        // 1. The closest articles to each paragraph (at most 12 paragraphs, 10 articles in all)
        progress.accept("Cerco gli articoli vicini a ogni paragrafo…");
        List<String> paragraphs = new ArrayList<>();
        for (String p : original.split("\\n\\s*\\n|\\n")) if (p.strip().length() >= 60) paragraphs.add(p.strip());
        if (paragraphs.isEmpty()) paragraphs.add(original.strip());
        if (paragraphs.size() > 12) paragraphs = paragraphs.subList(0, 12);
        Map<String, MarxistIndex.Passage> articles = new LinkedHashMap<>();
        Map<String, Float> best = new HashMap<>();
        for (String paragraph : paragraphs) {
            String query = (wish == null || wish.isBlank() ? "" : wish.strip() + "\n") + paragraph;
            for (MarxistIndex.Passage p : assistant.search(MarxistAssistant.Task.ANSWER, query, "", 2, 1)) {
                if (p.url.isBlank()) continue;
                if (!articles.containsKey(p.url) || best.get(p.url) < p.score) {
                    articles.put(p.url, p);
                    best.put(p.url, p.score);
                }
            }
        }
        List<MarxistIndex.Passage> candidates = new ArrayList<>(articles.values());
        candidates.sort((a, b) -> Float.compare(best.get(b.url), best.get(a.url)));
        if (candidates.size() > 10) candidates = candidates.subList(0, 10);
        if (candidates.isEmpty()) return new Result(original, List.of());

        // 2. The model proposes the phrases
        progress.accept("Il modello sceglie le frasi su cui mettere i link (1–2 minuti)…");
        StringBuilder prompt = new StringBuilder("Articles:\n");
        for (int i = 0; i < candidates.size(); i++) {
            MarxistIndex.Passage p = candidates.get(i);
            String snippet = p.text.length() > 300 ? p.text.substring(0, 300) + "…" : p.text;
            prompt.append(i + 1).append(". ").append(p.title).append(" — ").append(snippet.replace('\n', ' ')).append('\n');
        }
        if (wish != null && !wish.isBlank()) prompt.append("\nWhat the user wants: ").append(wish.strip()).append('\n');
        prompt.append("\nText:\n").append(original.length() > 8000 ? original.substring(0, 8000) : original);
        String system = "You add hyperlinks to a text. For each article that is clearly relevant to a specific passage of the text,"
                + " choose a short phrase of 2 to 8 words copied EXACTLY, character by character, from the text, on which"
                + " the link will be placed. At most one link per article and at most one per paragraph; at most "
                + Math.max(2, Math.min(8, paragraphs.size() + 1)) + " links. Prefer names of events, people, concepts."
                + " Never change, translate or correct the phrase. If nothing fits, return an empty list.";
        JsonObject schema = JsonParser.parseString("{\"type\":\"object\",\"properties\":{\"links\":{\"type\":\"array\",\"items\":"
                + "{\"type\":\"object\",\"properties\":{\"phrase\":{\"type\":\"string\"},\"article\":{\"type\":\"integer\"}},"
                + "\"required\":[\"phrase\",\"article\"]}}},\"required\":[\"links\"]}").getAsJsonObject();
        int context = prompt.length() / 3 + 1024 > 4096 ? 8192 : 4096;
        JsonObject answer = ollama.chatJson(ollama.chatModel(), system, prompt.toString(), schema, "5m", context);

        // 3. Only phrases that are really there, not overlapping, one per article
        List<Link> links = new ArrayList<>();
        Set<String> usedArticles = new HashSet<>();
        JsonArray proposed = answer.has("links") ? answer.getAsJsonArray("links") : new JsonArray();
        for (JsonElement element : proposed) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            int n = item.has("article") ? item.get("article").getAsInt() : 0;
            String phrase = item.has("phrase") ? item.get("phrase").getAsString().strip() : "";
            if (n < 1 || n > candidates.size() || phrase.length() < 3 || phrase.length() > 120) continue;
            MarxistIndex.Passage article = candidates.get(n - 1);
            if (usedArticles.contains(article.url)) continue;
            int start = find(original, phrase, links);
            if (start < 0) continue;
            // the phrase as it is written in the text (the search may ignore upper/lower case)
            links.add(new Link(start, original.substring(start, start + phrase.length()), article.title, article.url));
            usedArticles.add(article.url);
        }
        links.sort(Comparator.comparingInt(l -> l.start));
        Result result = new Result(original, links);
        if (!result.unlinked().equals(original)) return new Result(original, List.of());   // never: the text stays as it is
        return result;
    }

    /** Where the phrase is in the text, outside the links already placed and not inside a word; -1 if nowhere. */
    static int find(String text, String phrase, List<Link> placed) {
        for (boolean ignoreCase : new boolean[]{false, true}) {
            String haystack = ignoreCase ? text.toLowerCase(Locale.ROOT) : text;
            String needle = ignoreCase ? phrase.toLowerCase(Locale.ROOT) : phrase;
            if (ignoreCase && haystack.length() != text.length()) return -1;   // lower case changed the length: don't guess
            int from = 0;
            while (true) {
                int at = haystack.indexOf(needle, from);
                if (at < 0) break;
                int end = at + needle.length();
                boolean wordStart = at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1));
                boolean wordEnd = end == text.length() || !Character.isLetterOrDigit(text.charAt(end));
                boolean free = placed.stream().noneMatch(l -> at < l.start + l.phrase.length() && l.start < end);
                if (wordStart && wordEnd && free) return at;
                from = at + 1;
            }
        }
        return -1;
    }

    private static String render(String text, List<Link> links, boolean html) {
        StringBuilder out = new StringBuilder();
        int at = 0;
        for (Link link : links) {
            out.append(html ? escape(text.substring(at, link.start)) : text.substring(at, link.start));
            if (html) out.append("<a href=\"").append(escape(link.url)).append("\">").append(escape(link.phrase)).append("</a>");
            else out.append('[').append(link.phrase).append("](").append(link.url).append(')');
            at = link.start + link.phrase.length();
        }
        out.append(html ? escape(text.substring(at)) : text.substring(at));
        if (!html) return out.toString();
        // paragraphs and line breaks as the editor writes them
        StringBuilder page = new StringBuilder();
        for (String paragraph : out.toString().split("\\n\\s*\\n", -1))
            page.append("<p>").append(paragraph.replace("\n", "<br>")).append("</p>");
        return page.toString();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
