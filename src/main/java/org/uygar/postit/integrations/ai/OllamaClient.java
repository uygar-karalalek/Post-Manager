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

    private String base() {
        String value = url.get();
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
        JsonObject body = new JsonObject();
        body.addProperty("model", chatModel());
        body.addProperty("stream", false);
        body.add("format", schema);
        body.addProperty("keep_alive", "30m");     // stays in memory between the checks of the sources
        JsonObject options = new JsonObject();
        options.addProperty("temperature", 0);
        options.addProperty("num_ctx", 8192);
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
