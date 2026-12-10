package org.uygar.postit.assistant;

import com.google.gson.*;
import org.uygar.postit.integrations.ai.OllamaClient;
import org.uygar.postit.system.AppPaths;
import org.sqlite.SQLiteConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.*;
import java.util.function.Consumer;

/**
 * The user's own documents, so the assistant knows every post: an overview (every post with the titles of its
 * documents) and a search in their text with the same vectors as the articles.
 * The database is only read, through a read-only connection of its own. The vectors are kept in
 * {@code <data>/marxist-ai/miei-documenti.json} and only the documents changed since the last time are redone.
 */
public final class MyDocumentsIndex {

    public static final String QUERY_PREFIX = "Instruct: Given a question, retrieve the user's own notes and documents that are relevant to it\nQuery: ";
    private static final int CHUNK = 1200;
    private static final Gson GSON = new GsonBuilder().create();

    /** A piece of one of the user's documents. */
    public static final class Passage {
        public String key, post, title, modified, text;
        public float[] vector;
        public transient float score;
    }

    /** One document in the overview. */
    private static final class Doc {
        String key, post, title, modified, endDate, html;
        boolean done;
    }

    private final OllamaClient ollama;
    private final Path file = MarxistIndex.folder().resolve("miei-documenti.json");
    private List<Passage> passages;
    private String overview = "";

    private static MyDocumentsIndex instance;

    public static synchronized MyDocumentsIndex get(OllamaClient ollama) {
        if (instance == null) instance = new MyDocumentsIndex(ollama);
        return instance;
    }

    private MyDocumentsIndex(OllamaClient ollama) {
        this.ollama = ollama;
    }

    /** Every post with the titles of its documents (done ones marked), for the prompt. */
    public synchronized String overview() {
        return overview;
    }

    /**
     * Brings the vectors up to date with the database: new and changed documents are cut into passages and turned
     * into vectors, deleted ones leave. {@code progress} gets messages like "12/150".
     */
    public synchronized void update(Consumer<String> progress) throws Exception {
        if (passages == null) passages = load();
        List<Doc> docs = readDatabase();
        overview = overviewOf(docs);

        Map<String, String> modifiedNow = new HashMap<>();
        for (Doc d : docs) modifiedNow.put(d.key, d.modified + "|" + d.post + "|" + d.title);
        // keep what has not changed
        Map<String, String> indexed = new HashMap<>();
        for (Passage p : passages) indexed.put(p.key, p.modified + "|" + p.post + "|" + p.title);
        List<Passage> kept = new ArrayList<>();
        for (Passage p : passages) if (Objects.equals(modifiedNow.get(p.key), indexed.get(p.key))) kept.add(p);
        Set<String> keptKeys = new HashSet<>();
        for (Passage p : kept) keptKeys.add(p.key);

        List<Passage> todo = new ArrayList<>();
        for (Doc d : docs) {
            if (keptKeys.contains(d.key)) continue;
            for (String piece : chunks(plain(d.html))) {
                Passage p = new Passage();
                p.key = d.key;
                p.post = d.post;
                p.title = d.title;
                p.modified = d.modified;
                p.text = piece;
                todo.add(p);
            }
        }
        boolean changed = kept.size() != passages.size() || !todo.isEmpty();
        for (int start = 0; start < todo.size(); start += 8) {
            List<Passage> batch = todo.subList(start, Math.min(todo.size(), start + 8));
            List<String> inputs = new ArrayList<>();
            for (Passage p : batch) inputs.add("Post: " + p.post + " — " + p.title + "\n" + p.text);
            List<float[]> vectors = ollama.embed(MarxistIndex.DEFAULT_EMBEDDING_MODEL, inputs, "5m");
            for (int i = 0; i < batch.size(); i++) batch.get(i).vector = MarxistIndex.normalize(vectors.get(i));
            kept.addAll(batch);
            if (progress != null) progress.accept((start + batch.size()) + "/" + todo.size());
        }
        passages = kept;
        if (changed) save();
    }

    /** The passages of the user's documents closest to the question, at most two from the same document. */
    public synchronized List<Passage> search(String question, int count) throws Exception {
        if (passages == null || passages.isEmpty()) return List.of();
        float[] q = MarxistIndex.normalize(ollama.embed(MarxistIndex.DEFAULT_EMBEDDING_MODEL, List.of(QUERY_PREFIX + question), "0").get(0));
        List<Passage> scored = new ArrayList<>();
        for (Passage p : passages) {
            if (p.vector == null || p.vector.length != q.length) continue;
            float s = 0;
            for (int i = 0; i < q.length; i++) s += p.vector[i] * q[i];
            p.score = s;
            scored.add(p);
        }
        scored.sort((a, b) -> Float.compare(b.score, a.score));
        Map<String, Integer> perDoc = new HashMap<>();
        List<Passage> found = new ArrayList<>();
        for (Passage p : scored) {
            int n = perDoc.getOrDefault(p.key, 0);
            if (n >= 2) continue;
            perDoc.put(p.key, n + 1);
            found.add(p);
            if (found.size() >= count) break;
        }
        return found;
    }

    public synchronized int size() {
        return passages == null ? 0 : passages.size();
    }

    /** The names of the posts, in order (read only). */
    public static List<String> postNames() throws Exception {
        Set<String> names = new LinkedHashSet<>();
        for (Doc d : readDatabase()) names.add(d.post);
        return new ArrayList<>(names);
    }

    /**
     * Every document of a post as text, for a summary: title, deadline, then the text. When it is all longer than
     * {@code budget} characters each document gets an equal share (its beginning), and the cut is said.
     */
    public static String postContent(String post, int budget) throws Exception {
        List<Doc> docs = new ArrayList<>();
        for (Doc d : readDatabase()) if (d.post.equals(post)) docs.add(d);
        if (docs.isEmpty()) return "";
        int share = Math.max(300, budget / docs.size());
        StringBuilder out = new StringBuilder();
        for (Doc d : docs) {
            out.append("### ").append(d.title == null || d.title.isBlank() ? "senza titolo" : d.title.strip());
            if (d.done) out.append(" [fatto]");
            else if (d.endDate != null && !d.endDate.startsWith("2999")) out.append(" [scade ").append(d.endDate.replace('T', ' ')).append(']');
            String text = plain(d.html).strip();
            out.append('\n').append(text.length() > share ? text.substring(0, share) + " […tagliato]" : text).append("\n\n");
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ reading the database (read only)

    private static List<Doc> readDatabase() throws Exception {
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        List<Doc> docs = new ArrayList<>();
        try (Connection connection = config.createConnection("jdbc:sqlite:" + AppPaths.databaseFile().toAbsolutePath());
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT pi.creationDate, p.name, pi.title, pi.text, pi.document, "
                     + "coalesce(pi.modified, pi.creationDate), pi.endDate, pi.done FROM postit pi JOIN post p ON p.id = pi.postId "
                     + "ORDER BY p.name, pi.creationDate")) {
            while (rows.next()) {
                Doc d = new Doc();
                d.key = rows.getString(1);
                d.post = rows.getString(2);
                d.title = rows.getString(3);
                String text = rows.getString(4), document = rows.getString(5);
                d.html = document != null && !document.isBlank() ? document
                        : "<p>" + escape(d.title) + "</p><p>" + escape(text == null ? "" : text) + "</p>";
                d.modified = rows.getString(6);
                d.endDate = rows.getString(7);
                d.done = rows.getBoolean(8);
                docs.add(d);
            }
        }
        return docs;
    }

    private static String overviewOf(List<Doc> docs) {
        Map<String, List<Doc>> byPost = new LinkedHashMap<>();
        for (Doc d : docs) byPost.computeIfAbsent(d.post, k -> new ArrayList<>()).add(d);
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, List<Doc>> post : byPost.entrySet()) {
            out.append("Post \"").append(post.getKey()).append("\" (").append(post.getValue().size()).append(" documenti): ");
            List<String> titles = new ArrayList<>();
            for (Doc d : post.getValue()) {
                String title = d.title == null || d.title.isBlank() ? "senza titolo" : d.title.strip();
                if (d.done) title += " [fatto]";
                else if (d.endDate != null && !d.endDate.startsWith("2999")) title += " [scade " + d.endDate.replace('T', ' ') + "]";
                titles.add(title);
            }
            out.append(String.join("; ", titles)).append('\n');
        }
        return out.toString();
    }

    /** The text of a document, one paragraph per line (the same rule the cards use). */
    static String plain(String html) {
        String lined = html.replaceAll("(?i)</(p|h[1-6]|li|div|tr|pre|blockquote|ul|ol|table)>|<br\\s*/?>", "$0\n");
        String text = org.jsoup.Jsoup.parse(lined).body().wholeText().replace(' ', ' ');
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\\R")) if (!line.isBlank()) out.append(line.strip().replaceAll("\\s+", " ")).append('\n');
        return out.toString();
    }

    static List<String> chunks(String text) {
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : text.split("\n")) {
            while (line.length() > CHUNK) {          // a very long paragraph is cut on spaces
                int cut = line.lastIndexOf(' ', CHUNK);
                if (cut < CHUNK / 2) cut = CHUNK;
                if (current.length() > 0) {
                    chunks.add(current.toString().strip());
                    current.setLength(0);
                }
                chunks.add(line.substring(0, cut).strip());
                line = line.substring(cut);
            }
            if (current.length() + line.length() > CHUNK && current.length() > 0) {
                chunks.add(current.toString().strip());
                current.setLength(0);
            }
            current.append(line).append('\n');
        }
        if (!current.toString().isBlank()) chunks.add(current.toString().strip());
        return chunks;
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ------------------------------------------------------------------ the vectors on disk

    private List<Passage> load() {
        try {
            if (!Files.exists(file)) return new ArrayList<>();
            Passage[] stored = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Passage[].class);
            return stored == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(stored));
        } catch (Exception e) {
            return new ArrayList<>();   // rebuilt from the database: nothing of the user's is lost
        }
    }

    private void save() throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, GSON.toJson(passages), StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
