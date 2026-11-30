package org.uygar.postit.integrations.ai;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.uygar.postit.integrations.SourceItem;

import java.util.*;

/**
 * The strike judge running on this computer with Ollama: free and offline.
 * On a laptop CPU an 8B model needs some seconds per item, which is fine for
 * sources checked in the background every half hour.
 */
public class LocalJudge implements Judge {

    private static final int BATCH_SIZE = 6;
    private static final Gson GSON = new Gson();

    // The answer must follow this schema (Ollama structured outputs): the same fields as Verdict
    private static final JsonObject SCHEMA = JsonParser.parseString("{"
            + "\"type\":\"object\",\"required\":[\"verdicts\"],\"properties\":{\"verdicts\":{\"type\":\"array\",\"items\":{"
            + "\"type\":\"object\","
            + "\"required\":[\"index\",\"reason\",\"isStrike\",\"concernsBern\",\"scale\",\"when\",\"eventDate\",\"sameAsEvent\",\"sector\",\"organizer\",\"summary\"],"
            + "\"properties\":{"
            + "\"index\":{\"type\":\"integer\"},"
            + "\"reason\":{\"type\":\"string\",\"description\":\"max 12 words, Italian: why it is or is not a strike\"},"
            + "\"isStrike\":{\"type\":\"boolean\"},"
            + "\"concernsBern\":{\"type\":\"boolean\",\"description\":\"in Bern or Biel/Bienne, or nationwide in Switzerland\"},"
            + "\"scale\":{\"type\":\"string\",\"enum\":[\"NONE\",\"SMALL\",\"MEDIUM\",\"LARGE\",\"GENERAL\"]},"
            + "\"when\":{\"type\":\"string\",\"description\":\"the words of the item saying when, copied exactly, empty if none\"},"
            + "\"eventDate\":{\"type\":\"string\",\"description\":\"YYYY-MM-DD of the strike, empty if unknown\"},"
            + "\"sameAsEvent\":{\"type\":\"integer\",\"description\":\"number of the known event, 0 if new\"},"
            + "\"sector\":{\"type\":\"string\"},\"organizer\":{\"type\":\"string\"},"
            + "\"summary\":{\"type\":\"string\",\"description\":\"max 20 words, Italian\"}}}}}}").getAsJsonObject();

    private final OllamaClient ollama;

    public LocalJudge(OllamaClient ollama) {
        this.ollama = ollama;
    }

    @Override
    public String describe() {
        return "modello locale " + ollama.chatModel() + " (Ollama)";
    }

    @Override
    public boolean isConfigured() {
        return ollama.isAvailable();
    }

    @Override
    public List<Verdict> judge(List<SourceItem> items, List<List<KnownEvent>> known) throws Exception {
        List<Verdict> all = new ArrayList<>();
        for (int start = 0; start < items.size(); start += BATCH_SIZE) {
            int end = Math.min(items.size(), start + BATCH_SIZE);
            List<SourceItem> batch = items.subList(start, end);
            List<List<KnownEvent>> batchKnown = known.subList(Math.min(start, known.size()), Math.min(end, known.size()));
            JsonObject answer = ollama.chatJson(Judge.instructions(), Judge.prompt(batch, batchKnown), SCHEMA);
            Map<Integer, Verdict> byIndex = new HashMap<>();
            for (JsonElement element : answer.getAsJsonArray("verdicts")) {
                try {
                    Verdict verdict = GSON.fromJson(element, Verdict.class);
                    byIndex.put(verdict.index(), verdict);
                } catch (RuntimeException ignored) {
                    // an unreadable verdict: that item stays unjudged
                }
            }
            for (int i = 0; i < batch.size(); i++) all.add(byIndex.get(i + 1));
        }
        return all;
    }

}
