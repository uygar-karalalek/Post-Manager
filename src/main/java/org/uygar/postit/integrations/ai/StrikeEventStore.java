package org.uygar.postit.integrations.ai;

import org.uygar.postit.data.database.DataMiner;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The strikes already known for a post: a very small knowledge base. Every event has
 * an embedding (nomic-embed-text, computed by Ollama), so the events most similar to
 * a new item are found with a simple cosine search and shown to the AI: it can then
 * tell "this is the Care-Streik we already know" from a new strike.
 */
public class StrikeEventStore {

    public static class Event {
        public int id = -1;
        public int postId;
        public String title, scale, sector, organizer, summary, postItCreationDate;
        public LocalDate date;
        public final List<String> sources = new ArrayList<>();
        public float[] embedding;

        /** The text that represents the event in the search. */
        public String document() {
            return title + ". " + (summary == null ? "" : summary) + " " + (sector == null ? "" : sector) + " "
                    + (organizer == null ? "" : organizer) + " " + date;
        }
    }

    // Above this similarity an event is shown to the AI as possibly the same
    private static final double MIN_SIMILARITY = 0.55;
    private static final int TOP = 3;

    private final DataMiner miner;
    private final OllamaClient ollama;

    public StrikeEventStore(DataMiner miner, OllamaClient ollama) {
        this.miner = miner;
        this.ollama = ollama;
    }

    /** Events of the post from yesterday on (the past ones are not interesting any more). */
    public List<Event> upcoming(int postId) {
        List<Event> events = new ArrayList<>();
        for (Map<String, String> row : miner.queryRows("SELECT * FROM strike_event WHERE postId = ? AND eventDate >= ? ORDER BY eventDate",
                postId, LocalDate.now().minusDays(1).toString())) {
            Event event = new Event();
            event.id = Integer.parseInt(row.get("id"));
            event.postId = postId;
            event.title = row.get("title");
            event.date = LocalDate.parse(row.get("eventDate"));
            event.scale = row.get("scale");
            event.sector = row.get("sector");
            event.organizer = row.get("organizer");
            event.summary = row.get("summary");
            event.postItCreationDate = row.get("postItCreationDate");
            if (row.get("sources") != null)
                Arrays.stream(row.get("sources").split("\n")).filter(s -> !s.isBlank()).forEach(event.sources::add);
            event.embedding = decode(row.get("embedding"));
            events.add(event);
        }
        return events;
    }

    public Optional<Event> byId(int postId, int id) {
        return upcoming(postId).stream().filter(event -> event.id == id).findFirst();
    }

    public Event add(Event event) {
        miner.tryExecuteUpdate("INSERT INTO strike_event (postId, title, eventDate, scale, sector, organizer, summary, sources, "
                        + "embedding, postItCreationDate, createdAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                event.postId, event.title, event.date.toString(), event.scale, event.sector, event.organizer, event.summary,
                String.join("\n", event.sources), encode(event.embedding), event.postItCreationDate, LocalDateTime.now().toString());
        miner.queryInt("SELECT MAX(id) FROM strike_event WHERE postId = ?", event.postId).ifPresent(id -> event.id = id);
        return event;
    }

    public void addSource(Event event, String url) {
        if (url == null || event.sources.contains(url)) return;
        event.sources.add(url);
        miner.tryExecuteUpdate("UPDATE strike_event SET sources = ? WHERE id = ?", String.join("\n", event.sources), event.id);
    }

    public void setPostIt(Event event, String postItCreationDate) {
        event.postItCreationDate = postItCreationDate;
        miner.tryExecuteUpdate("UPDATE strike_event SET postItCreationDate = ? WHERE id = ?", postItCreationDate, event.id);
    }

    // ---------------------------------------------------------------- search

    /**
     * For every text, the most similar known events of the post. Without Ollama the
     * search falls back to shared words, so it keeps working (less precisely).
     */
    public List<List<Judge.KnownEvent>> similar(int postId, List<String> texts) {
        List<Event> events = upcoming(postId);
        if (events.isEmpty()) return texts.stream().map(t -> List.<Judge.KnownEvent>of()).collect(Collectors.toList());
        List<float[]> queries = null;
        try {
            ensureEmbeddings(events);
            queries = ollama.embed(texts.stream().map(text -> "search_query: " + text).collect(Collectors.toList()));
        } catch (Exception e) {
            // Ollama not available: word overlap instead of embeddings
        }
        List<List<Judge.KnownEvent>> result = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            float[] query = queries == null ? null : queries.get(i);
            String text = texts.get(i);
            result.add(events.stream()
                    .map(event -> Map.entry(event, query != null && event.embedding != null
                            ? cosine(query, event.embedding) : overlap(text, event.document())))
                    .filter(entry -> entry.getValue() >= (query != null ? MIN_SIMILARITY : 0.2))
                    .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                    .limit(TOP)
                    .map(entry -> new Judge.KnownEvent(entry.getKey().id, entry.getKey().title, entry.getKey().date, entry.getKey().summary))
                    .collect(Collectors.toList()));
        }
        return result;
    }

    private void ensureEmbeddings(List<Event> events) throws Exception {
        List<Event> missing = events.stream().filter(event -> event.embedding == null).collect(Collectors.toList());
        if (missing.isEmpty()) return;
        List<float[]> vectors = ollama.embed(missing.stream().map(event -> "search_document: " + event.document())
                .collect(Collectors.toList()));
        for (int i = 0; i < missing.size(); i++) {
            missing.get(i).embedding = vectors.get(i);
            miner.tryExecuteUpdate("UPDATE strike_event SET embedding = ? WHERE id = ?", encode(vectors.get(i)), missing.get(i).id);
        }
    }

    static double cosine(float[] a, float[] b) {
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        return normA == 0 || normB == 0 ? 0 : dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    static double overlap(String a, String b) {
        Set<String> wordsA = words(a), wordsB = words(b);
        if (wordsA.isEmpty() || wordsB.isEmpty()) return 0;
        long shared = wordsA.stream().filter(wordsB::contains).count();
        return shared / (double) Math.min(wordsA.size(), wordsB.size());
    }

    private static Set<String> words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
                .filter(word -> word.length() > 3).collect(Collectors.toSet());
    }

    private static String encode(float[] vector) {
        if (vector == null) return null;
        StringBuilder text = new StringBuilder();
        for (float value : vector) text.append(value).append(',');
        return text.toString();
    }

    private static float[] decode(String text) {
        if (text == null || text.isBlank()) return null;
        String[] parts = text.split(",");
        float[] vector = new float[parts.length];
        for (int i = 0; i < parts.length; i++) vector[i] = Float.parseFloat(parts[i]);
        return vector;
    }

}
