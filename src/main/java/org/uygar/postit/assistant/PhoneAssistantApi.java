package org.uygar.postit.assistant;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import org.uygar.postit.integrations.ai.OllamaClient;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The marxist.com assistant for the paired phone, under {@code /api/ai/} of the sync server: the PC searches and
 * runs the models, the phone only asks and reads. Each request runs on its own thread, so a long answer never
 * holds up the sync of the documents.
 * <ul>
 *   <li>{@code GET /api/ai/info}: what is ready (index, models, free memory)</li>
 *   <li>{@code POST /api/ai/search} {task, request, text}: the closest passages, at once, no model</li>
 *   <li>{@code POST /api/ai/ask} {task, engine, request, text}: one JSON per line while the model writes —
 *       {"sources":[...]}, {"reads":n}, {"wait":seconds}, {"text":"..."}, then {"done":true} or {"error":"..."}.
 *       Closing the connection stops the model.</li>
 *   <li>{@code POST /api/ai/ocr} {image: base64 JPG/PNG/WebP, request: optional instruction}: {text, seconds, model}
 *       — the text of a photo, read by the vision model on the PC (see {@link ImageText})</li>
 * </ul>
 */
public final class PhoneAssistantApi {

    /** One model at a time: two 8B models together don't fit in memory. */
    private static final Semaphore BUSY = new Semaphore(1);

    private final OllamaClient ollama;
    private final MarxistAssistant assistant;

    public PhoneAssistantApi(OllamaClient ollama) {
        this.ollama = ollama;
        this.assistant = new MarxistAssistant(ollama);
    }

    /** Answers the request and closes the exchange; call it on a thread of its own. */
    public void handle(HttpExchange exchange) {
        try {
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/api/ai/info")) info(exchange);
            else if (path.equals("/api/ai/search") && exchange.getRequestMethod().equals("POST")) search(exchange, body(exchange));
            else if (path.equals("/api/ai/ask") && exchange.getRequestMethod().equals("POST")) ask(exchange, body(exchange));
            else if (path.equals("/api/ai/links") && exchange.getRequestMethod().equals("POST")) links(exchange, body(exchange));
            else if (path.equals("/api/ai/ocr") && exchange.getRequestMethod().equals("POST"))
                ocr(exchange, body(exchange, ImageText.MAX_BYTES / 3 * 4 + 64 * 1024));
            else send(exchange, 404, error("?"));
        } catch (Exception e) {
            try {
                send(exchange, 500, error(e.getMessage()));
            } catch (Exception ignored) {
                // headers already sent: the phone sees the stream end
            }
        } finally {
            exchange.close();
        }
    }

    private void info(HttpExchange exchange) throws IOException {
        List<String> models = ollama.models();
        JsonObject info = new JsonObject();
        info.addProperty("ollama", !models.isEmpty());
        info.addProperty("index", MarxistIndex.isInstalled());
        info.addProperty("trained", models.contains(MarxistAssistant.TRAINED_MODEL));
        info.addProperty("chatModel", ollama.chatModel());
        String memory = AssistantWindow.memoryNote();
        if (memory != null) info.addProperty("memory", memory);
        info.addProperty("busy", BUSY.availablePermits() == 0);
        info.add("look", AssistantLook.get().json()); // name, symbol, colors, image: the phone looks the same
        send(exchange, 200, info);
    }

    private void search(HttpExchange exchange, JsonObject body) throws Exception {
        if (!MarxistIndex.isInstalled()) {
            send(exchange, 409, error("L'indice degli articoli non è installato sul PC"));
            return;
        }
        MarxistAssistant.Task task = task(body);
        if (task == null) {
            send(exchange, 409, error(UNKNOWN_TASK));
            return;
        }
        List<MarxistIndex.Passage> found = assistant.search(task, string(body, "request"), string(body, "text"), 10, 2);
        JsonObject answer = new JsonObject();
        answer.add("passages", passages(found, true));
        if (flag(body, "mine")) {
            JsonArray own = new JsonArray();
            for (MyDocumentsIndex.Passage p : assistant.mine(task, string(body, "request"), string(body, "text"), null).passages) {
                JsonObject item = new JsonObject();
                item.addProperty("post", p.post);
                item.addProperty("title", p.title);
                item.addProperty("text", p.text);
                own.add(item);
            }
            answer.add("mine", own);
        }
        send(exchange, 200, answer);
    }

    private void ask(HttpExchange exchange, JsonObject body) throws Exception {
        MarxistAssistant.Task task = task(body);
        if (task == null) {
            send(exchange, 409, error(UNKNOWN_TASK));
            return;
        }
        MarxistAssistant.Engine engine;
        try {
            engine = MarxistAssistant.Engine.valueOf(string(body, "engine"));
        } catch (Exception e) {
            send(exchange, 400, error("Motore sconosciuto"));
            return;
        }
        if (task == MarxistAssistant.Task.IMAGE_TEXT) {
            send(exchange, 400, error("Il testo di un'immagine si chiede a /api/ai/ocr"));
            return;
        }
        String request = string(body, "request"), text = string(body, "text");
        boolean onText = task.onPost() || task == MarxistAssistant.Task.CHECK;
        if (task == MarxistAssistant.Task.POST_ASK && request.isBlank()) {
            send(exchange, 400, error("Scrivi la tua domanda sul post"));
            return;
        }
        if (onText ? text.isBlank() : request.isBlank()) {
            send(exchange, 400, error(task.onPost() ? "Scegli il post"
                    : task == MarxistAssistant.Task.CHECK ? "Niente testo da controllare" : "Scrivi la domanda"));
            return;
        }
        if (engine.search && !MarxistIndex.isInstalled()) {
            send(exchange, 409, error("L'indice degli articoli non è installato sul PC"));
            return;
        }
        if (!BUSY.tryAcquire()) {
            send(exchange, 409, error("Il PC sta già rispondendo a un'altra domanda: riprova tra poco"));
            return;
        }
        try {
            exchange.getResponseHeaders().set("Content-Type", "application/x-ndjson; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            Stream out = new Stream(exchange.getResponseBody());
            MarxistAssistant.Mine mine = null;
            if (flag(body, "mine")) {
                JsonObject indexing = new JsonObject();
                indexing.addProperty("progress", "Aggiorno l'indice dei tuoi documenti…");
                out.line(indexing);
                try {
                    mine = assistant.mine(task, request, text, progress -> {
                        JsonObject line = new JsonObject();
                        line.addProperty("progress", "Indicizzo i tuoi documenti: " + progress);
                        out.line(line);
                    });
                } catch (Exception e) {
                    out.line(error("Non riesco a leggere i tuoi documenti: " + e.getMessage()));
                    return;
                }
            }
            List<MarxistIndex.Passage> passages = List.of();
            if (engine.search) {
                passages = assistant.search(task, request, text);
                JsonObject sources = new JsonObject();
                sources.add("sources", passages(passages, false));
                out.line(sources);
            }
            JsonObject start = new JsonObject();
            start.addProperty("model", assistant.modelOf(engine));
            start.addProperty("reads", passages.size());
            out.line(start);

            // Until the first word: a heartbeat every 2 s, which also notices when the phone has gone
            long begin = System.nanoTime();
            AtomicBoolean writing = new AtomicBoolean();
            Thread heartbeat = new Thread(() -> {
                try {
                    while (!writing.get() && !out.closed.get()) {
                        Thread.sleep(2000);
                        if (writing.get()) break;
                        JsonObject wait = new JsonObject();
                        wait.addProperty("wait", (System.nanoTime() - begin) / 1_000_000_000L);
                        out.line(wait);
                    }
                } catch (InterruptedException ignored) {
                    // the answer is complete
                }
            }, "ai-telefono-attesa");
            heartbeat.setDaemon(true);
            heartbeat.start();
            StringBuilder written = new StringBuilder();
            try {
                assistant.run(task, engine, request, text, passages, mine, "10m", piece -> {
                    written.append(piece);
                    writing.set(true);
                    JsonObject chunk = new JsonObject();
                    chunk.addProperty("text", piece);
                    out.line(chunk);
                }, out.closed::get);
                JsonObject done = new JsonObject();
                done.addProperty("done", true);
                done.addProperty("seconds", (System.nanoTime() - begin) / 1_000_000_000L);
                out.line(done);
                remember(task, engine, request, text, written, passages, out.closed.get() ? "interrotta dal telefono" : null,
                        (System.nanoTime() - begin) / 1_000_000_000L);
            } catch (Exception e) {
                String message = String.valueOf(e.getMessage());
                if (message.toLowerCase().contains("memory"))
                    message += " — sul PC non c'è abbastanza memoria libera: chiudi qualche programma.";
                out.line(error(message));
            } finally {
                heartbeat.interrupt();
            }
        } finally {
            BUSY.release();
        }
    }

    /** The phone's request in the Cronologia of the assistant, as on the PC. */
    private void remember(MarxistAssistant.Task task, MarxistAssistant.Engine engine, String request, String text, CharSequence written,
                          List<MarxistIndex.Passage> passages, String note, long seconds) {
        AssistantHistory.Entry entry = AssistantHistory.entry(task, engine.label, request,
                task.onPost() || task == MarxistAssistant.Task.CHECK || task == MarxistAssistant.Task.REWORK ? text : "", "telefono");
        entry.panes.add(new AssistantHistory.Pane(engine.label + " — " + assistant.modelOf(engine) + "  (" + seconds + " s)",
                written.toString(), null));
        for (MarxistIndex.Passage p : passages) entry.sources.add(AssistantWindow.source(p));
        entry.note = note;
        AssistantHistory.add(entry);
    }

    /** Links on the phone's text: the text never changes (see {@link LinkAdder}). */
    private void links(HttpExchange exchange, JsonObject body) throws Exception {
        String text = string(body, "text");
        if (text.isBlank()) {
            send(exchange, 400, error("Incolla il testo a cui mettere i link"));
            return;
        }
        if (!BUSY.tryAcquire()) {
            send(exchange, 409, error("Il PC sta già rispondendo a un'altra domanda: riprova tra poco"));
            return;
        }
        try {
            LinkAdder.Result result = new LinkAdder(ollama).add(text, string(body, "request"), message -> {
            });
            JsonObject answer = new JsonObject();
            answer.addProperty("markdown", result.markdown);
            answer.addProperty("html", result.html);
            JsonArray links = new JsonArray();
            for (LinkAdder.Link link : result.links) {
                JsonObject item = new JsonObject();
                item.addProperty("phrase", link.phrase);
                item.addProperty("title", link.title);
                item.addProperty("url", link.url);
                links.add(item);
            }
            answer.add("links", links);
            AssistantHistory.Entry entry = AssistantHistory.entry(MarxistAssistant.Task.LINK, "", string(body, "request"), text, "telefono");
            entry.panes.add(new AssistantHistory.Pane("Il tuo testo con i link", result.markdown, result.html));
            for (LinkAdder.Link link : result.links)
                entry.sources.add(new AssistantHistory.Source("\"" + link.phrase + "\" → " + link.title, link.url));
            AssistantHistory.add(entry);
            send(exchange, 200, answer);
        } finally {
            BUSY.release();
        }
    }

    /** The text of the phone's photo; Ollama is called only from here, on the PC. */
    private void ocr(HttpExchange exchange, JsonObject body) throws Exception {
        byte[] image;
        try {
            image = java.util.Base64.getMimeDecoder().decode(string(body, "image"));
        } catch (IllegalArgumentException e) {
            send(exchange, 400, error("L'immagine non è arrivata intera: riprova"));
            return;
        }
        if (ImageText.format(image) == null) {
            send(exchange, 400, error("Manda un'immagine JPG, PNG o WebP"));
            return;
        }
        if (!BUSY.tryAcquire()) {
            send(exchange, 409, error("Il PC sta già rispondendo a un'altra domanda: riprova tra poco"));
            return;
        }
        try {
            long begin = System.nanoTime();
            String text;
            try {
                text = new ImageText(ollama).read(image, string(body, "request"), () -> false);
            } catch (IOException e) {
                send(exchange, 502, error(e.getMessage()));
                return;
            }
            JsonObject answer = new JsonObject();
            answer.addProperty("text", text == null ? "" : text);
            answer.addProperty("seconds", (System.nanoTime() - begin) / 1_000_000_000L);
            answer.addProperty("model", ImageText.model());
            if (text != null && !text.isBlank()) {
                AssistantHistory.Entry entry = AssistantHistory.entry(MarxistAssistant.Task.IMAGE_TEXT, "", string(body, "request"), "", "telefono");
                entry.panes.add(new AssistantHistory.Pane("Testo dall'immagine — " + ImageText.model()
                        + "  (" + (System.nanoTime() - begin) / 1_000_000_000L + " s)", text, null));
                AssistantHistory.addImage(entry, image);
                AssistantHistory.add(entry);
            }
            send(exchange, 200, answer);
        } finally {
            BUSY.release();
        }
    }

    /** The response stream; a failed write means the phone closed the connection, which stops the model. */
    private static final class Stream {
        final OutputStream out;
        final AtomicBoolean closed = new AtomicBoolean();

        Stream(OutputStream out) {
            this.out = out;
        }

        synchronized void line(JsonObject json) {
            if (closed.get()) return;
            try {
                out.write((json + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException gone) {
                closed.set(true);
            }
        }
    }

    private static JsonArray passages(List<MarxistIndex.Passage> found, boolean withText) {
        JsonArray array = new JsonArray();
        for (MarxistIndex.Passage p : found) {
            JsonObject item = new JsonObject();
            item.addProperty("title", p.title);
            item.addProperty("url", p.url);
            item.addProperty("date", p.date);
            item.addProperty("author", p.author);
            if (withText) item.addProperty("text", p.text);
            array.add(item);
        }
        return array;
    }

    /** The task asked for; null when this PC doesn't know it (a newer phone app): said, never guessed. */
    private static MarxistAssistant.Task task(JsonObject body) {
        String name = string(body, "task");
        if (name.isBlank()) return MarxistAssistant.Task.ANSWER;
        try {
            return MarxistAssistant.Task.valueOf(name);
        } catch (Exception e) {
            return null;
        }
    }

    private static final String UNKNOWN_TASK = "Post Manager sul PC non conosce ancora questo compito: aggiornalo e riavvialo";

    private static boolean flag(JsonObject body, String key) {
        return body.has(key) && !body.get(key).isJsonNull() && body.get(key).getAsBoolean();
    }

    private static String string(JsonObject body, String key) {
        return body.has(key) && !body.get(key).isJsonNull() ? body.get(key).getAsString() : "";
    }

    private static JsonObject body(HttpExchange exchange) throws IOException {
        return body(exchange, 2 * 1024 * 1024);
    }

    private static JsonObject body(HttpExchange exchange, int limit) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            String text = new String(in.readNBytes(limit), StandardCharsets.UTF_8);
            var parsed = JsonParser.parseString(text.isBlank() ? "{}" : text);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
        }
    }

    private static JsonObject error(String message) {
        JsonObject error = new JsonObject();
        error.addProperty("error", message == null ? "errore" : message);
        return error;
    }

    private static void send(HttpExchange exchange, int status, JsonObject body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
