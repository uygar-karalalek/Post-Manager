package org.uygar.postit.integrations.ai;

import com.google.gson.*;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * A model running on this computer through Ollama (http://127.0.0.1:11434):
 * free, offline, and nothing leaves the machine.
 */
public class OllamaClient {

    public static final String DEFAULT_URL = "http://127.0.0.1:11434";
    public static final String DEFAULT_CHAT_MODEL = "ministral-3:8b-instruct-2512-q4_K_M";
    public static final String EMBEDDING_MODEL = "nomic-embed-text";

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Supplier<String> url;
    private final Supplier<String> chatModel;

    public OllamaClient(Supplier<String> url, Supplier<String> chatModel) {
        this.url = url;
        this.chatModel = chatModel;
    }

    /** The address from the settings, else the OLLAMA_BASE_URL environment variable, else 127.0.0.1:11434. */
    public String base() {
        String value = url.get();
        if (value == null || value.isBlank()) value = System.getenv("OLLAMA_BASE_URL");
        return value == null || value.isBlank() ? DEFAULT_URL : value.strip().replaceAll("/+$", "");
    }

    public String chatModel() {
        String value = chatModel.get();
        return value == null || value.isBlank() ? DEFAULT_CHAT_MODEL : value.strip();
    }

    /** The models installed in Ollama (empty when Ollama is not running). */
    public List<String> models() {
        List<String> names = new ArrayList<>();
        try {
            JsonObject tags = send("GET", "/api/tags", null, Duration.ofSeconds(5));
            for (JsonElement model : tags.getAsJsonArray("models"))
                names.add(model.getAsJsonObject().get("name").getAsString());
        } catch (Exception ignored) {
        }
        return names;
    }

    public boolean isAvailable() {
        return models().stream().anyMatch(name -> name.equals(chatModel()) || name.startsWith(chatModel() + ":"));
    }

    /**
     * A chat whose answer must follow the JSON schema (Ollama structured outputs).
     * Temperature 0: the same item always gets the same verdict.
     */
    public JsonObject chatJson(String system, String user, JsonObject schema) throws IOException, InterruptedException {
        // stays in memory between the checks of the sources
        return chatJson(chatModel(), system, user, schema, "30m", 8192);
    }

    /** {@link #chatJson(String, String, JsonObject)} with the model, the time it stays in memory and the context size. */
    public JsonObject chatJson(String model, String system, String user, JsonObject schema, String keepAlive, int numCtx)
            throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("stream", false);
        body.add("format", schema);
        body.addProperty("keep_alive", keepAlive);
        JsonObject options = new JsonObject();
        options.addProperty("temperature", 0);
        options.addProperty("num_ctx", numCtx);
        body.add("options", options);
        JsonArray messages = new JsonArray();
        messages.add(message("system", system));
        messages.add(message("user", user));
        body.add("messages", messages);
        JsonObject response = send("POST", "/api/chat", body, Duration.ofMinutes(15));
        String content = response.getAsJsonObject("message").get("content").getAsString();
        return JsonParser.parseString(content).getAsJsonObject();
    }

    /** Embedding vectors for a simple semantic search (nomic-embed-text). */
    public List<float[]> embed(List<String> texts) throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.addProperty("model", EMBEDDING_MODEL);
        JsonArray input = new JsonArray();
        texts.forEach(input::add);
        body.add("input", input);
        body.addProperty("keep_alive", "30m");
        JsonObject response = send("POST", "/api/embed", body, Duration.ofMinutes(3));
        List<float[]> vectors = new ArrayList<>();
        for (JsonElement row : response.getAsJsonArray("embeddings")) {
            JsonArray values = row.getAsJsonArray();
            float[] vector = new float[values.size()];
            for (int i = 0; i < vector.length; i++) vector[i] = values.get(i).getAsFloat();
            vectors.add(vector);
        }
        return vectors;
    }

    /** Embedding vectors made by the given model, which leaves the memory right after. */
    public List<float[]> embed(String model, List<String> texts) throws IOException, InterruptedException {
        return embed(model, texts, "0");
    }

    /** Embedding vectors made by the given model; {@code keepAlive} says how long it stays in memory. */
    public List<float[]> embed(String model, List<String> texts, String keepAlive) throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        JsonArray input = new JsonArray();
        texts.forEach(input::add);
        body.add("input", input);
        body.addProperty("keep_alive", keepAlive);
        JsonObject response = send("POST", "/api/embed", body, Duration.ofMinutes(3));
        List<float[]> vectors = new ArrayList<>();
        for (JsonElement row : response.getAsJsonArray("embeddings")) {
            JsonArray values = row.getAsJsonArray();
            float[] vector = new float[values.size()];
            for (int i = 0; i < vector.length; i++) vector[i] = values.get(i).getAsFloat();
            vectors.add(vector);
        }
        return vectors;
    }

    /**
     * A chat whose answer arrives piece by piece: {@code onText} gets every piece as soon as the model writes it.
     * Stops early (and returns what was written) when {@code cancelled} becomes true.
     * {@code keepAlive} "0" frees the memory right after the answer.
     */
    public String chatStream(String model, String system, String user, double temperature, int numCtx, String keepAlive,
                             java.util.function.Consumer<String> onText, java.util.function.BooleanSupplier cancelled)
            throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("stream", true);
        body.addProperty("keep_alive", keepAlive);
        JsonObject options = new JsonObject();
        options.addProperty("temperature", temperature);
        options.addProperty("num_ctx", numCtx);
        body.add("options", options);
        JsonArray messages = new JsonArray();
        if (system != null && !system.isBlank()) messages.add(message("system", system));
        messages.add(message("user", user));
        body.add("messages", messages);
        HttpRequest request = HttpRequest.newBuilder(URI.create(base() + "/api/chat")).timeout(Duration.ofMinutes(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();
        // Stopping must work also while the model is loading or reading the prompt, when nothing arrives:
        // cancelling the request (or closing the stream) drops the connection, and Ollama stops too
        java.util.concurrent.CompletableFuture<HttpResponse<java.io.InputStream>> pending =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        HttpResponse<java.io.InputStream> response = null;
        while (response == null) {
            if (cancelled.getAsBoolean()) {
                pending.cancel(true);
                pending.thenAccept(late -> closeQuietly(late.body()));
                return "";
            }
            try {
                response = pending.get(200, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException waiting) {
                // still waiting for the first answer
            } catch (java.util.concurrent.ExecutionException e) {
                throw e.getCause() instanceof IOException ? (IOException) e.getCause() : new IOException(e.getCause());
            }
        }
        java.io.InputStream stream = response.body();
        Thread watcher = new Thread(() -> {
            try {
                while (!cancelled.getAsBoolean()) Thread.sleep(200);
                closeQuietly(stream);
            } catch (InterruptedException finished) {
                // the answer is complete
            }
        }, "ollama-stop");
        watcher.setDaemon(true);
        watcher.start();
        StringBuilder text = new StringBuilder();
        try (java.io.BufferedReader lines = new java.io.BufferedReader(
                new java.io.InputStreamReader(stream, StandardCharsets.UTF_8))) {
            if (response.statusCode() >= 400) {
                StringBuilder error = new StringBuilder();
                for (String line; (line = lines.readLine()) != null; ) error.append(line);
                throw new IOException(ollamaError(response.statusCode(), error.toString()));
            }
            for (String line; (line = lines.readLine()) != null; ) {
                if (cancelled.getAsBoolean()) break;
                if (line.isBlank()) continue;
                JsonObject chunk = JsonParser.parseString(line).getAsJsonObject();
                if (chunk.has("error")) throw new IOException(chunk.get("error").getAsString());
                if (chunk.has("message")) {
                    String piece = chunk.getAsJsonObject("message").get("content").getAsString();
                    if (!piece.isEmpty()) {
                        text.append(piece);
                        onText.accept(piece);
                    }
                }
                if (chunk.has("done") && chunk.get("done").getAsBoolean()) break;
            }
        } catch (IOException e) {
            if (!cancelled.getAsBoolean()) throw e;     // closed by the Stop button: what was written stays
        } finally {
            watcher.interrupt();
        }
        return text.toString();
    }

    /**
     * One answer, not streamed, from a vision model about one image ({@code image} in base64, no "data:" prefix),
     * at temperature 0. Stops (and returns null) when {@code cancelled} becomes true.
     * The errors say what to do: Ollama not running, model not installed, no answer in time.
     */
    public String chatImage(String model, String prompt, String image, Duration timeout, String keepAlive,
                            java.util.function.BooleanSupplier cancelled) throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("stream", false);
        body.addProperty("keep_alive", keepAlive);
        JsonObject options = new JsonObject();
        options.addProperty("temperature", 0);
        body.add("options", options);
        JsonObject message = message("user", prompt);
        JsonArray images = new JsonArray();
        images.add(image);
        message.add("images", images);
        JsonArray messages = new JsonArray();
        messages.add(message);
        body.add("messages", messages);
        HttpRequest request = HttpRequest.newBuilder(URI.create(base() + "/api/chat")).timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();
        java.util.concurrent.CompletableFuture<HttpResponse<String>> pending =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        HttpResponse<String> response = null;
        while (response == null) {
            if (cancelled.getAsBoolean()) {
                pending.cancel(true);   // dropping the connection stops Ollama too
                return null;
            }
            try {
                response = pending.get(200, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException waiting) {
                // the model is still reading the image
            } catch (java.util.concurrent.ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof java.net.http.HttpTimeoutException)
                    throw new IOException("Nessuna risposta da " + model + " in " + timeout.toSeconds()
                            + " s: l'immagine è forse troppo grande o il computer è occupato. Riprova.");
                if (cause instanceof java.net.ConnectException || cause instanceof java.nio.channels.UnresolvedAddressException)
                    throw new IOException("Ollama non è in esecuzione su " + base() + ": avvialo con \"ollama serve\" e riprova.");
                throw cause instanceof IOException ? (IOException) cause : new IOException(cause);
            }
        }
        if (response.statusCode() == 404)
            throw new IOException("Il modello " + model + " non è installato in Ollama. Scaricalo con: ollama pull " + model);
        if (response.statusCode() >= 400) throw new IOException(ollamaError(response.statusCode(), response.body()));
        JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
        if (json.has("error")) throw new IOException(json.get("error").getAsString());
        return json.getAsJsonObject("message").get("content").getAsString();
    }

    private static void closeQuietly(java.io.InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
        }
    }

    private static String ollamaError(int status, String body) {
        try {
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            if (json.has("error")) body = json.get("error").getAsString();
        } catch (Exception ignored) {
        }
        return "Ollama ha risposto " + status + ": " + body;
    }

    private static JsonObject message(String role, String content) {
        JsonObject message = new JsonObject();
        message.addProperty("role", role);
        message.addProperty("content", content);
        return message;
    }

    private JsonObject send(String method, String path, JsonObject body, Duration timeout) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base() + path)).timeout(timeout);
        if (body == null) request.GET();
        else request.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() >= 400)
            throw new IOException("Ollama ha risposto " + response.statusCode() + ": " + response.body());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

}
