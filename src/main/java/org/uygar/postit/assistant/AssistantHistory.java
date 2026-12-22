package org.uygar.postit.assistant;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.uygar.postit.post.search.DocumentSearch;
import org.uygar.postit.system.AppPaths;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/**
 * Cronologia dell'Assistente: every request with its answers, from the PC window and from the phone, so an old
 * answer can be found and read again without asking the model. One JSON line per request in
 * {@code <data>/assistente-cronologia/cronologia.jsonl} (only appended to; a damaged line is skipped, never the rest),
 * the image of "Testo da un'immagine" next to it in {@code immagini/}.
 */
public final class AssistantHistory {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final DateTimeFormatter ID = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final List<Consumer<Entry>> LISTENERS = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** One request and what came back. */
    public static final class Entry {
        public String id, when, task, engine, request, text, from, image, note;
        public List<Pane> panes = new ArrayList<>();
        public List<Source> sources = new ArrayList<>();
        transient String folded;

        public MarxistAssistant.Task taskValue() {
            try {
                return MarxistAssistant.Task.valueOf(task);
            } catch (Exception e) {
                return MarxistAssistant.Task.ANSWER;
            }
        }

        /** The request in one line, for the list. */
        public String headline() {
            String r = request == null ? "" : request.strip();
            if (r.isEmpty() && text != null) r = text.strip();
            if (r.isEmpty()) r = taskValue() == MarxistAssistant.Task.IMAGE_TEXT ? "(immagine)" : "(senza richiesta)";
            r = r.replaceAll("\\s+", " ");
            return r.length() > 160 ? r.substring(0, 160) + "…" : r;
        }

        /** The beginning of the first answer, for the list. */
        public String preview() {
            for (Pane p : panes)
                if (p.text != null && !p.text.isBlank()) {
                    String t = p.text.strip().replaceAll("\\s+", " ");
                    return t.length() > 220 ? t.substring(0, 220) + "…" : t;
                }
            return "";
        }

        String folded() {
            if (folded == null) {
                StringBuilder all = new StringBuilder();
                all.append(request).append('\n').append(text).append('\n').append(taskValue().label).append('\n').append(engine).append('\n');
                for (Pane p : panes) all.append(p.title).append('\n').append(p.text).append('\n');
                for (Source s : sources) all.append(s.title).append('\n').append(s.url).append('\n');
                folded = DocumentSearch.fold(all.toString());
            }
            return folded;
        }
    }

    public static final class Pane {
        public String title, text, html;

        public Pane() {
        }

        public Pane(String title, String text, String html) {
            this.title = title;
            this.text = text;
            this.html = html;
        }
    }

    public static final class Source {
        public String title, url;

        public Source() {
        }

        public Source(String title, String url) {
            this.title = title;
            this.url = url;
        }
    }

    private AssistantHistory() {
    }

    public static Path folder() {
        return AppPaths.dataDir().resolve("assistente-cronologia");
    }

    private static Path file() {
        return folder().resolve("cronologia.jsonl");
    }

    /** A new entry with the date and the id filled in. */
    public static Entry entry(MarxistAssistant.Task task, String engine, String request, String text, String from) {
        Entry e = new Entry();
        LocalDateTime now = LocalDateTime.now();
        e.id = now.format(ID) + "-" + Integer.toHexString((int) (Math.random() * 0xfff));
        e.when = now.format(SHOWN);
        e.task = task.name();
        e.engine = engine == null ? "" : engine;
        e.request = request == null ? "" : request;
        e.text = text == null ? "" : text;
        e.from = from;
        return e;
    }

    /** Appends the entry; never throws (the history must not stop an answer). */
    public static void add(Entry entry) {
        boolean empty = entry.panes.stream().allMatch(p -> p.text == null || p.text.isBlank());
        if (empty) return;
        try {
            synchronized (AssistantHistory.class) {
                Files.createDirectories(folder());
                try (BufferedWriter out = Files.newBufferedWriter(file(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                    out.write(GSON.toJson(entry));
                    out.write('\n');
                }
            }
            for (Consumer<Entry> l : LISTENERS) l.accept(entry);
        } catch (Exception e) {
            System.err.println("Cronologia dell'assistente non salvata: " + e.getMessage());
        }
    }

    /** The image of an OCR request, kept small (the same one the model read). */
    public static void addImage(Entry entry, byte[] image) {
        try {
            byte[] small = ImageText.prepare(image);
            Path dir = folder().resolve("immagini");
            Files.createDirectories(dir);
            Path tmp = dir.resolve(entry.id + ".jpg.part");
            Files.write(tmp, small);
            Files.move(tmp, dir.resolve(entry.id + ".jpg"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            entry.image = entry.id + ".jpg";
        } catch (Exception e) {
            entry.image = null;
        }
    }

    public static Path imageOf(Entry entry) {
        return entry.image == null ? null : folder().resolve("immagini").resolve(entry.image);
    }

    /** Called (on any thread) after each new entry. */
    public static void onAdded(Consumer<Entry> listener) {
        LISTENERS.add(listener);
    }

    /** All entries, newest first. */
    public static List<Entry> all() {
        List<Entry> entries = new ArrayList<>();
        synchronized (AssistantHistory.class) {
            if (!Files.exists(file())) return entries;
            try {
                for (String line : Files.readAllLines(file(), StandardCharsets.UTF_8)) {
                    if (line.isBlank()) continue;
                    try {
                        Entry e = GSON.fromJson(line, Entry.class);
                        if (e != null && e.id != null) {
                            if (e.panes == null) e.panes = new ArrayList<>();
                            if (e.sources == null) e.sources = new ArrayList<>();
                            entries.add(e);
                        }
                    } catch (Exception damaged) {
                        // one damaged line: skip it, keep the others
                    }
                }
            } catch (IOException e) {
                System.err.println("Cronologia dell'assistente non letta: " + e.getMessage());
            }
        }
        Collections.reverse(entries);
        return entries;
    }

    /** The entries that contain every word of the query (any case, any accent), newest first. */
    public static List<Entry> search(List<Entry> all, String query) {
        List<String> words = DocumentSearch.words(query);
        if (words.isEmpty()) return all;
        List<Entry> found = new ArrayList<>();
        for (Entry e : all) if (DocumentSearch.containsAll(e.folded(), words)) found.add(e);
        return found;
    }

    /**
     * Removes one entry: the file is rewritten to a copy and then swapped in, keeping the previous file as
     * {@code cronologia.jsonl.bak}; the damaged lines, if any, are kept as they were.
     */
    public static void delete(String id) throws IOException {
        synchronized (AssistantHistory.class) {
            if (!Files.exists(file())) return;
            List<String> kept = new ArrayList<>();
            String image = null;
            for (String line : Files.readAllLines(file(), StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                try {
                    Entry e = GSON.fromJson(line, Entry.class);
                    if (e != null && id.equals(e.id)) {
                        image = e.image;
                        continue;
                    }
                } catch (Exception damaged) {
                    // kept as it is
                }
                kept.add(line);
            }
            Path tmp = folder().resolve("cronologia.jsonl.part");
            Files.write(tmp, kept, StandardCharsets.UTF_8);
            Files.copy(file(), folder().resolve("cronologia.jsonl.bak"), StandardCopyOption.REPLACE_EXISTING);
            Files.move(tmp, file(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            if (image != null) Files.deleteIfExists(folder().resolve("immagini").resolve(image));
        }
    }
}
